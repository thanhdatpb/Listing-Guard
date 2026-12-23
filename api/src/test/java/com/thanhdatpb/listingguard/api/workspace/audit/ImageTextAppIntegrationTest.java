package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** ADR-104 in {@code /app-api}: reading a picture again, what the images screen and the listing page say of it. Everything is made up. */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.image-text.per-minute=2"})
class ImageTextAppIntegrationTest extends VariationsBase {

    private static final String FOLDER = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    private ObjectMapper json;
    @Autowired
    private ImageTextReader reader;
    @MockitoBean
    private OcrReader ocr;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return json.readTree(mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data");
    }

    private void upload(ConsoleAccount who, Listing listing, Color color) throws Exception {
        nextRequest();
        mvc.perform(multipart("/app-api/listings/" + listing.id() + "/images")
                .file(new MockMultipartFile("file", "a.png", "image/png", ImageTextFixtures.picture(color)))
                .param("kind", "DESIGN").with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn();
    }

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(post(path).with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    @Test
    void aPictureIsReadAgainAndTheScreensSayWhatWasFound() throws Exception {
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("ZORVEX QUILT"));
        World w = world();
        watch(w.team(), "Zorvex Quilt");
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "IT-4", "Blue mug", "Plain.", "gift");
        upload(w.seller(), listing, Color.RED);
        String images = "/app-api/listings/" + listing.id() + "/images";
        JsonNode unread = data(w.seller(), images);
        assertThat(unread.path("items").get(0).path("text").path("status").asText()).isEqualTo("UNREAD");
        assertThat(unread.path("pending").asBoolean()).isTrue();
        String path = images + "/" + unread.path("items").get(0).path("id").asText() + "/read";

        nextRequest();
        assertThat(mvc.perform(post(path).with(signedIn(userOf(w.seller())))).andReturn().getResponse().getStatus()).as("no token").isEqualTo(403);
        assertThat(read(w.reviewer(), path).getStatus()).as("may not add a picture").isEqualTo(403);
        assertThat(read(w.seller(), path).getStatus()).isEqualTo(200);
        audit();

        JsonNode text = data(w.seller(), images).path("items").get(0).path("text");
        assertThat(text.path("status").asText()).isEqualTo("DONE");
        assertThat(text.path("lines").get(0).path("text").asText()).isEqualTo("ZORVEX QUILT");
        assertThat(text.path("checked").asBoolean()).isTrue();
        assertThat(text.path("findings").size()).isEqualTo(1);
        // ADR-123: what was found has a number, and the same number stands on the line of the picture
        JsonNode marks = data(w.seller(), images).path("items").get(0).path("marks");
        assertThat(text.path("findings").get(0).path("number").asInt()).isEqualTo(1);
        assertThat(marks).hasSize(1);
        assertThat(marks.get(0).path("number").asInt()).isEqualTo(1);
        assertThat(List.of(marks.get(0).path("left").asInt(), marks.get(0).path("top").asInt(), marks.get(0).path("right").asInt(), marks.get(0).path("bottom").asInt()))
                .containsExactly(0, 0, 100, 10);
        assertThat(text.path("unplaced").isNull()).isTrue();
        jdbc.update("UPDATE workspace_listing_asset SET ocr_boxes = NULL WHERE listing_id = ?", listing.id());
        JsonNode old = data(w.seller(), images).path("items").get(0);
        assertThat(old.path("marks")).as("read before its places were kept").isEmpty();
        assertThat(old.path("text").path("findings").get(0).path("number").isNull()).isTrue();
        assertThat(old.path("text").path("unplaced").asText()).isNotBlank();
        assertThat(data(w.reviewer(), images).path("items").get(0).path("text").path("unplaced").isNull()).as("cannot have it read again").isTrue();
        JsonNode panel = data(w.seller(), "/app-api/listings/" + listing.id() + "/findings/" + listing.id());
        assertThat(panel.path("groups").findValuesAsText("image")).contains(unread.path("items").get(0).path("id").asText());

        assertThat(read(w.seller(), path).getStatus()).isEqualTo(200);
        MockHttpServletResponse limited = read(w.seller(), path);
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("Retry-After")).isNotBlank();
    }

    @Test
    void aSecondReadingAtTheSameTimeIsToldToWait() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        when(ocr.state()).thenReturn(SidecarState.READY);
        when(ocr.read(any())).thenAnswer(call -> {
            reading.countDown();
            done.await(30, TimeUnit.SECONDS);
            return ImageTextFixtures.reading();
        });
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "IT-5", "Blue mug", "Plain.", "gift");
        upload(w.seller(), listing, Color.BLUE);
        String images = "/app-api/listings/" + listing.id() + "/images";
        String path = images + "/" + data(w.seller(), images).path("items").get(0).path("id").asText() + "/read";

        CompletableFuture<Boolean> job = CompletableFuture.supplyAsync(reader::readNext);
        try {
            assertThat(reading.await(30, TimeUnit.SECONDS)).isTrue();
            MockHttpServletResponse busy = read(w.seller(), path);
            assertThat(busy.getStatus()).isEqualTo(503);
            assertThat(busy.getHeader("Retry-After")).isEqualTo("5");
        } finally {
            done.countDown();
        }
        assertThat(job.get(30, TimeUnit.SECONDS)).isTrue();
    }
}
