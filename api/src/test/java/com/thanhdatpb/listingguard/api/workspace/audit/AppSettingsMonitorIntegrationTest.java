package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryView;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * {@code /app-api/settings} for the background audit and the trademark watchlist: who reads, who changes, what a stale form or a refused row leaves unsaved, the import
 * in two steps, the export, and the budgets of a screen. Every person, shop, mark and cell is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppSettingsMonitorIntegrationTest extends ListingPageBase {

    @Autowired
    private ObjectMapper json;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(URI.create(path)).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        MockHttpServletResponse response = read(who, path);
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse act(ConsoleAccount who, String path, Map<String, String> values) throws Exception {
        nextRequest();
        return mvc.perform(post(path).with(signedIn(userOf(who))).with(csrf().asHeader()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("values", values)))).andReturn().getResponse();
    }

    private JsonNode done(ConsoleAccount who, String path, Map<String, String> values) throws Exception {
        MockHttpServletResponse response = act(who, path, values);
        assertThat(response.getStatus()).as(path + " " + response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static List<String> ids(JsonNode blocks) {
        List<String> ids = new ArrayList<>();
        blocks.forEach(block -> ids.add(block.path("id").asText()));
        return ids;
    }

    private static JsonNode block(JsonNode page, String id) {
        for (JsonNode block : page.path("blocks")) {
            if (id.equals(block.path("id").asText())) {
                return block;
            }
        }
        throw new AssertionError("no block " + id + " in " + ids(page.path("blocks")));
    }

    /** The values a form of the page would send as it was drawn: each field with the value it holds, then the changes. */
    private static Map<String, String> sent(JsonNode form, Map<String, String> changes) {
        Map<String, String> values = new HashMap<>();
        form.path("fields").forEach(field -> values.put(field.path("name").asText(), field.path("value").asText()));
        values.putAll(changes);
        return values;
    }

    private static EntryInput entry(String mark, List<Integer> classes, String note, boolean enabled) {
        return new EntryInput(mark, List.of(), classes, null, note, enabled);
    }

    private List<EntryView> listed(World w, UUID project) {
        return project == null ? watchlists.read(w.client()).entries() : watchlists.readProject(w.client(), project).entries();
    }

    // ------------------------------------------------------------------ the audit

    @Test
    void theAuditIsReadByEveryPersonOfTheClientAndStartedOnlyByThoseWhoManageTheAccount() throws Exception {
        World w = world();
        String alpha = w.alphaShop().id().toString();

        JsonNode owner = data(w.owner(), "/app-api/settings/audit");
        assertThat(ids(owner.path("blocks"))).contains("counts", "progress", "history", "email");
        assertThat(block(owner, "progress").path("items").toString()).contains("audit/run").contains(alpha).contains(w.betaShop().id().toString());
        assertThat(owner.path("refresh").asInt()).isZero();

        JsonNode queued = done(w.lead(), "/app-api/settings/audit/run", Map.of("id", alpha));
        assertThat(queued.path("status").asText()).isEqualTo("ok");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_audit_run WHERE account_id = ? AND status IN ('QUEUED', 'RUNNING')", Integer.class, w.alphaShop().id()))
                .isEqualTo(1);
        // a page that shows a run that works reads itself again
        JsonNode lead = data(w.lead(), "/app-api/settings/audit");
        assertThat(lead.path("refresh").asInt()).isEqualTo(3);
        assertThat(block(lead, "progress").path("items").toString()).contains(alpha).doesNotContain(w.betaShop().id().toString());

        JsonNode seller = data(w.seller(), "/app-api/settings/audit");
        assertThat(block(seller, "progress").path("items").size()).isZero();
        assertThat(act(w.seller(), "/app-api/settings/audit/run", Map.of("id", alpha)).getStatus()).isEqualTo(403);
        assertThat(act(w.lead(), "/app-api/settings/audit/run", Map.of("id", w.betaShop().id().toString())).getStatus()).isEqualTo(404);
        assertThat(act(w.owner(), "/app-api/settings/audit/run", Map.of("id", UUID.randomUUID().toString())).getStatus()).isEqualTo(404);

        // a person outside every project sees no account
        assertThat(ids(data(w.outsider(), "/app-api/settings/audit").path("blocks"))).containsExactly("empty");
        assertThat(read(w.seller(), "/app-api/settings/audit?project=" + w.beta().id()).getStatus()).isEqualTo(404);
    }

    @Test
    void thePersonsOwnAlertMailSwitchIsTheirsAlone() throws Exception {
        World w = world();
        assertThat(done(w.seller(), "/app-api/settings/audit/email", Map.of("enabled", "false")).path("status").asText()).isEqualTo("ok");
        assertThat(store.emailEnabled(w.client(), w.seller().getId())).isFalse();
        assertThat(done(w.seller(), "/app-api/settings/audit/email", Map.of("enabled", "true")).path("status").asText()).isEqualTo("ok");
        assertThat(store.emailEnabled(w.client(), w.seller().getId())).isTrue();
        JsonNode form = block(data(w.seller(), "/app-api/settings/audit"), "email").path("forms").get(0);
        assertThat(form.path("fields").get(0).path("value").asText()).isEqualTo("true");
        // the owner's switch did not move with it
        done(w.seller(), "/app-api/settings/audit/email", Map.of("enabled", "false"));
        assertThat(store.emailEnabled(w.client(), w.owner().getId())).isTrue();
    }

    // ------------------------------------------------------------------ the watchlist

    @Test
    void theClientsListIsReadByEveryoneAndChangedOnlyByAnAdminOrAnOwnerWithTheRevisionTheFormWasBuiltFrom() throws Exception {
        World w = world();
        String page = "/app-api/settings/watchlist";

        JsonNode owner = data(w.owner(), page);
        assertThat(ids(owner.path("blocks"))).contains("entry", "import", "entries");
        JsonNode form = block(owner, "entry").path("forms").get(0);
        assertThat(form.path("action").asText()).isEqualTo("watchlist/save");

        JsonNode added = done(w.owner(), "/app-api/settings/watchlist/save", sent(form, Map.of("mark", "Zorvex", "aliases", "Zorvexx; ZVX", "classes", "25, 28", "note", "a claim")));
        assertThat(added.path("status").asText()).isEqualTo("ok");
        assertThat(listed(w, null)).extracting(EntryView::mark).containsExactly("Zorvex");
        assertThat(listed(w, null).get(0).aliases()).containsExactly("Zorvexx", "ZVX");
        assertThat(listed(w, null).get(0).niceClasses()).containsExactly(25, 28);

        // the form that was drawn before that change is refused, and nothing is lost
        JsonNode stale = done(w.owner(), "/app-api/settings/watchlist/save", sent(form, Map.of("mark", "Other")));
        assertThat(stale.path("status").asText()).isEqualTo("error");
        assertThat(stale.path("error").asText()).isNotBlank();
        assertThat(listed(w, null)).extracting(EntryView::mark).containsExactly("Zorvex");
        assertThat(done(w.owner(), "/app-api/settings/watchlist/save", sent(block(data(w.owner(), page), "entry").path("forms").get(0), Map.of("mark", "bad", "classes", "x")))
                .path("status").asText()).isEqualTo("error");

        // the edit form and its two buttons
        UUID id = listed(w, null).get(0).id();
        JsonNode edit = data(w.owner(), page + "?edit=" + id);
        assertThat(block(edit, "entry").path("forms").size()).isEqualTo(3);
        assertThat(block(edit, "entry").path("forms").get(2).path("confirm").asText()).contains("Zorvex");
        JsonNode keys = block(edit, "entry").path("forms").get(1);
        assertThat(done(w.owner(), "/app-api/settings/watchlist/toggle", sent(keys, Map.of())).path("status").asText()).isEqualTo("ok");
        assertThat(listed(w, null).get(0).enabled()).isFalse();
        assertThat(done(w.owner(), "/app-api/settings/watchlist/delete", sent(block(data(w.owner(), page + "?edit=" + id), "entry").path("forms").get(2), Map.of()))
                .path("status").asText()).isEqualTo("ok");
        assertThat(listed(w, null)).isEmpty();
        assertThat(read(w.owner(), page + "?edit=" + UUID.randomUUID()).getStatus()).isEqualTo(404);

        // everybody reads; a lead, a seller and an outsider do not change the client's list
        watchlists.replace(w.client(), List.of(entry("Quasar", List.of(), "n", true)), "test", null);
        for (ConsoleAccount reader : List.of(w.lead(), w.seller(), w.outsider())) {
            JsonNode readable = data(reader, page);
            assertThat(ids(readable.path("blocks"))).containsExactly("entries");
            assertThat(readable.toString()).contains("Quasar").doesNotContain("watchlist/save");
            assertThat(act(reader, "/app-api/settings/watchlist/save", Map.of("project", "client", "mark", "Mine", "revision", "1")).getStatus()).isEqualTo(403);
            assertThat(act(reader, "/app-api/settings/watchlist/preview", Map.of("project", "client", "data", "Mine")).getStatus()).isEqualTo(403);
        }
        assertThat(listed(w, null)).extracting(EntryView::mark).containsExactly("Quasar");
    }

    @Test
    void aProjectsListIsChangedByItsLeadAndSeenOnlyByThePeopleWhoSeeTheProject() throws Exception {
        World w = world();
        String alpha = w.alpha().id().toString();
        String page = "/app-api/settings/watchlist?project=" + alpha;

        JsonNode lead = data(w.lead(), page);
        assertThat(ids(lead.path("blocks"))).contains("entry", "import", "entries");
        assertThat(done(w.lead(), "/app-api/settings/watchlist/save", sent(block(lead, "entry").path("forms").get(0), Map.of("mark", "Zorvex"))).path("status").asText()).isEqualTo("ok");
        assertThat(listed(w, w.alpha().id())).extracting(EntryView::mark).containsExactly("Zorvex");
        assertThat(listed(w, null)).isEmpty();

        assertThat(ids(data(w.seller(), page).path("blocks"))).containsExactly("entries");
        assertThat(act(w.seller(), "/app-api/settings/watchlist/save", Map.of("project", alpha, "mark", "Mine", "revision", "1")).getStatus()).isEqualTo(403);
        assertThat(read(w.outsider(), page).getStatus()).isEqualTo(404);
        assertThat(read(w.lead(), "/app-api/settings/watchlist?project=" + w.beta().id()).getStatus()).isEqualTo(404);
        assertThat(act(w.lead(), "/app-api/settings/watchlist/save", Map.of("project", w.beta().id().toString(), "mark", "Mine", "revision", "0")).getStatus()).isEqualTo(404);
        assertThat(read(w.lead(), "/app-api/settings/watchlist?project=not-an-id").getStatus()).isEqualTo(404);
        // the lead does not reach the client's list
        assertThat(act(w.lead(), "/app-api/settings/watchlist/save", Map.of("project", "client", "mark", "Mine", "revision", "0")).getStatus()).isEqualTo(403);
    }

    @Test
    void theImportIsPreviewedFirstAndNothingIsSavedUntilTheSameTextIsConfirmed() throws Exception {
        World w = world();
        String text = "mark\taliases\tclasses\tserial\tnote\nZorvex\tZVX\t25\t\ta claim\nQuasar\t\t\t12345678\t";

        JsonNode preview = done(w.owner(), "/app-api/settings/watchlist/preview", Map.of("project", "client", "data", text));
        JsonNode shown = preview.path("blocks").get(0);
        assertThat(shown.path("id").asText()).isEqualTo("preview");
        assertThat(shown.path("tables").get(0).path("rows").size()).isEqualTo(2);
        assertThat(shown.path("tables").get(0).toString()).contains("Zorvex").contains("Quasar");
        assertThat(listed(w, null)).isEmpty();
        JsonNode apply = shown.path("forms").get(0);
        assertThat(apply.path("action").asText()).isEqualTo("watchlist/import");

        // the list changed after the preview: the confirmation is refused instead of undoing that change
        watchlists.replace(w.client(), List.of(entry("Other", List.of(), "n", true)), "test", null);
        JsonNode stale = done(w.owner(), "/app-api/settings/watchlist/import", sent(apply, Map.of()));
        assertThat(stale.path("status").asText()).isEqualTo("error");
        assertThat(listed(w, null)).extracting(EntryView::mark).containsExactly("Other");

        JsonNode again = done(w.owner(), "/app-api/settings/watchlist/preview", Map.of("project", "client", "data", text));
        JsonNode fresh = again.path("blocks").get(0).path("forms").get(0);
        JsonNode applied = done(w.owner(), "/app-api/settings/watchlist/import", sent(fresh, Map.of()));
        assertThat(applied.path("status").asText()).isEqualTo("ok");
        assertThat(applied.path("notice").asText()).contains("2");
        assertThat(listed(w, null)).extracting(EntryView::mark).containsExactlyInAnyOrder("Other", "Zorvex", "Quasar");

        // a row that is refused leaves no way to confirm
        JsonNode refused = done(w.owner(), "/app-api/settings/watchlist/preview", Map.of("project", "client", "data", "Good\t\t25\nBad\t\t99"));
        assertThat(refused.path("blocks").get(0).path("forms").size()).isZero();
        assertThat(refused.path("blocks").get(0).toString()).contains("99");
        assertThat(done(w.owner(), "/app-api/settings/watchlist/preview", Map.of("project", "client", "data", "  ")).path("status").asText()).isEqualTo("error");
        assertThat(done(w.owner(), "/app-api/settings/watchlist/preview", Map.of("project", "client", "data", "a�b")).path("status").asText()).isEqualTo("error");
        assertThat(listed(w, null)).hasSize(3);
    }

    @Test
    void theFilterIsAnAddressAndTheListIsExportedToEveryReader() throws Exception {
        World w = world();
        watchlists.replace(w.client(), List.of(entry("Zorvex", List.of(25), "a claim", true), entry("Quasar", List.of(28), "n", false)), "test", null);

        JsonNode next = done(w.seller(), "/app-api/settings/watchlist/filter", Map.of("project", "client", "q", "zor", "class", "25", "status", "on"));
        assertThat(next.path("next").asText()).isEqualTo("/app/projects/watchlist?project=client&q=zor&class=25&status=on");
        JsonNode filtered = data(w.seller(), "/app-api/settings/watchlist?q=zor&class=25&status=on");
        assertThat(block(filtered, "entries").path("tables").get(0).path("rows").size()).isEqualTo(1);
        assertThat(block(data(w.seller(), "/app-api/settings/watchlist?status=off"), "entries").path("tables").get(0).path("rows").get(0).toString()).contains("Quasar");

        for (ConsoleAccount reader : List.of(w.owner(), w.seller(), w.outsider())) {
            MockHttpServletResponse csv = read(reader, "/app-api/settings/watchlist/export.csv");
            assertThat(csv.getStatus()).isEqualTo(200);
            assertThat(csv.getContentType()).startsWith("text/csv");
            assertThat(csv.getHeader("Content-Disposition")).startsWith("attachment");
            assertThat(csv.getContentAsString(StandardCharsets.UTF_8)).startsWith("﻿").contains("Zorvex").contains("Quasar");
        }
        assertThat(read(w.outsider(), "/app-api/settings/watchlist/export.csv?project=" + w.alpha().id()).getStatus()).isEqualTo(404);
    }

    @Test
    void theNewScreensStayWithinTheBudgetOfStatementsAndSize() throws Exception {
        World w = world();
        watchlists.replace(w.client(), List.of(entry("Zorvex", List.of(25), "n", true)), "test", null);
        for (String path : List.of("/app-api/settings/audit", "/app-api/settings/watchlist")) {
            nextRequest();
            var counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(userOf(w.owner())))).andReturn().getResponse());
            assertThat(counted.result().getStatus()).as(path).isEqualTo(200);
            assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
            assertThat(counted.result().getContentAsByteArray().length).as(path).isLessThan(150_000);
        }
    }
}
