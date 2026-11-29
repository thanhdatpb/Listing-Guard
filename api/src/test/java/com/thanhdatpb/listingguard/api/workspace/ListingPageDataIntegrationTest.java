package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The data commands and the verdicts on the findings of the workspace (ADR-068 §9): the export names the verdict of each finding and never the note (the person's own words), and
 * the purge deletes the table before the listings it points at.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.listing-page.enabled=true",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB",
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@Import(TestcontainersConfig.class)
class ListingPageDataIntegrationTest {

    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ClientRepository clients;
    @Autowired
    ConsoleAccountRepository console;
    @Autowired
    ProjectStore store;
    @Autowired
    WorkspaceAccounts accounts;
    @Autowired
    ListingEditor editor;
    @Autowired
    WorkspaceFindingFeedback feedback;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate transaction;
    @MockitoBean
    JavaMailSender mailSender;

    @Test
    void theExportNamesTheVerdictsWithoutTheNoteAndThePurgeDeletesThem() throws IOException {
        Client client = provisioning.createClient("pd" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleAccount owner = console.saveAndFlush(new ConsoleAccount("owner-" + UUID.randomUUID() + "@example.test", client.getId(), ConsoleRole.OWNER));
        Actor actor = new Actor(owner.getId(), client.getId(), owner.getEmail(), false, ConsoleRole.OWNER);
        Project project = store.createProject(client.getId(), "Happy", "HAPPY", null);
        SellerAccount shop = accounts.create(client.getId(), Marketplace.ETSY, "Shop", null, ExportFormat.XLSM, project.id(), null);
        Map<String, String> typed = new LinkedHashMap<>();
        typed.put("sku", "DATA-1");
        typed.put("title", "Mug ".repeat(40).strip());
        typed.put("description", "Plain.");
        typed.put("tags", "gift");
        Listing listing = editor.create(actor, shop.id(), typed);
        String audit = jdbc.queryForObject("SELECT input_hash FROM workspace_listing_audit WHERE listing_id = ?", String.class, listing.id());
        Integer position = jdbc.queryForObject("SELECT position FROM workspace_listing_finding WHERE listing_id = ? AND rule_id = 'title_length'", Integer.class, listing.id());
        feedback.record(actor, FeedbackTarget.workspace("listing-rules", listing.id(), position, audit), FeedbackVerdict.FALSE_POSITIVE, "words of the seller");

        WorkspaceDataCommands data = new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(new ByteArrayOutputStream()));
        assertThat(data.counts(client.getId())).containsEntry("workspace_finding_verdict", 1L);
        Client row = clients.findById(client.getId()).orElseThrow();
        Path dir = Files.createTempDirectory("lg-verdict-export");
        try {
            data.export(row, dir.resolve("out").toString(), false);
            String all;
            try (var walk = Files.walk(dir.resolve("out"))) {
                all = walk.filter(Files::isRegularFile).map(p -> {
                    try {
                        return Files.readString(p, StandardCharsets.UTF_8);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }).collect(Collectors.joining("\n"));
            }
            assertThat(all).contains("finding_verdicts").contains("FALSE_POSITIVE").contains("title_length").doesNotContain("words of the seller");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        data.purge(row, WorkspaceDataCommands.confirmationCode(client.getId(), data.counts(client.getId())));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_finding_verdict WHERE client_id = ?", Long.class, client.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ?", Long.class, client.getId())).isZero();
        assertThat(console.findByEmail(owner.getEmail())).isPresent();
    }
}
