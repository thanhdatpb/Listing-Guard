package com.thanhdatpb.listingguard.api.trademark;

import static com.thanhdatpb.listingguard.api.ApiTestKeys.HEADER;
import static com.thanhdatpb.listingguard.api.ApiTestKeys.KEY_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.trademark.AlgorithmVersions;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
        "listing-guard.trademark.scorer.enabled=true",
        "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12d.yaml",
        "listing-guard.phrase-screening.enabled=true"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TrademarkReadyTestConfig.class})
class RiskScorerApiIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    MessageSource messages;

    @Test
    void exposesShadowScoreOnTrademarkChecksListingEditsAndPhraseScreenings() throws Exception {
        String checkPayload = """
                {
                  "marketplace": "ETSY",
                  "product_type": "apparel",
                  "listing": {
                    "title": "Inspired by ZORVEX vintage apparel",
                    "description": "Printed shirt gift",
                    "tags": ["zorvex"]
                  }
                }
                """;
        MvcResult postRes = mvc.perform(post("/api/v1/trademark-checks")
                        .header(HEADER, KEY_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(checkPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riskLevel").value("HIGH"))
                .andExpect(jsonPath("$.dataVersions.scorer").value(AlgorithmVersions.RISK_SCORER_0))
                .andExpect(jsonPath("$.dataVersions.catalog").isNotEmpty())
                .andExpect(jsonPath("$.findings[0].riskScore").isNumber())
                .andExpect(jsonPath("$.findings[0].proposedRiskLevel").isString())
                .andExpect(jsonPath("$.findings[0].reasons").isArray())
                .andExpect(jsonPath("$.findings[0].reasons[0].code").isString())
                .andExpect(jsonPath("$.findings[0].reasons[0].messageKey").isString())
                .andReturn();

        JsonNode created = mapper.readTree(postRes.getResponse().getContentAsString());
        String checkId = created.get("checkId").asText();
        int expectedScore = created.get("findings").get(0).get("riskScore").asInt();
        String expectedReasonKey = created.get("findings").get(0).get("reasons").get(0).get("messageKey").asText();

        assertThat(messages.getMessage(expectedReasonKey, new Object[]{"10"}, Locale.ENGLISH)).isNotBlank();
        assertThat(messages.getMessage(expectedReasonKey, new Object[]{"10"}, Locale.forLanguageTag("vi"))).isNotBlank();

        // GET returns the persisted shadow score and dataVersions identically.
        mvc.perform(get("/api/v1/trademark-checks/{id}", checkId).header(HEADER, KEY_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataVersions.scorer").value(AlgorithmVersions.RISK_SCORER_0))
                .andExpect(jsonPath("$.findings[0].riskScore").value(expectedScore))
                .andExpect(jsonPath("$.findings[0].reasons[0].messageKey").value(expectedReasonKey));

        // Listing edits exposes shadow fields inside before/after/remaining findings.
        String editPayload = """
                {
                  "marketplace": "ETSY",
                  "before": {
                    "title": "Inspired by ZORVEX vintage apparel",
                    "description": "Printed shirt gift",
                    "tags": ["apparel"]
                  },
                  "after": {
                    "title": "Inspired by ZORVEX retro shirt",
                    "description": "Printed shirt gift",
                    "tags": ["apparel"]
                  }
                }
                """;
        mvc.perform(post("/api/v1/listing-edits")
                        .header(HEADER, KEY_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(editPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.before.trademarkRisk.dataVersions.scorer").value(AlgorithmVersions.RISK_SCORER_0))
                .andExpect(jsonPath("$.after.trademarkRisk.findings[0].riskScore").isNumber())
                .andExpect(jsonPath("$.after.trademarkRisk.findings[0].proposedRiskLevel").isString());

        // Phrase screening exposes shadow score, reasons and dataVersions.
        String phrasePayload = """
                {
                  "marketplace": "ETSY",
                  "product_type": "apparel",
                  "phrases": [
                    { "text": "ZORVEX" },
                    { "text": "harmless plain mug" }
                  ]
                }
                """;
        mvc.perform(post("/api/v1/phrase-screenings")
                        .header(HEADER, KEY_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(phrasePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataVersions.scorer").value(AlgorithmVersions.RISK_SCORER_0))
                .andExpect(jsonPath("$.phrases[0].findings[0].riskScore").isNumber())
                .andExpect(jsonPath("$.phrases[0].findings[0].proposedRiskLevel").isString())
                .andExpect(jsonPath("$.phrases[0].findings[0].reasons[0].code").isString());
    }
}
