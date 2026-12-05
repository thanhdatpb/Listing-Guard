package com.thanhdatpb.listingguard.api.perf;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.AppNavAdvice;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The app frame costs no page anything (ADR-080 §2, ADR-065): on the same data, the home page, the list and a listing page send no more SQL statements and are no
 * larger with the new menu than with the menu before. "Before" is the same context with the advice of the frame answering as if the flag were off.
 */
@SpringBootTest(properties = {
        "listing-guard.app.nav.enabled=true",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.listing-page.enabled=true",
        "listing-guard.workspace.families.enabled=true",
        "listing-guard.workspace.families.variations.enabled=true",
        "listing-guard.workspace.queue.enabled=true",
        "listing-guard.workspace.dashboards.enabled=true",
        "listing-guard.workspace.dashboards.auto-refresh=false",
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
class ConsoleAppNavBudgetTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository accounts;
    @Autowired
    ProjectStore projects;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    WorkspaceAccounts sellerAccounts;
    @Autowired
    WorkspaceAccess access;
    @Autowired
    ListingEditor editor;
    @MockitoBean
    JavaMailSender mailSender;
    @MockitoSpyBean
    AppNavAdvice frame;

    private record Measure(int status, int statements, int bytes, String trace) {
    }

    private ConsoleUser person(UUID client, ConsoleRole role) {
        ConsoleUser user = new ConsoleUser("frame-" + UUID.randomUUID() + "@example.test", client);
        accounts.saveAndFlush(new ConsoleAccount(user.email(), client, role));
        return user;
    }

    private UUID idOf(ConsoleUser user) {
        return accounts.findByEmail(user.email()).orElseThrow().getId();
    }

    private MvcResult ask(ConsoleUser user, String path) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(get(path).with(signedIn(user))).andReturn();
    }

    private UUID etsyListing(ConsoleUser owner, UUID project) {
        UUID shop = sellerAccounts.create(owner.clientId(), Marketplace.ETSY, "Frame Shop", null, ExportFormat.XLSM, project, null).id();
        Map<String, String> typed = new LinkedHashMap<>();
        typed.put("sku", "FRAME-1");
        typed.put("title", "Synthetic frame mug");
        typed.put("description", "Synthetic text");
        typed.put("tags", "mug");
        typed.put("price", "19.99");
        typed.put("quantity", "5");
        typed.put("category", "Mugs");
        typed.put("who_made", "i_did");
        typed.put("when_made", "made_to_order");
        RequestContextHolder.resetRequestAttributes();
        return editor.create(access.actor(owner).orElseThrow(), shop, typed).id();
    }

    private Measure measure(ConsoleUser user, String path) throws Exception {
        ask(user, path);
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> ask(user, path));
        return new Measure(counted.result().getResponse().getStatus(), counted.count(), counted.result().getResponse().getContentAsByteArray().length,
                counted.describe());
    }

    private void before() throws Exception {
        doReturn(null).when(frame).appMenu(any(), any());
        doReturn(false).when(frame).appShell();
    }

    @Test
    void theNewMenuAddsNoStatementAndNoWeight() throws Exception {
        Client client = provisioning.createClient("frame" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        ConsoleUser owner = person(client.getId(), ConsoleRole.OWNER);
        ConsoleUser admin = person(client.getId(), ConsoleRole.ADMIN);
        ConsoleUser lead = person(client.getId(), ConsoleRole.MEMBER);
        ConsoleUser seller = person(client.getId(), ConsoleRole.MEMBER);
        WorkspacePerfFixture.seed(jdbc, client.getId(), 2, 400);
        // the first page of the client moves its accounts into its first project
        ask(owner, "/console/workspace");
        UUID project = jdbc.queryForObject("SELECT id FROM workspace_project WHERE client_id = ? ORDER BY created_at LIMIT 1", UUID.class, client.getId());
        projects.putMember(client.getId(), project, idOf(lead), ProjectRole.LEAD, null);
        projects.putMember(client.getId(), project, idOf(seller), ProjectRole.SELLER, null);
        UUID set = jdbc.queryForObject("SELECT id FROM workspace_listing WHERE client_id = ? AND role = 'PARENT' ORDER BY sku LIMIT 1", UUID.class, client.getId());
        UUID listing = etsyListing(owner, project);

        Map<String, ConsoleUser> people = new LinkedHashMap<>();
        people.put("OWNER", owner);
        people.put("LEAD", lead);
        people.put("SELLER", seller);
        people.put("ADMIN", admin);
        Map<String, String> pages = new LinkedHashMap<>();
        pages.put("home", "/console?view=home");
        pages.put("list", "/console/workspace");
        pages.put("set", "/console/workspace/families/" + set);
        pages.put("listing", "/console/workspace/listings/" + listing);

        List<String> worse = new ArrayList<>();
        for (var who : people.entrySet()) {
            for (var page : pages.entrySet()) {
                before();
                Measure old = measure(who.getValue(), page.getValue());
                reset(frame);
                Measure now = measure(who.getValue(), page.getValue());
                System.out.printf("[app nav budget] %-6s %-6s status %d/%d statements %d -> %d, bytes %d -> %d%n", who.getKey(), page.getKey(), old.status(),
                        now.status(), old.statements(), now.statements(), old.bytes(), now.bytes());
                assertThat(old.status()).as(who.getKey() + " " + page.getKey()).isEqualTo(200);
                assertThat(now.status()).as(who.getKey() + " " + page.getKey()).isEqualTo(200);
                if (now.statements() > old.statements()) {
                    worse.add(who.getKey() + " " + page.getKey() + " statements " + old.statements() + " -> " + now.statements() + "\n" + now.trace());
                }
                if (now.bytes() > old.bytes()) {
                    worse.add(who.getKey() + " " + page.getKey() + " bytes " + old.bytes() + " -> " + now.bytes());
                }
            }
            Measure me = measure(who.getValue(), "/app-api/me");
            System.out.printf("[app nav budget] %-6s /app-api/me statements %d, bytes %d%n", who.getKey(), me.statements(), me.bytes());
            assertThat(me.statements()).as("statements of /app-api/me%n%s", me.trace()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
        }
        assertThat(worse).isEmpty();
    }
}
