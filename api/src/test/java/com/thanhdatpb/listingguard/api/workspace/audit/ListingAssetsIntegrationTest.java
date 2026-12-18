package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceDataCommandsAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.assets.AssetStore;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Asset;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.AssetException;
import com.thanhdatpb.listingguard.api.image.XmpImages;
import com.thanhdatpb.listingguard.image.provenance.AiProvenanceReader;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** ADR-081 §1.4: the pictures of stored listings in a local folder. The pictures are drawn here. */
@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.assets.max-per-listing=2"})
class ListingAssetsIntegrationTest extends AuditIntegrationBase {

    private static Path folder;

    @DynamicPropertySource
    static void assetFolder(DynamicPropertyRegistry registry) throws IOException {
        folder = Files.createTempDirectory("lg-assets");
        registry.add("listing-guard.workspace.assets.directory", () -> folder.toString());
    }

    @Autowired
    ListingAssets assets;
    @Autowired
    AssetStore assetStore;
    @Autowired
    WorkspaceAccess access;
    @Autowired
    ClientRepository clients;
    @Autowired
    TransactionTemplate transactions;

    private static byte[] picture(Color color) throws IOException {
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, 40, 30);
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private Listing aListing(Team team, String sku) {
        SellerAccount shop = etsyShop(team, "Shop " + sku);
        return insert(team, shop, etsyTemplate(team, shop), sku, fields("A made up mug", "A plain description."), team.memberAccount().getId());
    }

    private static void refused(AssetException.Reason reason, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(AssetException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    void aPictureIsKeptReadListedAndRemoved() throws IOException {
        Team team = team();
        Listing listing = aListing(team, "AS-1");
        Actor admin = access.actor(team.admin()).orElseThrow();
        byte[] red = picture(Color.RED);

        Asset kept = assets.add(admin, listing.id(), ListingAssets.Kind.DESIGN, red);

        assertThat(kept.mime()).isEqualTo("image/png");
        assertThat(kept.width()).isEqualTo(40);
        assertThat(assets.add(admin, listing.id(), ListingAssets.Kind.DESIGN, red).id()).as("the same picture again").isEqualTo(kept.id());
        assertThat(assets.list(admin, listing.id())).extracting(Asset::id).containsExactly(kept.id());
        assertThat(assets.read(admin, listing.id(), kept.id())).hasValueSatisfying(content -> assertThat(content.bytes()).isEqualTo(red));
        Path object = folder.resolve(team.client().getId() + "/" + listing.id() + "/" + kept.id());
        assertThat(object).exists();

        assertThat(assets.remove(admin, listing.id(), kept.id())).isTrue();
        assertThat(assets.remove(admin, listing.id(), kept.id())).isFalse();
        assertThat(object).doesNotExist();
        assertThat(assets.list(admin, listing.id())).isEmpty();
        assertThat(assets.read(admin, listing.id(), kept.id())).isEmpty();
    }

    @Test
    void anotherClientSeesNothingAndOnlyWhoEditsAdds() throws IOException {
        Team team = team();
        Team other = team();
        Listing listing = aListing(team, "AS-2");
        SellerAccount shop = etsyShop(team, "Shop X");
        Listing ofTheAdmin = insert(team, shop, etsyTemplate(team, shop), "AS-3", fields("A made up cup", "A plain description."),
                team.adminAccount().getId());
        Actor admin = access.actor(team.admin()).orElseThrow();
        Actor stranger = access.actor(other.admin()).orElseThrow();
        Asset kept = assets.add(admin, listing.id(), ListingAssets.Kind.MOCKUP, picture(Color.BLUE));

        refused(AssetException.Reason.NOT_FOUND, () -> assets.list(stranger, listing.id()));
        refused(AssetException.Reason.NOT_FOUND, () -> assets.read(stranger, listing.id(), kept.id()));
        refused(AssetException.Reason.NOT_FOUND, () -> assets.remove(stranger, listing.id(), kept.id()));
        refused(AssetException.Reason.NOT_FOUND, () -> assets.add(stranger, listing.id(), ListingAssets.Kind.MOCKUP, picture(Color.GREEN)));
        // a picture of one listing is not read through another
        Listing mine = aListing(other, "AS-4");
        assertThat(assets.read(stranger, mine.id(), kept.id())).isEmpty();
        Actor member = access.actor(team.member()).orElseThrow();
        assertThat(assets.list(member, ofTheAdmin.id())).isEmpty();
        refused(AssetException.Reason.FORBIDDEN, () -> assets.add(member, ofTheAdmin.id(), ListingAssets.Kind.DESIGN, picture(Color.GREEN)));
    }

    @Test
    void whatIsNoPictureOrOverTheLimitIsRefusedAndLeavesNothing() throws IOException {
        Team team = team();
        Listing listing = aListing(team, "AS-5");
        Actor admin = access.actor(team.admin()).orElseThrow();

        refused(AssetException.Reason.NOT_A_PICTURE, () -> assets.add(admin, listing.id(), ListingAssets.Kind.DESIGN, new byte[] {1, 2, 3}));
        assertThat(folder.resolve(team.client().getId().toString())).doesNotExist();
        assets.add(admin, listing.id(), ListingAssets.Kind.DESIGN, picture(Color.RED));
        assets.add(admin, listing.id(), ListingAssets.Kind.DESIGN, picture(Color.BLUE));
        refused(AssetException.Reason.TOO_MANY, () -> assets.add(admin, listing.id(), ListingAssets.Kind.DESIGN, picture(Color.GREEN)));
        assertThat(assets.list(admin, listing.id())).extracting(Asset::position).containsExactly(0, 1);
    }

    @Test
    void theStoredAndExportedPictureKeepsItsBytesAndItsXmpKeywords() throws IOException {
        Team team = team();
        Listing listing = aListing(team, "AS-8");
        Actor admin = access.actor(team.admin()).orElseThrow();
        byte[] tagged = XmpImages.jpeg(10, null, "contains-synthetic-performer");
        Asset kept = assets.add(admin, listing.id(), ListingAssets.Kind.MOCKUP, tagged, true);
        assertThat(assets.read(admin, listing.id(), kept.id()).orElseThrow().bytes()).isEqualTo(tagged);
        Path out = Files.createTempDirectory("lg-assets-xmp").resolve("export");

        WorkspaceDataCommandsAccess.export(jdbc, clients, mapper, transactions, team.client(), out, assetStore);

        byte[] exported = Files.readAllBytes(out.resolve("assets/" + kept.id() + ".jpg"));
        assertThat(exported).isEqualTo(tagged);
        assertThat(AiProvenanceReader.read(exported).subjects()).containsExactly("contains-synthetic-performer");
        assertThat(Files.readString(out.resolve("assets.json"))).contains("contains_ai_person");
    }

    @Test
    void exportCarriesThePicturesAndPurgeDeletesThem() throws IOException {
        Team team = team();
        Team other = team();
        Listing listing = aListing(team, "AS-6");
        Listing kept = aListing(other, "AS-7");
        Asset gone = assets.add(access.actor(team.admin()).orElseThrow(), listing.id(), ListingAssets.Kind.DESIGN, picture(Color.RED));
        assets.add(access.actor(other.admin()).orElseThrow(), kept.id(), ListingAssets.Kind.DESIGN, picture(Color.RED));
        Path out = Files.createTempDirectory("lg-assets-export").resolve("export");

        WorkspaceDataCommandsAccess.export(jdbc, clients, mapper, transactions, team.client(), out, assetStore);

        assertThat(out.resolve("assets/" + gone.id() + ".png")).exists();
        assertThat(Files.readString(out.resolve("assets.json"))).contains(gone.id().toString()).contains("AS-6");
        assertThatThrownBy(() -> WorkspaceDataCommandsAccess.purge(jdbc, clients, mapper, transactions, team.client()))
                .as("rows with pictures are not deleted by a job that cannot reach the folder").isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("assets.directory");
        assertThat(folder.resolve(team.client().getId().toString())).exists();

        WorkspaceDataCommandsAccess.purge(jdbc, clients, mapper, transactions, team.client(), assetStore);

        assertThat(folder.resolve(team.client().getId().toString())).doesNotExist();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_asset WHERE client_id = ?", Long.class, team.client().getId())).isZero();
        assertThat(folder.resolve(other.client().getId().toString())).exists();
    }
}
