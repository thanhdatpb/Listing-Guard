package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;

/**
 * {@code scripts/vps/measure-listings.sql} (ADR-137), run on the schema of the migrations: what it counts is what "Chất lượng kiểm" counts, its role reads
 * no text, and nothing of it stays. Every client, person, SKU and mark is synthetic.
 */
class MeasureListingsSqlTest extends DashboardBase {

    @Autowired
    private QualityStore store;

    private static String sql() {
        try {
            return Files.readString(Path.of("..", "scripts", "vps", "measure-listings.sql"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Runs the statements as psql does, in one connection, and gives every row of the first column. */
    private List<String> run(String statements) {
        return jdbc.execute((ConnectionCallback<List<String>>) connection -> {
            List<String> lines = new ArrayList<>();
            try (Statement statement = connection.createStatement()) {
                try {
                    boolean rows = statement.execute(statements);
                    while (rows || statement.getUpdateCount() != -1) {
                        if (rows) {
                            try (ResultSet set = statement.getResultSet()) {
                                while (set.next()) {
                                    lines.add(set.getString(1));
                                }
                            }
                        }
                        rows = statement.getMoreResults();
                    }
                } finally {
                    statement.execute("ROLLBACK");
                }
            }
            return lines;
        });
    }

    /** {@code  (p%)} as the script writes a share, or nothing when there is nothing to take a share of. */
    private static String share(long part, long whole) {
        return whole == 0 ? "" : " (" + Math.round(100.0 * part / whole) + "%)";
    }

    private static long[] numbers(String line) {
        return Pattern.compile("[0-9]+").matcher(line).results().mapToLong(result -> Long.parseLong(result.group())).toArray();
    }

    @Test
    void itCountsWhatTheQualityPageCountsByMarketplaceAndNamesNothing() throws SQLException {
        Marked m = marked();
        World w = m.w();
        etsyListing(w, w.seller(), w.alphaShop(), "ET-CLEAN-1", "Plain mug for a friend", "A plain mug.", "mug");
        etsyListing(w, w.seller(), w.alphaShop(), "ET-HELD-1", MARK + " mug for a friend", "A plain mug.", "mug");
        audit();
        nextRequest();

        List<String> lines = run(sql());

        // every client of the database, as the script counts them
        long judged = 0;
        long fix = 0;
        long watch = 0;
        long ok = 0;
        long unchecked = 0;
        long[] parts = new long[4];
        for (UUID client : jdbc.queryForList("SELECT DISTINCT client_id FROM workspace_account", UUID.class)) {
            QualityStore.Scope scope = new QualityStore.Scope(client, true, Set.of());
            QualityStore.Totals totals = store.totals(scope);
            judged += totals.judged();
            fix += totals.fix();
            watch += totals.watch();
            ok += totals.ok();
            unchecked += totals.unchecked();
            for (QualityStore.Parts part : store.parts(scope)) {
                parts[0] += part.trademarkFix();
                parts[1] += part.trademarkWatch();
                parts[2] += part.rulesFix();
                parts[3] += part.rulesWatch();
            }
        }
        long listings = jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE deleted_at IS NULL AND discontinued_at IS NULL", Long.class);
        long never = jdbc.queryForObject("SELECT count(*) FROM workspace_listing l WHERE l.deleted_at IS NULL AND l.discontinued_at IS NULL "
                + "AND NOT EXISTS (SELECT 1 FROM workspace_listing_audit a WHERE a.listing_id = l.id)", Long.class);

        assertThat(lines).startsWith("Tất cả: " + listings + " listing",
                "  đã kiểm đủ " + judged + ": Cần sửa ngay " + fix + share(fix, judged) + ", Nên xem " + watch + share(watch, judged)
                        + ", Ổn " + ok + share(ok, judged),
                "  chưa kiểm xong " + unchecked + ", chưa kiểm lần nào " + never,
                "  Kiểm nhãn hiệu: Cần sửa ngay " + parts[0] + share(parts[0], judged) + ", Nên xem " + parts[1] + share(parts[1], judged),
                "  Trường thiếu và quy tắc sàn: Cần sửa ngay " + parts[2] + share(parts[2], judged) + ", Nên xem " + parts[3] + share(parts[3], judged));
        assertThat(parts[0]).as("the watched mark holds listings").isPositive();
        assertThat(lines).anyMatch(line -> line.startsWith("Etsy: ")).anyMatch(line -> line.startsWith("Amazon: "))
                .anyMatch(line -> line.matches(" {4}nhãn hiệu, \\S+ \\[WATCHLIST]: Cần sửa ngay \\d+, Nên xem \\d+"))
                .contains("  Theo nhóm nguyên nhân (số listing):", "Listing đã kiểm đủ, theo ruleset và catalog của lượt kiểm:")
                .anyMatch(line -> line.contains("trademark="));

        // ADR-144: by marketplace, the places add up to the listings the trademark check holds at each level
        for (String name : List.of("Etsy: ", "Amazon: ")) {
            int start = lines.indexOf(lines.stream().filter(line -> line.startsWith(name)).findFirst().orElseThrow());
            var block = lines.subList(start, lines.size());
            long[] part = numbers(block.stream().filter(line -> line.startsWith("  Kiểm nhãn hiệu: ")).findFirst().orElseThrow().replaceAll("\\([0-9]+%\\)", ""));
            for (int level = 0; level < 2; level++) {
                String prefix = "  kiểm nhãn hiệu giữ ở \"" + (level == 0 ? "Cần sửa ngay" : "Nên xem") + "\": chỉ title/tags ";
                String places = block.stream().filter(line -> line.startsWith(prefix)).findFirst().orElseThrow();
                assertThat(Arrays.stream(numbers(places)).sum()).as(name + places).isEqualTo(part[level]);
            }
        }
        assertThat(lines).anyMatch(line -> line.matches(" {2}kiểm nhãn hiệu giữ ở \"Cần sửa ngay\": chỉ title/tags [1-9].*"));

        // nothing of what a person wrote: no SKU, title, mark, shop, client or address
        List<String> secrets = new ArrayList<>(List.of(MARK, "Alpha Shop", "Amazon Alpha", w.seller().getEmail()));
        secrets.addAll(jdbc.queryForList("SELECT sku FROM workspace_listing WHERE client_id = ?", String.class, w.client()));
        secrets.addAll(jdbc.queryForList("SELECT title FROM workspace_listing WHERE client_id = ? AND title IS NOT NULL", String.class, w.client()));
        secrets.add(jdbc.queryForObject("SELECT name FROM client WHERE id = ?", String.class, w.client()));
        assertThat(String.join("\n", lines)).doesNotContain(secrets.toArray(String[]::new));
    }

    @Test
    void itsRoleReadsNoTextWritesNothingAndDoesNotStay() {
        String sql = sql();
        String asTheRole = sql.substring(0, sql.indexOf("-- the measurement"));
        for (String forbidden : List.of("SELECT title FROM workspace_listing", "SELECT sku FROM workspace_listing", "SELECT mark FROM workspace_listing_finding",
                "SELECT message FROM workspace_listing_finding", "SELECT name FROM workspace_account", "SELECT name FROM client")) {
            assertThatThrownBy(() -> run(asTheRole + forbidden + ";")).as(forbidden).hasStackTraceContaining("permission denied");
        }
        for (String write : List.of("UPDATE workspace_listing SET deleted_at = now()", "DELETE FROM workspace_listing_finding")) {
            assertThatThrownBy(() -> run(asTheRole + write + ";")).as(write).hasStackTraceContaining("read-only transaction");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_roles WHERE rolname = 'lg_measure_tmp'", Long.class)).isZero();
        run(sql);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_roles WHERE rolname = 'lg_measure_tmp'", Long.class)).isZero();
    }
}
