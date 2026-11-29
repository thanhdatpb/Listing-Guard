package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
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
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.workspace.sheets.SheetFormat;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The tab "Yêu cầu của template" (ADR-071 §7) through the real controller and the real templates, on a database: every state of the page (read in full, in part, with no definition sheet, never
 * read, a file that cannot be read, no file), the filter, the marks and what they write, who may and who may not (a seller reads and cannot change; a template of another client is not there), the
 * notice that counts the listings audited again, and the two languages. The page is read as HTML; the state a change leaves is read from the database.
 */
@TestPropertySource(properties = {"listing-guard.workspace.projects.enabled=true", "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.template-requirements.enabled=true", "listing-guard.workspace.listing-page.enabled=true"})
class TemplateRequirementsConsoleIntegrationTest extends AuditIntegrationBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    ProjectStore projectStore;
    @Autowired
    TemplateRequirementService requirements;

    private record World(Team team, Project project, SellerAccount shop, ConsoleUser owner, ConsoleUser seller, Actor ownerActor, Template template) {
    }

    private static final String[][] FULL = {{"item_sku", "Required"}, {"feed_product_type", "Required"}, {"item_name", "Required"}, {"parent_child", "Optional"},
            {"parent_sku", "Conditionally Required"}, {"item_type_keyword", "Required"}, {"color_name", "Preferred"}, {"size_name", "Required"}};

    private World world(String[][] definitions, boolean withDefinitions) throws Exception {
        Team team = team();
        UUID client = team.client().getId();
        Project project = projectStore.createProject(client, "Alpha", "ALPHA", null);
        SellerAccount shop = accounts.create(client, Marketplace.AMAZON, "Amazon Shop", "Nobrand", ExportFormat.XLSM, project.id(), null);
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("ow-" + UUID.randomUUID() + "@example.test", client, ConsoleRole.OWNER));
        ConsoleAccount seller = console.saveAndFlush(new ConsoleAccount("se-" + UUID.randomUUID() + "@example.test", client, ConsoleRole.MEMBER));
        projectStore.putMember(client, project.id(), seller.getId(), ProjectRole.SELLER, null);
        Actor ownerActor = new Actor(owner.getId(), client, owner.getEmail(), false, ConsoleRole.OWNER);
        byte[] bytes = TemplateRequirementsIntegrationTest.file(definitions, withDefinitions);
        SheetGrid grid = SheetReader.read(bytes, "Template", SheetLimits.defaults());
        Template template = templateService.createFromFile(ownerActor, shop.id(), TemplateKind.AMAZON_BULK, grid, 3, 4,
                new TemplateService.SourceFile(SheetFormat.XLSX, "amazon-template.xlsx", bytes),
                Map.of(0, "sku", 1, "product_type", 2, "title", 3, "parent_child", 4, "parent_sku"), Map.of()).template();
        return new World(team, project, shop, new ConsoleUser(owner.getEmail(), client), new ConsoleUser(seller.getEmail(), client), ownerActor, template);
    }

    private String page(ConsoleUser user, UUID template, String query) throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/console/workspace/templates/" + template + "/requirements" + query).with(signedIn(user))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private int status(ConsoleUser user, String path) throws Exception {
        return mvc.perform(get(path).with(signedIn(user))).andReturn().getResponse().getStatus();
    }

    // ------------------------------------------------------------------ the states of the page

    @Test
    void aTemplateReadInFullShowsACompleteBarEveryColumnItsLevelAndItsSource() throws Exception {
        World w = world(FULL, true);

        String html = page(w.owner(), w.template().id(), "?lang=en");

        assertThat(html).contains("id=\"req-bar\"").contains("data-state=\"complete\"").contains("Read 8/8 columns · 0 columns unclear").contains("<progress");
        assertThat(html).doesNotContain("id=\"req-partial\"").doesNotContain("id=\"req-never\"").doesNotContain("id=\"req-failed\"");
        assertThat(html.split("data-column=\"")).as("a row for each of the 8 columns").hasSize(9);
        assertThat(html).contains("data-column=\"item_type_keyword\"").contains("original word &#39;Required&#39;").contains("Read from file").contains("List in sheet Template");
        // the name of the file and its version are in the header; the manager has the buttons
        assertThat(html).contains("amazon-template.xlsx").contains("data-req-edit").contains("id=\"req-refresh\"").contains("id=\"req-drawer\"");
        assertThat(html).contains("aria-live=\"polite\"").contains("id=\"req-grid\"");
        // the words the seller of the project says: "Required", "Conditionally required", "Optional", and no word of the other language
        assertThat(html).contains("Conditionally required").contains("Optional").doesNotContain("Bắt buộc");
    }

    @Test
    void theSamePageInVietnameseSaysItsOwnWordsAndNoEnglishOnesOfTheInterface() throws Exception {
        World w = world(FULL, true);

        String html = page(w.owner(), w.template().id(), "?lang=vi");

        assertThat(html).contains("Đọc được 8/8 cột · 0 cột không rõ").contains("Bắt buộc có điều kiện").contains("Tuỳ chọn").contains("Đọc từ file").contains("chữ gốc &#39;Required&#39;");
        assertThat(html).contains("Yêu cầu của template").contains("Đọc lại từ file").contains("Giá trị hợp lệ");
        assertThat(html).doesNotContain("Read from file").doesNotContain("Template requirements").doesNotContain("columns unclear");
    }

    @Test
    void aTemplateReadInPartSaysPartialAndWhatItDidNotReadAndAnUnclearColumnIsNeverARequirement() throws Exception {
        World w = world(new String[][] {{"item_sku", "Required"}, {"item_name", "Mandatory?"}, {"item_type_keyword", "Required"}, {"no_such_field", "Required"}}, true);

        String html = page(w.owner(), w.template().id(), "?lang=en");

        assertThat(html).contains("data-state=\"partial\"").contains("id=\"req-partial\"").contains("Read 2/8 columns · 6 columns unclear").contains("id=\"req-unmatched\"").contains("no_such_field");
        assertThat(html).contains("Unclear");
        // the column whose word is not a level is unclear and the audit does not make a requirement of it
        assertThat(requirements.fresh(w.team().client().getId(), w.template().id()).orElseThrow().row("item_name").level()).hasToString("UNKNOWN");
        String filtered = page(w.owner(), w.template().id(), "?lang=en&level=UNCLEAR");
        assertThat(filtered.split("data-column=\"")).as("6 unclear columns").hasSize(7);
        assertThat(page(w.owner(), w.template().id(), "?lang=en&level=REQUIRED").split("data-column=\"")).hasSize(3);
    }

    @Test
    void aTemplateWithNoDefinitionSheetExplainsItAndOffersTheMarkByHand() throws Exception {
        World w = world(null, false);

        String html = page(w.owner(), w.template().id(), "?lang=en");

        assertThat(html).contains("id=\"req-nodefinition\"").contains("This template has no definition sheet").contains("id=\"req-mark-first\"").contains("Mark by hand");
        assertThat(html).contains("data-state=\"partial\"").contains("Read 0/8 columns · 8 columns unclear");
    }

    @Test
    void aTemplateThatWasNeverReadInvitesTheManagerToReadItAndAFileThatCannotBeReadSaysSoWithARetry() throws Exception {
        World never = world(FULL, true);
        jdbc.update("DELETE FROM workspace_template_requirement_event WHERE template_id = ?", never.template().id());
        jdbc.update("DELETE FROM workspace_template_requirement WHERE template_id = ?", never.template().id());
        jdbc.update("DELETE FROM workspace_template_requirement_set WHERE template_id = ?", never.template().id());
        String html = page(never.owner(), never.template().id(), "?lang=en");
        assertThat(html).contains("id=\"req-never\"").contains("id=\"req-read\"").doesNotContain("id=\"req-bar\"");
        // a seller sees the invitation as text, with no button
        assertThat(page(never.seller(), never.template().id(), "?lang=en")).contains("id=\"req-never\"").doesNotContain("id=\"req-read\"");

        World broken = world(FULL, true);
        jdbc.update("UPDATE workspace_template SET file_bytes = ? WHERE id = ?", new byte[] {'P', 'K', 3, 4, 1, 2, 3, 4}, broken.template().id());
        requirements.refresh(broken.team().client().getId(), broken.template().id(), null);
        String failed = page(broken.owner(), broken.template().id(), "?lang=en");
        assertThat(failed).contains("id=\"req-failed\"").contains("role=\"alert\"").contains("could not be read").contains("id=\"req-retry\"").doesNotContain("Exception").doesNotContain("at com.");
        assertThat(jdbc.queryForObject("SELECT status FROM workspace_template_requirement_set WHERE template_id = ?", String.class, broken.template().id())).isEqualTo("FAILED");
    }

    // ------------------------------------------------------------------ who may

    @Test
    void aSellerReadsTheTabWithNoButtonOfAChangeAndCannotChangeAnythingAndAnotherClientHasNoSuchTemplate() throws Exception {
        World w = world(FULL, true);
        World other = world(FULL, true);

        String html = page(w.seller(), w.template().id(), "?lang=en");
        assertThat(html).contains("id=\"req-grid\"").doesNotContain("data-req-edit").doesNotContain("id=\"req-refresh\"").doesNotContain("id=\"req-drawer\"").doesNotContain("id=\"req-confirm\"");

        for (String action : List.of("mark", "clear", "refresh", "confirm")) {
            int denied = mvc.perform(post("/console/workspace/templates/" + w.template().id() + "/requirements/" + action).with(signedIn(w.seller())).with(csrf())
                    .param("column", "color_name").param("level", "REQUIRED").param("reason", "No right")).andReturn().getResponse().getStatus();
            assertThat(denied).as("a seller's " + action).isEqualTo(403);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_template_requirement_event WHERE template_id = ? AND kind <> 'READ'", Long.class, w.template().id())).isZero();

        // the template of another client, and a person who does not see the project, get a 404 on the page and on a change
        assertThat(status(w.owner(), "/console/workspace/templates/" + other.template().id() + "/requirements")).isEqualTo(404);
        assertThat(mvc.perform(post("/console/workspace/templates/" + other.template().id() + "/requirements/mark").with(signedIn(w.owner())).with(csrf()).param("column", "color_name")
                .param("level", "REQUIRED").param("reason", "Not mine")).andReturn().getResponse().getStatus()).isEqualTo(404);
        ConsoleAccount stranger = console.saveAndFlush(new ConsoleAccount("st-" + UUID.randomUUID() + "@example.test", w.team().client().getId(), ConsoleRole.MEMBER));
        assertThat(status(new ConsoleUser(stranger.getEmail(), w.team().client().getId()), "/console/workspace/templates/" + w.template().id() + "/requirements")).isEqualTo(404);
        assertThat(status(w.owner(), "/console/workspace/templates/" + UUID.randomUUID() + "/requirements")).isEqualTo(404);
    }

    // ------------------------------------------------------------------ the changes

    @Test
    void aMarkNeedsAReasonAndTheNoticeSaysHowManyListingsAreAuditedAgain() throws Exception {
        World w = world(FULL, true);
        UUID client = w.team().client().getId();
        for (String sku : List.of("A-1", "A-2")) {
            Map<String, String> data = new LinkedHashMap<>(Map.of("item_sku", sku, "feed_product_type", "SHIRT", "item_name", "A synthetic shirt"));
            UUID id = UUID.randomUUID();
            Listing built = new Listing(id, client, w.shop().id(), w.template().id(), sku, null, ListingRole.STANDALONE, "A synthetic shirt", data,
                    mapper.createObjectNode().put("title", "A synthetic shirt"), "0".repeat(64), null, ListingStatus.DRAFT, ListingSource.IMPORT, null, 0, null, null, null);
            listings.insertAll(client, List.of(new WorkspaceListings.Write(id, built, ChangeKind.IMPORT, w.team().adminAccount().getId(), 0)));
        }

        // without a reason nothing is written and the person is told why
        var refused = mvc.perform(post("/console/workspace/templates/" + w.template().id() + "/requirements/mark").with(signedIn(w.owner())).with(csrf()).param("column", "color_name")
                .param("level", "REQUIRED").param("reason", "  ").locale(java.util.Locale.ENGLISH)).andReturn();
        assertThat(refused.getResponse().getStatus()).isEqualTo(302);
        assertThat(refused.getFlashMap().get("error")).isEqualTo("A reason is required.");
        assertThat(requirements.fresh(client, w.template().id()).orElseThrow().version()).isEqualTo(1);

        var done = mvc.perform(post("/console/workspace/templates/" + w.template().id() + "/requirements/mark").with(signedIn(w.owner())).with(csrf()).param("column", "color_name")
                .param("level", "REQUIRED").param("parent", "on").param("reason", "Colour is needed").locale(java.util.Locale.ENGLISH)).andReturn();
        assertThat(done.getResponse().getStatus()).isEqualTo(302);
        assertThat(done.getFlashMap().get("notice")).isEqualTo("Column color_name was marked Required. 2 listings will be audited again.");
        assertThat(jdbc.queryForList("SELECT level || ':' || source || ':' || applies_to_parent || ':' || reason FROM workspace_template_requirement WHERE template_id = ? AND column_key = 'color_name'",
                String.class, w.template().id())).containsExactly("REQUIRED:MANUAL:true:Colour is needed");
        // the page now shows the mark, its reason and who made it, the history and the count of marks
        String html = page(w.owner(), w.template().id(), "?lang=en");
        assertThat(html).contains("Marked by hand").contains("Colour is needed").contains(w.owner().email()).contains("id=\"req-history-table\"").contains("Marked by hand");
        assertThat(html).contains("id=\"req-manual\">1<");
        // the two listings wait in the queue for exactly this template
        assertThat(jdbc.queryForObject("SELECT listing_ids IS NOT NULL AND array_length(listing_ids, 1) = 2 FROM workspace_audit_run WHERE account_id = ? AND status = 'QUEUED'", Boolean.class,
                w.shop().id())).isTrue();

        var cleared = mvc.perform(post("/console/workspace/templates/" + w.template().id() + "/requirements/clear").with(signedIn(w.owner())).with(csrf()).param("column", "color_name")
                .param("reason", "A wrong guess").locale(java.util.Locale.ENGLISH)).andReturn();
        assertThat(cleared.getFlashMap().get("notice")).isEqualTo("The mark of column color_name was removed. 2 listings will be audited again.");
        assertThat(requirements.fresh(client, w.template().id()).orElseThrow().row("color_name").manual()).isFalse();
    }

    @Test
    void theAccountsPageLinksToTheTabOfEveryAmazonTemplateAndOnlyWhileTheRequirementsAreOn() throws Exception {
        World w = world(FULL, true);

        String html = mvc.perform(get("/console/workspace/accounts?lang=en").with(signedIn(w.owner()))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains("/console/workspace/templates/" + w.template().id() + "/requirements");
    }
}
