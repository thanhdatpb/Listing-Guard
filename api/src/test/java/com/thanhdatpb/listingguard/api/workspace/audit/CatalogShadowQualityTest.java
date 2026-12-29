package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.HfSnapshotFixtures;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.image-text.auto-start=false"})
class CatalogShadowQualityTest extends CatalogShadowFixtureBase {
    private static final String ASSET_DIRECTORY = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void assetDirectory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> ASSET_DIRECTORY);
    }

    @Test
    void comparesReviewedHfSnapshotsWithFullPostgresReferenceAndNoOfficialWrites() throws Exception {
        Path fixtures = Path.of("../eval/trademark/quality/tm-hf01");
        var manifest = mapper.readTree(Files.readAllBytes(fixtures.resolve("manifest.json")));
        byte[] bytes = Files.readAllBytes(fixtures.resolve("shadow-cases.json"));
        assertThat(sha(bytes)).isEqualTo(manifest.path("shadowCases").path("sha256").asText());
        var fixture = mapper.readTree(bytes);
        assertThat(fixture.path("schemaVersion").asInt()).isOne();
        World w = world();
        var previous = HfSnapshotFixtures.write(directory, "a".repeat(40), LocalDate.of(2026, 1, 1),
                HfSnapshotFixtures.COVERAGE, fixtureRecords(fixture.path("previous"))).importWith(importer, trademarkRulesets);
        var candidate = HfSnapshotFixtures.write(directory, "b".repeat(40), LocalDate.of(2026, 1, 2),
                HfSnapshotFixtures.COVERAGE, fixtureRecords(fixture.path("candidate"))).importWith(importer, trademarkRulesets);
        var pair = comparisons.compare(previous, candidate, 1);
        assertThat(pair.status()).isEqualTo("COMPLETE");
        assertThat(pair.duplicates()).isZero();
        var changeCounts = manifest.path("expectedChangeCounts");
        assertThat(pair.added()).isEqualTo(changeCounts.path("added").asLong());
        assertThat(pair.changed()).isEqualTo(changeCounts.path("changed").asLong());
        assertThat(pair.removed()).isEqualTo(changeCounts.path("removed").asLong());
        for (JsonNode sample : fixture.path("listings")) {
            var listing = listing(w, sample.path("id").asText(), sample.path("title").asText());
            if (sample.has("design")) {
                jdbc.update("UPDATE workspace_listing SET design_text = ? WHERE client_id = ? AND id = ?",
                        sample.path("design").asText(), w.client(), listing.id());
            }
            int position = 0;
            for (JsonNode text : sample.path("ocr")) {
                addQualityPicture(w, listing, position++, "DONE", text.asText());
            }
        }
        insert(w.team(), w.shopB(), w.templateB(), "hf-cross-account", fields("Lunex", "fixture"), w.sellerB().getId());
        var foreign = team();
        var foreignShop = etsyShop(foreign, "Another HF fixture tenant");
        insert(foreign, foreignShop, etsyTemplate(foreign, foreignShop), "hf-cross-tenant", fields("Lunex", "fixture"), null);
        int audits = count("workspace_listing_audit");
        int alerts = count("workspace_alert");
        int jobs = count("workspace_audit_run");
        var active = activations.current();
        var request = request(pair.id(), w, "hf-quality", 2);
        var result = shadow().run(request);
        assertThat(result.state()).isEqualTo("COMPLETE");
        assertThat(result.population()).isEqualTo(fixture.path("listings").size());
        assertThat(result.foundCandidates()).isEqualTo(result.affected()).isPositive();
        assertThat(result.foundFindings()).isEqualTo(result.findings()).isPositive();
        assertThat(result.foundCritical()).isEqualTo(result.critical()).isPositive();
        assertThat(result.extended().metadata().found()).isEqualTo(result.extended().metadata().expected()).isPositive();
        assertThat(result.incomplete()).isZero();
        assertThat(shadow().run(request)).isEqualTo(result);
        assertThat(count("workspace_listing_audit")).isEqualTo(audits);
        assertThat(count("workspace_alert")).isEqualTo(alerts);
        assertThat(count("workspace_audit_run")).isEqualTo(jobs);
        assertThat(activations.current()).isEqualTo(active);
        verifyNoInteractions(mailer, mailSender);
        mapper.writerWithDefaultPrettyPrinter().writeValue(Path.of("target/tm-hf01-shadow.json").toFile(),
                Map.of("fixtureSha256", sha(bytes), "run", result,
                        "ruleset", trademarkRulesets.ruleset().version(), "postgresql", jdbc.queryForObject("SHOW server_version", String.class),
                        "added", pair.added(), "changed", pair.changed(), "removed", pair.removed(), "duplicates", pair.duplicates()));
    }

    @Test
    void qualityBenchmarkCatalogPairs() throws Exception {
        byte[] bytes = Files.readAllBytes(Path.of("../eval/trademark/quality/v1/shadow-cases.json"));
        JsonNode fixture = mapper.readTree(bytes);
        assertThat(fixture.path("schemaVersion").asInt()).isEqualTo(1);
        List<Map<String, Object>> results = new ArrayList<>();
        for (JsonNode scenario : fixture.path("scenarios")) {
            results.add(qualityCohort(scenario, false));
        }
        if (Boolean.getBoolean("tm.quality.performance")) {
            results.add(qualityCohort(fixture.path("scenarios").get(0), true));
        }
        mapper.writerWithDefaultPrettyPrinter().writeValue(Path.of("target/tm-qa01-shadow.json").toFile(),
                Map.of("schemaVersion", 1, "fixtureSha256", sha(bytes), "scenarios", results,
                        "ruleset", Map.of("version", trademarkRulesets.ruleset().version(),
                                "sha256", trademarkRulesets.ruleset().contentHash()),
                        "java", System.getProperty("java.version"), "processors", Runtime.getRuntime().availableProcessors(),
                        "postgresql", jdbc.queryForObject("SHOW server_version", String.class)));
    }

    private Map<String, Object> qualityCohort(JsonNode scenario, boolean performance) throws Exception {
        World w = world();
        String name = performance ? "perf-1000" : scenario.path("id").asText();
        List<String> previous = fixtureRecords(scenario.path("previous"));
        List<String> candidate = fixtureRecords(scenario.path("candidate"));
        boolean incompatible = scenario.path("incompatiblePrefix").asBoolean();
        long comparison = pairWith(previous, candidate, incompatible);
        Map<String, JsonNode> cases = new LinkedHashMap<>();
        if (performance) {
            for (int i = 0; i < 1000; i++) {
                listing(w, "perf-" + i, (i % 10 == 0 ? "Krelvo" : "Ivory") + " bowl " + i);
            }
        } else {
            for (JsonNode sample : scenario.path("listings")) {
                String id = sample.path("id").asText();
                assertThat(cases.put(id, sample)).as("unique case ID").isNull();
                var fields = fields(sample.path("title").asText(), sample.path("description").asText("Original hand-drawn pattern."));
                if (sample.has("tags")) {
                    fields.set("tags", sample.path("tags"));
                }
                Listing listing = insert(w.team(), w.shopA(), w.templateA(), id, fields, w.sellerA().getId());
                if (sample.has("design")) {
                    jdbc.update("UPDATE workspace_listing SET design_text = ? WHERE client_id = ? AND id = ?",
                            sample.path("design").asText(), w.client(), listing.id());
                }
                int position = 0;
                for (JsonNode text : sample.path("ocr")) {
                    addQualityPicture(w, listing, position++, "DONE", text.asText());
                }
                if (sample.path("unread").asBoolean()) {
                    addQualityPicture(w, listing, position, "FAILED", null);
                }
            }
        }
        // Sentinel with the same candidate text in another account, excluded from every measured roster.
        insert(w.team(), w.shopB(), w.templateB(), "foreign-account", fields("Krelvo", "Fixture control"), w.sellerB().getId());
        int audits = count("workspace_listing_audit");
        int alerts = count("workspace_alert");
        int jobs = count("workspace_audit_run");
        var request = request(comparison, w, name, performance ? 50 : 1);
        var worker = shadow();
        List<Long> checkpointNanos = new ArrayList<>();
        String walStart = performance ? jdbc.queryForObject("SELECT pg_current_wal_insert_lsn()::text", String.class) : null;
        var pools = ManagementFactory.getMemoryPoolMXBeans();
        if (performance) {
            pools.forEach(pool -> pool.resetPeakUsage());
        }
        CatalogShadow.Report report;
        do {
            long start = System.nanoTime();
            report = worker.run(request);
            checkpointNanos.add(System.nanoTime() - start);
        } while ("CHECKPOINTED".equals(report.state()) && checkpointNanos.size() < 4);
        var peakPools = new LinkedHashMap<String, Long>();
        if (performance) {
            pools.forEach(pool -> peakPools.put(pool.getName(), pool.getPeakUsage().getUsed()));
        }
        Long walBytes = performance ? jdbc.queryForObject(
                "SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), ?::pg_lsn)::bigint", Long.class, walStart) : null;
        assertThat(report.state()).isEqualTo(incompatible ? "BLOCKED" : "COMPLETE");
        assertThat(report.population()).isEqualTo(incompatible ? 0 : performance ? 1000 : cases.size());
        assertThat(report.processed()).isEqualTo(report.population());
        long replayStart = System.nanoTime();
        assertThat(worker.run(request)).isEqualTo(report);
        long replayNanos = System.nanoTime() - replayStart;
        assertThat(count("workspace_listing_audit")).isEqualTo(audits);
        assertThat(count("workspace_alert")).isEqualTo(alerts);
        assertThat(count("workspace_audit_run")).isEqualTo(jobs);
        verifyNoInteractions(mailer, mailSender);

        long runId = report.id();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scenario", name);
        result.put("performanceOnly", performance);
        result.put("marketplace", w.shopA().marketplace().name());
        result.put("previousRecords", previous.size());
        result.put("candidateRecords", candidate.size());
        result.put("catalogFixtureSha256", List.of(sha((String.join("\n", previous) + "\n").getBytes(StandardCharsets.UTF_8)),
                sha((String.join("\n", candidate) + "\n").getBytes(StandardCharsets.UTF_8))));
        result.put("changeTypes", jdbc.queryForList("""
                SELECT kind, count(*) AS events FROM trademark_catalog_change_preview,
                    unnest(change_types) AS kind WHERE comparison_id = ? GROUP BY kind ORDER BY kind
                """, comparison));
        result.put("run", report);
        result.put("qualityGate", report.proposedGate());
        result.put("checkpointNanos", checkpointNanos);
        result.put("replayNanos", replayNanos);
        if (performance) {
            result.put("jvmPoolPeakBytes", peakPools);
            result.put("walInsertedBytes", walBytes);
            result.put("queryPlans", Map.of(
                    "events", jdbc.queryForList("""
                            EXPLAIN (COSTS OFF) SELECT event_id FROM trademark_catalog_change_preview
                            WHERE comparison_id = ? ORDER BY serial LIMIT 513
                            """, String.class, comparison),
                    "keyset", jdbc.queryForList("""
                            EXPLAIN (COSTS OFF) SELECT listing_id, input_stamp FROM trademark_shadow_listing
                            WHERE run_id = ? AND listing_id > '00000000-0000-0000-0000-000000000000'
                            ORDER BY listing_id LIMIT 20
                            """, String.class, runId)));
            result.put("journalIndexBytes", jdbc.queryForObject(
                    "SELECT pg_indexes_size('trademark_shadow_listing')", Long.class));
        }
        result.put("journalTupleBytes", jdbc.queryForObject("""
                SELECT coalesce(sum(pg_column_size(s)), 0) FROM trademark_shadow_listing s WHERE run_id = ?
                """, Long.class, runId));
        if (!performance) {
            var rows = jdbc.queryForList("""
                    SELECT l.sku AS id, l.id AS listing_id, s.selected, s.incomplete, s.affected, s.reference_findings, s.matched_findings,
                           s.reference_critical, s.matched_critical, s.unexpected_findings,
                           s.extended_affected, s.evidence_expected, s.evidence_found, s.metadata_expected, s.metadata_found,
                           s.risk_expected, s.risk_found, s.candidate_reason, s.candidate_field
                    FROM trademark_shadow_listing s JOIN workspace_listing l ON l.id = s.listing_id
                    WHERE s.run_id = ? AND l.client_id = ? AND l.account_id = ? ORDER BY l.sku
                    """, runId, w.client(), w.shopA().id());
            annotateQualityRows(w, comparison, rows, cases);
            assertThat(rows).hasSize((int) report.population());
            if ("catalog-deltas".equals(name)) {
                assertThat(caseOf(rows, "ocr")).containsEntry("affected", true);
                assertThat(caseOf(rows, "substitution")).containsEntry("selected", true).containsEntry("matched_findings", 1);
                assertThat(caseOf(rows, "substitution-control")).containsEntry("affected", false).containsEntry("selected", false);
                assertThat(caseOf(rows, "stable")).containsEntry("extended_affected", false);
                for (String id : List.of("class", "status")) {
                    assertThat(caseOf(rows, id)).containsEntry("affected", false).containsEntry("reference_findings", 0)
                            .containsEntry("metadata_found", 1).containsEntry("extended_affected", true);
                }
                assertThat(caseOf(rows, "removed")).containsEntry("metadata_expected", 0).containsEntry("extended_affected", true);
            }
            result.put("cases", rows);
        }
        return result;
    }

    @Test
    void forwardPostgresFindingsRetainCandidatesAcrossEditsAndInputSurfaces() throws Exception {
        World w = world();
        String old = AuditCatalogFixtures.registered("Varnolisk", "90000001");
        long comparison = pairWith(List.of(old), List.of(old,
                AuditCatalogFixtures.registered("Luvex", "90000007"),
                AuditCatalogFixtures.registered("Zephyr Quince", "90000006"),
                AuditCatalogFixtures.registered("Krelvonatrix", "90000008")));

        var mutations = Map.ofEntries(Map.entry("substitution", "Lunex"), Map.entry("insertion", "Luvvex"),
                Map.entry("deletion", "Luvx"), Map.entry("transposition", "Luevx"),
                Map.entry("prefix", "Zuvex"), Map.entry("suffix", "Luvez"),
                Map.entry("long-edit", "Krelvonamrix"), Map.entry("long-deletion", "Krelvontrix"),
                Map.entry("long-transposition", "Krelvnoatrix"), Map.entry("split", "Lu vex"),
                Map.entry("joined", "ZephyrQuince"), Map.entry("punctuation", "Zephyr–Quince"),
                Map.entry("diacritics", "Lu\u0301vex"), Map.entry("unicode-compatibility", "Ｌｕｖｅｘ"),
                Map.entry("phonetic-only-control", "Zefir Kwins"));
        mutations.forEach((id, value) -> listing(w, id, value));
        for (int position = 0; position < "Luvex".length(); position++) {
            String token = "Luvex".substring(0, position) + "q" + "Luvex".substring(position + 1);
            listing(w, "generated-substitution-" + position, token);
        }
        var typed = listing(w, "typed", "Ivory mug");
        jdbc.update("UPDATE workspace_listing SET design_text = 'Lunex' WHERE client_id = ? AND id = ?", w.client(), typed.id());
        var ocr = listing(w, "multi-ocr", "Ivory shirt");
        addQualityPicture(w, ocr, 0, "DONE", "Lunex");
        addQualityPicture(w, ocr, 1, "DONE", "ZE PH YR QUINCE");
        var multiple = fields("Luvex mug", "Lunex in the design");
        multiple.putArray("tags").add("Krelvonamrix");
        insert(w.team(), w.shopA(), w.templateA(), "multiple-fields", multiple, w.sellerA().getId());

        var report = shadow().run(request(comparison, w, "fuzzy-edits-and-fields", 3));
        assertThat(report.state()).isEqualTo("COMPLETE");
        var rows = jdbc.queryForList("""
                SELECT l.sku AS id, s.affected, s.selected, s.reference_findings, s.matched_findings, s.candidate_reason
                FROM trademark_shadow_listing s JOIN workspace_listing l ON l.id = s.listing_id
                WHERE s.run_id = ? AND l.client_id = ? AND l.account_id = ?
                """, report.id(), w.client(), w.shopA().id());
        for (String id : List.of("substitution", "insertion", "prefix", "suffix", "long-edit", "long-deletion", "long-transposition", "split", "joined",
                "punctuation", "diacritics", "unicode-compatibility", "typed", "multi-ocr", "multiple-fields")) {
            assertThat(caseOf(rows, id)).as(id).containsEntry("affected", true);
        }
        for (Map<String, Object> row : rows) {
            if (Boolean.TRUE.equals(row.get("affected"))) {
                assertThat(row).as("%s: catalog comparison %d", row.get("id"), comparison).containsEntry("selected", true)
                        .containsEntry("matched_findings", row.get("reference_findings"));
            }
        }
        assertThat(caseOf(rows, "multi-ocr")).containsEntry("candidate_reason", "OCR_RESTORATION");
        assertThat(caseOf(rows, "phonetic-only-control")).containsEntry("affected", false);
    }

    private static Map<String, Object> caseOf(List<Map<String, Object>> rows, String id) {
        return rows.stream().filter(row -> id.equals(row.get("id"))).findFirst().orElseThrow();
    }

    private void annotateQualityRows(World w, long comparison, List<Map<String, Object>> rows, Map<String, JsonNode> cases) {
        if (rows.isEmpty()) {
            return;
        }
        String version = jdbc.queryForObject(
                "SELECT candidate_version FROM trademark_catalog_comparison WHERE id = ?", String.class, comparison);
        runtime.serveForPreview(version);
        try {
            var context = contexts.of(w.client(), w.shopA().marketplace().name(), w.shopA().projectId());
            assertThat(context.catalogVersion()).isEqualTo(version);
            var env = auditor.env(w.client(), w.shopA().id(), w.shopA().marketplace(), w.templateA(), context, Map::of);
            var normalizer = new TextNormalizer(trademarkRulesets.ruleset().normalization());
            for (Map<String, Object> row : rows) {
                var listing = listings.find(w.client(), (UUID) row.remove("listing_id")).orElseThrow();
                var sample = cases.get(row.get("id"));
                var draft = auditor.evaluate(env, listing);
                row.put("group", sample.path("group").asText());
                row.put("normalizedTitle", normalizer.tokenTexts(sample.path("title").asText()));
                row.put("referenceB", draft.findings().stream()
                        .filter(finding -> ListingAuditor.TRADEMARK_PACK.equals(finding.pack()))
                        .map(finding -> new QualityEvidence(finding.ruleId(), finding.field(),
                                finding.level().name(), finding.mark(), finding.serial())).toList());
            }
        } finally {
            runtime.evaluate();
        }
    }

    record QualityEvidence(String rule, String field, String level, String mark, String serial) {}

    private void addQualityPicture(World w, Listing listing, int position, String status, String text) {
        jdbc.update("""
                INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key,
                    sha256, mime, bytes, width, height, position, ocr_status, ocr_text, created_at)
                VALUES (gen_random_uuid(), ?, ?, 'DESIGN', 'LOCAL', 'synthetic', ?, 'image/png',
                    1, 1, 1, ?, ?, ?, now())
                """, w.client(), listing.id(), "%064x".formatted(position + 1), position, status, text);
    }

    private List<String> fixtureRecords(JsonNode records) throws Exception {
        List<String> lines = new ArrayList<>();
        for (JsonNode record : records) {
            var row = mapper.createObjectNode();
            row.put("mark", record.path("mark").asText());
            row.put("source_id", record.path("serial").asText());
            row.put("status", record.path("status").asText("REGISTERED"));
            if (record.has("classes")) {
                row.set("nice_classes", record.path("classes"));
            } else {
                row.putArray("nice_classes").add(25);
            }
            if (record.has("register")) {
                row.set("register", record.path("register"));
            }
            lines.add(mapper.writeValueAsString(row));
        }
        return lines;
    }
}
