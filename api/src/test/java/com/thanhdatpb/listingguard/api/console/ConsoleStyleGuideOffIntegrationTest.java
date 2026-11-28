package com.thanhdatpb.listingguard.api.console;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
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

/** The style guide with the flag at its default (off): the path is a 404 for everyone, an ADMIN included, so a deployment that never sets the flag has no such page (ADR-065). */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleStyleGuideOffIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository accounts;
    @MockitoBean
    JavaMailSender mailSender;

    @Test
    void withTheFlagOffNobodyFindsThePage() throws Exception {
        Client client = provisioning.createClient("sg" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser admin = new ConsoleUser("off-admin-" + UUID.randomUUID() + "@example.test", client.getId());
        ConsoleUser member = new ConsoleUser("off-member-" + UUID.randomUUID() + "@example.test", client.getId());
        accounts.saveAndFlush(new ConsoleAccount(admin.email(), client.getId(), ConsoleRole.ADMIN));
        accounts.saveAndFlush(new ConsoleAccount(member.email(), client.getId(), ConsoleRole.MEMBER));

        mvc.perform(get("/console/_components").with(signedIn(admin))).andExpect(status().isNotFound());
        mvc.perform(get("/console/_components").with(signedIn(member))).andExpect(status().isNotFound());
    }
}
