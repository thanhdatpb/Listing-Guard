package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The page "Hồ sơ rule" and the source and level of a finding on the listing page (ADR-067 §7, §8), through the real filters: who may open which project's
 * page (200, 403, 404), a change by form and its end state in the database, a refusal that changes nothing, the menu entry, and both languages. Every client,
 * address and listing is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.workspace.projects.enabled=true", "listing-guard.workspace.rule-profiles.enabled=true"})
class RuleProfileConsoleIntegrationTest extends AuditIntegrationBase {

    private static final String TITLE_LENGTH = RuleCatalog.key("listing-rules", "ETSY", "title_length");

    @Autowired
    MockMvc mvc;
    @Autowired
    ProjectStore projectStore;

    private record Studio(Team team, Project alpha, Project beta, ConsoleUser owner, ConsoleUser leadAlpha, ConsoleUser seller, ConsoleUser admin,
                          SellerAccount alphaShop) {
    }

    private ConsoleUser person(UUID client, String prefix, ConsoleRole role, Project project, ProjectRole projectRole) {
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount(prefix + "-" + UUID.randomUUID() + "@example.test", client, role));
        if (project != null) {
            projectStore.putMember(client, project.id(), account.getId(), projectRole, null);
        }
        return new ConsoleUser(account.getEmail(), client);
    }

    private Studio studio() {
        Team team = team();
        UUID client = team.client().getId();
        Project alpha = projectStore.createProject(client, "Alpha", "ALPHA", null);
        Project beta = projectStore.createProject(client, "Beta", "BETA", null);
        ConsoleUser owner = person(client, "ow", ConsoleRole.OWNER, null, null);
        ConsoleUser lead = person(client, "la", ConsoleRole.MEMBER, alpha, ProjectRole.LEAD);
        ConsoleUser seller = person(client, "sa", ConsoleRole.MEMBER, alpha, ProjectRole.SELLER);
        SellerAccount shop = accounts.create(client, Marketplace.ETSY, "Alpha Shop", null, ExportFormat.XLSM, alpha.id(), null);
        return new Studio(team, alpha, beta, owner, lead, seller, team.admin(), shop);
    }

    private MvcResult run(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn();
    }

    private static MockHttpServletRequestBuilder in(MockHttpServletRequestBuilder request, String language) {
        return request.cookie(new Cookie(ConsoleLocaleResolver.COOKIE, language));
    }

    private static String html(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void aLeadOpensTheProfileOfTheirProjectAndOthersAreRefused() throws Exception {
        Studio s = studio();
        String page = "/console/rule-profile?project=" + s.alpha().id();
        MvcResult lead = run(get(page).with(signedIn(s.leadAlpha())));
        assertThat(lead.getResponse().getStatus()).isEqualTo(200);
        String body = html(lead);
        assertThat(body).contains("rules-table").contains("data-rule=\"" + TITLE_LENGTH + "\"").contains("rules-allow").contains("rules-copy").contains("rules-history");
        String main = body.substring(body.indexOf("<main"));
        assertThat(main).as("a design token, never a color or a style of its own").doesNotContain("style=\"").doesNotContainPattern("#[0-9a-fA-F]{6}\\b");

        assertThat(run(get(page).with(signedIn(s.owner()))).getResponse().getStatus()).as("an OWNER sees every project").isEqualTo(200);
        assertThat(run(get("/console/rule-profile?project=" + s.beta().id()).with(signedIn(s.owner()))).getResponse().getStatus()).isEqualTo(200);
        assertThat(run(get(page).with(signedIn(s.seller()))).getResponse().getStatus()).as("a seller").isEqualTo(403);
        assertThat(run(get(page).with(signedIn(s.admin()))).getResponse().getStatus()).as("an ADMIN who is not in the project").isEqualTo(403);
        assertThat(run(get("/console/rule-profile?project=" + s.beta().id()).with(signedIn(s.leadAlpha()))).getResponse().getStatus())
                .as("a project the lead cannot see").isEqualTo(404);
        assertThat(run(get("/console/rule-profile?project=" + UUID.randomUUID()).with(signedIn(s.leadAlpha()))).getResponse().getStatus()).isEqualTo(404);
        assertThat(run(get("/console/rule-profile?project=not-an-id").with(signedIn(s.leadAlpha()))).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void theMenuShowsTheEntryToThoseWhoManageAProfileOnly() throws Exception {
        Studio s = studio();
        assertThat(html(run(get("/console").with(signedIn(s.leadAlpha()))))).contains("/console/rule-profile");
        assertThat(html(run(get("/console").with(signedIn(s.owner()))))).contains("/console/rule-profile");
        assertThat(html(run(get("/console").with(signedIn(s.seller()))))).doesNotContain("/console/rule-profile");
    }

    @Test
    void aLevelChangedByTheFormEndsInTheDatabaseAndARefusalChangesNothing() throws Exception {
        Studio s = studio();
        UUID client = s.team().client().getId();
        MvcResult changed = run(post("/console/rule-profile/level").with(signedIn(s.leadAlpha())).with(csrf()).param("project", s.alpha().id().toString())
                .param("rule", TITLE_LENGTH).param("level", "WARNING").param("reason", "Alpha writes long titles"));
        assertThat(changed.getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForObject("SELECT level FROM workspace_rule_level WHERE project_id = ? AND rule_key = ?", String.class, s.alpha().id(), TITLE_LENGTH))
                .isEqualTo("WARNING");
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_rule_profile WHERE project_id = ?", Integer.class, s.alpha().id())).isEqualTo(2);
        assertThat(html(run(get("/console/rule-profile?project=" + s.alpha().id()).with(signedIn(s.leadAlpha()))))).contains("Alpha writes long titles");

        // no reason, a locked rule, a level the rule does not allow, a seller, a project the person cannot see: nothing changes
        run(post("/console/rule-profile/level").with(signedIn(s.leadAlpha())).with(csrf()).param("project", s.alpha().id().toString()).param("rule", TITLE_LENGTH)
                .param("level", "OFF").param("reason", " "));
        run(post("/console/rule-profile/level").with(signedIn(s.leadAlpha())).with(csrf()).param("project", s.alpha().id().toString())
                .param("rule", "trademark-risk:ANY:catalog_exact").param("level", "OFF").param("reason", "no"));
        run(post("/console/rule-profile/level").with(signedIn(s.leadAlpha())).with(csrf()).param("project", s.alpha().id().toString())
                .param("rule", RuleCatalog.key("listing-rules", "ETSY", "tag_count")).param("level", "ERROR").param("reason", "block"));
        assertThat(run(post("/console/rule-profile/level").with(signedIn(s.seller())).with(csrf()).param("project", s.alpha().id().toString())
                .param("rule", TITLE_LENGTH).param("level", "OFF").param("reason", "why")).getResponse().getStatus()).isEqualTo(403);
        assertThat(run(post("/console/rule-profile/level").with(signedIn(s.leadAlpha())).with(csrf()).param("project", s.beta().id().toString())
                .param("rule", TITLE_LENGTH).param("level", "OFF").param("reason", "why")).getResponse().getStatus()).isEqualTo(404);
        assertThat(run(post("/console/rule-profile/level").with(signedIn(s.leadAlpha())).param("project", s.alpha().id().toString())
                .param("rule", TITLE_LENGTH).param("level", "OFF").param("reason", "no csrf")).getResponse().getStatus()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_rule_profile WHERE project_id = ?", Integer.class, s.alpha().id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT level FROM workspace_rule_level WHERE project_id = ? AND rule_key = ?", String.class, s.alpha().id(), TITLE_LENGTH))
                .isEqualTo("WARNING");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_rule_level WHERE client_id = ? AND project_id = ?", Long.class, client, s.beta().id()))
                .as("the other project was seeded and not touched").isPositive();
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_rule_profile WHERE project_id = ?", Integer.class, s.beta().id())).isEqualTo(1);
    }

    @Test
    void bothLanguagesSayTheSameThingsAndNoKeyIsShownRaw() throws Exception {
        Studio s = studio();
        String path = "/console/rule-profile?project=" + s.alpha().id();
        String vi = html(run(in(get(path).with(signedIn(s.leadAlpha())), "vi")));
        String en = html(run(in(get(path).with(signedIn(s.leadAlpha())), "en")));
        assertThat(vi).contains("Hồ sơ rule").contains("Mức hiệu lực").contains("Độ dài tiêu đề").contains("Chính sách của sàn").contains("Quy tắc nội bộ");
        assertThat(en).contains("Rule profile").contains("Effective level").contains("Title length").contains("Marketplace policy").contains("Internal rule");
        for (String body : List.of(vi, en)) {
            assertThat(body).doesNotContain("??").doesNotContainPattern("\\?\\?[a-z.]+\\?\\?");
        }
    }

    @Test
    void theListingPageSaysWhereAFindingComesFromAndWhyItsLevelIsNotTheRulesets() throws Exception {
        Studio s = studio();
        String[] tags = new String[15];
        for (int i = 0; i < tags.length; i++) {
            tags[i] = "tagnumber" + (char) ('a' + i);
        }
        Listing listing = insert(s.team(), s.alphaShop(), etsyTemplate(s.team(), s.alphaShop()), "A-9", fields("A short and plain title", "A plain description.", tags), null);
        audit();
        String vi = html(run(in(get("/console/workspace/listings/" + listing.id()).with(signedIn(s.owner())), "vi")));
        assertThat(vi).contains("rule-source").contains("Chính sách của sàn");
        // tag_count is an ERROR of the ruleset with a secondary source: the project's level is a Warning and the page says why
        assertThat(vi).contains("rule-level-note").contains("Nguồn chưa được xác minh nên tối đa là Cảnh báo");
        String en = html(run(in(get("/console/workspace/listings/" + listing.id()).with(signedIn(s.owner())), "en")));
        assertThat(en).contains("Marketplace policy").contains("The source is not verified, so at most a Warning");

        // a reason of the lead replaces the default sentence
        run(post("/console/rule-profile/level").with(signedIn(s.leadAlpha())).with(csrf()).param("project", s.alpha().id().toString())
                .param("rule", RuleCatalog.key("listing-rules", "ETSY", "tag_count")).param("level", "INFO").param("reason", "Only a hint for Alpha"));
        audit();
        String changed = html(run(in(get("/console/workspace/listings/" + listing.id()).with(signedIn(s.owner())), "en")));
        assertThat(changed).contains("Only a hint for Alpha").contains("Ruleset level: Error. Project level: Info");
    }
}
