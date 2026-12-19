package com.thanhdatpb.listingguard.api.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The contract of {@code /app-api} (ADR-080 §2): what each role is answered, held against a sample file. The values that change by run (the request id, the time,
 * the CSRF token) are replaced before the comparison; the ids are those of the sample client. To take the files again after a deliberate change, run with
 * {@code -Dapp-api.update=true} and put the difference in the pull request: it is what another frontend relies on.
 *
 * <p>It takes a context of its own: the {@code csrf()} helper of another test leaves its token repository, with another header name, on the shared CSRF filter.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class AppApiContractTest extends AppApiTestBase {

    @org.junit.jupiter.api.Test
    void adsRoutesAreAbsentByDefault() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/app-api/ads/accounts/" + ALPHA + "/batches")
                .with(com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn(user("admin"))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }

    private static final Path SAMPLES = Path.of("src/test/resources/app-api/me");
    private static final String MASKED = "<masked>";

    @ParameterizedTest
    @CsvSource({"owner,en", "lead,en", "seller,en", "seller,vi", "reviewer,en", "admin,en", "adminlead,en", "outsider,en"})
    void meAnswersAsTheSampleSays(String who, String language) throws Exception {
        MvcResult result = me(user(who), language);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentType()).startsWith("application/json");
        assertThat(result.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(result.getResponse().getContentAsByteArray().length).as("a screen's JSON stays under 150 KB").isLessThan(150 * 1024);

        JsonNode answer = body(result);
        JsonNode meta = answer.get("meta");
        assertThat(meta.get("requestId").asText()).isNotBlank();
        assertThat(meta.get("generatedAt").asText()).endsWith("+07:00");
        assertThat(answer.at("/data/csrf/token").asText()).isNotBlank();
        ((ObjectNode) meta).put("requestId", MASKED).put("generatedAt", MASKED);
        ((ObjectNode) answer.at("/data/csrf")).put("token", MASKED);

        Path sample = SAMPLES.resolve(who + "-" + language + ".json");
        if (Boolean.getBoolean("app-api.update")) {
            Files.createDirectories(SAMPLES);
            Files.writeString(sample, json.writerWithDefaultPrettyPrinter().writeValueAsString(answer).replace("\r\n", "\n") + "\n", StandardCharsets.UTF_8);
            return;
        }
        assertThat(sample).as("the sample answer").exists();
        assertThat(answer).isEqualTo(json.readTree(Files.readString(sample, StandardCharsets.UTF_8)));
    }
}
