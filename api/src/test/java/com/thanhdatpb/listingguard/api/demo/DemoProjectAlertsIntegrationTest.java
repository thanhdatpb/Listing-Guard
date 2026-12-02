package com.thanhdatpb.listingguard.api.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogImporter;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertMailer;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTriggers;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditWorker;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The demo step of ADR-077 §8: the second project of the seed, and a new fictional mark that reaches the people of that project only. */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true", "listing-guard.console.pilot=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.auth-mode=cloudflare-access",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=demo-test",
        "listing-guard.console.access-allowed-domains=example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "listing-guard.demo.enabled=true", "listing-guard.demo.client-name=demo-alerts",
        "listing-guard.demo.catalog-dir=../catalogs/demo",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.import-max-bytes=64KB",
        "listing-guard.workspace.max-template-bytes=64KB",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB",
        "listing-guard.workspace.projects.enabled=true",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "listing-guard.workspace.alerts.mode=project",
        "listing-guard.workspace.alerts.email.enabled=true"
})
@ActiveProfiles("test")
@Import(TestcontainersConfig.class)
class DemoProjectAlertsIntegrationTest {

    private static final String NAME = "demo-alerts";

    @Autowired DemoWorkspaceCommands demo;
    @Autowired DemoCatalogMarks marks;
    @Autowired AuditTriggers triggers;
    @Autowired AuditWorker worker;
    @Autowired JdbcTemplate jdbc;
    @Autowired TrademarkCatalogImporter importer;
    @Autowired TrademarkRulesets rulesets;
    @MockitoBean AlertMailer mailer;
    @MockitoBean JavaMailSender mailSender;

    @Test
    void aNewMarkOfTheDemoReachesTheSecondProjectOnly() throws Exception {
        demo.reset();
        UUID client = demo.seed(1, 42L, "demo-alerts-admin@example.test");
        assertThat(demo.seed(1, 42L, "demo-alerts-admin@example.test")).isEqualTo(client);
        assertThat(jdbc.queryForList("SELECT code FROM workspace_project WHERE client_id = ?", String.class, client)).contains("BETA");
        assertThat(count("workspace_listing", client)).isEqualTo(3);
        audit();
        assertThat(count("workspace_alert", client)).isZero();

        addMark("pending");
        audit();
        assertThat(count("workspace_alert", client)).as("applied for: no alert while include-pending is off").isZero();
        assertThat(sent()).isEmpty();

        addMark("registered");
        audit();
        assertThat(jdbc.queryForList("SELECT l.sku FROM workspace_alert w JOIN workspace_listing l ON l.id = w.listing_id WHERE w.client_id = ? "
                + "ORDER BY l.sku", String.class, client)).containsExactly("BETA-001", "BETA-002");
        assertThat(jdbc.queryForObject("SELECT DISTINCT mark_status_date::text FROM workspace_alert WHERE client_id = ?", String.class, client))
                .isEqualTo("2026-12-01");
        assertThat(sent()).extracting(mail -> mail.get(0)).containsExactlyInAnyOrder("beta-lead+" + NAME + "@example.test",
                "beta-seller+" + NAME + "@example.test");

        // a catalog that is not the DEMO one is never written
        long demoVersion = jdbc.queryForObject("SELECT catalog_version_id FROM demo_workspace WHERE client_id = ?", Long.class, client);
        String other = AuditCatalogFixtures.importCatalog(importer, rulesets, "notdemo-" + UUID.randomUUID().toString().substring(0, 8),
                AuditCatalogFixtures.registered("Qualmark", "N-1"));
        jdbc.update("UPDATE demo_workspace SET catalog_version_id = (SELECT id FROM trademark_catalog_version WHERE version = ?) WHERE client_id = ?",
                other, client);
        assertThatThrownBy(() -> marks.add(NAME, "Vellumquist", "registered", null)).hasMessageContaining("real catalog is never changed");
        jdbc.update("UPDATE demo_workspace SET catalog_version_id = ? WHERE client_id = ?", demoVersion, client);
        assertThatThrownBy(() -> marks.add("no-such-client", "Vellumquist", "registered", null)).hasMessageContaining("no marked demo workspace");
        assertThatThrownBy(() -> marks.add(NAME, "Vellumquist", "cancelled", null)).hasMessageContaining("--status");

        demo.reset();
        assertThat(count("workspace_alert", client)).isZero();
        assertThat(count("workspace_project", client)).isZero();
    }

    private void addMark(String status) throws Exception {
        demo.execute(new DefaultApplicationArguments("demo", "catalog", "add-mark", "--mark=Vellumquist", "--status=" + status,
                "--status-date=2026-12-01"));
    }

    private void audit() {
        triggers.checkDrift();
        worker.drain();
    }

    private List<List<String>> sent() {
        List<List<String>> mails = new ArrayList<>();
        for (var invocation : org.mockito.Mockito.mockingDetails(mailer).getInvocations()) {
            if (invocation.getMethod().getName().equals("send")) {
                mails.add(List.of(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)));
            }
        }
        return mails;
    }

    private long count(String table, UUID client) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE client_id = ?", Long.class, client);
    }
}
