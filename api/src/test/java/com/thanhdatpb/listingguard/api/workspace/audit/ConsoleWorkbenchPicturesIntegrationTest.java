package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** ADR-082 §2: the pictures in the Workbench and the reading of their text, over HTTP. The reader is a mock; the listings, the mark and the lines are invented. */
@TestPropertySource(properties = {"listing-guard.workspace.workbench.enabled=true", "listing-guard.workspace.listing-page.enabled=true",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.workbench.ocr-per-minute=2"})
@Import(CountingDataSourceConfig.class)
class ConsoleWorkbenchPicturesIntegrationTest extends AuditIntegrationBase {

    private static final Path FOLDER = folderOf();

    private static Path folderOf() {
        try {
            return Files.createTempDirectory("lg-workbench-pictures");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", FOLDER::toString);
    }

    @Autowired
    MockMvc mvc;
    @MockitoBean
    OcrReader reader;

    private record Shop(Team team, Listing listing) {
    }

    private Shop shop() {
        Team team = team();
        SellerAccount account = etsyShop(team, "Reading");
        watch(team, "Zorvex");
        Listing listing = insert(team, account, etsyTemplate(team, account), "OCR-01", fields("A plain mug", "Plain."), team.adminAccount().getId());
        return new Shop(team, listing);
    }

    private void readerReady() {
        when(reader.state()).thenReturn(SidecarState.READY);
        when(reader.read(any())).thenReturn(new OcrReading(OcrReading.Status.DONE, "mock-ocr",
                List.of(new OcrReading.Line("Zorvex forever", 0.95, 0, 0, 10, 10), new OcrReading.Line("blurry words", 0.3, 0, 20, 10, 30)), false));
    }

    private static byte[] picture(int width) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 20, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private static String ocr(Listing listing) {
        return "/console/workbench/" + listing.id() + "/ocr";
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse add(ConsoleUser user, Listing listing, byte[] bytes) throws Exception {
        return mvc.perform(multipart(ocr(listing)).file(new MockMultipartFile("file", "d.png", "image/png", bytes)).header("HX-Request", "true")
                .with(signedIn(user)).with(csrf())).andReturn().getResponse();
    }

    private MockHttpServletRequestBuilder again(ConsoleUser user, Listing listing, UUID asset) {
        return post(ocr(listing)).param("asset", asset.toString()).header("HX-Request", "true").with(signedIn(user)).with(csrf());
    }

    private UUID asset(Listing listing) {
        return jdbc.queryForObject("SELECT id FROM workspace_listing_asset WHERE listing_id = ? AND deleted_at IS NULL", UUID.class, listing.id());
    }

    @Test
    void aNewPictureIsKeptAndReadAndTheInputsAreNotSentAgain() throws Exception {
        Shop shop = shop();
        ConsoleUser admin = shop.team().admin();
        readerReady();

        MockHttpServletResponse added = add(admin, shop.listing(), picture(40));

        String html = added.getContentAsString(StandardCharsets.UTF_8);
        assertThat(added.getStatus()).as(html).isEqualTo(200);
        assertThat(added.getHeader("X-Workbench-Listing")).isEqualTo(shop.listing().id().toString());
        assertThat(added.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(html).contains("id=\"wb-pictures-box\"", "id=\"wb-ocr\"", "hx-swap-oob=\"true\"", "Zorvex forever", "blurry words", "Not sure", "wb-hit")
                .doesNotContain("id=\"wb-form\"", "id=\"wb-editor\"", "??wb.", "<html");
        UUID id = asset(shop.listing());
        assertThat(jdbc.queryForObject("SELECT ocr_status FROM workspace_listing_asset WHERE id = ?", String.class, id)).isEqualTo("DONE");

        String page = send(get("/console/workbench/" + shop.listing().id()).with(signedIn(admin))).getContentAsString(StandardCharsets.UTF_8);
        assertThat(page).contains("Zorvex forever", "/console/workbench/" + shop.listing().id() + "/picture/" + id, "id=\"wb-pic-add\"")
                .doesNotContain("Not sure", "hx-swap-oob");
        MockHttpServletResponse served = send(get("/console/workbench/" + shop.listing().id() + "/picture/" + id).with(signedIn(admin)));
        assertThat(served.getContentType()).isEqualTo("image/png");
        assertThat(served.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");

        QueryCounter.Counted<MockHttpServletResponse> read = QueryCounter.count(() -> send(again(admin, shop.listing(), id)));
        assertThat(read.result().getStatus()).isEqualTo(200);
        System.out.println("workbench statements: ocr " + read.count());
        assertThat(read.count()).as(read.describe()).isLessThanOrEqualTo(15);
        // the third reading of the minute (the ceiling here is two) waits; the answer is still one the page understands
        MockHttpServletResponse third = send(again(admin, shop.listing(), id));
        assertThat(third.getStatus()).isEqualTo(429);
        assertThat(third.getHeader("Retry-After")).isNotBlank();
        assertThat(third.getHeader("X-Workbench-Listing")).isNotBlank();
        assertThat(third.getContentAsString(StandardCharsets.UTF_8)).contains("id=\"wb-pictures-box\"", "role=\"alert\"");
    }

    @Test
    void withoutASidecarThePictureIsKeptAndNothingIsCalledClean() throws Exception {
        Shop shop = shop();
        when(reader.state()).thenReturn(SidecarState.NOT_ENABLED);

        MockHttpServletResponse added = add(shop.team().admin(), shop.listing(), picture(41));

        assertThat(added.getStatus()).isEqualTo(200);
        assertThat(added.getContentAsString(StandardCharsets.UTF_8)).contains("OCR not enabled", "Not read").doesNotContain("wb-hit", "Read the text<");
        verify(reader, never()).read(any());
        assertThat(jdbc.queryForObject("SELECT ocr_status FROM workspace_listing_asset WHERE listing_id = ?", String.class, shop.listing().id())).isEqualTo("NONE");
    }

    @Test
    void whatMayNotBeDoneIsNotDone() throws Exception {
        Shop shop = shop();
        readerReady();
        add(shop.team().admin(), shop.listing(), picture(42));
        UUID id = asset(shop.listing());
        ConsoleUser stranger = team().admin();
        ConsoleUser member = shop.team().member();

        assertThat(send(again(stranger, shop.listing(), id)).getStatus()).isEqualTo(404);
        assertThat(send(get("/console/workbench/" + shop.listing().id() + "/picture/" + id).with(signedIn(stranger))).getStatus()).isEqualTo(404);
        assertThat(send(again(member, shop.listing(), id)).getStatus()).isEqualTo(403);
        assertThat(add(member, shop.listing(), picture(43)).getStatus()).isEqualTo(403);
        assertThat(send(post(ocr(shop.listing())).param("asset", id.toString()).with(signedIn(shop.team().admin()))).getStatus()).isEqualTo(403);
        MockHttpServletResponse notAPicture = add(shop.team().admin(), shop.listing(), "<svg/>".getBytes(StandardCharsets.UTF_8));
        assertThat(notAPicture.getStatus()).isEqualTo(415);
        assertThat(notAPicture.getContentAsString(StandardCharsets.UTF_8)).contains("role=\"alert\"");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_asset WHERE listing_id = ?", Long.class, shop.listing().id())).isEqualTo(1);
    }
}
