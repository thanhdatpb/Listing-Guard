package com.thanhdatpb.listingguard.api.workspace;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountImporter;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectMigration;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The workspace with the projects OFF, which is the default (ADR-066): there is no bean of the projects, no path of theirs (404), no menu entry, no picker,
 * no brand field and no word of them on a page; the tables of V63 stay empty and are never written to, however much the workspace is used; the role OWNER
 * cannot be given and, if a row has it anyway, it is a MEMBER's; and the watchlist of a project is not read. The pages themselves are held byte for byte by the
 * golden files of {@code ConsoleClassic*GoldenTest} (the menu and the home page) and by the whole workspace suite, which runs with the flag off.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.import-max-bytes=64KB",
        "listing-guard.workspace.max-template-bytes=64KB",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB",
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ProjectsDisabledIntegrationTest {

    private static final List<String> TABLES = List.of("workspace_project", "workspace_project_setting", "workspace_brand", "workspace_project_member",
            "workspace_project_watchlist", "workspace_project_watchlist_entry", "workspace_project_pref", "workspace_listing_transfer");

    @Autowired
    MockMvc mvc;
    @Autowired
    ApplicationContext context;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    ConsoleAccountRoles roles;
    @Autowired
    ConsoleAccountImporter importer;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    WatchlistService watchlists;
    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    JavaMailSender mailSender;

    @Test
    void noBeanOfTheProjectsExists() {
        for (Class<?> type : List.of(ProjectAccess.class, ProjectService.class, ProjectStore.class, ProjectMigration.class)) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
        assertThat(context.getBeanNamesForType(com.thanhdatpb.listingguard.api.workspace.project.ProjectDataCommands.class)).isEmpty();
        assertThat(context.getBeanNamesForType(com.thanhdatpb.listingguard.api.console.project.ConsoleProjectController.class)).isEmpty();
        assertThat(context.getBeanNamesForType(com.thanhdatpb.listingguard.api.console.project.ProjectNavAdvice.class)).isEmpty();
        assertThat(context.getBean(com.thanhdatpb.listingguard.api.workspace.project.ProjectProperties.class).enabled()).isFalse();
        assertThat(context.getBean(WorkspaceAccess.class).projects()).isNull();
    }

    @Test
    void thePathsOfTheProjectsAreNotThereAndThePagesHaveNoWordOfThem() throws Exception {
        Client client = provisioning.createClient("pd" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser admin = new ConsoleUser("admin-" + UUID.randomUUID() + "@example.test", client.getId());
        console.saveAndFlush(new ConsoleAccount(admin.email(), client.getId(), ConsoleRole.ADMIN));
        SellerAccount shop = accounts.create(client.getId(), Marketplace.ETSY, "Shop", "Nobrand", ExportFormat.XLSM);

        for (String path : List.of("/console/projects", "/console/projects/" + UUID.randomUUID(), "/console/project-members", "/console/project-brands")) {
            assertThat(mvc.perform(get(path).with(signedIn(admin))).andReturn().getResponse().getStatus()).as(path).isEqualTo(404);
        }
        for (String path : List.of("/console/workspace", "/console/workspace/accounts", "/console/workspace/import", "/console/watchlist", "/console")) {
            String html = mvc.perform(get(path).with(signedIn(admin))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(html).as(path).doesNotContain("project-scope").doesNotContain("/console/project").doesNotContain("lg-i-project").doesNotContain("brandId")
                    .doesNotContain("name=\"project\"");
        }
        // a person is not "in" a project, and nothing was read to know it: the watchlist of a project is the client's own
        assertThat(watchlists.activeFor(client.getId(), UUID.randomUUID())).isEqualTo(watchlists.active(client.getId()));
        // used as before: an account is made with its free-text brand and no project
        mvc.perform(post("/console/workspace/accounts").with(signedIn(admin)).with(csrf()).param("name", "Second").param("marketplace", "AMAZON")
                .param("brand", "Free text").param("exportFormat", "XLSM")).andReturn();
        SellerAccount second = accounts.list(client.getId()).stream().filter(a -> a.name().equals("Second")).findFirst().orElseThrow();
        assertThat(second.brand()).isEqualTo("Free text");
        assertThat(second.projectId()).isNull();
        assertThat(second.brandId()).isNull();
        assertThat(shop.projectId()).isNull();
        for (String table : TABLES) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE client_id = ?", Long.class, client.getId())).as(table).isZero();
        }
    }

    @Test
    void theRoleOwnerCannotBeGivenAndMeansNothingWithoutTheProjects() throws Exception {
        Client client = provisioning.createClient("po" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount person = console.saveAndFlush(new ConsoleAccount("someone-" + UUID.randomUUID() + "@example.test", client.getId(), ConsoleRole.MEMBER));
        assertThat(roles.ownersAllowed()).isFalse();
        assertThatThrownBy(() -> roles.setRole(person.getEmail(), ConsoleRole.OWNER)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("projects.enabled");
        var result = importer.importTable("email,role,client\n" + person.getEmail() + ",OWNER," + client.getName() + "\n", true, false);
        assertThat(result.problems()).containsExactly("line 2: the role 'OWNER' is not ADMIN or MEMBER");
        // a row that has the role anyway is a MEMBER's: it cannot make a seller account
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("owner-" + UUID.randomUUID() + "@example.test", client.getId(), ConsoleRole.OWNER));
        int status = mvc.perform(post("/console/workspace/accounts").with(signedIn(new ConsoleUser(owner.getEmail(), client.getId()))).with(csrf())
                .param("name", "Nope").param("marketplace", "ETSY")).andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(403);
        assertThat(accounts.list(client.getId())).isEmpty();
    }
}
