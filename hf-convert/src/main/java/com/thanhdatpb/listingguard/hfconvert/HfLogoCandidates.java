package com.thanhdatpb.listingguard.hfconvert;

import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The live marks with a drawing (drawing code 2, a design without words, or 3, a design with words) of the owners an operator lists: what a person picks the
 * gallery of logos from (ADR-118). An owner matches when the whole name is the same without punctuation, case and legal suffix, for the latest party of the
 * mark's latest record. The dataset holds no drawing, only that there is one.
 */
final class HfLogoCandidates {

    /**
     * @param owners       the names asked for
     * @param linesWithout the lines of the file whose owner has no such mark
     */
    record Result(int owners, long marks, List<Integer> linesWithout) {
    }

    private static final int MAX_OWNERS = 2_000;

    private final HfConvertFilters filters;
    private final HfCatalogConverter duckdb;

    HfLogoCandidates(HfConvertFilters filters, HfCatalogConverter duckdb) {
        this.filters = filters;
        this.duckdb = duckdb;
    }

    /** The lines of the operator's file; a comment or an empty line stays as an empty name, so that a line keeps its number. */
    static List<String> owners(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(line -> line.replace("\uFEFF", "").strip())
                .map(line -> line.startsWith("#") ? "" : line).toList();
        long names = lines.stream().filter(line -> !line.isEmpty()).count();
        if (names == 0 || names > MAX_OWNERS) {
            throw new IllegalArgumentException("--logo-candidates needs 1 to " + MAX_OWNERS + " owners, one a line; the file has " + names + ".");
        }
        return lines;
    }

    Result write(HfDataset dataset, List<String> owners, HfOwnerColumns owner, Path target) throws IOException {
        if (!(dataset instanceof HfDataset.Local local)) {
            throw new HfConvertException("--logo-candidates reads a downloaded dataset only; pass --input=<folder inside catalogs/raw>.");
        }
        List<HfDataset.ParquetFile> cases = local.files(HfDataset.CASE_FILE);
        List<HfDataset.ParquetFile> classes = local.files(HfDataset.INTL_CLASS);
        List<HfDataset.ParquetFile> parties = local.files(owner.table());
        try (Connection connection = duckdb.open(dataset)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TEMP TABLE asked (line INTEGER, raw VARCHAR)");
            }
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO asked VALUES (?, ?)")) {
                for (int i = 0; i < owners.size(); i++) {
                    if (!owners.get(i).isEmpty()) {
                        insert.setInt(1, i + 1);
                        insert.setString(2, owners.get(i));
                        insert.execute();
                    }
                }
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TEMP TABLE wanted AS SELECT line, " + HfCatalogConverter.ownerName("raw", owner) + " AS name FROM asked");
                statement.execute(marks(cases, classes, parties, owner));
            }
            return new Result((int) owners.stream().filter(name -> !name.isEmpty()).count(), csv(connection, target), linesWithout(connection));
        } catch (SQLException e) {
            throw new HfConvertException("DuckDB failed: " + e.getMessage(), e);
        }
    }

    /** The marks of the owners first, so that the whole case file is never sorted. */
    private String marks(List<HfDataset.ParquetFile> cases, List<HfDataset.ParquetFile> classes, List<HfDataset.ParquetFile> parties,
                         HfOwnerColumns o) {
        String live = filters.statusCodes().keySet().stream().map(HfCatalogConverter::literal).collect(Collectors.joining(", ", "[", "]"));
        String party = "TRY_CAST(trim(" + o.party() + ") AS INTEGER)";
        return """
                CREATE TEMP TABLE marks AS
                WITH named AS (
                    SELECT DISTINCT %1$s AS serial FROM read_parquet(%2$s) WHERE %3$s IN (SELECT name FROM wanted WHERE name IS NOT NULL)
                ), latest AS (
                    SELECT c.serial_no AS serial, c.status_cd, trim(c.mark_draw_cd) AS draw, c.file_dt_source AS dt, c.file_name_source AS fn
                    FROM read_parquet(%4$s) c SEMI JOIN named n ON n.serial = c.serial_no
                    WHERE regexp_full_match(c.serial_no, '[0-9]{8}')
                    QUALIFY row_number() OVER (PARTITION BY c.serial_no ORDER BY c.file_dt_source DESC NULLS LAST, c.file_name_source DESC NULLS LAST) = 1
                ), live AS (
                    SELECT * FROM latest WHERE list_contains(%5$s, status_cd) AND left(draw, 1) IN ('2', '3')
                ), latest_party AS (
                    SELECT l.serial, l.status_cd, l.dt, l.fn, o.raw, o.name
                    FROM live l JOIN (SELECT %1$s AS serial, %6$s AS raw, %3$s AS name, %7$s AS party, %8$s AS dt, %9$s AS fn FROM read_parquet(%2$s)
                                      WHERE %7$s BETWEEN %10$d AND %11$d) o
                      ON o.serial = l.serial AND o.dt IS NOT DISTINCT FROM l.dt AND o.fn IS NOT DISTINCT FROM l.fn
                    QUALIFY o.party = max(o.party) OVER (PARTITION BY l.serial)
                ), owned AS (
                    SELECT p.serial, any_value(p.status_cd) AS status_cd, any_value(p.dt) AS dt, any_value(p.fn) AS fn, min(p.raw) AS owner, min(w.line) AS line
                    FROM latest_party p JOIN wanted w ON w.name = p.name GROUP BY p.serial
                ), of_class AS (
                    SELECT i.serial_no AS serial, i.file_dt_source AS dt, i.file_name_source AS fn,
                           array_to_string(list_sort(list(DISTINCT TRY_CAST(i.intl_class_cd AS INTEGER))), ' ') AS classes
                    FROM read_parquet(%12$s) i SEMI JOIN owned ON owned.serial = i.serial_no
                    WHERE TRY_CAST(i.intl_class_cd AS INTEGER) BETWEEN 1 AND 45 GROUP BY ALL
                )
                SELECT owned.serial, owned.owner, coalesce(k.classes, '') AS classes, owned.status_cd, owned.line
                FROM owned LEFT JOIN of_class k
                  ON k.serial = owned.serial AND k.dt IS NOT DISTINCT FROM owned.dt AND k.fn IS NOT DISTINCT FROM owned.fn
                """.formatted(o.serial(), HfCatalogConverter.list(parties), HfCatalogConverter.ownerName(o.name(), o), HfCatalogConverter.list(cases), live,
                o.name(), party, o.date(), o.file(), o.firstParty(), o.lastParty(), HfCatalogConverter.list(classes));
    }

    private long csv(Connection connection, Path target) throws SQLException, IOException {
        long marks = 0;
        try (BufferedWriter out = Files.newBufferedWriter(target, StandardCharsets.UTF_8);
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT serial, owner, classes, status_cd FROM marks ORDER BY upper(owner), serial")) {
            out.write("serial,owner,classes,status\n");
            while (rows.next()) {
                MarkStatus status = filters.statusCodes().get(rows.getString(4));
                out.write(rows.getString(1) + ",\"" + rows.getString(2).replaceAll("\\s+", " ").strip().replace("\"", "\"\"") + "\"," + rows.getString(3)
                        + "," + status + "\n");
                marks++;
            }
        }
        return marks;
    }

    private static List<Integer> linesWithout(Connection connection) throws SQLException {
        Set<Integer> lines = new TreeSet<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT line FROM wanted WHERE name IS NULL OR name NOT IN (SELECT w.name FROM marks m "
                     + "JOIN wanted w ON w.line = m.line)")) {
            while (rows.next()) {
                lines.add(rows.getInt(1));
            }
        }
        return new ArrayList<>(lines);
    }
}
