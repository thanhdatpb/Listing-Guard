package com.thanhdatpb.listingguard.api.perf;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The query budget of the page of a family and of the list by family (ADR-069 §8, ADR-065): at most {@value ConsoleQueryBudgetBase#BUDGET} statements for a family of
 * 65 children with the projects, the rule profiles and the audit on, with and without findings, and the number does not grow with the number of children (the
 * listings, the audits, the findings and the gate are read in batches). A failure prints every statement.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.listing-page.enabled=true",
        "listing-guard.workspace.families.enabled=true",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class ConsoleFamilyQueryBudgetTest {

    private static final List<String> KEYS = List.of("item_sku", "parent_sku", "item_name", "bullet_point1", "bullet_point2", "bullet_point3", "bullet_point4", "bullet_point5",
            "product_description", "generic_keywords", "standard_price", "quantity", "color_name", "size_name");

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository people;
    @Autowired
    ProjectStore projects;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @MockitoBean
    JavaMailSender mailSender;

    record World(ConsoleUser owner, UUID parent, UUID lastChild, UUID client, UUID template) {
    }

    /** A family of a parent and {@code children} children in an Amazon account, written the way the seed of the performance data writes it. */
    World world(int children, boolean audited) throws Exception {
        Client client = provisioning.createClient("fq" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser owner = new ConsoleUser("owner-" + UUID.randomUUID() + "@example.test", client.getId());
        ConsoleAccount person = people.saveAndFlush(new ConsoleAccount(owner.email(), client.getId(), ConsoleRole.OWNER));
        Project project = projects.createProject(client.getId(), "Alpha", "ALPHA", null);
        Brand brand = projects.createBrand(client.getId(), project.id(), "Zeta Brand", "ZB");
        SellerAccount shop = accounts.create(client.getId(), Marketplace.AMAZON, "Shop", "Zeta Brand", ExportFormat.XLSM, project.id(), brand.id());
        UUID template = UUID.randomUUID();
        List<Object> columns = new ArrayList<>();
        for (int i = 0; i < KEYS.size(); i++) {
            columns.add(java.util.Map.of("index", i, "key", KEYS.get(i), "header", KEYS.get(i)));
        }
        java.util.Map<String, String> targets = new java.util.LinkedHashMap<>();
        targets.put("item_sku", "sku");
        targets.put("parent_sku", "parent_sku");
        targets.put("item_name", "title");
        for (int i = 1; i <= 5; i++) {
            targets.put("bullet_point" + i, "bullet_points");
        }
        targets.put("product_description", "description");
        targets.put("generic_keywords", "search_terms");
        targets.put("standard_price", "price");
        targets.put("quantity", "quantity");
        targets.put("color_name", "attribute");
        targets.put("size_name", "attribute");
        jdbc.update("INSERT INTO workspace_template (id, client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, mapping, header_hash) "
                + "VALUES (?, ?, ?, 'AMAZON_BULK', 1, 'BUILTIN', 1, 2, '[]'::jsonb, ?::jsonb, ?::jsonb, repeat('7', 64))", template, client.getId(), shop.id(),
                mapper.writeValueAsString(columns), mapper.writeValueAsString(java.util.Map.of("targets", targets, "separators", java.util.Map.of(), "source", java.util.Map.of())));
        UUID parent = null;
        UUID last = null;
        for (int g = 0; g <= children; g++) {
            UUID id = UUID.randomUUID();
            String sku = g == 0 ? "BIG-P" : "BIG-P-" + String.format("%02d", g);
            String title = "Synthetic jersey " + g;
            ObjectNode data = mapper.createObjectNode();
            data.put("item_sku", sku);
            if (g > 0) {
                data.put("parent_sku", "BIG-P");
            }
            data.put("item_name", title);
            for (int b = 1; b <= 5; b++) {
                data.put("bullet_point" + b, "Soft fabric that keeps its shape, wash after wash. " + "Invented words. ".repeat(6));
            }
            data.put("product_description", "A synthetic jersey made of invented words. ".repeat(30));
            data.put("generic_keywords", "synthetic jersey invented words");
            data.put("standard_price", "24.90");
            data.put("quantity", "25");
            data.put("color_name", "Color " + g % 8);
            data.put("size_name", "S" + g % 5);
            ObjectNode fields = mapper.createObjectNode();
            fields.put("title", title);
            jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, owner_account_id, status, source) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, 'DRAFT', 'IMPORT')", id, client.getId(), shop.id(), template, sku, g == 0 ? null : "BIG-P",
                    g == 0 ? "PARENT" : "CHILD", title, data.toString(), fields.toString(), "0".repeat(64), person.getId());
            if (g == 0) {
                parent = id;
            }
            last = id;
            if (audited) {
                jdbc.update("INSERT INTO workspace_listing_audit (listing_id, client_id, account_id, state, input_hash, analysis_version, trademark_ran, listing_version, error_count, "
                        + "warning_count, new_count, audited_at, trademark_reason) VALUES (?, ?, ?, ?, ?, repeat('a', 64), true, 0, ?, ?, 0, now(), 'RAN')", id, client.getId(), shop.id(),
                        g % 3 == 0 ? "ERROR" : "WARNING", AuditHasher.input(fields), g % 3 == 0 ? 1 : 0, g % 3 == 0 ? 0 : 2);
                for (int f = 0; f < (g % 3 == 0 ? 1 : 2); f++) {
                    jdbc.update("INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, message) VALUES (?, ?, ?, 'listing-rules', ?, ?, "
                            + "'RULE', ?, 'Invented finding')", client.getId(), id, f, "rule_" + f, g % 3 == 0 ? "error" : "warning", f == 0 ? "title" : "bullet_points[" + f + "]");
                }
            }
        }
        return new World(owner, parent, last, client.getId(), template);
    }

    QueryCounter.Counted<MvcResult> page(ConsoleUser user, String path) throws Exception {
        // the first request warms what a process keeps; a budget is for the steady state
        mvc.perform(get(path).with(signedIn(user))).andReturn();
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(user))).andReturn());
        assertThat(counted.result().getResponse().getStatus()).as(path).isEqualTo(200);
        System.out.printf("[query budget] %s %s: %d statements, %d bytes%n", getClass().getSimpleName(), path.replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "{id}"), counted.count(),
                counted.result().getResponse().getContentLength() >= 0 ? counted.result().getResponse().getContentAsString().length() : 0);
        return counted;
    }

    @Test
    void thePageOfAFamilyOf65ChildrenStaysInTheBudgetWhateverTheFindingsAndTheNumberOfChildren() throws Exception {
        World small = world(3, true);
        World big = world(65, false);
        World noisy = world(65, true);
        QueryCounter.Counted<MvcResult> few = page(small.owner(), "/console/workspace/families/" + small.parent());
        QueryCounter.Counted<MvcResult> quiet = page(big.owner(), "/console/workspace/families/" + big.parent());
        QueryCounter.Counted<MvcResult> many = page(noisy.owner(), "/console/workspace/families/" + noisy.parent());
        QueryCounter.Counted<MvcResult> child = QueryCounter.count(() -> mvc.perform(get("/console/workspace/listings/" + noisy.lastChild()).with(signedIn(noisy.owner()))).andReturn());
        for (QueryCounter.Counted<MvcResult> counted : List.of(few, quiet, many)) {
            assertThat(counted.count()).as("statements of the page of a family%n%s", counted.describe()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
        }
        // no N+1: 65 children with findings cost what 3 children with findings cost, give or take the findings' own statement
        assertThat(many.count()).as("the children are read in batches%n%s", many.describe()).isLessThanOrEqualTo(few.count() + 1);
        assertThat(quiet.count()).as("no audit rows is not more statements%n%s", quiet.describe()).isLessThanOrEqualTo(few.count());
        assertThat(many.result().getResponse().getContentAsString()).contains("BIG-P-65").contains("id=\"family-rules-table\"").contains("lg-fam-cell--severe");
        // the address of a child is one statement of the family and a redirect
        assertThat(child.result().getResponse().getStatus()).isEqualTo(302);
        assertThat(child.count()).as("the redirect of a child%n%s", child.describe()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
    }

    @Test
    void theListByFamilyStaysInTheBudgetAndTheChildrenOfAFamilyAreOneStatement() throws Exception {
        World big = world(65, true);
        QueryCounter.Counted<MvcResult> list = page(big.owner(), "/console/workspace?view=family");
        QueryCounter.Counted<MvcResult> byRow = page(big.owner(), "/console/workspace?view=rows");
        QueryCounter.Counted<MvcResult> search = page(big.owner(), "/console/workspace?view=family&q=BIG-P-33");
        QueryCounter.Counted<MvcResult> rows = page(big.owner(), "/console/workspace/families/" + big.parent() + "/rows");
        for (QueryCounter.Counted<MvcResult> counted : List.of(list, byRow, search, rows)) {
            assertThat(counted.count()).as("statements%n%s", counted.describe()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
        }
        // the list by family is a row for the family: its figures cost two statements more than the list by listing, never one for each child
        assertThat(list.count()).as("%s", list.describe()).isLessThanOrEqualTo(byRow.count() + 4);
        assertThat(list.result().getResponse().getContentAsString()).contains("65 children");
        assertThat(search.result().getResponse().getContentAsString()).contains("65 children").contains("BIG-P");
    }
}
