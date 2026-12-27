package com.thanhdatpb.listingguard.api.listingreview;

import static com.thanhdatpb.listingguard.api.ApiTestKeys.HEADER;
import static com.thanhdatpb.listingguard.api.ApiTestKeys.KEY_1;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** No catalog and phrase screening off, the defaults: a review is never "Ổn" and the short screening says it is off (ADR-145). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ListingReviewWithoutCatalogIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void anIncompleteReviewIsNeverOk() throws Exception {
        mvc.perform(post("/api/v1/listing-reviews").header(HEADER, KEY_1).header("Accept-Language", "en").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"marketplace":"ETSY","title":"Handmade linen table runner for a long dining table",
                                 "tags":["linen runner","table decor"],"description":"A soft runner sewn from washed linen, 40 by 180 cm."}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completeness").value("INCOMPLETE"))
                .andExpect(jsonPath("$.level").value("WATCH"))
                .andExpect(jsonPath("$.levelLabel").value("Look at it"))
                .andExpect(jsonPath("$.catalogDate").doesNotExist())
                .andExpect(jsonPath("$.notChecked[?(@.part == 'trademark')]").exists());
    }

    @Test
    void theShortScreeningSaysThatItIsOff() throws Exception {
        mvc.perform(post("/api/v1/phrase-screenings/short").header(HEADER, KEY_1).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phrases\":[{\"text\":\"linen runner\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.completeness").value("INCOMPLETE"))
                .andExpect(jsonPath("$.level").doesNotExist())
                .andExpect(jsonPath("$.message").isNotEmpty());
    }
}
