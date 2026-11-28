package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.CloudflareAccessJwtVerifier;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The project picker and the pages of the projects, the people and the brands in a real browser (ADR-066): the server starts on a random port over a client
 * with two projects, an OWNER and a SELLER, and {@code scripts/capture-workspace-screens.py} runs in its "projects" form (for both people, in both themes).
 * Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}; {@code LG_WORKSPACE_SCREENSHOTS} keeps the PNG files, {@code LG_CHROMIUM_PATH} names an installed Chromium.
 * Every name, address and listing is synthetic.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.default-locale=en",
        "listing-guard.console.cookie-secure=false",
        "listing-guard.console.base-url=http://localhost",
        "listing-guard.console.auth-mode=cloudflare-access",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=workspace-test",
        "listing-guard.console.access-allowed-domains=example.test",
        "listing-guard.console.access-auto-create=false",
        "listing-guard.console.mode=workspace",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.import-roles=ADMIN,MEMBER",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles({"test", "dev"})
@Import(TestcontainersConfig.class)
class ProjectsBrowserIntegrationTest {

    private static final String OWNER_ASSERTION = "projects-owner-fixture";
    private static final String SELLER_ASSERTION = "projects-seller-fixture";

    @LocalServerPort int port;
    @TempDir Path files;
    @MockitoBean CloudflareAccessJwtVerifier verifier;
    @Autowired ClientProvisioning clients;
    @Autowired ConsoleAccountRepository console;
    @Autowired ProjectStore store;
    @Autowired WorkspaceAccounts accounts;
    @Autowired WorkspaceListings listings;
    @Autowired TemplateService templates;
    @Autowired ObjectMapper mapper;

    private Listing insert(Client client, SellerAccount account, Template template, String sku, String title, UUID owner) {
        UUID id = UUID.randomUUID();
        ObjectNode fields = mapper.createObjectNode();
        fields.put("title", title);
        Listing listing = new Listing(id, client.getId(), account.id(), template.id(), sku, null, ListingRole.STANDALONE, title,
                new LinkedHashMap<>(Map.of("title", title, "sku", sku)), fields, "0".repeat(64), owner, ListingStatus.DRAFT, ListingSource.IMPORT, null, 0,
                null, null, null);
        listings.insertAll(client.getId(), List.of(new WorkspaceListings.Write(id, listing, ChangeKind.IMPORT, owner, 0)));
        return listings.find(client.getId(), id).orElseThrow();
    }

    @Test
    void capturesThePagesOfTheProjects() throws Exception {
        Client client = clients.createClient("pb" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("owner-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), ConsoleRole.OWNER));
        ConsoleAccount lead = console.saveAndFlush(new ConsoleAccount("lead-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), ConsoleRole.MEMBER));
        ConsoleAccount seller = console.saveAndFlush(new ConsoleAccount("seller-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), ConsoleRole.MEMBER));
        Project alpha = store.createProject(client.getId(), "Alpha", "ALPHA", "The first project");
        Project beta = store.createProject(client.getId(), "Beta", "BETA", "The second project");
        Brand alphaBrand = store.createBrand(client.getId(), alpha.id(), "Alpha Brand", "AB");
        Brand betaBrand = store.createBrand(client.getId(), beta.id(), "Beta Brand", "BB");
        store.putMember(client.getId(), alpha.id(), lead.getId(), ProjectRole.LEAD, null);
        store.putMember(client.getId(), alpha.id(), seller.getId(), ProjectRole.SELLER, null);
        SellerAccount amazon = accounts.create(client.getId(), Marketplace.AMAZON, "Amazon Alpha", alphaBrand.name(), ExportFormat.XLSM, alpha.id(), alphaBrand.id());
        SellerAccount etsyAlpha = accounts.create(client.getId(), Marketplace.ETSY, "Etsy Alpha", null, ExportFormat.XLSM, alpha.id(), null);
        SellerAccount etsyBeta = accounts.create(client.getId(), Marketplace.ETSY, "Etsy Beta", betaBrand.name(), ExportFormat.XLSM, beta.id(), betaBrand.id());
        assertThat(amazon.projectId()).isEqualTo(alpha.id());
        Template alphaTemplate = templates.ensureEtsy(client.getId(), etsyAlpha.id());
        Template betaTemplate = templates.ensureEtsy(client.getId(), etsyBeta.id());
        insert(client, etsyAlpha, alphaTemplate, "ALPHA-1", "Alpha mug one", seller.getId());
        insert(client, etsyAlpha, alphaTemplate, "ALPHA-2", "Alpha mug two", lead.getId());
        Listing betaListing = insert(client, etsyBeta, betaTemplate, "BETA-1", "Beta mug one", owner.getId());
        when(verifier.verifyEmail(OWNER_ASSERTION)).thenReturn(owner.getEmail());
        when(verifier.verifyEmail(SELLER_ASSERTION)).thenReturn(seller.getEmail());

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("projects", true);
        manifest.put("alpha", alpha.id().toString());
        manifest.put("beta", beta.id().toString());
        manifest.put("leadEmail", lead.getEmail());
        manifest.put("leadId", lead.getId().toString());
        manifest.put("sellerId", seller.getId().toString());
        manifest.put("betaListing", betaListing.id().toString());
        Path file = Files.writeString(files.resolve("manifest.json"), mapper.writeValueAsString(manifest));
        Path script = Path.of("..", "scripts", "capture-workspace-screens.py").toAbsolutePath().normalize();
        String python = System.getenv().getOrDefault("LG_WORKSPACE_PYTHON", System.getProperty("os.name").startsWith("Windows") ? "python" : "python3");
        Path log = files.resolve("browser.log");
        ProcessBuilder command = new ProcessBuilder(python, script.toString(), file.toString()).redirectErrorStream(true).redirectOutput(log.toFile());
        command.environment().put("LG_WORKSPACE_URL", "http://localhost:" + port);
        command.environment().put("LG_WORKSPACE_TEST_ASSERTION", OWNER_ASSERTION);
        command.environment().put("LG_WORKSPACE_MEMBER_ASSERTION", SELLER_ASSERTION);
        String target = System.getenv("LG_WORKSPACE_SCREENSHOTS");
        if (target != null && !target.isBlank()) {
            command.environment().put("LG_WORKSPACE_SCREENSHOTS", script.getParent().getParent().resolve(target).normalize().toString());
        }
        Process child = command.start();
        if (!child.waitFor(300, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            throw new AssertionError("Projects Playwright timed out");
        }
        assertThat(child.exitValue()).as("Projects Playwright%n%s", Files.readString(log)).isZero();
    }
}
