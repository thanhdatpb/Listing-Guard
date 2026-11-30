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
 * The query budget of what ADR-070 adds (ADR-065): the screen of changes not exported yet, the export dialog and the page of a family with children added, changed and stopped
 * since the export, for a set of 65 children, at most {@value ConsoleQueryBudgetBase#BUDGET} statements, and the number does not grow with the number of children that changed.
 * A failure prints every statement.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.listing-page.enabled=true",
        "listing-guard.workspace.families.enabled=true",
        "listing-guard.workspace.families.variations.enabled=true",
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
class ConsoleVariationsQueryBudgetTest {

    /**
     * The page of a set with the variations on: the 14 statements of ADR-069 plus the marks of the members (one statement, which also answers "needs to be exported
     * again"). The SKU patterns of the project and the code of the brand come with the grants of the request (ADR-072), so the page is in the budget of the others, with
     * patterns or without them.
     */
    private static final int SET_PAGE_BUDGET = ConsoleQueryBudgetBase.BUDGET;
    /** The export dialog: the set, its account, the marks, the audits, the gate and the template, read once for the plan (the planning is done once, not once for each scope), and, since these projects ask for a review (ADR-072), one for what was approved. */
    private static final int DIALOG_BUDGET = 18;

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

    private record World(ConsoleUser owner, UUID parent, UUID lastChild) {
    }

    /** A family of a parent and {@code children} children in an Amazon account, written the way the seed of the performance data writes it. */
    private World world(int children, boolean audited) throws Exception {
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
        return new World(owner, parent, last);
    }

    private QueryCounter.Counted<MvcResult> page(ConsoleUser user, String path) throws Exception {
        // the first request warms what a process keeps; a budget is for the steady state
        mvc.perform(get(path).with(signedIn(user))).andReturn();
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(user))).andReturn());
        assertThat(counted.result().getResponse().getStatus()).as(path).isEqualTo(200);
        System.out.printf("[query budget] %s %s: %d statements, %d bytes%n", getClass().getSimpleName(), path.replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "{id}"), counted.count(),
                counted.result().getResponse().getContentLength() >= 0 ? counted.result().getResponse().getContentAsString().length() : 0);
        return counted;
    }

    /** The set was exported whole; since then {@code changed} children changed, 5 were added and 3 stopped (what the seed of the performance data does with --exported). */
    private void exported(World world, int changed) {
        jdbc.update("UPDATE workspace_listing SET status = 'EXPORTED', exported_at = now() - interval '2 days', exported_hash = content_hash WHERE client_id = (SELECT client_id FROM workspace_listing WHERE id = ?)",
                world.parent());
        List<UUID> ids = jdbc.queryForList("SELECT id FROM workspace_listing WHERE client_id = (SELECT client_id FROM workspace_listing WHERE id = ?) AND role = 'CHILD' ORDER BY sku", UUID.class, world.parent());
        for (int i = 0; i < changed; i++) {
            jdbc.update("UPDATE workspace_listing SET exported_hash = repeat('9', 64) WHERE id = ?", ids.get(i));
        }
        for (int i = changed; i < changed + 5; i++) {
            jdbc.update("UPDATE workspace_listing SET exported_hash = NULL, exported_at = NULL, added_at = now() - interval '1 hour' WHERE id = ?", ids.get(i));
        }
        for (int i = changed + 5; i < changed + 8; i++) {
            jdbc.update("UPDATE workspace_listing SET discontinued_at = now() - interval '1 hour' WHERE id = ?", ids.get(i));
        }
    }

    /** Gives the project of the listing's account these SKU patterns, as its settings page stores them. */
    private void patterns(UUID listing, String parentPattern, String childPattern) {
        for (String[] setting : new String[][] {{"sku.parent-pattern", parentPattern}, {"sku.child-pattern", childPattern}}) {
            jdbc.update("INSERT INTO workspace_project_setting (client_id, project_id, setting_key, value_type, setting_value, updated_at) SELECT l.client_id, a.project_id, ?, "
                    + "'STRING', ?, now() FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id WHERE l.id = ?", setting[0], setting[1], listing);
        }
    }

    @Test
    void theScreenOfChangesTheDialogAndThePageOfASetStayInTheBudgetWhateverHowManyChanged() throws Exception {
        World few = world(65, true);
        exported(few, 1);
        World many = world(65, true);
        exported(many, 40);
        // a project with SKU patterns: every row is asked whether the pattern could have made its SKU, and that costs no statement for each row
        patterns(many.parent(), "{BRAND}{MM}{YY}{SEQ:2}", "{PARENT}N{CHILD}");
        for (World w : List.of(few, many)) {
            QueryCounter.Counted<MvcResult> changes = page(w.owner(), "/console/workspace/changes");
            QueryCounter.Counted<MvcResult> dialog = page(w.owner(), "/console/workspace/families/export?member=" + w.parent());
            QueryCounter.Counted<MvcResult> family = page(w.owner(), "/console/workspace/families/" + w.parent());
            assertThat(changes.count()).as("the screen of changes%n%s", changes.describe()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
            assertThat(family.count()).as("the page of a set%n%s", family.describe()).isLessThanOrEqualTo(SET_PAGE_BUDGET);
            assertThat(dialog.count()).as("the export dialog%n%s", dialog.describe()).isLessThanOrEqualTo(DIALOG_BUDGET);
            assertThat(changes.result().getResponse().getContentAsString()).contains("id=\"changes-table\"").contains("BIG-P");
            assertThat(dialog.result().getResponse().getContentAsString()).contains("BIG-P-");
        }
        // no N+1: 40 changed children cost what 1 changed child costs, give or take a statement
        assertThat(page(many.owner(), "/console/workspace/changes").count()).isLessThanOrEqualTo(page(few.owner(), "/console/workspace/changes").count() + 1);
    }
}
