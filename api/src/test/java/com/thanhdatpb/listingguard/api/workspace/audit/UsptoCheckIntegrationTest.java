package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.UsptoConvertProperties;
import com.thanhdatpb.listingguard.api.trademark.tsdr.FakeTsdrServer;
import com.thanhdatpb.listingguard.api.trademark.tsdr.FakeTsdrServer.Behaviour;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheckWorker;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService.Block;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.Kind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.Medium;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import jakarta.servlet.http.Cookie;
import java.awt.Color;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * "Kiểm tra trạng thái USPTO" on the three screens that show a trademark finding (ADR-113, parts 2 and 3): what each of them says of the filing, one request for
 * all of them, that a person asks only about a finding they see, and that an answer changes nothing but what is shown. The TSDR is a stand-in on the loopback
 * address; every person, listing, mark and serial number is made up.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.alerts.mode=project", "listing-guard.app.trademark.enabled=true",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.design-check.enabled=true",
        "listing-guard.trademark.tsdr.recheck.enabled=true", "listing-guard.trademark.tsdr.recheck.auto-start=false",
        "listing-guard.trademark.tsdr.download.enabled=true", "listing-guard.trademark.tsdr.download.api-key=uspto-check-test-key-0123456789",
        "listing-guard.trademark.tsdr.download.allowed-hosts=127.0.0.1", "listing-guard.trademark.tsdr.download.min-interval=0s"})
class UsptoCheckIntegrationTest extends FamilyBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final FakeTsdrServer TSDR = tsdr();
    private static final String TRADEMARK = "/app-api/trademark/uspto-check";
    private static final String UNCHECKED = "Chưa kiểm tra lại với USPTO";
    private static final String LIVE = "Đơn này còn hiệu lực ở USPTO.";
    private static final String DEAD = "Đơn này không còn hiệu lực ở USPTO. Nhãn khác hoặc quyền khác vẫn có thể còn.";

    private static FakeTsdrServer tsdr() {
        try {
            return new FakeTsdrServer();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @AfterAll
    static void close() {
        TSDR.close();
    }

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
        registry.add("listing-guard.trademark.tsdr.download.base-url", TSDR::baseUrl);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private TsdrRecheckWorker uspto;
    @Autowired
    private UsptoConvertProperties convert;
    @Autowired
    private ResourceLoader resources;
    @Autowired
    private ListingStatusService statusService;
    @Autowired
    private WorkspaceExports exports;
    @MockitoBean
    private OcrReader ocr;

    // ------------------------------------------------------------------ what the tests are made of

    /** A serial number no other test asked about: the database is shared, and an answer of another test would be taken for a new one. */
    private static String newSerial() {
        return "9" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
    }

    /** Serves a catalog with this mark, filed under this serial number at the USPTO. */
    private String catalogOf(String mark, String serial) {
        String version = AuditCatalogFixtures.importCatalog(importer, trademarkRulesets, "uspto-" + UUID.randomUUID().toString().substring(0, 8),
                AuditCatalogFixtures.registered(mark, "uspto:" + serial));
        activations.activate(version, CatalogActivations.Reason.MANUAL, null, "test");
        runtime.refreshActivation();
        return version;
    }

    private String codeOf(UsptoStatusMap.Target target) throws IOException {
        return UsptoStatusMap.parse(resources.getResource(convert.statusMap()).getContentAsString(StandardCharsets.UTF_8)).entries().entrySet().stream()
                .filter(entry -> entry.getValue().target() == target).map(Map.Entry::getKey).sorted().findFirst().orElseThrow();
    }

    private ConsoleAccount person(World w, String prefix, UUID project, ProjectRole role) {
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount(prefix + "-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), project, account.getId(), role, null);
        return account;
    }

    /** One mark on the three screens: a listing of the seller whose alert is open, and a design check. */
    private record Places(World world, ConsoleAccount designer, Listing listing, String design, String serial, String catalog) {
        String listingPath() {
            return "/app-api/listings/" + listing.id() + "/findings/" + listing.id();
        }

        String designPath() {
            return "/app-api/design-checks/" + design;
        }
    }

    private Places places(String mark) throws Exception {
        String serial = newSerial();
        World w = world();
        serve("before", "Qualmark");
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "UC-1", mark + " mug", "Plain.", "gift");
        audit();
        // the mark comes with a new catalog: the finding is a new risk, so an alert opens too
        String catalog = catalogOf(mark, serial);
        audit();
        ConsoleAccount designer = person(w, "dz", w.alpha().id(), ProjectRole.DESIGNER);
        return new Places(w, designer, listing, designCheck(designer, w, mark), serial, catalog);
    }

    private String designCheck(ConsoleAccount who, World w, String typed) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        var request = multipart("/app-api/design-checks").file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(Color.RED)));
        request.param("project", w.alpha().id().toString()).param("name", "Synthetic design").param("marketplace", "ETSY").param("text", typed);
        MockHttpServletResponse response = mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return body(response).path("id").asText();
    }

    private JsonNode body(MockHttpServletResponse response) throws IOException {
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(get(path).with(signedIn(userOf(who))).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi"))).andReturn().getResponse();
    }

    private MockHttpServletResponse send(ConsoleAccount who, String path, String serial) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(post(path).with(signedIn(userOf(who))).with(csrf().asHeader()).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi"))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Collections.singletonMap("serial", serial)))).andReturn().getResponse();
    }

    private JsonNode ask(ConsoleAccount who, String path, String serial) throws Exception {
        MockHttpServletResponse response = send(who, path, serial);
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return body(response);
    }

    /** Where a person asks about a finding of this page. */
    private static String asking(String place) {
        return place.equals(TRADEMARK) ? TRADEMARK : place + "/uspto-check";
    }

    /** What a screen says of the filings its findings name, by serial number; empty for a screen the person may not open. */
    private Map<String, JsonNode> filings(ConsoleAccount who, String path) throws Exception {
        Map<String, JsonNode> found = new LinkedHashMap<>();
        for (String address : path.equals(TRADEMARK) ? List.of("/app-api/trademark?tab=NOW", "/app-api/trademark?tab=WATCH") : List.of(path)) {
            MockHttpServletResponse response = read(who, address);
            if (response.getStatus() == 200) {
                body(response).findValues("uspto").forEach(filing -> found.put(filing.path("serial").asText(), filing));
            }
        }
        return found;
    }

    private JsonNode filing(ConsoleAccount who, String path, String serial) throws Exception {
        Map<String, JsonNode> found = filings(who, path);
        assertThat(found).as(path).containsKey(serial);
        return found.get(serial);
    }

    private int requests(String serial) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_tsdr_request WHERE serial_number = ?", Integer.class, serial);
    }

    /** Works what was asked, as the worker of the API does. */
    private void answerRequests() {
        while (uspto.runOnce()) {
            // the next batch
        }
    }

    // ------------------------------------------------------------------ the screens

    @Test
    void theThreeScreensSayWhatIsKnownAndOneRequestAnswersThemAll() throws Exception {
        Places p = places("Brintal Cove");
        World w = p.world();
        String serial = p.serial();
        TSDR.serve(serial, Behaviour.OK, FakeTsdrServer.xml(serial, codeOf(UsptoStatusMap.Target.REGISTERED), "REGISTERED", "2020-01-02"));
        Map<String, ConsoleAccount> readers = new LinkedHashMap<>(Map.of(p.listingPath(), w.seller(), TRADEMARK, w.seller(), p.designPath(), p.designer()));

        for (var reader : readers.entrySet()) {
            JsonNode before = filing(reader.getValue(), reader.getKey(), serial);
            assertThat(before.path("status").asText()).isEqualTo(UNCHECKED);
            assertThat(before.path("pending").asBoolean()).isFalse();
            assertThat(before.has("detail")).isFalse();
            assertThat(before.has("note")).isFalse();
        }

        JsonNode first = ask(w.seller(), asking(p.listingPath()), serial);
        assertThat(first.path("outcome").asText()).isEqualTo("QUEUED");
        assertThat(first.path("notice").asText()).isEqualTo("Đã gửi yêu cầu kiểm tra. Kết quả sẽ hiện ở đây.");
        assertThat(ask(w.lead(), TRADEMARK, serial).path("outcome").asText()).isEqualTo("PENDING");
        assertThat(ask(p.designer(), asking(p.designPath()), serial).path("outcome").asText()).isEqualTo("PENDING");
        assertThat(requests(serial)).isEqualTo(1);
        assertThat(TSDR.calls(serial)).as("a person waits for no call").isZero();
        for (var reader : readers.entrySet()) {
            JsonNode waiting = filing(reader.getValue(), reader.getKey(), serial);
            assertThat(waiting.path("pending").asBoolean()).isTrue();
            assertThat(waiting.path("note").asText()).isEqualTo("Đang kiểm tra với USPTO…");
        }

        answerRequests();

        assertThat(TSDR.calls(serial)).isEqualTo(1);
        for (var reader : readers.entrySet()) {
            JsonNode after = filing(reader.getValue(), reader.getKey(), serial);
            assertThat(after.path("status").asText()).isEqualTo(LIVE);
            assertThat(after.path("detail").asText()).contains("USPTO ghi: REGISTERED", "Ngày trạng thái: 02/01/2020", "Kiểm tra lúc ");
            assertThat(after.path("pending").asBoolean()).isFalse();
            assertThat(after.has("note")).isFalse();
        }
        assertThat(ask(w.lead(), TRADEMARK, serial).path("outcome").asText()).as("answered a moment ago").isEqualTo("FRESH");
        assertThat(requests(serial)).isEqualTo(1);
    }

    @Test
    void theFilingOfAWatchlistEntryIsCheckedToo() throws Exception {
        String serial = newSerial();
        World w = world();
        serve("watched", "Qualmark");
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "UC-W", "Zorvex Quilt mug with Plumwick Gate", "Plain.", "gift");
        audit();
        watchlists.replace(w.client(), List.of(new EntryInput("Zorvex Quilt", List.of(), List.of(), serial, "synthetic", true),
                new EntryInput("Plumwick Gate", List.of(), List.of(), null, "synthetic", true)), "test", null);
        audit();
        String page = "/app-api/listings/" + listing.id() + "/findings/" + listing.id();

        assertThat(filings(w.seller(), page).keySet()).as("a mark without a serial number offers nothing").containsExactly(serial);
        assertThat(filings(w.seller(), TRADEMARK).keySet()).containsExactly(serial);
        assertThat(ask(w.seller(), TRADEMARK, serial).path("outcome").asText()).isEqualTo("QUEUED");
        assertThat(filing(w.seller(), page, serial).path("pending").asBoolean()).isTrue();
    }

    @Test
    void theLimitOfAPersonsHourIsSaidWithItsNumber() throws Exception {
        Places p = places("Ostrelin Fable");
        World w = p.world();
        jdbc.update("INSERT INTO workspace_tsdr_request (client_id, serial_number, requested_by, status, created_at, finished_at) "
                + "SELECT ?, lpad(g::text, 8, '0'), ?, 'DONE', now(), now() FROM generate_series(1, 20) g", w.client(), w.seller().getId());

        JsonNode limited = ask(w.seller(), TRADEMARK, p.serial());

        assertThat(limited.path("outcome").asText()).isEqualTo("LIMITED");
        assertThat(limited.path("notice").asText()).contains("20");
        assertThat(requests(p.serial())).isZero();
        assertThat(ask(w.lead(), TRADEMARK, p.serial()).path("outcome").asText()).as("the hour is one person's").isEqualTo("QUEUED");
    }

    // ------------------------------------------------------------------ who may ask

    @Test
    void aPersonAsksOnlyAboutAFindingTheySee() throws Exception {
        Places p = places("Mirkwen Atlas");
        World w = p.world();
        ConsoleAccount otherDesigner = person(w, "dz2", w.alpha().id(), ProjectRole.DESIGNER);
        ConsoleAccount otherLead = person(w, "ld2", w.beta().id(), ProjectRole.LEAD);
        ConsoleAccount investigator = console.saveAndFlush(new ConsoleAccount("tm-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.TRADEMARK_REVIEWER));
        projectStore.putMember(w.client(), w.alpha().id(), investigator.getId(), ProjectRole.REVIEWER, null);
        ConsoleAccount stranger = world().owner();
        Map<String, List<ConsoleAccount>> allowed = Map.of(
                p.listingPath(), List.of(w.owner(), w.lead(), w.seller(), w.reviewer(), investigator),
                TRADEMARK, List.of(w.owner(), w.lead(), w.seller(), investigator),
                p.designPath(), List.of(w.owner(), w.lead(), p.designer()));
        List<ConsoleAccount> everybody = List.of(w.owner(), w.lead(), w.seller(), w.otherSeller(), w.reviewer(), w.outsider(), p.designer(), otherDesigner, otherLead,
                investigator, stranger);

        // whoever is not shown the filing is refused, and leaves nothing behind
        Map<String, List<ConsoleAccount>> shown = new LinkedHashMap<>();
        for (String place : allowed.keySet()) {
            for (ConsoleAccount who : everybody) {
                if (filings(who, place).containsKey(p.serial())) {
                    shown.computeIfAbsent(place, key -> new ArrayList<>()).add(who);
                } else {
                    assertThat(send(who, asking(place), p.serial()).getStatus()).as(who.getEmail() + " " + place).isIn(403, 404);
                }
            }
            assertThat(shown.get(place)).as(place).containsAll(allowed.get(place)).doesNotContain(w.outsider(), otherDesigner, otherLead, stranger);
        }
        for (ConsoleAccount who : List.of(stranger, otherLead)) {
            for (String place : allowed.keySet()) {
                assertThat(send(who, asking(place), p.serial()).getStatus()).as(who.getEmail() + " " + place).isEqualTo(404);
            }
        }
        assertThat(send(otherDesigner, asking(p.designPath()), p.serial()).getStatus()).isEqualTo(404);
        assertThat(send(p.designer(), asking(p.listingPath()), p.serial()).getStatus()).as("a designer sees design checks only").isEqualTo(403);
        assertThat(send(p.designer(), TRADEMARK, p.serial()).getStatus()).isEqualTo(403);
        // a number that no finding of the page names, and what is not a number
        for (String serial : new String[] {newSerial(), "", "uspto:" + p.serial(), null}) {
            for (String place : allowed.keySet()) {
                assertThat(send(w.lead(), asking(place), serial).getStatus()).as(place + " " + serial).isEqualTo(404);
            }
        }
        // the token of the session
        RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(post(TRADEMARK).with(signedIn(userOf(w.lead()))).contentType(MediaType.APPLICATION_JSON).content("{\"serial\":\"" + p.serial() + "\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(requests(p.serial())).isZero();

        // and whoever is shown it may ask
        for (var place : shown.entrySet()) {
            for (ConsoleAccount who : place.getValue()) {
                assertThat(ask(who, asking(place.getKey()), p.serial()).path("outcome").asText()).as(who.getEmail() + " " + place.getKey()).isIn("QUEUED", "PENDING");
            }
        }
        assertThat(requests(p.serial())).isEqualTo(1);
    }

    @Test
    void aPageFullOfFilingsWithTheLongestOwnersAndGoodsStaysUnder150Kb() throws Exception {
        World w = world();
        serve("full", "Qualmark");
        List<EntryInput> watched = new ArrayList<>();
        long run = jdbc.queryForObject("INSERT INTO tsdr_status_run (started_at, mode, status, requested) VALUES (now(), 'LIVE', 'DONE', true) RETURNING id", Long.class);
        for (int i = 0; i < 20; i++) {
            String serial = newSerial();
            watched.add(new EntryInput("Zorvex" + (char) ('a' + i) + "lin Quilt", List.of(), List.of(), serial, "synthetic", true));
            jdbc.update("INSERT INTO tsdr_status (run_id, serial_number, source, call_result, status_code, status_class, status_map_version, checked_at, status_description, "
                    + "owner_name, goods_services) VALUES (?, ?, 'API', 'OK', '700', 'LIVE', 'map', now(), repeat('d', 300), repeat('n', 300), '25: ' || repeat('g', 1996))", run, serial);
        }
        String marks = String.join(", ", watched.stream().map(EntryInput::mark).toList());
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "UC-F", watched.get(0).mark() + " mug", marks + ". Again: " + marks, "gift");
        watchlists.replace(w.client(), watched, "test", null);
        audit();

        for (String path : List.of("/app-api/listings/" + listing.id() + "/findings/" + listing.id(), "/app-api/trademark?tab=NOW", "/app-api/trademark?tab=WATCH")) {
            byte[] sent = read(w.seller(), path).getContentAsByteArray();
            assertThat(sent.length).as(path).isLessThan(150_000);
        }
        assertThat(filings(w.seller(), TRADEMARK)).hasSize(20).allSatisfy((serial, filing) -> assertThat(filing.path("owner").asText()).hasSize(300));
    }

    /** The answer as it is sent, whatever its status. */
    private String sent(ConsoleAccount who, String path) throws Exception {
        MockHttpServletResponse response = read(who, path);
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void theOwnerIsShownBesideAFindingThePersonSeesAndToNobodyElse() throws Exception {
        String owner = "Synthetic Owner " + UUID.randomUUID();
        Places p = places("Caldrin Moss");
        World w = p.world();
        TSDR.serve(p.serial(), Behaviour.OK, FakeTsdrServer.registered(p.serial(), codeOf(UsptoStatusMap.Target.REGISTERED), "7000001", List.of(owner), "025", "Shirts",
                "021", "Mugs"));
        ask(w.seller(), asking(p.listingPath()), p.serial());
        answerRequests();

        for (var reader : Map.of(p.listingPath(), w.seller(), TRADEMARK, w.seller(), p.designPath(), p.designer()).entrySet()) {
            JsonNode filing = filing(reader.getValue(), reader.getKey(), p.serial());
            assertThat(filing.path("owner").asText()).isEqualTo(owner);
            assertThat(filing.path("goods")).extracting(JsonNode::asText).containsExactly("Nhóm 25: Shirts", "Nhóm 21: Mugs");
        }

        // another project, another designer, another company: on their own pages, and at the addresses of these
        ConsoleAccount otherDesigner = person(w, "dz2", w.alpha().id(), ProjectRole.DESIGNER);
        ConsoleAccount otherLead = person(w, "ld2", w.beta().id(), ProjectRole.LEAD);
        World elsewhere = world();
        for (ConsoleAccount who : List.of(otherDesigner, otherLead, w.outsider(), elsewhere.owner(), elsewhere.lead(), elsewhere.seller())) {
            for (String path : List.of(p.listingPath(), p.designPath(), "/app-api/trademark?tab=NOW", "/app-api/trademark?tab=WATCH", "/app-api/design-checks")) {
                assertThat(sent(who, path)).as(who.getEmail() + " " + path).doesNotContain(owner, p.serial());
            }
            for (String place : List.of(p.listingPath(), p.designPath(), TRADEMARK)) {
                MockHttpServletResponse refused = send(who, asking(place), p.serial());
                assertThat(refused.getStatus()).as(who.getEmail() + " " + place).isIn(403, 404);
                assertThat(refused.getContentAsString(StandardCharsets.UTF_8)).doesNotContain(owner);
            }
        }
        // and a file for the outside does not carry it
        for (String format : List.of("tsv", "xlsx")) {
            assertThat(sent(w.lead(), "/app-api/trademark/export?tab=NOW&format=" + format)).doesNotContain(owner);
        }
        assertThat(jdbc.queryForList("SELECT s::text FROM tsdr_status s WHERE serial_number = ?", String.class, p.serial()).toString()).contains(owner)
                .doesNotContain(FakeTsdrServer.PRIVATE.toArray(CharSequence[]::new));
    }

    // ------------------------------------------------------------------ it is shown, and decides nothing

    private String rows(String sql, Object... args) {
        return String.join("\n", jdbc.queryForList(sql, String.class, args));
    }

    /** Everything a person or a file decides by: levels, states, fingerprints, alerts and the catalog. */
    private Map<String, String> decided(Places p, Listing gated) {
        Map<String, String> state = new LinkedHashMap<>();
        for (Listing listing : List.of(p.listing(), gated)) {
            state.put("findings " + listing.sku(), rows("SELECT f::text FROM workspace_listing_finding f WHERE listing_id = ? ORDER BY position", listing.id()));
            state.put("audit " + listing.sku(), rows("SELECT a::text FROM workspace_listing_audit a WHERE listing_id = ?", listing.id()));
        }
        state.put("alerts", rows("SELECT w::text FROM workspace_alert w WHERE client_id = ? ORDER BY id", p.world().client()));
        state.put("design", rows("SELECT d::text FROM workspace_design_check d WHERE id = ?", UUID.fromString(p.design())));
        state.put("catalog", rows("SELECT e::text FROM trademark_entry e JOIN trademark_catalog_version v ON v.id = e.catalog_version_id WHERE v.version = ? ORDER BY e.id",
                p.catalog()));
        return state;
    }

    @Test
    void aDeadAnswerLeavesEveryLevelTheGateAndTheExportAsTheyWere() throws Exception {
        Places p = places("Tavriel Nook");
        World w = p.world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        Map<String, String> row = parent("UC-GATE");
        row.put("item_name", "Tavriel Nook mug");
        row.put("feed_product_type", "");
        importRows(w, shop, List.of(row));
        audit();
        Listing gated = bySku(w.team(), shop, "UC-GATE");
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE id = ?", gated.id());
        TSDR.serve(p.serial(), Behaviour.OK, FakeTsdrServer.registered(p.serial(), codeOf(UsptoStatusMap.Target.CANCELLED), "7000001",
                List.of("Synthetic Owner LLC"), "025", "Shirts"));
        List<UUID> ids = List.of(p.listing().id(), gated.id());
        WorkspaceExports.Request file = new WorkspaceExports.Request(shop.id(), Kind.BULK, Medium.TXT, null, null, List.of(gated.id()), false, false, null);
        var verdicts = statusService.verdicts(w.client(), ids);
        WorkspaceExports.Preview preview = exports.preview(admin(w.team()), file);
        Map<String, String> decided = decided(p, gated);
        assertThat(verdicts.get(gated.id()).blocks()).contains(Block.HIGH);
        assertThat(preview.held()).singleElement().satisfies(held -> assertThat(held.why()).isEqualTo("gate"));
        assertThat(decided).allSatisfy((what, rows) -> assertThat(rows).as(what).isNotEmpty());

        ask(w.seller(), asking(p.listingPath()), p.serial());
        answerRequests();
        assertThat(filing(w.seller(), p.listingPath(), p.serial()).path("status").asText()).isEqualTo(DEAD);
        audit();

        assertThat(decided(p, gated)).isEqualTo(decided);
        assertThat(statusService.verdicts(w.client(), ids)).isEqualTo(verdicts);
        WorkspaceExports.Preview after = exports.preview(admin(w.team()), file);
        assertThat(after.held()).isEqualTo(preview.held());
        assertThat(after.exportable()).isEqualTo(preview.exportable()).isZero();

        // the finding reads as before, with one more line under it, and nothing says the mark may be used
        JsonNode finding = body(read(w.seller(), p.listingPath()));
        assertThat(finding.path("risk").path("code").asText()).isNotEqualTo("OK");
        assertThat(finding.toString().toLowerCase(Locale.ROOT)).contains("không còn hiệu lực ở uspto").doesNotContain("an toàn", "được phép dùng");
    }

    @Test
    void eachScreenAndEachRequestStaysWithin15Statements() throws Exception {
        Places p = places("Ulwyn Harbor");
        World w = p.world();
        for (String path : List.of(p.listingPath(), "/app-api/trademark?tab=NOW", "/app-api/trademark?tab=WATCH", p.designPath())) {
            QueryCounter.Counted<MockHttpServletResponse> counted = QueryCounter.count(() -> read(w.lead(), path));
            assertThat(counted.result().getStatus()).as(path).isEqualTo(200);
            assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
        }
        for (String path : List.of(asking(p.listingPath()), TRADEMARK, asking(p.designPath()))) {
            jdbc.update("DELETE FROM workspace_tsdr_request WHERE serial_number = ?", p.serial());
            QueryCounter.Counted<MockHttpServletResponse> counted = QueryCounter.count(() -> send(w.lead(), path, p.serial()));
            assertThat(body(counted.result()).path("outcome").asText()).as(path).isEqualTo("QUEUED");
            assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
        }
    }
}
