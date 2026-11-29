package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementStore;
import com.thanhdatpb.listingguard.workspace.sheets.SheetFormat;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The template requirements OFF, which is the default (ADR-071 §1), with the projects and their rule profiles on: no bean, no route, no table of V68 written,
 * a template with a definition sheet is stored and read as before, and the audit and the gate are what they were: no finding of the pack, the analysis version of
 * the old formula, no version of requirements on a stored result, and no rule of the template in a project's profile.
 */
@TestPropertySource(properties = {"listing-guard.workspace.projects.enabled=true", "listing-guard.workspace.rule-profiles.enabled=true"})
class TemplateRequirementsDisabledIntegrationTest extends AuditIntegrationBase {

    private static final List<String> TABLES = List.of("workspace_template_requirement_set", "workspace_template_requirement", "workspace_template_requirement_event");

    @Autowired
    MockMvc mvc;
    @Autowired
    ApplicationContext context;
    @Autowired
    ProjectStore projectStore;
    @Autowired
    AuditContexts contexts;
    @Autowired
    ListingStatusService gate;
    @Autowired
    RuleCatalog catalog;

    @Test
    void noBeanNoRouteNoTableAndTheAuditAndTheGateAreWhatTheyWere() throws Exception {
        for (Class<?> type : List.of(TemplateRequirementService.class, TemplateRequirementStore.class,
                com.thanhdatpb.listingguard.api.console.workspace.ConsoleTemplateRequirementsController.class)) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
        Team team = team();
        UUID client = team.client().getId();
        Project project = projectStore.createProject(client, "Alpha", "ALPHA", null);
        SellerAccount shop = accounts.create(client, Marketplace.AMAZON, "Amazon Shop", "Nobrand", ExportFormat.XLSM, project.id(), null);
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("ow-" + UUID.randomUUID() + "@example.test", client, ConsoleRole.OWNER));
        Actor actor = new Actor(owner.getId(), client, owner.getEmail(), false, ConsoleRole.OWNER);

        // a template that has a definition sheet is stored the way it always was, and nothing of V68 is written
        byte[] bytes = TemplateRequirementsIntegrationTest.file(new String[][] {{"item_sku", "Required"}, {"item_type_keyword", "Required"}}, true);
        SheetGrid grid = SheetReader.read(bytes, "Template", SheetLimits.defaults());
        Template template = templateService.createFromFile(actor, shop.id(), TemplateKind.AMAZON_BULK, grid, 3, 4,
                new com.thanhdatpb.listingguard.api.workspace.TemplateService.SourceFile(SheetFormat.XLSX, "synthetic.xlsx", bytes),
                Map.of(0, "sku", 1, "product_type", 2, "title"), Map.of()).template();
        assertThat(mvc.perform(get("/console/workspace/templates/" + template.id() + "/requirements").with(signedIn(team.admin()))).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        assertThat(mvc.perform(post("/console/workspace/templates/" + template.id() + "/requirements/refresh").with(signedIn(team.admin()))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())).andReturn().getResponse().getStatus()).isEqualTo(404);
        String accounts = mvc.perform(get("/console/workspace/accounts").with(signedIn(team.admin()))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(accounts).doesNotContain("/requirements");

        // the profile has no rule of the template
        assertThat(catalog.entries()).noneMatch(entry -> entry.pack().equals("template-requirements"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_rule_level WHERE project_id = ? AND rule_key LIKE 'template-requirements:%'", Long.class, project.id()))
                .isZero();

        // the audit finds nothing from the pack, a required column left empty included
        Map<String, String> data = new LinkedHashMap<>();
        data.put("item_sku", "S-1");
        data.put("feed_product_type", "SHIRT");
        data.put("item_name", "A synthetic shirt");
        ObjectNode fields = mapper.createObjectNode();
        fields.put("title", "A synthetic shirt");
        fields.put("product_type", "SHIRT");
        UUID id = UUID.randomUUID();
        Listing built = new Listing(id, client, shop.id(), template.id(), "S-1", null, ListingRole.STANDALONE, "A synthetic shirt", data, fields, "0".repeat(64), null,
                ListingStatus.DRAFT, ListingSource.IMPORT, null, 0, null, null, null);
        listings.insertAll(client, List.of(new WorkspaceListings.Write(id, built, ChangeKind.IMPORT, team.adminAccount().getId(), 0)));
        audit();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_finding WHERE listing_id = ? AND pack = 'template-requirements'", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT template_requirements_version FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, id)).isNull();
        for (String table : TABLES) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE client_id = ?", Long.class, client)).as(table).isZero();
        }
        // the analysis version is the one of before ADR-071, and the hash of the input is the hash of the standard fields alone
        AuditContexts.Context ctx = contexts.of(client, "AMAZON", project.id());
        Set<String> scope = Set.of("title", "product_type");
        assertThat(jdbc.queryForObject("SELECT analysis_version FROM workspace_listing_audit WHERE listing_id = ?", String.class, id)).isEqualTo(ctx.analysisVersion(scope));
        assertThat(jdbc.queryForObject("SELECT input_hash FROM workspace_listing_audit WHERE listing_id = ?", String.class, id)).isEqualTo(AuditHasher.input(fields));
        assertThat(gate.inputHash(client, built)).isEqualTo(AuditHasher.input(fields));
        assertThat(gate.verdicts(client, List.of(id)).get(id).state()).isNotIn("STALE", "NONE");
    }
}
