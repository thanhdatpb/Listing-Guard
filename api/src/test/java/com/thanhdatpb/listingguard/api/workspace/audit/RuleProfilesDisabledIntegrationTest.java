package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileStore;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The rule profiles OFF, which is the default (ADR-067 §1), with the projects on: no bean, no path, no menu entry, no table of V64 written, and the audit and the
 * gate are what they were: the same findings at the levels of the ruleset (an ERROR of a secondary source is still an ERROR), the analysis key of the old formula
 * and no profile version on a stored result. The pages themselves are held byte for byte by the golden files of {@code ConsoleClassic*GoldenTest}.
 */
@TestPropertySource(properties = "listing-guard.workspace.projects.enabled=true")
class RuleProfilesDisabledIntegrationTest extends AuditIntegrationBase {

    private static final List<String> TABLES = List.of("workspace_rule_profile", "workspace_rule_level", "workspace_rule_allow", "workspace_rule_event");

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

    @Test
    void noBeanAndNoPathOfTheProfilesExistAndNoTableIsWritten() throws Exception {
        for (Class<?> type : List.of(RuleProfiles.class, RuleProfileService.class, RuleProfileStore.class, RuleCatalog.class,
                com.thanhdatpb.listingguard.api.console.project.ConsoleRuleProfileController.class)) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
        Team team = team();
        UUID client = team.client().getId();
        Project project = projectStore.createProject(client, "Alpha", "ALPHA", null);
        SellerAccount shop = accounts.create(client, com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace.ETSY, "Shop", null,
                com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat.XLSM, project.id(), null);
        assertThat(mvc.perform(get("/console/rule-profile").with(signedIn(team.admin()))).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(post("/console/rule-profile/level").with(signedIn(team.admin())).with(org.springframework.security.test.web.servlet.request
                .SecurityMockMvcRequestPostProcessors.csrf()).param("project", project.id().toString())).andReturn().getResponse().getStatus()).isEqualTo(404);
        for (String path : List.of("/console", "/console/workspace", "/console/projects")) {
            String html = mvc.perform(get(path).with(signedIn(team.admin()))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(html).as(path).doesNotContain("rule-profile");
        }

        // the audit runs as before
        Listing listing = insert(team, shop, etsyTemplate(team, shop), "A-1", fields("A short title", "A plain description.", tags(15)), null);
        audit();
        assertThat(jdbc.queryForList("SELECT level FROM workspace_listing_finding WHERE listing_id = ? AND rule_id = 'tag_count'", String.class, listing.id()))
                .as("an ERROR of a secondary source is still an ERROR without profiles").containsExactly("error");
        assertThat(jdbc.queryForObject("SELECT rule_profile_version FROM workspace_listing_audit WHERE listing_id = ?", Integer.class, listing.id())).isNull();
        for (String table : TABLES) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE client_id = ?", Long.class, client)).as(table).isZero();
        }
        // the analysis key is the one of before: no profile in the context and the old formula for the key
        AuditContexts.Context context = contexts.of(client, "ETSY", project.id());
        assertThat(context.ruleProfile()).isNull();
        AuditContexts.Context old = new AuditContexts.Context(context.marketplace(), context.rulesVersion(), context.trademarkRuleset(), context.catalogVersion(),
                context.watchlistVersion(), context.watchlistRevision(), context.catalogAvailability());
        assertThat(context.key()).isEqualTo(old.key());
        assertThat(context.analysisVersion(Set.of("title"))).isEqualTo(old.analysisVersion(Set.of("title")));
        // the gate is what it was: the ERROR holds the listing back
        assertThat(gate.verdicts(client, List.of(listing.id())).get(listing.id()).blocks()).contains(ListingStatusService.Block.ERROR);
    }

    private String[] tags(int count) {
        String[] tags = new String[count];
        for (int i = 0; i < count; i++) {
            tags[i] = "tagnumber" + (char) ('a' + i);
        }
        return tags;
    }
}
