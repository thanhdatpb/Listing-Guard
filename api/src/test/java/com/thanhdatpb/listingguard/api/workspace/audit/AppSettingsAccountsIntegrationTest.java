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
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.workspace.sheets.SheetFormat;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * {@code /app-api/settings} for the seller accounts with their templates and for the requirements of an Amazon template: who reads and who changes, what a form
 * leaves unsaved, the original file of a template for those who manage its account, within the budgets of a screen. Every person, shop, SKU and file is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.template-requirements.enabled=true"})
class AppSettingsAccountsIntegrationTest extends ListingPageBase {

    private static final Map<Integer, String> TARGETS = Map.of(0, "sku", 1, "product_type", 2, "title", 3, "parent_child", 4, "parent_sku");
    private static final String[][] DEFINITIONS = {{"item_sku", "Required"}, {"feed_product_type", "Required"}, {"item_name", "Required"},
            {"item_type_keyword", "Required"}, {"parent_sku", "Conditionally Required"}, {"color_name", "Preferred"}, {"size_name", "Optional"}};

    @Autowired
    private ObjectMapper json;
    @Autowired
    private TemplateService templates;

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

    private byte[] templateFile() throws IOException {
        return TemplateRequirementsIntegrationTest.file(DEFINITIONS, true);
    }

    /** An Amazon shop of project Alpha with a template made from a synthetic file; the file is kept so it can be downloaded. */
    private record Shop(SellerAccount account, Template template, byte[] file) {
    }

    private Shop shop(World w, String name) throws IOException {
        SellerAccount account = accounts.create(w.client(), Marketplace.AMAZON, name, "Nobrand", ExportFormat.XLSM, w.alpha().id(), null);
        byte[] bytes = templateFile();
        SheetGrid grid = SheetReader.read(bytes, "Template", SheetLimits.defaults());
        Template template = templates.createFromFile(actorOf(w.owner()), account.id(), TemplateKind.AMAZON_BULK, grid, 3, 4,
                new TemplateService.SourceFile(SheetFormat.XLSX, "synthetic-template.xlsx", bytes), TARGETS, Map.of()).template();
        return new Shop(account, template, bytes);
    }

    @Test
    void everyAccountOfTheClientReadsAndOnlyThoseWhoManageSeeTheFormsAndTheDownload() throws Exception {
        World w = world();
        Shop shop = shop(w, "Alpha Amazon");
        String block = "account-" + shop.account().id();

        JsonNode owner = data(w.owner(), "/app-api/settings/accounts");
        assertThat(ids(owner.path("blocks"))).contains("create", block, "account-" + w.alphaShop().id());
        JsonNode edit = block(owner, block).path("forms").get(0);
        assertThat(edit.path("action").asText()).isEqualTo("accounts/update");
        assertThat(block(owner, block).path("tables").get(0).toString()).contains("/app-api/settings/templates/" + shop.template().id() + "/file")
                .contains("/app/projects/requirements?template=" + shop.template().id());
        assertThat(block(owner, block).path("links").toString()).contains("/app/import?mode=template&account=" + shop.account().id());
        // the account of the Etsy shop has no upload of a flat file
        assertThat(block(owner, "account-" + w.alphaShop().id()).path("links").size()).isZero();

        for (ConsoleAccount reader : List.of(w.seller(), w.reviewer())) {
            JsonNode page = data(reader, "/app-api/settings/accounts");
            assertThat(ids(page.path("blocks"))).contains(block).doesNotContain("create");
            assertThat(block(page, block).path("forms").size()).isZero();
            assertThat(block(page, block).path("links").size()).isZero();
            assertThat(page.toString()).doesNotContain("/file");
        }
        // a person outside every project sees no account of the client
        assertThat(ids(data(w.outsider(), "/app-api/settings/accounts").path("blocks"))).doesNotContain(block);
        // a lead manages the accounts of their own project, but not those of another
        JsonNode lead = data(w.lead(), "/app-api/settings/accounts");
        assertThat(block(lead, block).path("forms").size()).isEqualTo(1);
        assertThat(ids(lead.path("blocks"))).doesNotContain("account-" + w.betaShop().id());
    }

    @Test
    void anAccountIsAddedAndChangedOnlyByThoseWhoManageItsProject() throws Exception {
        World w = world();
        String alpha = w.alpha().id().toString();

        JsonNode created = done(w.owner(), "/app-api/settings/accounts/create", Map.of("name", "Fresh Shop", "marketplace", "AMAZON", "project", alpha, "brandId", w.brand().id().toString(), "exportFormat", "XLSM"));
        assertThat(done(w.owner(), "/app-api/settings/accounts/create", Map.of("name", "No Brand Shop", "marketplace", "AMAZON", "project", alpha, "exportFormat", "XLSM"))
                .path("status").asText()).isEqualTo("error");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_account WHERE name = 'No Brand Shop'", Integer.class)).isZero();
        assertThat(created.path("status").asText()).isEqualTo("ok");
        UUID id = jdbc.queryForObject("SELECT id FROM workspace_account WHERE client_id = ? AND name = ?", UUID.class, w.client(), "Fresh Shop");
        assertThat(jdbc.queryForObject("SELECT project_id FROM workspace_account WHERE id = ?", UUID.class, id)).isEqualTo(w.alpha().id());

        JsonNode blank = done(w.owner(), "/app-api/settings/accounts/create", Map.of("name", " ", "marketplace", "AMAZON", "project", alpha, "exportFormat", "XLSM"));
        assertThat(blank.path("status").asText()).isEqualTo("error");

        assertThat(act(w.seller(), "/app-api/settings/accounts/create", Map.of("name", "Seller Shop", "marketplace", "AMAZON", "project", alpha, "exportFormat", "XLSM"))
                .getStatus()).isEqualTo(403);
        assertThat(act(w.lead(), "/app-api/settings/accounts/create", Map.of("name", "Beta Lead Shop", "marketplace", "AMAZON", "project", w.beta().id().toString(),
                "exportFormat", "XLSM")).getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_account WHERE client_id = ? AND name IN ('Seller Shop', 'Beta Lead Shop')", Integer.class,
                w.client())).isZero();

        JsonNode saved = done(w.lead(), "/app-api/settings/accounts/update", Map.of("id", id.toString(), "name", "Renamed Shop", "project", alpha, "brandName", w.brand().name(),
                "exportFormat", "TXT", "enabled", "true"));
        assertThat(saved.path("status").asText()).isEqualTo("ok");
        assertThat(jdbc.queryForMap("SELECT name, default_export_format, enabled FROM workspace_account WHERE id = ?", id)).containsEntry("name", "Renamed Shop")
                .containsEntry("default_export_format", "TXT").containsEntry("enabled", true);
        // a form without the box leaves the account disabled
        done(w.lead(), "/app-api/settings/accounts/update", Map.of("id", id.toString(), "name", "Renamed Shop", "project", alpha, "brandName", w.brand().name(), "exportFormat", "TXT"));
        assertThat(jdbc.queryForObject("SELECT enabled FROM workspace_account WHERE id = ?", Boolean.class, id)).isFalse();

        assertThat(act(w.seller(), "/app-api/settings/accounts/update", Map.of("id", id.toString(), "name", "Mine now", "exportFormat", "XLSM")).getStatus()).isEqualTo(403);
        assertThat(act(w.lead(), "/app-api/settings/accounts/update", Map.of("id", w.betaShop().id().toString(), "name", "Not mine", "exportFormat", "XLSM")).getStatus())
                .isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT name FROM workspace_account WHERE id = ?", String.class, w.betaShop().id())).isEqualTo("Beta Shop");
    }

    @Test
    void theOriginalFileOfATemplateGoesOnlyToThoseWhoManageItsAccount() throws Exception {
        World w = world();
        Shop shop = shop(w, "Alpha Amazon");
        String path = "/app-api/settings/templates/" + shop.template().id() + "/file";

        MockHttpServletResponse ok = read(w.owner(), path);
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(ok.getContentAsByteArray()).isEqualTo(shop.file());
        assertThat(ok.getHeader("Cache-Control")).contains("no-store");
        assertThat(ok.getHeader("Content-Disposition")).startsWith("attachment");
        assertThat(ok.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(read(w.lead(), path).getStatus()).isEqualTo(200);

        assertThat(read(w.seller(), path).getStatus()).isEqualTo(403);
        assertThat(read(w.outsider(), path).getStatus()).isEqualTo(404);
        assertThat(read(w.owner(), "/app-api/settings/templates/" + UUID.randomUUID() + "/file").getStatus()).isEqualTo(404);
        assertThat(read(w.owner(), "/app-api/settings/templates/not-an-id/file").getStatus()).isEqualTo(404);
    }

    @Test
    void theRequirementsOfATemplateAreReadByThePeopleOfItsProjectAndMarkedOnlyByThoseWhoManageIt() throws Exception {
        World w = world();
        Shop shop = shop(w, "Alpha Amazon");
        String template = shop.template().id().toString();
        String page = "/app-api/settings/requirements?template=" + template;

        JsonNode owner = data(w.owner(), page);
        assertThat(ids(owner.path("blocks"))).contains("coverage", "columns", "history");
        assertThat(block(owner, "coverage").path("forms").get(0).path("action").asText()).isEqualTo("requirements/refresh");
        assertThat(block(owner, "columns").path("tables").get(0).path("rows").size()).isEqualTo(8);
        String firstColumn = block(owner, "columns").path("tables").get(0).path("rows").get(0).get(0).path("href").asText();
        assertThat(firstColumn).startsWith("/app/projects/requirements?template=" + template + "&column=");

        JsonNode filtered = done(w.owner(), "/app-api/settings/requirements/filter", Map.of("template", template, "level", "REQUIRED"));
        assertThat(filtered.path("next").asText()).isEqualTo("/app/projects/requirements?template=" + template + "&level=REQUIRED");
        JsonNode required = data(w.owner(), page + "&level=REQUIRED");
        assertThat(block(required, "columns").path("tables").get(0).path("rows").size()).isEqualTo(4);

        // a column opened for a mark carries its form
        JsonNode column = data(w.lead(), page + "&column=size_name");
        assertThat(ids(column.path("blocks"))).contains("column");
        assertThat(block(column, "column").path("forms").get(0).path("action").asText()).isEqualTo("requirements/mark");

        JsonNode marked = done(w.lead(), "/app-api/settings/requirements/mark", Map.of("template", template, "column", "size_name", "level", "REQUIRED", "reason",
                "The size is needed on every child"));
        assertThat(marked.path("status").asText()).isEqualTo("ok");
        assertThat(marked.path("next").asText()).isEqualTo("/app/projects/requirements?template=" + template);
        JsonNode after = data(w.lead(), page + "&column=size_name");
        assertThat(block(after, "column").path("forms").size()).isEqualTo(2);
        assertThat(block(after, "history").toString()).contains("The size is needed on every child");

        assertThat(done(w.lead(), "/app-api/settings/requirements/mark", Map.of("template", template, "column", "size_name", "level", "REQUIRED", "reason", " "))
                .path("status").asText()).isEqualTo("error");
        assertThat(done(w.lead(), "/app-api/settings/requirements/clear", Map.of("template", template, "column", "size_name", "reason", "Back to the file"))
                .path("status").asText()).isEqualTo("ok");
        assertThat(done(w.owner(), "/app-api/settings/requirements/refresh", Map.of("template", template)).path("status").asText()).isEqualTo("ok");

        // the seller reads, sees no form and no column form, and changes nothing
        JsonNode seller = data(w.seller(), page + "&column=size_name");
        assertThat(ids(seller.path("blocks"))).doesNotContain("column");
        assertThat(seller.toString()).doesNotContain("requirements/mark").doesNotContain("requirements/refresh");
        assertThat(act(w.seller(), "/app-api/settings/requirements/mark", Map.of("template", template, "column", "size_name", "level", "OPTIONAL", "reason", "x"))
                .getStatus()).isEqualTo(403);
        assertThat(act(w.seller(), "/app-api/settings/requirements/refresh", Map.of("template", template)).getStatus()).isEqualTo(403);

        assertThat(read(w.outsider(), page).getStatus()).isEqualTo(404);
        assertThat(read(w.owner(), "/app-api/settings/requirements?template=" + UUID.randomUUID()).getStatus()).isEqualTo(404);
        assertThat(read(w.owner(), "/app-api/settings/requirements").getStatus()).isEqualTo(404);
        assertThat(act(w.outsider(), "/app-api/settings/requirements/mark", Map.of("template", template, "column", "size_name", "level", "OPTIONAL", "reason", "x"))
                .getStatus()).isEqualTo(404);
    }

    @Test
    void anEtsyTemplateHasNoRequirementsPage() throws Exception {
        World w = world();
        Template etsy = etsyTemplate(w.team(), w.alphaShop());
        assertThat(read(w.owner(), "/app-api/settings/requirements?template=" + etsy.id()).getStatus()).isEqualTo(404);
    }

    @Test
    void theNewScreensStayWithinTheBudgetOfStatementsAndSize() throws Exception {
        World w = world();
        Shop shop = shop(w, "Alpha Amazon");
        for (String path : List.of("/app-api/settings/accounts", "/app-api/settings/requirements?template=" + shop.template().id())) {
            nextRequest();
            var counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(userOf(w.owner())))).andReturn().getResponse());
            assertThat(counted.result().getStatus()).as(path).isEqualTo(200);
            assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
            assertThat(counted.result().getContentAsByteArray().length).as(path).isLessThan(150_000);
        }
    }
}
