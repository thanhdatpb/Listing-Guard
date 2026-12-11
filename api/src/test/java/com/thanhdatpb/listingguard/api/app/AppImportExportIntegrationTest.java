package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditWorker;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * {@code /app-api/import} and {@code /app-api/export} (ADR-094): the whole way of a synthetic text file into a seller account and out again,
 * and who is refused. Each test has its own client, so the sample client of the other tests is not changed.
 */
class AppImportExportIntegrationTest extends AppApiTestBase {

    private static final List<List<String>> FILE = List.of(
            List.of("TemplateType=synthetic", "Version=0.0"),
            List.of("Seller SKU", "Product Type", "Item Name", "Brand", "Bullet 1", "Price", "Quantity"),
            List.of("item_sku", "feed_product_type", "item_name", "brand_name", "bullet_point1", "standard_price", "quantity"),
            List.of("IX-1", "MUG", "Synthetic mug one", "Nobrand", "Ceramic", "9.5", "3"),
            List.of("IX-2", "MUG", "Synthetic mug two", "Nobrand", "Ceramic", "9.5", "4"));

    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    AuditWorker audits;

    private record Team(UUID client, UUID account, ConsoleUser lead, ConsoleUser seller, ConsoleUser reviewer, ConsoleUser outsider) {
    }

    private Team team() {
        UUID client = UUID.randomUUID();
        UUID project = UUID.randomUUID();
        jdbc.update("INSERT INTO client (id, name) VALUES (?, ?)", client, "ix" + client.toString().substring(0, 20));
        jdbc.update("INSERT INTO workspace_project (id, client_id, name, code, description, enabled, created_at, updated_at) "
                + "VALUES (?, ?, 'Files', 'FILES', NULL, TRUE, now(), now())", project, client);
        // without a review step a file may say a row is ready, so the export has something to take (ADR-072)
        jdbc.update("INSERT INTO workspace_project_setting (client_id, project_id, setting_key, value_type, setting_value) "
                + "VALUES (?, ?, 'review.required', 'BOOLEAN', 'false')", client, project);
        ConsoleUser lead = person(client, project, "lead", "ADMIN", "LEAD");
        ConsoleUser seller = person(client, project, "seller", "MEMBER", "SELLER");
        ConsoleUser reviewer = person(client, project, "reviewer", "ADMIN", "REVIEWER");
        ConsoleUser outsider = person(client, project, "outsider", "MEMBER", null);
        UUID account = accounts.create(client, Marketplace.AMAZON, "Synthetic shop", "Nobrand", ExportFormat.TXT, project, null).id();
        return new Team(client, account, lead, seller, reviewer, outsider);
    }

    private ConsoleUser person(UUID client, UUID project, String name, String clientRole, String projectRole) {
        UUID id = UUID.randomUUID();
        ConsoleUser user = new ConsoleUser(name + "-" + id + "@example.test", client);
        jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, ?, ?, ?)", id, user.email(), client, clientRole);
        if (projectRole != null) {
            jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at, created_by) "
                    + "VALUES (?, ?, ?, ?, now(), NULL)", client, project, id, projectRole);
        }
        return user;
    }

    private MvcResult send(ConsoleUser who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request.with(signedIn(who)).with(csrf().asHeader())).andReturn();
    }

    private JsonNode ok(ConsoleUser who, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        MvcResult result = send(who, request);
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return body(result).path("data");
    }

    private void refused(ConsoleUser who, AbstractMockHttpServletRequestBuilder<?> request, int status, String code) throws Exception {
        MvcResult result = send(who, request);
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(status);
        if (code != null) {
            assertThat(body(result).path("code").asText()).isEqualTo(code);
            assertThat(body(result).path("detail").asText()).isNotBlank().doesNotStartWith("workspace.");
        }
    }

    private MockHttpServletRequestBuilder jsonPost(String path, Object body) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }

    private static AbstractMockHttpServletRequestBuilder<?> upload(UUID account, String mode) {
        return upload(account, mode, null);
    }

    private static AbstractMockHttpServletRequestBuilder<?> upload(UUID account, String mode, String other) {
        String text = other != null ? other : String.join("\n", FILE.stream().map(row -> String.join("\t", row)).toList()) + "\n";
        return multipart("/app-api/import/files").param("mode", mode).param("account", account.toString()).param("kind", "AMAZON_BULK")
                .param("text", text);
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> found = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            found.put((String) pairs[i], pairs[i + 1]);
        }
        return found;
    }

    /** Uploads the file and takes the two steps that only read; returns the choices of a preview or a commit. */
    private ObjectNode prepare(ConsoleUser who, Team team) throws Exception {
        return prepare(who, team, null);
    }

    private ObjectNode prepare(ConsoleUser who, Team team, String text) throws Exception {
        String stage = ok(who, upload(team.account(), "import", text)).path("stage").asText();
        Map<String, Object> choice = map("stage", stage, "mode", "import", "account", team.account(), "kind", "AMAZON_BULK");
        JsonNode sheet = ok(who, jsonPost("/app-api/import/sheet", choice));
        assertThat(sheet.path("fieldRow").asInt()).isEqualTo(3);
        assertThat(sheet.path("firstDataRow").asInt()).isEqualTo(4);
        assertThat(sheet.path("skuColumn").asInt()).isZero();
        choice.put("sheet", sheet.path("sheet").asText());
        choice.put("fieldRow", 3);
        choice.put("firstDataRow", 4);
        choice.put("skuColumn", 0);
        JsonNode mapping = ok(who, jsonPost("/app-api/import/mapping", choice));
        ObjectNode full = json.valueToTree(choice);
        ObjectNode columns = full.putObject("columns");
        mapping.path("rows").forEach(row -> columns.put(row.path("index").asText(), row.path("target").asText()));
        assertThat(columns.path("0").asText()).isEqualTo("sku");
        full.put("status", "READY_TO_EXPORT");
        return full;
    }

    private long listings(Team team) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ?", Long.class, team.client());
    }

    @Test
    void aFileGoesInThroughTheStepsAndOutAgain() throws Exception {
        Team team = team();
        JsonNode start = ok(team.lead(), get("/app-api/import"));
        assertThat(start.path("accounts")).extracting(option -> option.path("code").asText()).containsExactly(team.account().toString());
        assertThat(start.path("canTemplate").asBoolean()).isTrue();

        ObjectNode choice = prepare(team.lead(), team);
        JsonNode plan = ok(team.lead(), jsonPost("/app-api/import/preview", choice));
        assertThat(plan.path("canWrite").asBoolean()).isTrue();
        assertThat(plan.path("created").asInt()).isEqualTo(2);
        assertThat(listings(team)).isZero();

        JsonNode done = ok(team.lead(), jsonPost("/app-api/import/commit", choice));
        assertThat(done.path("message").asText()).isNotBlank();
        assertThat(listings(team)).isEqualTo(2);
        // the export gate holds a listing that was never checked
        audits.drain();
        // the file is thrown away once it is written
        refused(team.lead(), jsonPost("/app-api/import/preview", choice), 422, "stage.expired");

        JsonNode form = ok(team.lead(), get("/app-api/export").param("account", team.account().toString()));
        assertThat(form.path("account").asText()).isEqualTo(team.account().toString());
        Map<String, Object> wanted = map("account", team.account(), "status", "READY_TO_EXPORT", "kind", "BULK", "medium", "TXT");
        JsonNode export = ok(team.lead(), jsonPost("/app-api/export/preview", wanted));
        assertThat(export.path("canExport").asBoolean()).as(export.toString()).isTrue();
        assertThat(export.path("exportable").asInt()).isEqualTo(2);

        // a count that is not the one of the preview stops the export
        refused(team.lead(), jsonPost("/app-api/export/file", wanted), 422, "export.changed");

        wanted.put("confirm", 2);
        MvcResult file = send(team.lead(), jsonPost("/app-api/export/file", wanted));
        assertThat(file.getResponse().getStatus()).isEqualTo(200);
        assertThat(file.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).startsWith("attachment");
        assertThat(file.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(file.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("IX-1").contains("IX-2");

        JsonNode after = ok(team.lead(), get("/app-api/export").param("account", team.account().toString()));
        assertThat(after.path("log")).hasSize(1);
    }

    @Test
    void theTextToPasteHoldsTheRows() throws Exception {
        Team team = team();
        ObjectNode choice = prepare(team.lead(), team);
        ok(team.lead(), jsonPost("/app-api/import/commit", choice));
        audits.drain();

        JsonNode paste = ok(team.lead(), jsonPost("/app-api/export/paste",
                map("account", team.account(), "status", "READY_TO_EXPORT", "kind", "BULK", "confirm", 2)));

        assertThat(paste.path("text").asText()).contains("IX-1").contains("IX-2");
        assertThat(paste.path("notes").size()).isPositive();
    }

    @Test
    void aFileBelongsToThePersonWhoSentItAndARoleThatDoesNotImportIsRefused() throws Exception {
        Team team = team();
        ObjectNode choice = prepare(team.lead(), team);

        refused(team.reviewer(), jsonPost("/app-api/import/preview", choice), 422, "stage.expired");
        refused(team.reviewer(), upload(team.account(), "import"), 422, "forbidden");
        // the workspace console lets only an ADMIN import unless import-roles says otherwise (ADR-064 §2)
        refused(team.seller(), upload(team.account(), "import"), 403, null);
        refused(team.seller(), get("/app-api/import").param("mode", "template"), 403, null);
        assertThat(listings(team)).isZero();

        // another person's delete leaves the file where it is
        String stage = choice.path("stage").asText();
        assertThat(send(team.reviewer(), delete("/app-api/import/files/" + stage)).getResponse().getStatus()).isEqualTo(204);
        ok(team.lead(), jsonPost("/app-api/import/preview", choice));
        assertThat(send(team.lead(), delete("/app-api/import/files/" + stage)).getResponse().getStatus()).isEqualTo(204);
        refused(team.lead(), jsonPost("/app-api/import/preview", choice), 422, "stage.expired");
    }

    @Test
    void anAccountThePersonMayNotSeeIsNotThere() throws Exception {
        Team team = team();

        refused(team.outsider(), get("/app-api/export").param("account", team.account().toString()), 404, null);
        refused(team.outsider(), jsonPost("/app-api/export/preview", map("account", team.account())), 404, null);
        refused(team.lead(), get("/app-api/export").param("account", UUID.randomUUID().toString()), 404, null);
        refused(team.lead(), jsonPost("/app-api/export/file", map("account", team.account(), "medium", "CLIPBOARD")), 422, "params.invalid");
    }

    /** Imports the two rows and takes them out once, so that they have a last file to differ from. */
    private Team exported() throws Exception {
        Team team = team();
        ok(team.lead(), jsonPost("/app-api/import/commit", prepare(team.lead(), team)));
        audits.drain();
        Map<String, Object> wanted = map("account", team.account(), "status", "READY_TO_EXPORT", "kind", "BULK", "medium", "TXT", "confirm", 2);
        assertThat(send(team.lead(), jsonPost("/app-api/export/file", wanted)).getResponse().getStatus()).isEqualTo(200);
        return team;
    }

    private UUID listing(Team team, String sku) {
        return jdbc.queryForObject("SELECT id FROM workspace_listing WHERE client_id = ? AND sku = ?", UUID.class, team.client(), sku);
    }

    @Test
    void aSetThatChangedSinceItsFileIsListedShownAndExportedAgain() throws Exception {
        Team team = exported();
        assertThat(ok(team.lead(), get("/app-api/export/changes")).path("rows")).isEmpty();
        // the same file again with one title changed: the row differs from what was exported
        String text = String.join("\n", FILE.stream().map(row -> String.join("\t", row)).toList()).replace("mug one", "mug one, blue") + "\n";
        ObjectNode choice = prepare(team.lead(), team, text);
        ok(team.lead(), jsonPost("/app-api/import/commit", choice));
        audits.drain();

        JsonNode changes = ok(team.lead(), get("/app-api/export/changes").param("account", team.account().toString()));
        assertThat(changes.path("rows")).hasSize(1);
        JsonNode row = changes.path("rows").path(0);
        assertThat(row.path("sku").asText()).isEqualTo("IX-1");
        assertThat(row.path("changed").asInt()).isEqualTo(1);
        assertThat(row.path("exportable").asBoolean()).isTrue();
        JsonNode diff = ok(team.lead(), get("/app-api/export/changes/" + row.path("id").asText()));
        assertThat(diff.path("rows").path(0).path("fields")).anySatisfy(field -> assertThat(field.path("after").asText()).contains("blue"));

        Map<String, Object> sets = map("members", List.of(listing(team, "IX-1")), "kind", "BULK", "medium", "TXT");
        JsonNode plan = ok(team.lead(), jsonPost("/app-api/export/sets/preview", sets));
        assertThat(plan.path("scope").asText()).isEqualTo("CHANGED");
        assertThat(plan.path("canExport").asBoolean()).as(plan.toString()).isTrue();
        assertThat(plan.path("exportable").asInt()).isEqualTo(1);
        assertThat(plan.path("sets").path(0).path("rows")).hasSize(1);

        refused(team.lead(), jsonPost("/app-api/export/sets/file", sets), 422, "export.changed");
        sets.put("scope", "CHANGED");
        sets.put("confirm", 1);
        MvcResult file = send(team.lead(), jsonPost("/app-api/export/sets/file", sets));
        assertThat(file.getResponse().getStatus()).as(file.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(file.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("blue").doesNotContain("IX-2");
        assertThat(ok(team.lead(), get("/app-api/export/changes")).path("rows")).isEmpty();

        // with nothing changed the first look takes the whole set
        JsonNode again = ok(team.lead(), jsonPost("/app-api/export/sets/preview", map("members", List.of(listing(team, "IX-2")))));
        assertThat(again.path("scope").asText()).isEqualTo("WHOLE");
        sets = map("members", List.of(listing(team, "IX-2")), "scope", "WHOLE", "confirm", 1);
        assertThat(ok(team.lead(), jsonPost("/app-api/export/sets/paste", sets)).path("text").asText()).contains("IX-2");
    }

    @Test
    void aPersonSaysWhichExportedListingsAreOnTheMarketplace() throws Exception {
        Team team = exported();
        JsonNode waiting = ok(team.lead(), get("/app-api/export/posted").param("account", team.account().toString()));
        assertThat(waiting.path("rows")).hasSize(2);
        assertThat(waiting.path("rows").path(0).path("action").asText()).isEqualTo("LIVE");

        // an Amazon listing is not posted by hand
        JsonNode posted = ok(team.lead(), jsonPost("/app-api/export/posted", map("listing", listing(team, "IX-1"), "action", "POSTED")));
        assertThat(posted.path("done").asBoolean()).isFalse();

        JsonNode live = ok(team.lead(), jsonPost("/app-api/export/posted", map("listing", listing(team, "IX-1"), "action", "LIVE")));
        assertThat(live.path("done").asBoolean()).isTrue();
        assertThat(live.path("message").asText()).isNotBlank().doesNotStartWith("workspace.");
        assertThat(ok(team.lead(), get("/app-api/export/posted").param("account", team.account().toString())).path("rows")).hasSize(1);
        assertThat(ok(team.lead(), jsonPost("/app-api/export/posted", map("listing", listing(team, "IX-1"), "action", "LIVE")))
                .path("done").asBoolean()).isFalse();

        refused(team.outsider(), jsonPost("/app-api/export/posted", map("listing", listing(team, "IX-2"), "action", "LIVE")), 404, null);
        refused(team.outsider(), get("/app-api/export/posted").param("account", team.account().toString()), 404, null);
    }

    @Test
    void theSetsAndTheTemplateFileOfAnAccountThePersonMayNotSeeAreNotThere() throws Exception {
        Team team = exported();
        UUID one = listing(team, "IX-1");
        UUID template = jdbc.queryForObject("SELECT id FROM workspace_template WHERE client_id = ?", UUID.class, team.client());
        // the text file that was imported has no original to give back
        refused(team.lead(), get("/app-api/export/templates/" + template + "/file"), 404, null);
        jdbc.update("UPDATE workspace_template SET source_format = 'XLSX', file_bytes = ?, file_sha256 = ? WHERE id = ?",
                "synthetic".getBytes(StandardCharsets.UTF_8), "0".repeat(64), template);

        JsonNode files = ok(team.lead(), get("/app-api/export").param("account", team.account().toString())).path("templates");
        assertThat(files).hasSize(1);
        MvcResult file = send(team.lead(), get(files.path(0).path("href").asText()));
        assertThat(file.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains("template-v1.xlsx");
        assertThat(file.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo("synthetic");

        refused(team.seller(), get("/app-api/export/templates/" + template + "/file"), 422, "forbidden");
        refused(team.outsider(), get("/app-api/export/templates/" + template + "/file"), 404, null);
        refused(team.outsider(), jsonPost("/app-api/export/sets/preview", map("members", List.of(one))), 404, null);
        refused(team.outsider(), get("/app-api/export/changes/" + one), 404, null);
        refused(team.outsider(), get("/app-api/export/changes").param("account", team.account().toString()), 404, null);
    }
}

