package com.thanhdatpb.listingguard.api.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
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
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code ScreenAccess} against the pages with only the workspace and the projects on (ADR-080 §1.1.3): no queue, review, boards, variations, audit or rule
 * profile, and members may import. What is switched off must read HIDDEN where its page is not there.
 */
@SpringBootTest(properties = {
        "listing-guard.app.nav.enabled=true",
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.import-roles=ADMIN,MEMBER",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ScreenAccessMinimalParityIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ViewerResolver viewers;
    @Autowired
    ScreenAccess screens;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository accounts;
    @Autowired
    ProjectStore projects;
    @MockitoBean
    JavaMailSender mailSender;

    private ConsoleUser person(UUID client, ConsoleRole role, Project project, ProjectRole member) {
        ConsoleUser user = new ConsoleUser("minimal-" + UUID.randomUUID() + "@example.test", client);
        ConsoleAccount account = accounts.saveAndFlush(new ConsoleAccount(user.email(), client, role));
        if (member != null) {
            projects.putMember(client, project.id(), account.getId(), member, null);
        }
        return user;
    }

    @Test
    void everyScreenAnswersAsItsPageDoesWithThePartsOff() throws Exception {
        Client client = provisioning.createClient("minimal" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        Project alpha = projects.createProject(client.getId(), "Alpha", "ALPHA", null);
        Map<String, ConsoleUser> people = new LinkedHashMap<>();
        people.put("SELLER", person(client.getId(), ConsoleRole.MEMBER, alpha, ProjectRole.SELLER));
        people.put("LEAD", person(client.getId(), ConsoleRole.MEMBER, alpha, ProjectRole.LEAD));
        people.put("REVIEWER", person(client.getId(), ConsoleRole.MEMBER, alpha, ProjectRole.REVIEWER));
        people.put("OWNER", person(client.getId(), ConsoleRole.OWNER, alpha, null));
        people.put("ADMIN", person(client.getId(), ConsoleRole.ADMIN, alpha, null));
        people.put("ADMIN+LEAD", person(client.getId(), ConsoleRole.ADMIN, alpha, ProjectRole.LEAD));
        people.put("NO PROJECT", person(client.getId(), ConsoleRole.MEMBER, alpha, null));
        List<String> different = new ArrayList<>();
        for (var person : people.entrySet()) {
            different.addAll(ScreenParity.mismatches(mvc, viewers, screens, person.getKey(), person.getValue()));
        }
        assertThat(different).isEmpty();
    }
}
