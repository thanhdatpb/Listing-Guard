package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** ADR-081 §1.4: the page of the pictures of a listing, over HTTP. The listings and the pictures are invented. */
@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.assets.max-per-listing=2"})
class ConsoleListingAssetIntegrationTest extends AuditIntegrationBase {

    private static final Path FOLDER = folderOf();

    private static Path folderOf() {
        try {
            return Files.createTempDirectory("lg-asset-page");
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

    private record Shop(Team team, Listing listing) {
    }

    private Shop shop() {
        Team team = team();
        SellerAccount account = etsyShop(team, "Pictures");
        Listing listing = insert(team, account, etsyTemplate(team, account), "PIC-01", fields("A plain mug", "Plain."), team.adminAccount().getId());
        return new Shop(team, listing);
    }

    private static byte[] picture(String format, int width) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 20, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }

    private static String base(Listing listing) {
        return "/console/workspace/listings/" + listing.id() + "/assets";
    }

    private MockHttpServletResponse upload(ConsoleUser user, Listing listing, byte[] bytes) throws Exception {
        return mvc.perform(multipart(base(listing)).file(new MockMultipartFile("file", "../../evil-name.php", "text/html", bytes)).param("kind", "DESIGN")
                .with(signedIn(user)).with(csrf())).andReturn().getResponse();
    }

    private MockHttpServletResponse read(ConsoleUser user, String path) throws Exception {
        return mvc.perform(get(path).with(signedIn(user))).andReturn().getResponse();
    }

    private long rows(Listing listing) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_asset WHERE listing_id = ? AND deleted_at IS NULL", Long.class, listing.id());
    }

    @Test
    void aPictureIsAddedSeenServedAndRemoved() throws Exception {
        Shop shop = shop();
        ConsoleUser admin = shop.team().admin();
        byte[] png = picture("png", 40);

        // the name the browser sent is hostile and the declared type is wrong: neither is read
        assertThat(upload(admin, shop.listing(), png).getRedirectedUrl()).isEqualTo(base(shop.listing()));
        UUID id = jdbc.queryForObject("SELECT id FROM workspace_listing_asset WHERE listing_id = ?", UUID.class, shop.listing().id());

        MockHttpServletResponse page = read(admin, base(shop.listing()));
        assertThat(page.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(page.getContentAsString(StandardCharsets.UTF_8)).contains("asset-" + id, "image/png", "40 x 20", "asset-upload").doesNotContain("evil", "??workspace");
        MockHttpServletResponse served = read(admin, base(shop.listing()) + "/" + id + "/file");
        assertThat(served.getContentAsByteArray()).isEqualTo(png);
        assertThat(served.getContentType()).isEqualTo("image/png");
        assertThat(served.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(served.getHeader("Content-Security-Policy")).contains("sandbox");

        assertThat(mvc.perform(post(base(shop.listing()) + "/" + id + "/delete").with(signedIn(admin)).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(302);
        assertThat(rows(shop.listing())).isZero();
        assertThat(read(admin, base(shop.listing()) + "/" + id + "/file").getStatus()).isEqualTo(404);
        assertThat(read(admin, base(shop.listing())).getContentAsString(StandardCharsets.UTF_8)).contains("asset-empty");
    }

    @Test
    void whatIsNotAnAcceptedPictureIsRefusedAndNothingIsKept() throws Exception {
        Shop shop = shop();
        ConsoleUser admin = shop.team().admin();

        assertThat(upload(admin, shop.listing(), "<svg/>".getBytes(StandardCharsets.UTF_8)).getStatus()).isEqualTo(415);
        assertThat(upload(admin, shop.listing(), picture("gif", 10)).getStatus()).isEqualTo(415);
        assertThat(upload(admin, shop.listing(), new byte[0]).getStatus()).isEqualTo(422);
        MockHttpServletResponse big = upload(admin, shop.listing(), new byte[UploadedImage.MAX_BYTES + 1]);
        assertThat(big.getStatus()).isEqualTo(413);
        assertThat(big.getContentAsString(StandardCharsets.UTF_8)).contains("10 MB");
        assertThat(rows(shop.listing())).isZero();
        // the listing holds the configured number of pictures
        assertThat(upload(admin, shop.listing(), picture("png", 11)).getStatus()).isEqualTo(302);
        assertThat(upload(admin, shop.listing(), picture("jpg", 12)).getStatus()).isEqualTo(302);
        assertThat(upload(admin, shop.listing(), picture("png", 13)).getStatus()).isEqualTo(409);
        assertThat(rows(shop.listing())).isEqualTo(2);
        assertThat(read(admin, base(shop.listing())).getContentAsString(StandardCharsets.UTF_8)).contains("asset-full").doesNotContain("asset-upload");
    }

    @Test
    void anotherClientSeesNothingAndWhoDoesNotEditOnlyLooks() throws Exception {
        Shop shop = shop();
        upload(shop.team().admin(), shop.listing(), picture("png", 14));
        UUID id = jdbc.queryForObject("SELECT id FROM workspace_listing_asset WHERE listing_id = ?", UUID.class, shop.listing().id());
        ConsoleUser stranger = team().admin();
        ConsoleUser member = shop.team().member();

        assertThat(read(stranger, base(shop.listing())).getStatus()).isEqualTo(404);
        assertThat(read(stranger, base(shop.listing()) + "/" + id + "/file").getStatus()).isEqualTo(404);
        assertThat(upload(stranger, shop.listing(), picture("png", 15)).getStatus()).isEqualTo(404);
        assertThat(read(member, base(shop.listing())).getContentAsString(StandardCharsets.UTF_8)).contains("asset-readonly").doesNotContain("asset-upload", "/delete");
        assertThat(upload(member, shop.listing(), picture("png", 16)).getStatus()).isEqualTo(403);
        assertThat(mvc.perform(post(base(shop.listing()) + "/" + id + "/delete").with(signedIn(member)).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        // without the token nothing is done
        assertThat(mvc.perform(post(base(shop.listing()) + "/" + id + "/delete").with(signedIn(shop.team().admin()))).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(rows(shop.listing())).isEqualTo(1);
    }
}
