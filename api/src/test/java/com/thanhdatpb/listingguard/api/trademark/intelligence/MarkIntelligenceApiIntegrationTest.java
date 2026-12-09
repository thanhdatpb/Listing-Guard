package com.thanhdatpb.listingguard.api.trademark.intelligence;

import static com.thanhdatpb.listingguard.api.ApiTestKeys.HEADER;
import static com.thanhdatpb.listingguard.api.ApiTestKeys.KEY_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.trademark.TrademarkReadyTestConfig;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code GET /api/v1/marks/lookup}, {@code POST /api/v1/marks/screen} and
 * {@code GET /api/v1/data-versions} on a context where the synthetic catalog is READY.
 */
@SpringBootTest(properties = {
        "listing-guard.trademark.mark-intelligence.quota-lookup-units=0",
        "listing-guard.trademark.mark-intelligence.quota-screen-units=0"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TrademarkReadyTestConfig.class})
class MarkIntelligenceApiIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Test
    void dataVersionsIsPublicAndReturnsCatalogVersion() throws Exception {
        mvc.perform(get("/api/v1/data-versions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.catalog").isNotEmpty())
                .andExpect(jsonPath("$.bundle").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.scorer.enabled").value(false));
    }

    @Test
    void lookupReturnsEmptyResultForUnknownMark() throws Exception {
        mvc.perform(get("/api/v1/marks/lookup")
                        .param("text", "NoSuchMark12345")
                        .param("marketplace", "ETSY")
                        .header(HEADER, KEY_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.normalized").value("nosuchmark12345"))
                .andExpect(jsonPath("$.distinctiveness").isEmpty())
                .andExpect(jsonPath("$.disclaimer").value(false))
                .andExpect(jsonPath("$.famousEntities").isEmpty())
                .andExpect(jsonPath("$.serials").isEmpty())
                .andExpect(jsonPath("$.dataVersions.catalog").isNotEmpty());
    }

    @Test
    void lookupNormalizesMark() throws Exception {
        mvc.perform(get("/api/v1/marks/lookup")
                        .param("text", "  DISNEY  PRINCESS  ")
                        .param("marketplace", "ETSY")
                        .header(HEADER, KEY_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.normalized").value("disney princess"));
    }

    @Test
    void screenReturnsClearForUnknownPhrases() throws Exception {
        String body = """
                {
                  "marketplace": "ETSY",
                  "phrases": ["NoSuchMark12345", "also unknown"]
                }
                """;
        mvc.perform(post("/api/v1/marks/screen")
                        .header(HEADER, KEY_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phrases").isArray())
                .andExpect(jsonPath("$.phrases[*].verdict", Matchers.contains("CLEAR", "CLEAR")))
                .andExpect(jsonPath("$.phrases.length()").value(2))
                .andExpect(jsonPath("$.dataVersions.catalog").isNotEmpty());
    }

    @Test
    void dataVersionsRequiresNoApiKey() throws Exception {
        // No X-API-Key header: the public endpoint must still answer 200.
        mvc.perform(get("/api/v1/data-versions"))
                .andExpect(status().isOk());
    }
}
