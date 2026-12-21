package com.thanhdatpb.listingguard.api.app;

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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

/** The app frame is off unless it is asked for (ADR-080): the workspace console keeps its menu and its titles, no bean of the frame exists, {@code /app-api} is empty. */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class AppNavOffIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ApplicationContext context;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository accounts;
    @MockitoBean
    JavaMailSender mailSender;

    private ConsoleUser admin() {
        Client client = provisioning.createClient("navoff" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        ConsoleUser user = new ConsoleUser("navoff-" + UUID.randomUUID() + "@example.test", client.getId());
        accounts.saveAndFlush(new ConsoleAccount(user.email(), client.getId(), ConsoleRole.ADMIN));
        return user;
    }

    private MvcResult ask(ConsoleUser who, String path) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(get(path).with(signedIn(who))).andReturn();
    }

    @Test
    void theWebSwitchDefaultsOff() throws Exception {
        // sending a signed-in person back to /console looped: /console/ answers 301 to /app (ADR-094)
        ConsoleUser who = admin();
        assertThat(ask(who, "/console/").getResponse().getRedirectedUrl()).isEqualTo("/app");
        MvcResult app = ask(who, "/app/listings");
        assertThat(app.getResponse().getRedirectedUrl()).isNull();
        assertThat(app.getResponse().getForwardedUrl()).isEqualTo("/login/app-off");
        MvcResult off = ask(who, "/login/app-off");
        assertThat(off.getResponse().getStatus()).isEqualTo(503);
        assertThat(off.getResponse().getContentAsString()).contains("The system is paused", "action=\"/logout\"", "name=\"_csrf\"")
                .doesNotContain("LISTING_GUARD");
        // nobody signed in still goes the way of the sign-in
        assertThat(mvc.perform(get("/app")).andReturn().getResponse().getRedirectedUrl()).isEqualTo("/console");
        assertThat(ask(admin(), "/app-api/nav").getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void theAppApiAnswersNobody() throws Exception {
        assertThat(mvc.perform(get("/app-api/me")).andReturn().getResponse().getStatus()).isEqualTo(401);
        MvcResult signedIn = ask(admin(), "/app-api/me");
        assertThat(signedIn.getResponse().getStatus()).isEqualTo(404);
        assertThat(signedIn.getResponse().getContentAsString()).contains("urn:listing-guard:problem:not-found");
    }
}
