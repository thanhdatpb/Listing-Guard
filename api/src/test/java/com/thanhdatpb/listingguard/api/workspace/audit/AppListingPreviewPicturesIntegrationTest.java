package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** The pictures of the preview of a listing (ADR-121), with the picture store on: mockups in their order, never a design, and the budget. The pictures are drawn here. */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.listing-preview.enabled=true", "listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.image-text.auto-start=false"})
class AppListingPreviewPicturesIntegrationTest extends FamilyBase {

    private static final String FOLDER = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, Listing listing) throws Exception {
        MockHttpServletResponse response = read(who, "/app-api/listings/" + listing.id() + "/preview");
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private void upload(ConsoleAccount who, Listing listing, String kind, Color color) throws Exception {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(multipart("/app-api/listings/" + listing.id() + "/images")
                .file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)))
                .param("kind", kind).with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void theGalleryIsTheMockupsOfTheRowInTheirOrderAndNeverADesign() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        JsonNode empty = data(w.seller(), set.get(1));
        assertThat(empty.path("pictures")).isEmpty();
        assertThat(empty.path("pictureNote").asText()).contains("MUG-P-01");

        List<Color> colors = List.of(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.PINK, Color.ORANGE);
        upload(w.seller(), set.get(1), "DESIGN", Color.BLACK);
        for (Color color : colors) {
            upload(w.seller(), set.get(1), "MOCKUP", color);
        }
        audit();
        JsonNode page = data(w.seller(), set.get(1));
        assertThat(page.path("pictureNote").isNull()).isTrue();
        assertThat(page.path("pictures")).hasSize(7);
        List<String> kept = new ArrayList<>(jdbc.queryForList("SELECT id::text FROM workspace_listing_asset WHERE listing_id = ? AND kind = 'MOCKUP' ORDER BY position", String.class,
                set.get(1).id()));
        List<String> drawn = new ArrayList<>();
        for (JsonNode picture : page.path("pictures")) {
            drawn.add(picture.path("id").asText());
            assertThat(picture.path("url").asText()).isEqualTo("/app-api/listings/" + set.get(1).id() + "/images/" + picture.path("id").asText() + "/file");
        }
        assertThat(drawn).isEqualTo(kept);
        // what the check says of a picture names it by its number and kind on the pictures tab, where the design is the first
        List<String> named = new ArrayList<>();
        page.path("issues").forEach(issue -> {
            assertThat(issue.path("zone").asText()).isEqualTo("IMAGE");
            assertThat(issue.path("tab").asText()).isEqualTo("IMAGES");
            assertThat(issue.path("marked").asBoolean()).isFalse();
            named.add(issue.path("field").asText());
        });
        assertThat(named).hasSize(8).doesNotHaveDuplicates().allMatch(name -> name.matches(".+ · [1-8] · (Mockup|Design|Thiết kế)"));
        assertThat(named).filteredOn(name -> !name.endsWith("Mockup")).singleElement().asString().contains(" · 1 · ");
        // the address of a picture answers the person who sees the preview and nobody else
        assertThat(read(w.seller(), page.path("pictures").get(0).path("url").asText()).getStatus()).isEqualTo(200);
        assertThat(read(w.outsider(), page.path("pictures").get(0).path("url").asText()).getStatus()).isEqualTo(404);
        // a brother without pictures borrows none
        assertThat(data(w.seller(), set.get(2)).path("pictures")).isEmpty();

        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/listings/" + set.get(1).id() + "/preview").with(signedIn(userOf(w.seller())))).andReturn().getResponse());
        System.out.printf("[query budget] /app-api/listings/{id}/preview, a row with eight pictures: %d statements%n", counted.count());
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
    }
}
