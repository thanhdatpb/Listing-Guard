package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/** Without {@code listing-guard.workspace.assets.enabled} the pictures of a listing are not there: the page does not show the way in and every path is a 404. */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppListingImagesOffIntegrationTest extends FamilyBase {

    @Autowired
    private ObjectMapper json;

    @Test
    void theWayToThePicturesIsNotShownAndThePathsAreNotFound() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        MockHttpServletResponse page = mvc.perform(get("/app-api/listings/" + etsy.id()).with(signedIn(userOf(w.seller())))).andReturn().getResponse();
        JsonNode body = json.readTree(page.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("data").path("can").path("images").asBoolean()).isFalse();
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(get("/app-api/listings/" + etsy.id() + "/images").with(signedIn(userOf(w.seller())))).andReturn().getResponse().getStatus()).isEqualTo(404);
    }
}
