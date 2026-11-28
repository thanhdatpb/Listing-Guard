package com.thanhdatpb.listingguard.api.perf;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * The "new risk" number of the menu of the workspace mode (ADR-064, ADR-065) is read from the index of the new risks (V62) and is the same number as the count of the audit states of every
 * listing, for a whole client and for one person; another client's rows are never in it, a deleted listing is not counted, and the statement uses the partial index.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.audit.auto-start=false",
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class AuditNewRiskCountIntegrationTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    org.springframework.mail.javamail.JavaMailSender mailSender;

    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository accounts;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    AuditStore store;

    private Client client() {
        return provisioning.createClient("nr" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
    }

    private void audit(UUID clientId, String state, int every) {
        // one audit row of this state for every n-th listing of the client
        jdbc.update("INSERT INTO workspace_listing_audit (listing_id, client_id, account_id, state, input_hash, analysis_version, trademark_ran, listing_version) "
                + "SELECT id, client_id, account_id, ?, content_hash, repeat('a', 64), true, 0 FROM (SELECT l.*, row_number() OVER (ORDER BY sku) AS n FROM workspace_listing l "
                + "WHERE client_id = ? AND NOT EXISTS (SELECT 1 FROM workspace_listing_audit x WHERE x.listing_id = l.id)) t WHERE n % ? = 0", state, clientId, every);
    }

    @Test
    void theCountIsTheSameAsTheCountOfAllTheStatesForTheWholeClientAndForOnePerson() {
        Client mine = client();
        Client other = client();
        WorkspacePerfFixture.seed(jdbc, mine.getId(), 3, 600);
        WorkspacePerfFixture.seed(jdbc, other.getId(), 3, 300);
        UUID person = accounts.saveAndFlush(new ConsoleAccount("nr-" + UUID.randomUUID() + "@example.test", mine.getId(), ConsoleRole.MEMBER)).getId();
        jdbc.update("UPDATE workspace_listing SET owner_account_id = ? WHERE client_id = ? AND sku IN (SELECT sku FROM workspace_listing WHERE client_id = ? ORDER BY sku LIMIT 100)",
                person, mine.getId(), mine.getId());
        audit(mine.getId(), "NEW_RISK", 7);
        audit(mine.getId(), "ERROR", 5);
        audit(mine.getId(), "CLEAN", 3);
        audit(other.getId(), "NEW_RISK", 2);
        // a deleted listing with a new risk is not counted
        jdbc.update("UPDATE workspace_listing SET deleted_at = now() WHERE id = (SELECT l.id FROM workspace_listing l JOIN workspace_listing_audit a ON a.listing_id = l.id "
                + "WHERE l.client_id = ? AND a.state = 'NEW_RISK' LIMIT 1)", mine.getId());

        long all = store.newRiskCount(mine.getId(), null);
        long own = store.newRiskCount(mine.getId(), person);

        assertThat(all).isPositive().isEqualTo(store.counts(mine.getId(), null).newRisk());
        assertThat(own).isEqualTo(store.counts(mine.getId(), person).newRisk()).isLessThan(all);
        assertThat(store.newRiskCount(other.getId(), null)).isEqualTo(store.counts(other.getId(), null).newRisk()).isPositive();
        assertThat(store.newRiskCount(UUID.randomUUID(), null)).isZero();
    }

    @Test
    void theStatementReadsThePartialIndexOfTheNewRisks() throws Exception {
        Client mine = client();
        WorkspacePerfFixture.seed(jdbc, mine.getId(), 5, 20_000);
        audit(mine.getId(), "NEW_RISK", 40);
        audit(mine.getId(), "CLEAN", 2);
        jdbc.execute("ANALYZE workspace_listing_audit");

        QueryCounter.Counted<Long> counted = QueryCounter.count(() -> store.newRiskCount(mine.getId(), null));

        assertThat(counted.statements()).hasSize(1);
        String plan = String.join("\n", jdbc.queryForList("EXPLAIN " + counted.statements().get(0), String.class, mine.getId()));
        assertThat(plan).as(plan).contains("ix_workspace_listing_audit_new_risk").doesNotContain("Seq Scan on workspace_listing_audit");
        assertThat(counted.result()).isEqualTo(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_audit WHERE client_id = ? AND state = 'NEW_RISK'", Long.class,
                mine.getId()));
        assertThat(List.of(counted.result())).allMatch(count -> count > 0);
    }
}
