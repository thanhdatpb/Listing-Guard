package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.CloudflareAccessJwtVerifier;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The common set-up of the browser runs of the unified listing page (ADR-068): a server on a random port over a client with two projects, an OWNER and a SELLER of Alpha, an Etsy
 * shop of Alpha with a brand and three listings that the seller made through the editor (the first has a title of 160 characters, which breaks a verified rule), and a watchlist of the
 * project with one invented mark, so typing that mark into a title is a risk the test of unsaved text reports. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}.
 * {@code scripts/capture-workspace-screens.py} runs with the manifest key the subclass names. Synthetic data only.
 */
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
        "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.workspace.import-roles=ADMIN,MEMBER",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles({"test", "dev"})
@Import(TestcontainersConfig.class)
abstract class ListingPageBrowserBase {

    static final String OWNER_ASSERTION = "listing-page-owner-fixture";
    static final String SELLER_ASSERTION = "listing-page-seller-fixture";

    @LocalServerPort int port;
    @MockitoBean CloudflareAccessJwtVerifier verifier;
    @Autowired ClientProvisioning clients;
    @Autowired ConsoleAccountRepository console;
    @Autowired ProjectStore store;
    @Autowired WorkspaceAccounts accounts;
    @Autowired ListingEditor editor;
    @Autowired WatchlistService watchlists;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    /** What the script finds, and what the test reads afterwards. */
    record Fixture(Client client, ConsoleAccount owner, ConsoleAccount seller, Project alpha, Listing first, Listing second, Listing third) {
    }

    private Listing listing(ConsoleAccount by, SellerAccount shop, String sku, String title, String description) {
        Map<String, String> typed = new LinkedHashMap<>();
        typed.put("sku", sku);
        typed.put("title", title);
        typed.put("description", description);
        typed.put("tags", "gift, mug, ceramic");
        typed.put("price", "19.99");
        typed.put("quantity", "5");
        typed.put("category", "Mugs");
        typed.put("who_made", "i_did");
        typed.put("when_made", "made_to_order");
        return editor.create(new Actor(by.getId(), by.getClientId(), by.getEmail(), false, by.getRole()), shop.id(), typed);
    }

    Fixture fixture() {
        Client client = clients.createClient("lp" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("owner-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), ConsoleRole.OWNER));
        ConsoleAccount seller = console.saveAndFlush(new ConsoleAccount("seller-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), ConsoleRole.MEMBER));
        Project alpha = store.createProject(client.getId(), "Alpha", "ALPHA", "The first project");
        store.createProject(client.getId(), "Beta", "BETA", "The second project");
        store.putMember(client.getId(), alpha.id(), seller.getId(), ProjectRole.SELLER, null);
        Brand brand = store.createBrand(client.getId(), alpha.id(), "Zeta Brand", "ZB");
        SellerAccount shop = accounts.create(client.getId(), Marketplace.ETSY, "Etsy Alpha", "Zeta Brand", ExportFormat.XLSM, alpha.id(), brand.id());
        watchlists.replaceProject(client.getId(), alpha.id(), List.of(new EntryInput("Zorvex", List.of(), List.of(), null, "invented for the pictures", true)), "test", null);
        Listing first = listing(seller, shop, "LP-100", "Mug ".repeat(40).strip(), "A plain description of a plain mug.");
        Listing second = listing(seller, shop, "LP-200", "Ceramic travel mug with a lid", "Keeps a drink warm.");
        Listing third = listing(seller, shop, "LP-300", "Hand painted cup for tea", "Painted by hand.");
        when(verifier.verifyEmail(OWNER_ASSERTION)).thenReturn(owner.getEmail());
        when(verifier.verifyEmail(SELLER_ASSERTION)).thenReturn(seller.getEmail());
        return new Fixture(client, owner, seller, alpha, first, second, third);
    }

    /** Runs the Playwright script with {@code key} set in its manifest; the seller is the person of the pictures. Returns what the script printed. */
    String capture(Path files, Fixture fixture, String key) throws Exception {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put(key, true);
        manifest.put("alpha", fixture.alpha().id().toString());
        manifest.put("listing", fixture.first().id().toString());
        manifest.put("second", fixture.second().id().toString());
        manifest.put("third", fixture.third().id().toString());
        return capture(files, manifest);
    }

    /** The same with the manifest the caller made (the families of ADR-069 add their own keys). */
    String capture(Path files, Map<String, Object> manifest) throws Exception {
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
        if (!child.waitFor(420, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            throw new AssertionError("Listing page Playwright timed out");
        }
        String output = Files.readString(log);
        assertThat(child.exitValue()).as("Listing page Playwright%n%s", output).isZero();
        return output;
    }
}
