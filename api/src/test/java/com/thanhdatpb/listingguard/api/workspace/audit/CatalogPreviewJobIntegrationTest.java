package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.ListingGuardApplication;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogImporter;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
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
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The one-shot job {@code catalog-preview} as the script starts it: on the api's settings, here those of a server with the parts of the workspace on.
 * It runs on its own database, so that the totals are of the listings made here.
 */
@Testcontainers
class CatalogPreviewJobIntegrationTest {

    /** The settings of the Console for the context that seeds: the job binds them itself. */
    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ConsoleProperties.class)
    static class ConsoleSettings {
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    /** A server with most parts on, as deploy/env.pilot.example sets them: the job must start with them all. */
    private static String[] server(String... more) {
        return Stream.concat(Stream.of(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.mail.host=localhost",
                "--spring.servlet.multipart.max-file-size=25MB",
                "--spring.servlet.multipart.max-request-size=60MB",
                "--listing-guard.console.enabled=true",
                "--listing-guard.console.base-url=https://console.example.test",
                "--listing-guard.console.mail-from=noreply@example.test",
                "--listing-guard.console.mode=workspace",
                "--listing-guard.console.role-home.enabled=true",
                "--listing-guard.console.auth-mode=CLOUDFLARE_ACCESS",
                "--listing-guard.console.access.team-domain=example.cloudflareaccess.com",
                "--listing-guard.console.access.aud=synthetic-audience",
                "--listing-guard.app.nav.enabled=true",
                "--listing-guard.fixes.enabled=true",
                "--listing-guard.phrase-screening.enabled=true",
                "--listing-guard.workspace.enabled=true",
                "--listing-guard.workspace.import-max-bytes=64KB",
                "--listing-guard.workspace.max-template-bytes=64KB",
                "--listing-guard.workspace.audit.enabled=true",
                "--listing-guard.workspace.audit.auto-start=false",
                "--listing-guard.workspace.projects.enabled=true",
                "--listing-guard.workspace.rule-profiles.enabled=true",
                "--listing-guard.workspace.listing-page.enabled=true",
                "--listing-guard.workspace.listing-preview.enabled=true",
                "--listing-guard.workspace.families.enabled=true",
                "--listing-guard.workspace.families.variations.enabled=true",
                "--listing-guard.workspace.template-requirements.enabled=true",
                "--listing-guard.workspace.queue.enabled=true",
                "--listing-guard.workspace.dashboards.enabled=true",
                "--listing-guard.workspace.duplicates.enabled=true",
                "--listing-guard.workspace.alerts.mode=project",
                "--listing-guard.trademark.activation.follow=true",
                "--listing-guard.trademark.activation.refresh-interval=1h"), Stream.of(more)).toArray(String[]::new);
    }

    @Test
    void countsTheListingsThatWouldChangeLevelAndWritesNothing() {
        String next;
        try (ConfigurableApplicationContext app = new SpringApplicationBuilder(ListingGuardApplication.class, ConsoleSettings.class).web(WebApplicationType.NONE)
                .profiles("test").run(server())) {
            next = seed(app);
        }
        Map<String, Long> before = rows();

        String said = run("--catalog=" + next);

        String report = said.substring(said.indexOf(CatalogPreviewRunner.BEGIN), said.indexOf(CatalogPreviewRunner.END));
        assertThat(report).contains("Xem trước catalog " + next, "kiểm thử 2 trên 2 listing đang bán, không ghi gì.", "Giữ nguyên mức: 1", "Đổi mức: 1",
                "Ổn → Cần sửa ngay: 1").doesNotContain("Không kiểm được", "BLUE OTTER", "Blue otter");
        assertThat(rows()).isEqualTo(before);
    }

    private String run(String option) {
        PrintStream before = System.out;
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(said, true, StandardCharsets.UTF_8));
            // the profiles the script gives the job
            new SpringApplicationBuilder(ListingGuardApplication.class).web(WebApplicationType.NONE).profiles("prod", "catalog-preview")
                    .run(server(option)).close();
        } finally {
            System.setOut(before);
        }
        return said.toString(StandardCharsets.UTF_8);
    }

    /** One served catalog, a newer one that was only imported, and two listings on sale of which the newer catalog knows a name in one. */
    private static String seed(ConfigurableApplicationContext app) {
        ClientProvisioning provisioning = app.getBean(ClientProvisioning.class);
        WorkspaceListings listings = app.getBean(WorkspaceListings.class);
        TrademarkCatalogImporter importer = app.getBean(TrademarkCatalogImporter.class);
        TrademarkRulesets rulesets = app.getBean(TrademarkRulesets.class);
        Client client = provisioning.createClient("preview" + UUID.randomUUID().toString().substring(0, 8));
        ConsoleAccount admin = app.getBean(ConsoleAccountRepository.class)
                .saveAndFlush(new ConsoleAccount("admin@example.test", client.getId(), ConsoleRole.ADMIN));
        SellerAccount shop = app.getBean(WorkspaceAccounts.class).create(client.getId(), Marketplace.ETSY, "Preview shop", "Nobrand", ExportFormat.XLSM);
        Template template = app.getBean(TemplateService.class).ensureEtsy(client.getId(), shop.id());
        ObjectMapper mapper = app.getBean(ObjectMapper.class);
        for (String[] row : new String[][] {{"A-1", "Blue otter ceramic mug"}, {"A-2", "Plain ceramic mug"}, {"A-3", "Blue otter old mug"}}) {
            ObjectNode fields = mapper.createObjectNode();
            fields.put("title", row[1]);
            fields.put("description", "A white mug with a small drawing, made to order.");
            fields.putArray("tags").add("ceramic mug").add("gift mug");
            fields.put("price", "19.99");
            fields.put("quantity", 5);
            fields.put("category", "Mugs");
            fields.put("who_made", "i_did");
            fields.put("when_made", "made_to_order");
            UUID id = UUID.randomUUID();
            Listing listing = new Listing(id, client.getId(), shop.id(), template.id(), row[0], null, ListingRole.STANDALONE, row[1],
                    new LinkedHashMap<>(Map.of("title", row[1])), fields, "0".repeat(64), null, ListingStatus.DRAFT, ListingSource.IMPORT, null, 0, null,
                    null, null);
            listings.insertAll(client.getId(), List.of(new WorkspaceListings.Write(id, listing, ChangeKind.IMPORT, admin.getId(), 0)));
        }
        // a listing that is not on sale any more is not checked
        app.getBean(JdbcTemplate.class).update("UPDATE workspace_listing SET discontinued_at = now() WHERE sku = 'A-3'");
        String served = AuditCatalogFixtures.importCatalog(importer, rulesets, "preview-old", AuditCatalogFixtures.registered("Acme Rocket", "S-1"));
        app.getBean(CatalogActivations.class).activate(served, CatalogActivations.Reason.MANUAL, null, "test");
        return AuditCatalogFixtures.importCatalog(importer, rulesets, "preview-new", AuditCatalogFixtures.registered("Acme Rocket", "S-1"),
                AuditCatalogFixtures.registered("Blue Otter", "S-2"));
    }

    /** The rows of every table: the job may add, and take away, none. */
    private static Map<String, Long> rows() {
        JdbcTemplate jdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()));
        Map<String, Long> rows = new java.util.TreeMap<>();
        for (String table : jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = 'public'", String.class)) {
            rows.put(table, jdbc.queryForObject("SELECT count(*) FROM \"" + table + "\"", Long.class));
        }
        return rows;
    }
}
