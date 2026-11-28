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
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTriggers;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditWorker;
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
 * The common set-up of the browser runs of the rule profile (ADR-067): a server on a random port over a client with two projects, an OWNER and a SELLER, an Etsy account of
 * Alpha with one listing that breaks a verified rule (a title of 160 characters) and a secondary one (15 tags), audited, and a few verdicts of ADR-034 on one rule so the page
 * has one rule to review. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}. {@code scripts/capture-workspace-screens.py} runs with the manifest key the subclass names. Synthetic data only.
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
        "listing-guard.workspace.import-roles=ADMIN,MEMBER",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles({"test", "dev"})
@Import(TestcontainersConfig.class)
abstract class RuleProfilesBrowserBase {

    static final String OWNER_ASSERTION = "rules-owner-fixture";
    static final String SELLER_ASSERTION = "rules-seller-fixture";

    @LocalServerPort int port;
    @MockitoBean CloudflareAccessJwtVerifier verifier;
    @Autowired ClientProvisioning clients;
    @Autowired ConsoleAccountRepository console;
    @Autowired ProjectStore store;
    @Autowired WorkspaceAccounts accounts;
    @Autowired WorkspaceListings listings;
    @Autowired TemplateService templates;
    @Autowired AuditTriggers triggers;
    @Autowired AuditWorker worker;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    /** Makes the data, audits it, and runs the Playwright script with {@code key} set in its manifest. */
    void capture(Path files, String key) throws Exception {
        Client client = clients.createClient("rb" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("owner-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), ConsoleRole.OWNER));
        ConsoleAccount seller = console.saveAndFlush(new ConsoleAccount("seller-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test", client.getId(), ConsoleRole.MEMBER));
        Project alpha = store.createProject(client.getId(), "Alpha", "ALPHA", "The first project");
        store.createProject(client.getId(), "Beta", "BETA", "The second project");
        store.putMember(client.getId(), alpha.id(), seller.getId(), ProjectRole.SELLER, null);
        SellerAccount etsy = accounts.create(client.getId(), Marketplace.ETSY, "Etsy Alpha", null, ExportFormat.XLSM, alpha.id(), null);
        Template template = templates.ensureEtsy(client.getId(), etsy.id());
        Listing listing = insert(client, etsy, template, "ALPHA-1");
        triggers.checkDrift();
        worker.drain();
        for (int i = 0; i < 12; i++) {
            jdbc.update("INSERT INTO finding_verdict (client_id, account_id, pack_id, check_id, finding_position, marketplace_code, rule_id, source, finding_level, "
                    + "analysis_version, verdict) VALUES (?, ?, 'listing-rules', ?, 0, 'ETSY', 'tag_length', 'RULE', 'ERROR', 'v', ?)", client.getId(), owner.getId(),
                    UUID.randomUUID(), i < 4 ? "FALSE_POSITIVE" : "CORRECT");
        }
        when(verifier.verifyEmail(OWNER_ASSERTION)).thenReturn(owner.getEmail());
        when(verifier.verifyEmail(SELLER_ASSERTION)).thenReturn(seller.getEmail());

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put(key, true);
        manifest.put("alpha", alpha.id().toString());
        manifest.put("listing", listing.id().toString());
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
            throw new AssertionError("Rule profile Playwright timed out");
        }
        assertThat(child.exitValue()).as("Rule profile Playwright%n%s", Files.readString(log)).isZero();
    }

    private Listing insert(Client client, SellerAccount account, Template template, String sku) {
        UUID id = UUID.randomUUID();
        String title = "Mug ".repeat(40).strip();
        ObjectNode fields = mapper.createObjectNode();
        fields.put("title", title);
        fields.put("description", "A plain description.");
        var tags = fields.putArray("tags");
        for (int i = 0; i < 15; i++) {
            tags.add("tagnumber" + (char) ('a' + i));
        }
        fields.put("price", "19.99");
        fields.put("quantity", 5);
        fields.put("category", "Mugs");
        fields.put("who_made", "i_did");
        fields.put("when_made", "made_to_order");
        Listing listing = new Listing(id, client.getId(), account.id(), template.id(), sku, null, ListingRole.STANDALONE, title,
                new LinkedHashMap<>(Map.of("title", title, "sku", sku)), fields, "0".repeat(64), null, ListingStatus.DRAFT, ListingSource.IMPORT, null, 0, null, null, null);
        listings.insertAll(client.getId(), List.of(new WorkspaceListings.Write(id, listing, ChangeKind.IMPORT, null, 0)));
        return listings.find(client.getId(), id).orElseThrow();
    }
}
