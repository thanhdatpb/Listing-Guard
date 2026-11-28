package com.thanhdatpb.listingguard.api.perf;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * The search box of the listing list reads a trigram index, not the whole table (ADR-065, V62). The statement is the one the real service sends: the test
 * counts the statements of {@code WorkspaceListings.list} (the same wrapper as the query budget), takes the one with the ILIKE and asks PostgreSQL for its
 * plan with the same values, on a table of 100,000 listings that was analysed, with a word that few of them hold (a search for a word that most rows hold is better served by a scan, and PostgreSQL then chooses one). A plan that scans the table in a full pass (a "Seq Scan on workspace_listing")
 * fails the test: that is what the list did before the index and what a change of the statement could bring back.
 */
@SpringBootTest(properties = {
        "listing-guard.workspace.enabled=true",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB"
})
@ActiveProfiles("test")
@Import({TestcontainersConfig.class, CountingDataSourceConfig.class})
class WorkspaceSearchIndexIntegrationTest {

    private static final int LISTINGS = 100_000;

    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    WorkspaceListings listings;

    @Test
    void theIndexesOfV62AreThereAndValid() {
        List<String> definitions = jdbc.queryForList("""
                SELECT pg_get_indexdef(i.indexrelid) FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
                WHERE c.relname IN ('ix_workspace_listing_sku_trgm', 'ix_workspace_listing_title_trgm') AND i.indisvalid ORDER BY c.relname
                """, String.class);
        assertThat(definitions).hasSize(2);
        assertThat(definitions.get(0)).contains("USING gin", "sku gin_trgm_ops", "deleted_at IS NULL");
        assertThat(definitions.get(1)).contains("USING gin", "title gin_trgm_ops", "deleted_at IS NULL");
        assertThat(jdbc.queryForObject("SELECT pg_get_indexdef(i.indexrelid) FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid "
                + "WHERE c.relname = 'ix_workspace_listing_audit_new_risk' AND i.indisvalid", String.class)).contains("(client_id, listing_id)").contains("NEW_RISK");
    }

    @Test
    void aSearchOfThreeLettersOrMoreIsAnsweredFromTheIndexOnALargeTable() throws Exception {
        Client client = provisioning.createClient("ix" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        WorkspacePerfFixture.seed(jdbc, client.getId(), 10, LISTINGS);
        ListingFilter filter = new ListingFilter(null, null, null, null, false, "000421");

        QueryCounter.Counted<?> counted = QueryCounter.count(() -> listings.list(client.getId(), filter, 0));

        List<String> statements = counted.statements().stream().filter(sql -> sql.contains("ILIKE")).toList();
        assertThat(statements).as("the count and the page both filter with the search%n%s", counted.describe()).hasSize(2);
        String like = "%000421%";
        for (String sql : statements) {
            List<Object> values = new ArrayList<>(List.of(client.getId(), like, like));
            if (sql.contains("LIMIT")) {
                values.add(50);
                values.add(0L);
            }
            String plan = String.join("\n", jdbc.queryForList("EXPLAIN " + sql, String.class, values.toArray()));
            assertThat(plan).as(sql + "\n" + plan).contains("Bitmap Index Scan").containsAnyOf("ix_workspace_listing_title_trgm", "ix_workspace_listing_sku_trgm")
                    .doesNotContain("Seq Scan on workspace_listing");
        }
    }

    @Test
    void theSearchFindsTheSameListingsWithTheIndexAsWithout() {
        Client client = provisioning.createClient("ix" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        WorkspacePerfFixture.seed(jdbc, client.getId(), 3, 600);

        var found = listings.list(client.getId(), new ListingFilter(null, null, null, null, false, "COBALT tote"), 0);
        long expected = jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND deleted_at IS NULL "
                + "AND (sku ILIKE '%cobalt tote%' OR title ILIKE '%cobalt tote%')", Long.class, client.getId());

        assertThat(found.total()).isEqualTo(expected).isPositive();
        assertThat(found.items()).allSatisfy(item -> assertThat(item.title().toLowerCase()).contains("cobalt tote"));
        assertThat(listings.list(client.getId(), new ListingFilter(null, null, null, null, false, "100%_"), 0).total())
                .as("a percent sign and an underscore are letters of the search, not wildcards").isZero();
    }
}
