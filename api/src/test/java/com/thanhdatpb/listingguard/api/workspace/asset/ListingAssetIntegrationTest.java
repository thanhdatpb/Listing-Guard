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
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceDataCommandsAccess;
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
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The images of a listing (ADR-081 §1.4), end to end through the Console with the projects on: who may look, add and remove, that another client's, another
 * project's and another listing's image is a 404, that the file is judged by its content and never by its name or its declared type, the limits, the removal
 * of the row and of the file, and that {@code workspace purge} deletes the files with the rows. Every client, person and image is synthetic.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.assets.enabled=true",
        "listing-guard.workspace.assets.max-bytes=64KB",
        "listing-guard.workspace.assets.max-per-listing=4",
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
class ListingAssetIntegrationTest {

    private static final Path ROOT;

    static {
        try {
            ROOT = Files.createTempDirectory("lg-assets-test");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void folder(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.local-dir", ROOT::toString);
    }

    private record Studio(Client client, ConsoleUser seller, ConsoleUser lead, ConsoleUser reviewer, ConsoleUser sellerOfBeta, ConsoleUser stranger,
                          ConsoleUser admin, Listing own, Listing ofLead, Listing ofBeta) {
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ClientRepository clients;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    ProjectStore projects;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    WorkspaceListings listings;
    @Autowired
    TemplateService templateService;
    @Autowired
    AssetStore store;
    @Autowired
    TransactionTemplate transaction;

    @MockitoBean
    JavaMailSender mailSender;

    // ------------------------------------------------------------------ the set-up

    private ConsoleAccount person(Client client, String name, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount(name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), role));
    }

    private Listing insert(Client client, SellerAccount account, Template template, String sku, UUID owner) {
        UUID id = UUID.randomUUID();
        ObjectNode fields = mapper.createObjectNode();
        fields.put("title", sku);
        Listing listing = new Listing(id, client.getId(), account.id(), template.id(), sku, null, ListingRole.STANDALONE, sku,
                new LinkedHashMap<>(Map.of("title", sku, "sku", sku)), fields, "0".repeat(64), owner, ListingStatus.DRAFT, ListingSource.IMPORT, null, 0,
                null, null, null);
        listings.insertAll(client.getId(), List.of(new WorkspaceListings.Write(id, listing, ChangeKind.IMPORT, owner, 0)));
        return listings.find(client.getId(), id).orElseThrow();
    }

    private Studio studio() {
        Client client = provisioning.createClient("as" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount seller = person(client, "seller", ConsoleRole.MEMBER);
        ConsoleAccount lead = person(client, "lead", ConsoleRole.MEMBER);
        ConsoleAccount reviewer = person(client, "reviewer", ConsoleRole.MEMBER);
        ConsoleAccount sellerOfBeta = person(client, "sellerb", ConsoleRole.MEMBER);
        ConsoleAccount stranger = person(client, "stranger", ConsoleRole.MEMBER);
        ConsoleAccount admin = person(client, "admin", ConsoleRole.ADMIN);
        Project alpha = projects.createProject(client.getId(), "Alpha", "ALPHA", null);
        Project beta = projects.createProject(client.getId(), "Beta", "BETA", null);
        projects.putMember(client.getId(), alpha.id(), lead.getId(), ProjectRole.LEAD, null);
        projects.putMember(client.getId(), alpha.id(), seller.getId(), ProjectRole.SELLER, null);
        projects.putMember(client.getId(), alpha.id(), reviewer.getId(), ProjectRole.REVIEWER, null);
        projects.putMember(client.getId(), beta.id(), sellerOfBeta.getId(), ProjectRole.SELLER, null);
        SellerAccount etsyAlpha = accounts.create(client.getId(), Marketplace.ETSY, "Etsy Alpha", null, ExportFormat.XLSM, alpha.id(), null);
        SellerAccount etsyBeta = accounts.create(client.getId(), Marketplace.ETSY, "Etsy Beta", null, ExportFormat.XLSM, beta.id(), null);
        Template alphaTemplate = templateService.ensureEtsy(client.getId(), etsyAlpha.id());
        Template betaTemplate = templateService.ensureEtsy(client.getId(), etsyBeta.id());
        Listing own = insert(client, etsyAlpha, alphaTemplate, "ALPHA-1", seller.getId());
        Listing ofLead = insert(client, etsyAlpha, alphaTemplate, "ALPHA-2", lead.getId());
        Listing ofBeta = insert(client, etsyBeta, betaTemplate, "BETA-1", sellerOfBeta.getId());
        return new Studio(client, user(client, seller), user(client, lead), user(client, reviewer), user(client, sellerOfBeta), user(client, stranger),
                user(client, admin), own, ofLead, ofBeta);
    }

    private static ConsoleUser user(Client client, ConsoleAccount account) {
        return new ConsoleUser(account.getEmail(), client.getId());
    }

    private static String base(Listing listing) {
        return "/console/workspace/listings/" + listing.id() + "/assets";
    }

    private MvcResult upload(ConsoleUser user, Listing listing, String name, String declaredType, byte[] bytes, String kind) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart(base(listing));
        request.file(new MockMultipartFile("file", name, declaredType, bytes)).param("kind", kind).with(signedIn(user)).with(csrf());
        return mvc.perform(request).andReturn();
    }

    private int status(ConsoleUser user, String path) throws Exception {
        return mvc.perform(get(path).with(signedIn(user))).andReturn().getResponse().getStatus();
    }

    private long rows(Listing listing) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_asset WHERE listing_id = ? AND deleted_at IS NULL", Long.class, listing.id());
    }

    private UUID only(Listing listing) {
        return jdbc.queryForObject("SELECT id FROM workspace_listing_asset WHERE listing_id = ? AND deleted_at IS NULL", UUID.class, listing.id());
    }

    private long filesIn(Client client) throws IOException {
        Path folder = ROOT.toRealPath().resolve(client.getId().toString());
        if (!Files.exists(folder)) {
            return 0;
        }
        try (var walk = Files.walk(folder)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    // ------------------------------------------------------------------ the happy path

    @Test
    void anImageIsAddedSeenServedAndRemoved() throws Exception {
        Studio studio = studio();
        byte[] png = TestImages.png(40, 30);

        // the name the browser sent is hostile and the declared type is wrong: neither is read
        MvcResult added = upload(studio.seller(), studio.own(), "../../etc/evil-name.php", "text/html", png, "DESIGN");
        assertThat(added.getResponse().getStatus()).isEqualTo(302);
        assertThat(added.getResponse().getRedirectedUrl()).isEqualTo(base(studio.own()));
        assertThat(rows(studio.own())).isEqualTo(1);
        UUID id = only(studio.own());
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM workspace_listing_asset WHERE id = ?", id);
        assertThat(row.get("kind")).isEqualTo("DESIGN");
        assertThat(row.get("storage")).isEqualTo("LOCAL");
        assertThat(row.get("mime")).isEqualTo("image/png");
        assertThat(((Number) row.get("width")).intValue()).isEqualTo(40);
        assertThat(((Number) row.get("height")).intValue()).isEqualTo(30);
        assertThat(((Number) row.get("bytes")).longValue()).isEqualTo(png.length);
        assertThat(((String) row.get("sha256")).trim()).isEqualTo(ImageIntake.sha256(png));
        assertThat(row.get("ocr_status")).isEqualTo("NONE");
        assertThat(row.get("object_key")).isEqualTo(studio.client().getId() + "/" + studio.own().id() + "/" + id);
        assertThat(row.values().stream().map(String::valueOf).toList()).noneMatch(value -> value.contains("evil") || value.contains(".php"));
        Path file = ROOT.toRealPath().resolve((String) row.get("object_key"));
        assertThat(Files.readAllBytes(file)).isEqualTo(png);

        // the page lists it by number and kind, never by a name
        String html = mvc.perform(get(base(studio.own())).with(signedIn(studio.seller()))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("asset-" + id).contains("image/png").contains("40 x 30").doesNotContain("evil").contains("asset-upload");
        assertThat(mvc.perform(get(base(studio.own())).with(signedIn(studio.seller()))).andReturn().getResponse().getHeader("Cache-Control")).isEqualTo("no-store");

        // the image is served by the application, with the type found in the bytes
        var served = mvc.perform(get(base(studio.own()) + "/" + id + "/file").with(signedIn(studio.seller()))).andReturn().getResponse();
        assertThat(served.getStatus()).isEqualTo(200);
        assertThat(served.getContentAsByteArray()).isEqualTo(png);
        assertThat(served.getContentType()).isEqualTo("image/png");
        assertThat(served.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(served.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(served.getHeader("Content-Security-Policy")).contains("sandbox");
        assertThat(served.getHeader("Content-Disposition")).isEqualTo("inline");

        // the removal: the row says so, the file is gone, the image is a 404 and the page is empty
        MvcResult removed = mvc.perform(post(base(studio.own()) + "/" + id + "/delete").with(signedIn(studio.seller())).with(csrf())).andReturn();
        assertThat(removed.getResponse().getStatus()).isEqualTo(302);
        assertThat(rows(studio.own())).isZero();
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM workspace_listing_asset WHERE id = ?", Boolean.class, id)).isTrue();
        assertThat(Files.exists(file)).isFalse();
        assertThat(status(studio.seller(), base(studio.own()) + "/" + id + "/file")).isEqualTo(404);
        assertThat(mvc.perform(post(base(studio.own()) + "/" + id + "/delete").with(signedIn(studio.seller())).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        assertThat(mvc.perform(get(base(studio.own())).with(signedIn(studio.seller()))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("asset-empty");
    }

    @Test
    void theThreeFormatsAreAcceptedByTheirContentWhateverTheNameSays() throws Exception {
        Studio studio = studio();
        assertThat(upload(studio.seller(), studio.own(), "a.jpg", "image/jpeg", TestImages.png(20, 20), "MOCKUP").getResponse().getStatus()).isEqualTo(302);
        assertThat(upload(studio.seller(), studio.own(), "b.png", "image/png", TestImages.jpeg(20, 20), "MOCKUP").getResponse().getStatus()).isEqualTo(302);
        assertThat(upload(studio.seller(), studio.own(), "c", "application/octet-stream", TestImages.webp(20, 20), "MOCKUP").getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForList("SELECT mime FROM workspace_listing_asset WHERE listing_id = ? ORDER BY position", String.class, studio.own().id()))
                .containsExactly("image/png", "image/jpeg", "image/webp");
        assertThat(jdbc.queryForList("SELECT position FROM workspace_listing_asset WHERE listing_id = ? ORDER BY position", Integer.class, studio.own().id()))
                .containsExactly(0, 1, 2);
    }

    // ------------------------------------------------------------------ what is refused

    private void refused(Studio studio, String name, String declaredType, byte[] bytes, int status, String messageKey) throws Exception {
        long before = rows(studio.own());
        long files = filesIn(studio.client());
        MvcResult result = upload(studio.seller(), studio.own(), name, declaredType, bytes, "MOCKUP");
        assertThat(result.getResponse().getStatus()).as(name).isEqualTo(status);
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).as(name).contains("id=\"error\"");
        assertThat(rows(studio.own())).as(name).isEqualTo(before);
        assertThat(filesIn(studio.client())).as("files after " + name).isEqualTo(files);
    }

    @Test
    void aFileThatIsNotAnAcceptedImageIsRefusedAndNothingIsKept() throws Exception {
        Studio studio = studio();
        refused(studio, "mockup.png", "image/png", "GIF89a\u0001\u0000\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1), 415, "unsupported");
        refused(studio, "mockup.png", "image/png", "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8), 415, "unsupported");
        refused(studio, "mockup.jpg", "image/jpeg", "<?php echo 1;".getBytes(StandardCharsets.UTF_8), 415, "unsupported");
        refused(studio, "mockup.webp", "image/webp", "plain text".getBytes(StandardCharsets.UTF_8), 415, "unsupported");
        // starts like a PNG and is not one
        byte[] png = TestImages.png(40, 40);
        refused(studio, "mockup.png", "image/png", TestImages.concat(java.util.Arrays.copyOf(png, 8), "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8)), 422, "corrupt");
        refused(studio, "mockup.png", "image/png", java.util.Arrays.copyOf(png, png.length / 2), 422, "corrupt");
        // empty
        refused(studio, "mockup.png", "image/png", new byte[0], 422, "empty");
        // larger than max-bytes (64 KB in this test)
        refused(studio, "big.png", "image/png", new byte[70 * 1024], 413, "too-large");
        // a few bytes that claim 400 megapixels
        refused(studio, "bomb.png", "image/png", TestImages.pngClaiming(png, 20_000, 20_000), 422, "too-many-pixels");
        // no file part at all
        MvcResult none = mvc.perform(multipart(base(studio.own())).param("kind", "MOCKUP").with(signedIn(studio.seller())).with(csrf())).andReturn();
        assertThat(none.getResponse().getStatus()).isEqualTo(422);
        // an unknown kind
        assertThat(upload(studio.seller(), studio.own(), "a.png", "image/png", png, "LOGO").getResponse().getStatus()).isEqualTo(400);
        assertThat(rows(studio.own())).isZero();
    }

    @Test
    void aListingHoldsOnlyTheConfiguredNumberOfImages() throws Exception {
        Studio studio = studio();
        for (int i = 0; i < 4; i++) {
            assertThat(upload(studio.seller(), studio.own(), "a.png", "image/png", TestImages.png(10 + i, 10), "MOCKUP").getResponse().getStatus()).isEqualTo(302);
        }
        assertThat(upload(studio.seller(), studio.own(), "a.png", "image/png", TestImages.png(10, 10), "MOCKUP").getResponse().getStatus()).isEqualTo(409);
        assertThat(rows(studio.own())).isEqualTo(4);
        // removing one makes room, and the new image goes to the end
        mvc.perform(post(base(studio.own()) + "/" + jdbc.queryForObject("SELECT id FROM workspace_listing_asset WHERE listing_id = ? AND position = 1", UUID.class,
                studio.own().id()) + "/delete").with(signedIn(studio.seller())).with(csrf())).andReturn();
        assertThat(upload(studio.seller(), studio.own(), "a.png", "image/png", TestImages.png(30, 10), "MOCKUP").getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForList("SELECT position FROM workspace_listing_asset WHERE listing_id = ? AND deleted_at IS NULL ORDER BY position", Integer.class,
                studio.own().id())).containsExactly(0, 2, 3, 4);
    }

    // ------------------------------------------------------------------ who may

    @Test
    void anotherClientsAnotherProjectsAndAnotherListingsImageIsA404() throws Exception {
        Studio studio = studio();
        Studio other = studio();
        byte[] png = TestImages.png(24, 24);
        upload(studio.seller(), studio.own(), "a.png", "image/png", png, "MOCKUP");
        UUID id = only(studio.own());
        String path = base(studio.own()) + "/" + id + "/file";

        // a person of another client
        assertThat(status(other.admin(), base(studio.own()))).isEqualTo(404);
        assertThat(status(other.admin(), path)).isEqualTo(404);
        assertThat(upload(other.admin(), studio.own(), "a.png", "image/png", png, "MOCKUP").getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(post(base(studio.own()) + "/" + id + "/delete").with(signedIn(other.admin())).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        // a person of the same client in another project, and one in no project
        assertThat(status(studio.sellerOfBeta(), base(studio.own()))).isEqualTo(404);
        assertThat(status(studio.sellerOfBeta(), path)).isEqualTo(404);
        assertThat(upload(studio.sellerOfBeta(), studio.own(), "a.png", "image/png", png, "MOCKUP").getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(post(base(studio.own()) + "/" + id + "/delete").with(signedIn(studio.sellerOfBeta())).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        assertThat(status(studio.stranger(), path)).isEqualTo(404);
        // the image under the address of another listing of the same project, or of another project's
        assertThat(status(studio.seller(), base(studio.ofLead()) + "/" + id + "/file")).isEqualTo(404);
        assertThat(mvc.perform(post(base(studio.ofLead()) + "/" + id + "/delete").with(signedIn(studio.lead())).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        assertThat(status(studio.sellerOfBeta(), base(studio.ofBeta()) + "/" + id + "/file")).isEqualTo(404);
        // none of it changed anything
        assertThat(rows(studio.own())).isEqualTo(1);
        assertThat(status(studio.seller(), path)).isEqualTo(200);
    }

    @Test
    void whoMayEditTheListingMayAddAndRemoveAndWhoMayOnlyLookMayLook() throws Exception {
        Studio studio = studio();
        byte[] png = TestImages.png(24, 24);
        upload(studio.lead(), studio.ofLead(), "a.png", "image/png", png, "MOCKUP");
        UUID id = only(studio.ofLead());
        String path = base(studio.ofLead());

        // a seller of the project looks at a listing of someone else but cannot change it; so does a reviewer
        for (ConsoleUser looker : List.of(studio.seller(), studio.reviewer())) {
            assertThat(status(looker, path)).isEqualTo(200);
            assertThat(status(looker, path + "/" + id + "/file")).isEqualTo(200);
            String html = mvc.perform(get(path).with(signedIn(looker))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(html).contains("asset-readonly").doesNotContain("asset-upload").doesNotContain("/delete");
            assertThat(upload(looker, studio.ofLead(), "a.png", "image/png", png, "MOCKUP").getResponse().getStatus()).isEqualTo(403);
            assertThat(mvc.perform(post(path + "/" + id + "/delete").with(signedIn(looker)).with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(403);
        }
        assertThat(rows(studio.ofLead())).isEqualTo(1);
        // an ADMIN of the client who is not in the project sees it (ADR-066) and still cannot change it
        assertThat(status(studio.admin(), path)).isEqualTo(200);
        assertThat(upload(studio.admin(), studio.ofLead(), "a.png", "image/png", png, "MOCKUP").getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(post(path + "/" + id + "/delete").with(signedIn(studio.admin())).with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(rows(studio.ofLead())).isEqualTo(1);
        // the lead of the project, who is also the person responsible for the listing, may add and remove
        assertThat(upload(studio.lead(), studio.ofLead(), "a.png", "image/png", png, "DESIGN").getResponse().getStatus()).isEqualTo(302);
        assertThat(rows(studio.ofLead())).isEqualTo(2);
        assertThat(mvc.perform(post(path + "/" + id + "/delete").with(signedIn(studio.lead())).with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(302);
        assertThat(rows(studio.ofLead())).isEqualTo(1);
    }

    @Test
    void thePostsNeedTheCsrfTokenAndASignedInPerson() throws Exception {
        Studio studio = studio();
        byte[] png = TestImages.png(24, 24);
        assertThat(mvc.perform(multipart(base(studio.own())).file(new MockMultipartFile("file", "a.png", "image/png", png)).with(signedIn(studio.seller())))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(rows(studio.own())).isZero();
        upload(studio.seller(), studio.own(), "a.png", "image/png", png, "MOCKUP");
        UUID id = only(studio.own());
        assertThat(mvc.perform(post(base(studio.own()) + "/" + id + "/delete").with(signedIn(studio.seller()))).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(rows(studio.own())).isEqualTo(1);
        // not signed in: no page and no image, whatever the status says (a redirect to the sign-in or a refusal), and the image is not in the response
        var anonymous = mvc.perform(get(base(studio.own()) + "/" + id + "/file")).andReturn().getResponse();
        assertThat(anonymous.getStatus()).isNotEqualTo(200);
        assertThat(anonymous.getContentAsByteArray()).isNotEqualTo(png);
    }

    // ------------------------------------------------------------------ the data side

    @Test
    void thePurgeDeletesTheFilesOfTheClientWithItsRowsAndNoOthers() throws Exception {
        Studio studio = studio();
        Studio other = studio();
        byte[] png = TestImages.png(24, 24);
        upload(studio.seller(), studio.own(), "a.png", "image/png", png, "MOCKUP");
        upload(studio.lead(), studio.ofLead(), "a.png", "image/png", TestImages.jpeg(24, 24), "DESIGN");
        upload(other.seller(), other.own(), "a.png", "image/png", png, "MOCKUP");
        assertThat(filesIn(studio.client())).isEqualTo(2);
        assertThat(WorkspaceDataCommandsAccess.tables()).contains("workspace_listing_asset");
        assertThat(WorkspaceDataCommandsAccess.tables().indexOf("workspace_listing_asset"))
                .isLessThan(WorkspaceDataCommandsAccess.tables().indexOf("workspace_listing"));

        String printed = WorkspaceDataCommandsAccess.purge(jdbc, clients, mapper, transaction, studio.client(), store);
        assertThat(printed).contains("Deleted 2 image files");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_asset WHERE client_id = ?", Long.class, studio.client().getId())).isZero();
        assertThat(filesIn(studio.client())).isZero();
        assertThat(rows(other.own())).isEqualTo(1);
        assertThat(filesIn(other.client())).isEqualTo(1);
        assertThat(status(other.seller(), base(other.own()) + "/" + only(other.own()) + "/file")).isEqualTo(200);
    }

    @Test
    void theRowsOfTheTableFollowTheirListing() throws Exception {
        Studio studio = studio();
        upload(studio.seller(), studio.own(), "a.png", "image/png", TestImages.png(24, 24), "MOCKUP");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_asset WHERE client_id = ?", Long.class, studio.client().getId())).isEqualTo(1);
        // a row of one client cannot point at a listing of another (the foreign key is the pair of listing and client)
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key, sha256, mime, bytes, width, height, "
                                + "position, created_at) VALUES (?, ?, ?, 'MOCKUP', 'LOCAL', 'x', ?, 'image/png', 1, 1, 1, 0, now())", UUID.randomUUID(),
                        UUID.randomUUID(), studio.own().id(), "0".repeat(64)));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key, sha256, mime, bytes, width, height, "
                                + "position, created_at) VALUES (?, ?, ?, 'LOGO', 'LOCAL', 'x', ?, 'image/png', 1, 1, 1, 0, now())", UUID.randomUUID(),
                        studio.client().getId(), studio.own().id(), "0".repeat(64)));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key, sha256, mime, bytes, width, height, "
                                + "position, created_at) VALUES (?, ?, ?, 'MOCKUP', 'LOCAL', 'x', ?, 'image/gif', 1, 1, 1, 0, now())", UUID.randomUUID(),
                        studio.client().getId(), studio.own().id(), "0".repeat(64)));
    }
}
