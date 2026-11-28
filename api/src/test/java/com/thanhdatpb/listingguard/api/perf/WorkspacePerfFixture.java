package com.thanhdatpb.listingguard.api.perf;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A client with seller accounts and many workspace listings, written straight into the tables with {@code generate_series} (a test that needs
 * thousands of rows cannot go through the import). Every text is invented ("Synthetic Amber Mug 000042"); the rows are of the client given and of
 * no other, and the table is analysed so the planner sees the real size. The same shape as {@code scripts/seed-perf-data.sh}.
 */
final class WorkspacePerfFixture {

    private WorkspacePerfFixture() {
    }

    record Seeded(List<UUID> accounts, int listings) {
    }

    static Seeded seed(JdbcTemplate jdbc, UUID clientId, int accounts, int listings) {
        for (int n = 1; n <= accounts; n++) {
            jdbc.update("INSERT INTO workspace_account (client_id, marketplace, name, brand) VALUES (?, ?, ?, ?)", clientId,
                    n % 3 == 0 ? "ETSY" : "AMAZON", "Perf Account " + String.format("%02d", n), "Synthetic Brand " + n);
        }
        jdbc.update("INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, "
                + "columns, header_hash) SELECT a.client_id, a.id, CASE WHEN a.marketplace = 'ETSY' THEN 'ETSY_FIELDS' ELSE 'AMAZON_BULK' END, 1, "
                + "'BUILTIN', 1, 2, '[]'::jsonb, '[]'::jsonb, repeat('0', 64) FROM workspace_account a WHERE a.client_id = ?", clientId);
        List<UUID> ids = jdbc.queryForList("SELECT id FROM workspace_account WHERE client_id = ? ORDER BY name", UUID.class, clientId);
        jdbc.update("""
                INSERT INTO workspace_listing (client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source)
                SELECT a.client_id, a.id, t.id,
                       'PERF-' || lpad(g::text, 7, '0'),
                       CASE WHEN g % 5 = 0 THEN NULL ELSE 'PERF-' || lpad((g - (g % 5))::text, 7, '0') END,
                       CASE WHEN g % 5 = 0 THEN 'PARENT' ELSE 'CHILD' END,
                       'Synthetic ' || (ARRAY['Amber','Cobalt','Linen','Sage','Ivory'])[1 + (g % 5)] || ' '
                           || (ARRAY['Mug','Tote Bag','Poster','Pillow Cover','Candle'])[1 + ((g / 5) % 5)] || ' ' || lpad(g::text, 6, '0'),
                       '{}'::jsonb, '{}'::jsonb, encode(sha256(convert_to('perf-' || g, 'UTF8')), 'hex'),
                       CASE WHEN g % 10 < 7 THEN 'DRAFT' ELSE 'READY_TO_EXPORT' END, 'IMPORT'
                FROM generate_series(1, ?) g
                JOIN (SELECT id, client_id, row_number() OVER (ORDER BY name) AS rn FROM workspace_account WHERE client_id = ?) a
                  ON a.rn = 1 + (g % ?)
                JOIN workspace_template t ON t.account_id = a.id AND t.client_id = a.client_id
                """, listings, clientId, accounts);
        jdbc.execute("ANALYZE workspace_listing");
        jdbc.execute("ANALYZE workspace_account");
        return new Seeded(ids, listings);
    }
}
