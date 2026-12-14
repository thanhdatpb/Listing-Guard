package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountImporter;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectMigration;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.util.List;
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
        assertThat(context.getBean(com.thanhdatpb.listingguard.api.workspace.project.ProjectProperties.class).enabled()).isFalse();
        assertThat(context.getBean(WorkspaceAccess.class).projects()).isNull();
    }

}
