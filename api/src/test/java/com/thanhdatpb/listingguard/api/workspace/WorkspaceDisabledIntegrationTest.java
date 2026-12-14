package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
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
 * With {@code listing-guard.workspace.enabled} left at its default (false) the workspace does not exist (ADR-059): no bean, no menu entry,
 * every path a 404, no table touched, and the pages and the check API that were there before answer as they did. The Console is on, so the
 * only thing that differs from a workspace deployment is the flag.
 */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class WorkspaceDisabledIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ApplicationContext context;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    WorkspaceProperties properties;

    @MockitoBean
    JavaMailSender mailSender;

    private ConsoleUser admin() {
        Client client = provisioning.createClient("wd" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser user = new ConsoleUser("admin-" + UUID.randomUUID() + "@example.test", client.getId());
        console.saveAndFlush(new ConsoleAccount(user.email(), client.getId(), ConsoleRole.ADMIN));
        return user;
    }

    @Test
    void noBeanOfTheWorkspaceExistsAndTheFlagAndTheScopeHaveTheirDefaults() {
        assertThat(properties.enabled()).isFalse();
        assertThat(properties.memberEditScope()).isEqualTo(WorkspaceProperties.EditScope.OWN);
        for (Class<?> type : new Class<?>[] {WorkspaceListings.class, WorkspaceAccounts.class, WorkspaceTemplates.class, ImportStages.class,
                ListingImportService.class, TemplateService.class, WorkspaceAccess.class, StandardTargets.class, EtsyFields.class,
                // ADR-062: the editor, the clone, the history, the status and the conflicts of an import
                ListingContent.class, ListingEditor.class, ListingCloner.class, ListingHistory.class, ListingComparison.class,
                ListingStatusService.class, WorkspaceOverrides.class}) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
    }

}
