package com.thanhdatpb.listingguard.api.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * With the console off there is no console security chain, and the other chain of the application permits everything: {@code /app-api} must still be refused
 * there (ADR-080 §1.2.2, risk 6).
 */
@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class AppApiWithoutConsoleIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;

    @Test
    void nothingOfTheAppApiFallsIntoTheOpenChain() throws Exception {
        assertThat(mvc.perform(get("/app-api/me")).andReturn().getResponse().getStatus()).isEqualTo(401);
        String name = "noconsole" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        provisioning.createClient(name);
        String key = provisioning.createKey(name, "boundary").secret();
        assertThat(mvc.perform(get("/app-api/me").header("X-API-Key", key)).andReturn().getResponse().getStatus()).as("even with a key of the API").isEqualTo(403);
    }
}
