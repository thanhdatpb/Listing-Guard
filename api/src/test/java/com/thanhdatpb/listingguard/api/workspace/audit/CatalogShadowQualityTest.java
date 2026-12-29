package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
        CatalogShadow.Report report;
        do {
            long start = System.nanoTime();
            report = worker.run(request);
            checkpointNanos.add(System.nanoTime() - start);
        } while ("CHECKPOINTED".equals(report.state()) && checkpointNanos.size() < 4);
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
        result.put("journalTupleBytes", jdbc.queryForObject("""
                SELECT coalesce(sum(pg_column_size(s)), 0) FROM trademark_shadow_listing s WHERE run_id = ?
                """, Long.class, runId));
        if (!performance) {
            var rows = jdbc.queryForList("""
                    SELECT l.sku AS id, l.id AS listing_id, s.selected, s.incomplete, s.affected, s.reference_findings, s.matched_findings,
                           s.reference_critical, s.matched_critical, s.unexpected_findings
                    FROM trademark_shadow_listing s JOIN workspace_listing l ON l.id = s.listing_id
                    WHERE s.run_id = ? AND l.client_id = ? AND l.account_id = ? ORDER BY l.sku
                    """, runId, w.client(), w.shopA().id());
            annotateQualityRows(w, comparison, rows, cases);
            assertThat(rows).hasSize((int) report.population());
            if ("catalog-deltas".equals(name)) {
                assertThat(rows).anySatisfy(row -> {
                    assertThat(row).containsEntry("id", "ocr").containsEntry("affected", true);
                });
            }
            result.put("cases", rows);
        }
        return result;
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
            lines.add(mapper.writeValueAsString(row));
        }
        return lines;
    }
}
