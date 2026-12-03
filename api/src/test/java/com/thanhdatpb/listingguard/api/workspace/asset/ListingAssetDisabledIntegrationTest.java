package com.thanhdatpb.listingguard.api.workspace.asset;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleListingAssetController;
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The image store OFF, which is the default (ADR-081 §1.4): no bean of it, every path of it a 404 (a GET, an upload, a removal, with a signed-in person, the
 * token and a real listing), the table empty, and the listing page without a word of it. The pages themselves are held byte for byte by the golden files
 * ({@code ConsoleClassic*GoldenTest}) and by the whole workspace suite, which runs with the flag off.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.import-max-bytes=64KB",
        "listing-guard.workspace.max-template-bytes=64KB",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB",
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ListingAssetDisabledIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ApplicationContext context;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    WorkspaceListings listings;
    @Autowired
    TemplateService templateService;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    JavaMailSender mailSender;

    @Test
    void noBeanOfTheImageStoreExistsAndTheFlagReadsOff() {
        for (Class<?> type : List.of(AssetStore.class, ListingAssets.class, ImageIntake.class, ConsoleListingAssetController.class)) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
        AssetProperties properties = context.getBean(AssetProperties.class);
        assertThat(properties.enabled()).isFalse();
        assertThat(properties.localDir()).isEmpty();
    }

    @Test
    void everyPathOfTheImageStoreIsA404AndNothingIsWritten() throws Exception {
        Client client = provisioning.createClient("ad" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount("admin-" + UUID.randomUUID() + "@example.test", client.getId(), ConsoleRole.ADMIN));
        ConsoleUser admin = new ConsoleUser(account.getEmail(), client.getId());
        SellerAccount shop = accounts.create(client.getId(), Marketplace.ETSY, "Shop", null, ExportFormat.XLSM);
        Template template = templateService.ensureEtsy(client.getId(), shop.id());
        UUID id = UUID.randomUUID();
        ObjectNode fields = mapper.createObjectNode();
        fields.put("title", "Mug");
        Listing listing = new Listing(id, client.getId(), shop.id(), template.id(), "MUG-1", null, ListingRole.STANDALONE, "Mug",
                new LinkedHashMap<>(Map.of("title", "Mug", "sku", "MUG-1")), fields, "0".repeat(64), account.getId(), ListingStatus.DRAFT, ListingSource.IMPORT,
                null, 0, null, null, null);
        listings.insertAll(client.getId(), List.of(new WorkspaceListings.Write(id, listing, ChangeKind.IMPORT, account.getId(), 0)));
        String base = "/console/workspace/listings/" + id + "/assets";
        UUID image = UUID.randomUUID();

        assertThat(mvc.perform(get(base).with(signedIn(admin))).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(get(base + "/" + image + "/file").with(signedIn(admin))).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(multipart(base).file(new MockMultipartFile("file", "a.png", "image/png", TestImages.png(10, 10))).with(signedIn(admin)).with(csrf()))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(post(base + "/" + image + "/delete").with(signedIn(admin)).with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_asset", Long.class)).isZero();

        // the listing page has no word of the images
        String html = mvc.perform(get("/console/workspace/listings/" + id + "/edit").with(signedIn(admin))).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).doesNotContain("/assets").doesNotContain("asset-");
    }
}
