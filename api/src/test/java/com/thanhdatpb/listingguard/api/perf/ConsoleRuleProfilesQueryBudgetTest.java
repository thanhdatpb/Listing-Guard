package com.thanhdatpb.listingguard.api.perf;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The query budget with the rule profiles on (ADR-067, ADR-065): the list, a listing page and the home page stay in the budget of the projects (the profile of the
 * listing's project is read with a few statements, whatever the listing has), and the page "Hồ sơ rule" sends a fixed number of statements however many findings and
 * verdicts there are (no N+1).
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.rule-profiles.enabled=true",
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
class ConsoleRuleProfilesQueryBudgetTest extends ConsoleQueryBudgetBase {

    /** The page of the profile: a project, its levels, its allowlist and history, the counts of the rules and the people named. */
    static final int PROFILE_PAGE_LIMIT = 20;

    @Autowired
    ClientProvisioning clients;
    @Autowired
    ConsoleAccountRepository people;
    @Autowired
    ProjectStore store;
    @Autowired
    JdbcTemplate db;

    @Override
    int homeLimit() {
        return 32;
    }

    @Test
    void theRuleProfilePageSendsAFixedNumberOfStatements() throws Exception {
        Client client = clients.createClient("rq" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser owner = new ConsoleUser("owner-" + UUID.randomUUID() + "@example.test", client.getId());
        people.saveAndFlush(new ConsoleAccount(owner.email(), client.getId(), ConsoleRole.OWNER));
        Project project = store.createProject(client.getId(), "Alpha", "ALPHA", null);
        String path = "/console/rule-profile?project=" + project.id();
        mvc.perform(get(path).with(signedIn(owner))).andReturn();
        QueryCounter.Counted<MvcResult> small = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(owner))).andReturn());
        assertThat(small.result().getResponse().getStatus()).isEqualTo(200);
        System.out.printf("[query budget] %s %s: %d statements%n", getClass().getSimpleName(), "/console/rule-profile", small.count());

        // a hundred verdicts, a dozen findings of the project and a dozen history lines do not add a statement
        for (int i = 0; i < 100; i++) {
            db.update("INSERT INTO finding_verdict (client_id, account_id, pack_id, check_id, finding_position, marketplace_code, rule_id, source, finding_level, "
                    + "analysis_version, verdict) VALUES (?, (SELECT id FROM account WHERE client_id = ? LIMIT 1), 'listing-rules', ?, 0, 'ETSY', 'tag_length', 'RULE', 'ERROR', 'v', 'CORRECT')",
                    client.getId(), client.getId(), UUID.randomUUID());
        }
        for (int i = 0; i < 12; i++) {
            db.update("INSERT INTO workspace_rule_event (project_id, client_id, kind, rule_key, from_level, to_level, reason, profile_version) VALUES (?, ?, 'LEVEL', "
                    + "'listing-rules:ETSY:tag_length', 'WARNING', 'INFO', 'reason', 2)", project.id(), client.getId());
        }
        QueryCounter.Counted<MvcResult> large = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(owner))).andReturn());
        assertThat(large.count()).as("statements of the profile page%n%s", large.describe()).isLessThanOrEqualTo(PROFILE_PAGE_LIMIT);
        assertThat(large.count()).as("no N+1%n%s", large.describe()).isLessThanOrEqualTo(small.count() + 1);
    }
}
