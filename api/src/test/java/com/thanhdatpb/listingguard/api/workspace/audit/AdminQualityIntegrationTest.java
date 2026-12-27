package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;

/**
 * "Chất lượng kiểm" (ADR-132): how the audited listings stand, what holds them back, ignoring a catalog mark in a project from there and the reasons people wrote,
 * each seen only by who may. Every client, person, SKU and mark is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AdminQualityIntegrationTest extends DashboardBase {

    private static final String HOME = "/app-api/settings/admin";
    private static final String QUALITY = "/app-api/settings/quality";
    /** A mark of the catalog; {@link #MARK} is on the watchlist. */
    private static final String CATALOG_MARK = "Quorlfix";
    private static final String CATALOG_CAUSE = "Mark \"Quorlfix\"";
    private static final String WATCHED_CAUSE = "Watched mark \"Zephyrquill\"";

    @Autowired
    private ObjectMapper json;
    @Autowired
    private QualityStore store;

    /** {@link #marked()} with a second cause: the titles of the first set carry a mark of the catalog instead. */
    private Marked held() {
        Marked m = marked();
        for (Listing child : m.first().subList(1, m.first().size())) {
            edit(m.w(), child, Map.of("item_name", CATALOG_MARK + " mug " + child.sku()));
        }
        serve("quality", CATALOG_MARK);
        audit();
        nextRequest();
        return new Marked(m.w(), m.shop(), refresh(m.first()), refresh(m.second()));
    }

    private ConsoleAccount newcomer(World w, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount("q-" + UUID.randomUUID() + "@example.test", w.client(), role));
    }

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(URI.create(path)).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        var counted = QueryCounter.count(() -> mvc.perform(get(URI.create(path)).with(signedIn(userOf(who)))).andReturn().getResponse());
        MockHttpServletResponse response = counted.result();
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
        assertThat(response.getContentAsByteArray().length).as("bytes of " + path).isLessThan(150_000);
        System.out.printf("query budget %s: %d statements, %d bytes%n", path.replaceAll("[0-9a-f-]{36}", "*"), counted.count(), response.getContentAsByteArray().length);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse allow(ConsoleAccount who, Map<String, String> values) throws Exception {
        return send(who, "allow", values);
    }

    private MockHttpServletResponse send(ConsoleAccount who, String action, Map<String, String> values) throws Exception {
        nextRequest();
        MockHttpSession session = new MockHttpSession();
        String token = json.readTree(mvc.perform(get("/app-api/nav").session(session).with(signedIn(userOf(who)))).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)).path("csrfToken").asText();
        nextRequest();
        return mvc.perform(post(QUALITY + "/" + action).session(session).with(signedIn(userOf(who))).header("X-XSRF-TOKEN", token).contentType("application/json")
                .content(json.writeValueAsString(Map.of("values", values)))).andReturn().getResponse();
    }

    private JsonNode said(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static JsonNode block(JsonNode page, String id) {
        for (JsonNode block : page.path("blocks")) {
            if (block.path("id").asText().equals(id)) {
                return block;
            }
        }
        throw new AssertionError("no block " + id + ": " + page);
    }

    /** The last table of a block: the block of the figures has the parts of the check before its causes. */
    private static JsonNode table(JsonNode block) {
        return block.path("tables").path(block.path("tables").size() - 1);
    }

    /** The rows of the last table of a block, each the text of its cells. */
    private static List<List<String>> rows(JsonNode block) {
        return cells(table(block));
    }

    private static List<List<String>> cells(JsonNode table) {
        List<List<String>> rows = new ArrayList<>();
        table.path("rows").forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(cell.path("text").asText()));
            rows.add(cells);
        });
        return rows;
    }

    /** A cause and how many listings it holds, without its share and place. */
    private static List<List<String>> counts(List<List<String>> causes) {
        return causes.stream().map(row -> row.subList(0, 2)).toList();
    }

    private static List<String> texts(JsonNode nodes, String field) {
        List<String> texts = new ArrayList<>();
        nodes.forEach(node -> texts.add(node.path(field).asText()));
        return texts;
    }

    /** Where the row of this cause leads, as the address of the data of that page. */
    private static String causeOf(JsonNode page, String label) {
        for (JsonNode row : table(block(page, "quality")).path("rows")) {
            if (row.get(0).path("text").asText().equals(label)) {
                return row.get(0).path("href").asText().replace("/app/projects/quality", QUALITY);
            }
        }
        throw new AssertionError("no cause " + label + ": " + page);
    }

    /** The listings of the company that the trademark check, or else the other packs, hold at this level. */
    private long held(World w, boolean trademark, String levels) {
        return listings(w, " AND EXISTS (SELECT 1 FROM workspace_listing_finding f WHERE f.listing_id = au.listing_id AND f.pack "
                + (trademark ? "=" : "<>") + " 'trademark-risk' AND f.level IN (" + levels + "))");
    }

    /** What {@code trademark-setup.sh check} reads for the company: the SQL of the script itself, run on the same data. */
    private QualityStore.Totals script(World w, long[] parts) throws IOException {
        String text = Files.readString(Path.of("..", "scripts", "vps", "trademark-setup.sh")).replace("\r\n", "\n");
        int from = text.indexOf("query \"", text.indexOf("sql_quality() {")) + "query \"".length();
        String sql = text.substring(from, text.indexOf(";\"\n}", from));
        AtomicReference<QualityStore.Totals> found = new AtomicReference<>();
        jdbc.query(sql, rs -> {
            if (rs.getString(1).equals(w.team().client().getName())) {
                found.set(new QualityStore.Totals(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getObject(6, Long.class), rs.getObject(7, Long.class),
                        rs.getLong(8), rs.getLong(9)));
                for (int i = 0; i < parts.length; i++) {
                    parts[i] = rs.getLong(10 + i);
                }
            }
        });
        return found.get();
    }

    private QualityStore.Totals totals(World w) {
        return store.totals(new QualityStore.Scope(w.client(), true, Set.of()));
    }

    /** The listings of the company with a whole answer, and of them those the condition keeps. */
    private long listings(World w, String condition) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_listing_audit au JOIN workspace_listing l ON l.id = au.listing_id WHERE l.client_id = ? "
                + "AND au.trademark_reason = 'RAN'" + condition, Long.class, w.client());
    }

    @Test
    void theOverviewShowsHowTheListingsStandWhatHoldsThemBackAndHowLongTheCheckTook() throws Exception {
        Marked m = held();
        World w = m.w();
        long judged = listings(w, "");
        long fix = listings(w, " AND au.error_count > 0");
        assertThat(fix).isBetween(5L, judged);
        assertThat(listings(w, " AND au.check_millis >= 0")).as("the check of each listing is timed").isEqualTo(judged);

        JsonNode quality = block(data(w.owner(), HOME), "quality");
        assertThat(quality.path("title").asText()).isEqualTo("Check quality");
        assertThat(texts(quality.path("figures"), "code")).containsExactly("fix", "watch", "ok", "p50", "p95", "wrong");
        JsonNode share = quality.path("figures").get(0);
        assertThat(share.path("value").asText()).isEqualTo(Math.round(100.0 * fix / judged) + "%");
        assertThat(share.path("note").asText()).isEqualTo(fix + " listings");
        assertThat(share.path("severity").asText()).isEqualTo("severe");
        assertThat(quality.path("note").asText()).contains("More than half of the listings are \"Fix now\"");
        assertThat(quality.path("figures").get(3).path("value").asText()).endsWith(" s");
        assertThat(quality.path("figures").get(5).path("value").asText()).as("nobody answered a finding").isEqualTo("—");
        assertThat(counts(rows(quality))).contains(List.of(WATCHED_CAUSE, "3"), List.of(CATALOG_CAUSE, "2"));
        // ADR-144: the share of the checked listings and the place where the cause stands most often
        assertThat(rows(quality)).contains(List.of(CATALOG_CAUSE, "2", Math.round(200.0 / judged) + "%", "Title or tags"));
        assertThat(texts(block(data(w.owner(), QUALITY), "quality").path("tables"), "id")).hasSize(2);
        assertThat(texts(quality.path("links"), "href")).containsExactly("/app/projects/quality", "/app/projects/quality?view=reasons");
        long[] printed = new long[4];
        assertThat(script(w, printed)).as("the script prints the same totals").isEqualTo(totals(w));

        // the two parts apart (ADR-137), for every project and for each that has listings, and the same in the script
        long trademarkFix = held(w, true, "'error', 'high'");
        long rulesFix = held(w, false, "'error', 'high'");
        long trademarkWatch = held(w, true, "'warning', 'medium'") - listings(w, " AND EXISTS (SELECT 1 FROM workspace_listing_finding f WHERE f.listing_id = au.listing_id "
                + "AND f.pack = 'trademark-risk' AND f.level IN ('warning', 'medium')) AND EXISTS (SELECT 1 FROM workspace_listing_finding f WHERE f.listing_id = au.listing_id "
                + "AND f.pack = 'trademark-risk' AND f.level IN ('error', 'high'))");
        assertThat(trademarkFix).as("the watched and catalog marks hold listings").isPositive();
        assertThat(printed[0]).isEqualTo(trademarkFix);
        assertThat(printed[1]).isEqualTo(trademarkWatch);
        assertThat(printed[2]).isEqualTo(rulesFix);
        assertThat(texts(quality.path("tables"), "id")).containsExactly("quality-parts", "quality-causes");
        List<List<String>> parts = cells(quality.path("tables").path(0));
        String trademark = trademarkFix + " (" + Math.round(100.0 * trademarkFix / judged) + "%)";
        assertThat(parts).hasSize(4);
        assertThat(parts.get(0).subList(0, 3)).containsExactly("All projects", "Trademark check", trademark);
        assertThat(parts.get(1).subList(0, 2)).containsExactly("All projects", "Missing fields and marketplace rules");
        assertThat(parts.get(1).get(2)).startsWith(rulesFix + " (");
        assertThat(parts.get(2).subList(0, 3)).containsExactly("Alpha", "Trademark check", trademark);
        assertThat(totals(w).p95()).isNotNull();

        JsonNode page = data(w.owner(), QUALITY);
        assertThat(texts(page.path("projects"), "label")).containsExactly("All projects", "Alpha", "Beta");
        assertThat(texts(page.path("tabs"), "href")).contains("/app/projects/quality", "/app/admin");
        JsonNode beta = block(data(w.owner(), QUALITY + "?project=" + w.beta().id()), "quality");
        assertThat(beta.path("note").asText()).isEqualTo("No listing has been checked yet.");
        assertThat(beta.path("figures")).isEmpty();
        assertThat(beta.path("tables")).isEmpty();
        assertThat(read(w.owner(), QUALITY + "?project=" + UUID.randomUUID()).getStatus()).isEqualTo(404);
        assertThat(read(w.owner(), QUALITY + "?cause=nonsense").getStatus()).isEqualTo(404);

        JsonNode vi = data(w.owner(), QUALITY + "?lang=vi");
        assertThat(vi.path("title").asText()).isEqualTo("Chất lượng kiểm");
        assertThat(texts(block(vi, "quality").path("figures"), "label")).startsWith("Cần sửa ngay", "Nên xem", "Ổn");
        assertThat(vi.toString().toLowerCase(java.util.Locale.ROOT)).doesNotContain("an toàn", "được phép");
    }

    @Test
    void aMarkThatManyListingsShareIsSaidToBeASharedSentence() throws Exception {
        Marked m = held();
        World w = m.w();
        for (int i = 0; i < 20; i++) {
            etsyListing(w, w.seller(), w.alphaShop(), "ET-SHARED-" + i, CATALOG_MARK + " mug " + i, "A plain mug.", "mug");
        }
        audit();
        nextRequest();

        JsonNode page = data(w.owner(), QUALITY);
        JsonNode shared = block(page, "shared-0");
        assertThat(shared.path("title").asText()).contains(CATALOG_MARK);
        assertThat(shared.path("note").asText()).contains("%", "ignored marks");
        assertThat(shared.path("links").path(0).path("href").asText()).startsWith("/app/projects/quality?cause=");
        assertThat(texts(page.path("blocks"), "id")).as("a watched mark cannot be ignored").containsExactly("quality", "shared-0");
    }

    @Test
    void aLeadSeesTheirProjectsOnlyAndNobodyElseSeesThePage() throws Exception {
        Marked m = held();
        World w = m.w();
        ConsoleAccount betaLead = newcomer(w, ConsoleRole.MEMBER);
        projectStore.putMember(w.client(), w.beta().id(), betaLead.getId(), ProjectRole.LEAD, null);

        JsonNode mine = data(w.lead(), QUALITY);
        assertThat(mine.path("projects")).as("one project needs no choice").isEmpty();
        assertThat(counts(rows(block(mine, "quality")))).contains(List.of(CATALOG_CAUSE, "2"));

        JsonNode other = block(data(betaLead, QUALITY), "quality");
        assertThat(other.path("note").asText()).isEqualTo("No listing has been checked yet.");
        assertThat(other.path("figures")).isEmpty();
        assertThat(block(data(betaLead, QUALITY + "?cause=m:quorlfix"), "cause").path("note").asText()).isEqualTo("No listing is held back by this any more.");
        assertThat(data(betaLead, QUALITY + "?view=reasons").toString()).doesNotContain("MUG-P", "CUP-P");
        assertThat(read(betaLead, QUALITY + "?project=" + w.alpha().id()).getStatus()).isEqualTo(404);

        for (ConsoleAccount nobody : List.of(w.seller(), w.reviewer(), w.outsider())) {
            assertThat(read(nobody, QUALITY).getStatus()).as(nobody.getEmail()).isEqualTo(404);
            assertThat(read(nobody, QUALITY + "?cause=m:quorlfix").getStatus()).isEqualTo(404);
            assertThat(read(nobody, QUALITY + "?view=reasons").getStatus()).isEqualTo(404);
        }
    }

    /** ADR-135: a mark in the brand field is often the shop's own brand, so its cause is listed first and says where it stands. */
    @Test
    void aCauseOfTheBrandFieldComesFirstAndSaysWhere() throws Exception {
        Marked m = held();
        World w = m.w();
        edit(w, m.second().get(0), Map.of("brand_name", "Vexodril"));
        serve("quality-brand", CATALOG_MARK, "Vexodril");
        audit();
        nextRequest();

        JsonNode page = data(w.lead(), QUALITY);
        assertThat(counts(rows(block(page, "quality"))).get(0)).containsExactly("Mark \"Vexodril\" in the brand field", "1");
        assertThat(rows(block(page, "quality")).get(0).get(3)).isEqualTo("Brand");
        JsonNode cause = data(w.lead(), causeOf(page, "Mark \"Vexodril\" in the brand field"));
        assertThat(block(cause, "allow").path("note").asText()).startsWith("It stands in the brand field.");
    }

    @Test
    void aCatalogMarkIsIgnoredInTheProjectFromItsCauseWithWhoWhenAndWhy() throws Exception {
        Marked m = held();
        World w = m.w();
        String address = causeOf(data(w.lead(), QUALITY), CATALOG_CAUSE);
        JsonNode cause = data(w.lead(), address);
        assertThat(block(cause, "cause").path("title").asText()).isEqualTo(CATALOG_CAUSE);
        assertThat(block(cause, "cause").path("note").asText()).isEqualTo("2 listings are held back by this.");
        assertThat(rows(block(cause, "cause")).stream().map(row -> row.get(0))).containsExactly("MUG-P-01", "MUG-P-02");
        JsonNode item = block(cause, "allow").path("items").get(0);
        assertThat(item.path("title").asText()).isEqualTo("Alpha: 2 listings");
        JsonNode form = item.path("forms").get(0);
        assertThat(form.path("action").asText()).isEqualTo("quality/allow");
        Map<String, String> values = new HashMap<>();
        form.path("fields").forEach(field -> values.put(field.path("name").asText(), field.path("value").asText()));
        values.put("reason", "synthetic: the name of this project");

        // an admin who leads no project reads the cause and may not ignore the mark; a lead of another project finds nothing there
        ConsoleAccount admin = newcomer(w, ConsoleRole.ADMIN);
        JsonNode seen = block(data(admin, address), "allow").path("items").get(0);
        assertThat(seen.path("forms")).isEmpty();
        assertThat(seen.path("note").asText()).isEqualTo("Only a lead of the project or an owner adds an ignored mark.");
        ConsoleAccount betaLead = newcomer(w, ConsoleRole.MEMBER);
        projectStore.putMember(w.client(), w.beta().id(), betaLead.getId(), ProjectRole.LEAD, null);
        assertThat(allow(admin, values).getStatus()).isEqualTo(403);
        assertThat(allow(betaLead, values).getStatus()).isEqualTo(404);
        assertThat(allow(w.seller(), values).getStatus()).isEqualTo(404);
        Map<String, String> bare = new HashMap<>(values);
        bare.put("reason", " ");
        assertThat(said(allow(w.lead(), bare)).path("error").asText()).isEqualTo("A reason is required.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_rule_allow WHERE client_id = ?", Long.class, w.client())).isZero();

        assertThat(said(allow(w.lead(), values)).path("notice").asText()).startsWith("Mark added.");
        JsonNode after = block(data(w.owner(), address), "allow").path("items").get(0);
        assertThat(after.path("forms")).isEmpty();
        assertThat(after.path("note").asText()).startsWith("Added by " + w.lead().getEmail() + " on ").endsWith(": synthetic: the name of this project");

        audit();
        assertThat(block(data(w.lead(), address), "cause").path("note").asText()).isEqualTo("No listing is held back by this any more.");
        JsonNode left = data(w.lead(), QUALITY);
        assertThat(rows(block(left, "quality")).stream().map(row -> row.get(0))).contains(WATCHED_CAUSE).doesNotContain(CATALOG_CAUSE);

        // the watchlist is the client's own list: it is changed where it is kept, not ignored from here
        JsonNode watched = block(data(w.lead(), causeOf(left, WATCHED_CAUSE)), "allow");
        assertThat(watched.path("note").asText()).isEqualTo("This mark is on the watchlist. Change the watchlist instead.");
        assertThat(watched.path("items")).isEmpty();
        assertThat(texts(watched.path("links"), "href")).containsExactly("/app/projects/watchlist");
    }

    @Test
    void theReasonsPeopleWroteAreReadByTheLeadAndCountAsFalsePositives() throws Exception {
        Marked m = held();
        World w = m.w();
        Listing child = m.first().get(1);
        var stored = jdbc.queryForMap("SELECT a.input_hash, f.position, f.pack FROM workspace_listing_finding f JOIN workspace_listing_audit a "
                + "ON a.listing_id = f.listing_id WHERE f.listing_id = ? AND lower(f.mark) = lower(?) ORDER BY f.position LIMIT 1", child.id(), CATALOG_MARK);
        nextRequest();
        findingFeedback.record(actorOf(w.seller()), FeedbackTarget.workspace((String) stored.get("pack"), child.id(), (Integer) stored.get("position"),
                ((String) stored.get("input_hash")).strip()), FeedbackVerdict.FALSE_POSITIVE, "synthetic: our own name");
        assertThat(block(data(w.owner(), HOME), "quality").path("figures").get(5).path("value").asText()).isEqualTo("100%");
        assertThat(script(w, new long[4])).isEqualTo(totals(w));
        assertThat(totals(w).wrong()).isEqualTo(1);

        List<List<String>> reasons = rows(block(data(w.lead(), QUALITY + "?view=reasons"), "reasons"));
        assertThat(reasons).hasSize(1);
        assertThat(reasons.get(0).subList(1, 6)).containsExactly(w.seller().getEmail(), "MUG-P-01", CATALOG_MARK, "False positive", "synthetic: our own name");

        // the listing changes: what was written stays, and the mark is no longer named, because the finding it was about is not the stored one
        edit(w, child, Map.of("item_name", "Plain mug again"));
        audit();
        List<List<String>> later = rows(block(data(w.lead(), QUALITY + "?view=reasons"), "reasons"));
        assertThat(later).hasSize(1);
        assertThat(later.get(0).get(3)).isNotEqualTo(CATALOG_MARK);
        assertThat(later.get(0).get(5)).isEqualTo("synthetic: our own name");
    }

    @Test
    void aLeadAnswersBaoNhamOnAListingFromTheCauseWithTheVerdictThatExists() throws Exception {
        Marked m = held();
        World w = m.w();
        JsonNode cause = block(data(w.lead(), causeOf(data(w.lead(), QUALITY), CATALOG_CAUSE)), "cause");
        JsonNode table = table(cause);
        assertThat(texts(table.path("columns"), "label")).containsExactly("SKU", "Title", "Account", "False positive");
        JsonNode offered = table.path("rows").get(0).get(3);
        String sku = table.path("rows").get(0).get(0).path("text").asText();
        String address = offered.path("href").asText();
        assertThat(address).contains("cause=m%3Aquorlfix&listing=");
        UUID listing = UUID.fromString(address.substring(address.indexOf("&listing=") + "&listing=".length()));

        JsonNode form = block(data(w.lead(), address.replace("/app/projects/quality", QUALITY)), "wrong").path("forms").get(0);
        assertThat(form.path("action").asText()).isEqualTo("quality/wrong");
        Map<String, String> values = new HashMap<>();
        form.path("fields").forEach(field -> values.put(field.path("name").asText(), field.path("value").asText()));
        assertThat(values).containsKeys("listing", "cause", "project", "reason");

        assertThat(said(send(w.lead(), "wrong", values)).path("status").asText()).as("a reason is needed").isEqualTo("error");
        values.put("reason", "synthetic: the shop's own word");
        assertThat(send(w.seller(), "wrong", values).getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_finding_verdict WHERE client_id = ?", Long.class, w.client())).isZero();

        JsonNode done = said(send(w.lead(), "wrong", values));
        assertThat(done.path("status").asText()).as(done.toString()).isEqualTo("ok");
        assertThat(done.path("next").asText()).isEqualTo("/app/projects/quality?cause=m%3Aquorlfix");
        List<Map<String, Object>> verdicts = jdbc.queryForList("SELECT listing_id, verdict, note FROM workspace_finding_verdict WHERE client_id = ?", w.client());
        assertThat(verdicts).isNotEmpty().allSatisfy(row -> {
            assertThat(row.get("listing_id")).isEqualTo(listing);
            assertThat(row.get("verdict")).isEqualTo("FALSE_POSITIVE");
            assertThat(row.get("note")).isEqualTo("synthetic: the shop's own word");
        });

        // the listing stays held: an answer changes no level; the row says it was answered
        List<List<String>> after = rows(block(data(w.lead(), causeOf(data(w.lead(), QUALITY), CATALOG_CAUSE)), "cause"));
        assertThat(after).filteredOn(row -> row.get(0).equals(sku)).singleElement().satisfies(row -> assertThat(row.get(3)).isEqualTo("Answered \"False positive\""));
        assertThat(totals(w).wrong()).isEqualTo(verdicts.size());
    }
}
