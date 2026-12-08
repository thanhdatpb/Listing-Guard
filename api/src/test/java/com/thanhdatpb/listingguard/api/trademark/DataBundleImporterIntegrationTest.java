package com.thanhdatpb.listingguard.api.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.ListingGuardApplication;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogFormatException;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogImport;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogManifest;
import com.thanhdatpb.listingguard.trademark.catalog.load.DataBundleManifest;
import com.thanhdatpb.listingguard.trademark.catalog.load.NormalizationIdentity;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class DataBundleImporterIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void dbProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    DataBundleImporter bundleImporter;

    @Autowired
    TrademarkCatalogImporter catalogImporter;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @TempDir
    Path work;

    @Test
    void importsEnrichedCatalogColumnsAndDeduplicatedDataBundleIdempotently() throws Exception {
        Path rawDir = Files.createDirectories(work.resolve("raw"));
        String jsonl2 = """
                {"mark":"Kestrelia","status":"REGISTERED","nice_classes":[25],"source_id":"9001","drawing_code":4,"register":"PRINCIPAL"}
                {"mark":"Vespera","status":"PENDING","nice_classes":[21],"source_id":"9002","drawing_code":3,"register":"SUPPLEMENTAL"}
                """;
        byte[] catBytes = jsonl2.getBytes(StandardCharsets.UTF_8);
        Files.write(rawDir.resolve("enriched.jsonl"), catBytes);
        var ruleset = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-11b.yaml");
        var entry = CatalogManifest.Entry.single(
                "enriched-step2", "enriched.jsonl", CatalogImport.SIGNALS_FORMAT_VERSION,
                "Synthetic", "https://example.invalid/enriched", "test only",
                LocalDate.of(2026, 12, 8), CatalogImport.sha256(catBytes),
                Set.of(21, 25), Set.of(com.thanhdatpb.listingguard.trademark.catalog.MarkStatus.REGISTERED,
                        com.thanhdatpb.listingguard.trademark.catalog.MarkStatus.PENDING));
        var catResult = catalogImporter.importCatalog(
                entry, rawDir, new TextNormalizer(ruleset.normalization()), NormalizationIdentity.of(ruleset));

        PostgresTrademarkCatalog pgCatalog = new PostgresTrademarkCatalog(
                jdbc, transactions, catResult.catalogVersionId(), catResult.catalog().version());
        Map<String, CatalogMark> marks = pgCatalog.findExact(List.of("kestrelia", "vespera"));
        assertThat(marks.get("kestrelia").drawingCode()).isEqualTo(4);
        assertThat(marks.get("kestrelia").register()).isEqualTo(MarkRegister.PRINCIPAL);
        assertThat(marks.get("vespera").drawingCode()).isEqualTo(3);
        assertThat(marks.get("vespera").register()).isEqualTo(MarkRegister.SUPPLEMENTAL);

        Path bundleDir = Files.createDirectories(rawDir.resolve("bundle-step2"));
        String sharedGoodsText = "Ceramic mugs and printed t-shirts";
        String goodsSha = CatalogImport.sha256(sharedGoodsText.getBytes(StandardCharsets.UTF_8));
        List<DataBundleManifest.BundleFile> files = new ArrayList<>();
        files.add(writeBundleFile(bundleDir, DataBundleManifest.Role.TM_TEXT_STATS, "tm_text_stats.jsonl",
                "{\"normalized\":\"kestrelia\",\"live_serial_count\":1,\"distinct_owner_count\":1,"
                        + "\"nice_class_count\":1,\"dictionary_word\":false,\"word_zipf\":1.4,"
                        + "\"char_length\":9,\"word_count\":1,\"distinctiveness_tier\":\"STRONG\","
                        + "\"distinctiveness_reason\":\"UNIQUE_OWNER_WORD\"}\n"));
        files.add(writeBundleFile(bundleDir, DataBundleManifest.Role.TM_OWNER, "tm_owner.jsonl",
                "{\"serial_no\":\"9001\",\"owner_id\":\"own1\",\"normalized_owner_name\":\"ACME\","
                        + "\"raw_owner_name\":\"Acme LLC\"}\n"));
        files.add(writeBundleFile(bundleDir, DataBundleManifest.Role.TM_OWNER_STATS, "tm_owner_stats.jsonl",
                "{\"owner_id\":\"own1\",\"normalized_owner_name\":\"ACME\",\"live_portfolio_size\":2,"
                        + "\"opposition_count\":1,\"cancellation_count\":0}\n"));
        files.add(writeBundleFile(bundleDir, DataBundleManifest.Role.TM_DISCLAIMER, "tm_disclaimer.jsonl",
                "{\"serial_no\":\"9001\",\"disclaimed_text\":\"MUGS\"}\n"));
        files.add(writeBundleFile(bundleDir, DataBundleManifest.Role.TM_GOODS, "tm_goods.jsonl",
                "{\"serial_no\":\"9001\",\"nice_class\":25,\"text_sha256\":\"" + goodsSha + "\",\"goods_text\":\"" + sharedGoodsText + "\"}\n"
                        + "{\"serial_no\":\"9002\",\"nice_class\":21,\"text_sha256\":\"" + goodsSha + "\",\"goods_text\":\"" + sharedGoodsText + "\"}\n"));
        files.add(writeBundleFile(bundleDir, DataBundleManifest.Role.TM_SERIAL_META, "tm_serial_meta.jsonl",
                "{\"serial_no\":\"9001\",\"normalized\":\"kestrelia\",\"drawing_code\":4,\"register\":\"PRINCIPAL\","
                        + "\"design_code_count\":0,\"prior_mark_count\":1,\"classification_count\":1,"
                        + "\"opposition_count\":1,\"cancellation_count\":0}\n"));
        files.add(writeBundleFile(bundleDir, DataBundleManifest.Role.FAMOUS_ENTITY, "famous_entity.jsonl",
                "{\"wikidata_id\":\"Q101\",\"label\":\"Kestrelia Brand\",\"normalized_label\":\"kestrelia brand\","
                        + "\"aliases\":[\"Kestrelia\"],\"normalized_aliases\":[\"kestrelia\"],"
                        + "\"kind\":\"BRAND\",\"bundle_version\":\"bundle-step2\"}\n"));

        DataBundleManifest manifest = new DataBundleManifest(
                DataBundleManifest.FORMAT,
                "bundle-step2",
                catResult.catalog().version(),
                Instant.parse("2026-12-08T10:00:00Z"),
                "none",
                List.of(new DataBundleManifest.Source(
                        "uspto_hf", "synthetic", "https://example.invalid/ds", "rev-1",
                        "CC0-1.0", LocalDate.of(2026, 12, 8), "a".repeat(64))),
                files,
                Map.of("drawing_codes", "lookup-verified"));
        Files.writeString(bundleDir.resolve(DataBundleManifest.MANIFEST_FILE), manifest.toYaml(), StandardCharsets.UTF_8);

        DataBundleImporter.Result first = bundleImporter.importBundle(bundleDir);
        assertThat(first.outcome()).isEqualTo(DataBundleImporter.Outcome.IMPORTED);
        assertThat(first.rowsLoaded().get(DataBundleManifest.Role.TM_GOODS)).isEqualTo(2L);

        // Two tm_goods rows share one deduplicated tm_goods_text row.
        assertThat(scalar("SELECT count(*) FROM tm_goods WHERE bundle_id = " + first.bundleId())).isEqualTo(2);
        assertThat(scalar("SELECT count(*) FROM tm_goods_text WHERE text_sha256 = '" + goodsSha + "'")).isEqualTo(1);
        assertThat(scalar("SELECT live_portfolio_size FROM tm_owner_stats WHERE bundle_id = " + first.bundleId()
                + " AND owner_id = 'own1'")).isEqualTo(2);

        PostgresFamousEntityLookup famousLookup = new PostgresFamousEntityLookup(jdbc, first.bundleId());
        Map<String, List<FamousEntity>> famousMatches = famousLookup.findByNormalizedForms(List.of("kestrelia", "unknown"));
        assertThat(famousMatches).containsOnlyKeys("kestrelia");
        assertThat(famousMatches.get("kestrelia").get(0).wikidataId()).isEqualTo("Q101");

        // Re-importing the exact same bundle is idempotent.
        DataBundleImporter.Result second = bundleImporter.importBundle(bundleDir);
        assertThat(second.outcome()).isEqualTo(DataBundleImporter.Outcome.ALREADY_IMPORTED);
        assertThat(second.bundleId()).isEqualTo(first.bundleId());

        // Tampering a file refuses before DB write.
        Files.writeString(bundleDir.resolve("tm_disclaimer.jsonl"),
                "{\"serial_no\":\"9001\",\"disclaimed_text\":\"TAMPERED\"}\n", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> bundleImporter.importBundle(bundleDir))
                .isInstanceOf(CatalogFormatException.class)
                .hasMessageContaining("SHA-256 differs");

        // CLI runner supports --bundle=
        Path tamperedCliManifest = Files.writeString(bundleDir.resolve("tm_disclaimer.jsonl"),
                "{\"serial_no\":\"9001\",\"disclaimed_text\":\"MUGS\"}\n", StandardCharsets.UTF_8);
        new SpringApplicationBuilder(ListingGuardApplication.class).web(WebApplicationType.NONE)
                .profiles("trademark-import")
                .run(
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--listing-guard.trademark.catalogs-dir=" + work,
                        "--bundle=bundle-step2")
                .close();
        assertThat(scalar("SELECT count(*) FROM tm_data_bundle WHERE version = 'bundle-step2'")).isEqualTo(1);
        assertThat(tamperedCliManifest).isNotNull();
    }

    private int scalar(String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static DataBundleManifest.BundleFile writeBundleFile(
            Path dir, DataBundleManifest.Role role, String name, String content) throws Exception {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        Files.write(dir.resolve(name), bytes);
        long rows = content.lines().filter(l -> !l.isBlank()).count();
        return new DataBundleManifest.BundleFile(role, name, DataBundleManifest.FILE_FORMAT_JSONL_1, rows,
                CatalogImport.sha256(bytes));
    }
}
