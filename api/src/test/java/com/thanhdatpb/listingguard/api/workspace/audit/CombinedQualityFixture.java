package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.trademark.HfSnapshotFixtures;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Mapping;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
    "listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.image-text.auto-start=false"
})
abstract class CombinedQualityFixture extends CatalogShadowFixtureBase {
    private static final Path DATA = Path.of("../eval/trademark/quality/v2/cases.json");
    private static final LocalDate DAY = LocalDate.of(2026, 1, 1);
    private static final String ASSETS = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void assets(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> ASSETS);
    }

    private record Case(String id, String field, String text) {}
    private record Roster(World world, SellerAccount account, int size) {}
    private record SourcePair(String before, String after) {}

    void evaluate(boolean twelve) throws Exception {
        byte[] bytes = Files.readAllBytes(DATA);
        JsonNode fixture = mapper.readTree(bytes);
        JsonNode manifest = mapper.readTree(DATA.resolveSibling("manifest.json").toFile());
        assertThat(fixture.path("version").asInt()).isEqualTo(manifest.path("version").asInt()).isEqualTo(2);
        assertThat(sha(bytes)).isEqualTo(manifest.at("/fixture/sha256").asText());
        assertThat(fixture.path("seed").asLong()).isEqualTo(manifest.at("/fixture/seed").asLong());
        assertThat(TextNormalizer.VERSION).isEqualTo(manifest.at("/oracle/normalization").asText());
        JsonNode ruleset = manifest.at("/oracle/rulesets/" + (twelve ? 1 : 0));
        assertThat(trademarkRulesets.ruleset().version()).isEqualTo(ruleset.path("version").asText());
        assertThat(trademarkRulesets.ruleset().contentHash()).isEqualTo(ruleset.path("sha256").asText());
        List<String> before = records(fixture.path("before"));
        List<String> after = records(fixture.path("after"));
        List<Case> cases = new ArrayList<>();
        fixture.path("cases").forEach(row -> cases.add(new Case(row.get(0).asText(), row.get(1).asText(), row.get(2).asText())));
        appendGenerated(fixture.path("seed").asLong(), before, after, cases);
        assertThat(cases).extracting(Case::id).doesNotHaveDuplicates();
        assertThat(hash(before)).isEqualTo(manifest.at("/catalog/normalizedFixtureSha256/before").asText());
        assertThat(hash(after)).isEqualTo(manifest.at("/catalog/normalizedFixtureSha256/after").asText());
        var xml = importPair(before, after, false);
        var hf = importPair(before, after, true);
        assertThat(comparisons.compare(xml.before(), hf.after(), 1).reason()).isEqualTo("SOURCE_NAMESPACE_MISMATCH");
        assertThat(comparisons.compare(hf.before(), xml.after(), 1).reason()).isEqualTo("SOURCE_NAMESPACE_MISMATCH");

        Roster etsy = roster(cases, false);
        Roster amazon = roster(cases, true);
        var foreign = team();
        assertThatThrownBy(() -> shadow().run(new CatalogShadow.Request(1, foreign.client().getId(), etsy.account().id(), "outside", 1)))
                .hasMessageContaining("selected tenant");
        var active = activations.current();
        int official = count("workspace_listing_audit");
        int jobs = count("workspace_audit_run");
        int alerts = count("workspace_alert");
        var results = new ArrayList<Map<String, Object>>();
        for (String source : List.of("XML", "HF")) {
            SourcePair pair = source.equals("XML") ? xml : hf;
            var comparison = comparisons.compare(pair.before(), pair.after(), 1);
            assertThat(comparison.status()).isEqualTo("COMPLETE");
            assertThat(comparison.duplicates()).isZero();
            assertThat(comparisons.compare(pair.before(), pair.after(), 1)).isEqualTo(comparison);
            for (Roster roster : List.of(etsy, amazon)) {
                var candidate = run(comparison.id(), roster, "combined", twelve);
                var report = candidate.report();
                assertThat(report.reason()).isNull();
                assertThat(report.candidates()).isLessThan(report.population());
                assertThat(report.foundFindings()).isEqualTo(report.findings());
                assertThat(report.foundCritical()).isEqualTo(report.critical());
                if (roster == etsy || twelve) {
                    assertThat(report.critical()).isPositive();
                }
                assertThat(report.extended().foundCandidates()).isEqualTo(report.extended().affected());
                assertThat(report.extended().evidence().found()).isEqualTo(report.extended().evidence().expected());
                assertThat(report.extended().metadata().found()).isEqualTo(report.extended().metadata().expected());
                assertThat(report.extended().risk().found()).isEqualTo(report.extended().risk().expected());
                assertThat(report.unexpectedFindings()).isZero();
                if (roster == etsy) {
                    assertThat(report.incomplete()).isOne();
                    assertThat(candidate.rows().get("five")).containsEntry("affected", false);
                    assertThat(candidate.rows().get("field-split")).containsEntry("affected", false);
                    assertThat(candidate.rows().get("unread")).containsEntry("candidate_reason", "UNREAD_OCR");
                    assertThat(candidate.rows().get("ocr")).containsEntry("affected", true)
                            .containsEntry("candidate_reason", "OCR_RESTORATION");
                    for (String id : List.of("four", "unicode", "removed-four", "description", "tags", "printed")) {
                        assertThat(candidate.rows().get(id)).as("%s %s", source, id).containsEntry("affected", twelve);
                    }
                    for (int i = 0; i < 12; i++) {
                        assertThat(candidate.rows().get("generated-" + i)).as("%s generated-%d", source, i)
                                .containsEntry("affected", twelve || i % 3 != 2);
                    }
                    if (twelve) {
                        for (String id : List.of("status-four", "class-four")) {
                            assertThat(candidate.rows().get(id)).containsEntry("candidate_reason", "COMPACT")
                                    .containsEntry("metadata_expected", 1);
                        }
                    }
                } else {
                    for (String id : List.of("brand", "bullets", "search")) {
                        assertThat(candidate.rows().get(id)).as("%s %s", source, id).containsEntry("affected", twelve);
                    }
                }
                var sample = new java.util.LinkedHashMap<String, Object>();
                sample.put("source", source);
                sample.put("marketplace", roster.account().marketplace().name());
                sample.put("report", report);
                sample.put("cases", candidate.rows());
                sample.put("wallNanos", candidate.wallNanos());
                sample.put("replayNanos", candidate.replayNanos());
                sample.put("generation", List.of(pair.before(), pair.after()));
                sample.put("events", Map.of("added", comparison.added(), "changed", comparison.changed(),
                        "removed", comparison.removed(), "duplicates", comparison.duplicates()));
                if (twelve) {
                    var fallback = run(comparison.id(), roster, "fallback", false);
                    assertThat(fallback.report().reason()).isEqualTo("UNREVIEWED_SCANNER_FULL_SCOPE");
                    assertThat(fallback.report().candidates()).isEqualTo(roster.size());
                    assertThat(fallback.report().extended()).isEqualTo(report.extended());
                    assertThat(fallback.report().findings()).isEqualTo(report.findings());
                    assertThat(fallback.report().critical()).isEqualTo(report.critical());
                    sample.put("fallback", fallback.report());
                    if (roster == etsy && source.equals("XML")) {
                        var request = new CatalogShadow.Request(comparison.id(), roster.world().client(), roster.account().id(),
                                "flag-drift", 1, true);
                        assertThat(shadow().run(request).state()).isEqualTo("CHECKPOINTED");
                        var changedFlag = new CatalogShadow.Request(comparison.id(), roster.world().client(), roster.account().id(),
                                "flag-drift", 1);
                        assertThat(shadow().run(changedFlag).state()).isEqualTo("STALE");
                    }
                }
                results.add(sample);
            }
        }
        if (twelve && Boolean.getBoolean("tm.qa02.performance")) {
            var tier = new ArrayList<Case>();
            for (int i = 0; i < 1000; i++) {
                tier.add(new Case("tier-" + i, "title", i % 10 == 0 ? "Marveil Torsic Velmin Pralix" : "Ivory garden bowl"));
            }
            var measured = run(comparisons.compare(xml.before(), xml.after(), 1).id(), roster(tier, false), "tier1", true);
            assertThat(measured.report().foundCritical()).isEqualTo(measured.report().critical()).isEqualTo(100);
            results.add(Map.of("source", "XML", "performanceOnly", true, "wallNanos", measured.wallNanos(),
                    "replayNanos", measured.replayNanos(), "report", measured.report()));
        }
        assertThat(count("workspace_listing_audit")).isEqualTo(official);
        assertThat(count("workspace_audit_run")).isEqualTo(jobs);
        assertThat(count("workspace_alert")).isEqualTo(alerts);
        assertThat(activations.current()).isEqualTo(active);
        verifyNoInteractions(mailer, mailSender);
        mapper.writerWithDefaultPrettyPrinter().writeValue(Path.of("target/tm-qa02-" + (twelve ? "12n" : "11b") + ".json").toFile(),
                Map.of("fixtureSha256", sha(bytes), "seed", fixture.path("seed").asLong(), "ruleset", trademarkRulesets.ruleset().version(),
                        "rulesetSha256", trademarkRulesets.ruleset().contentHash(), "normalization", TextNormalizer.VERSION,
                        "catalogSha256", List.of(hash(before), hash(after)), "java", System.getProperty("java.version"),
                        "postgresql", jdbc.queryForObject("SHOW server_version", String.class), "results", results));
    }

    private record Run(CatalogShadow.Report report, Map<String, Map<String, Object>> rows, long wallNanos, long replayNanos) {}

    private Run run(long id, Roster roster, String name, boolean longExact) {
        var request = new CatalogShadow.Request(id, roster.world().client(), roster.account().id(), name, 50, longExact);
        long start = System.nanoTime();
        var report = shadow().run(request);
        while ("CHECKPOINTED".equals(report.state()) && report.attempts() < 4) {
            report = shadow().run(request);
        }
        long wall = System.nanoTime() - start;
        assertThat(report.state()).as("%s %s", name, report).isEqualTo("COMPLETE");
        assertThat(report.population()).isEqualTo(roster.size());
        assertThat(report.processed()).isEqualTo(roster.size());
        start = System.nanoTime();
        assertThat(shadow().run(request)).isEqualTo(report);
        long replay = System.nanoTime() - start;
        var rows = new java.util.TreeMap<String, Map<String, Object>>();
        jdbc.queryForList("""
                SELECT l.sku, s.affected, s.extended_affected, s.selected, s.candidate_reason,
                    s.reference_findings, s.matched_findings, s.metadata_expected, s.metadata_found
                FROM trademark_shadow_listing s JOIN workspace_listing l ON l.id = s.listing_id
                WHERE s.run_id = ? AND l.client_id = ? AND l.account_id = ?
                """, report.id(), roster.world().client(), roster.account().id()).forEach(row -> rows.put((String) row.remove("sku"), row));
        assertThat(rows).hasSize(roster.size());
        assertThat(rows.values()).allSatisfy(row -> {
            if (Boolean.TRUE.equals(row.get("extended_affected"))) {
                assertThat(row).containsEntry("selected", true);
            }
        });
        return new Run(report, rows, wall, replay);
    }

    private Roster roster(List<Case> cases, boolean amazon) {
        World w = world();
        var account = amazon ? accounts.create(w.client(), Marketplace.AMAZON, "Combined", null, ExportFormat.XLSM,
                w.alpha().id(), null) : w.shopA();
        var template = amazon ? templates.insert(new Template(UUID.randomUUID(), w.client(), account.id(),
                TemplateKind.AMAZON_BULK, 1, "CSV", "synthetic.csv", null, null, 1, 2, List.of(), List.of(),
                new Mapping(Map.of(), Map.of(), Map.of()), "0".repeat(64), false, Instant.EPOCH), null) : w.templateA();
        int size = 0;
        for (var row : cases) {
            boolean amazonOnly = List.of("brand", "bullet_points", "search_terms").contains(row.field());
            if (amazon != amazonOnly) {
                continue;
            }
            ObjectNode fields = fields("Ivory bowl", "A ceramic gift.");
            switch (row.field()) {
                case "tags", "bullet_points" -> fields.putArray(row.field()).add(row.text());
                case "split_field" -> fields.put("title", row.text()).put("description", "Velmin Pralix");
                case "design", "ocr", "unread" -> { }
                default -> fields.put(row.field(), row.text());
            }
            var listing = insert(w.team(), account, template, row.id(), fields, w.sellerA().getId());
            if ("design".equals(row.field())) {
                jdbc.update("UPDATE workspace_listing SET design_text = ? WHERE client_id = ? AND id = ?", row.text(), w.client(), listing.id());
            } else if ("ocr".equals(row.field())) {
                picture(w, listing, 0, "DONE", row.text());
                picture(w, listing, 1, "DONE", row.text().replace(" ", ""));
            } else if ("unread".equals(row.field())) {
                picture(w, listing, 0, "INCOMPLETE", null);
            }
            size++;
        }
        if (amazon) {
            insert(w.team(), account, template, "amazon-clean", fields("Ivory bowl", "Plain ceramic"), w.sellerA().getId());
            size++;
        }
        insert(w.team(), w.shopB(), w.templateB(), "outside-project", fields("Luvex", "fixture"), w.sellerB().getId());
        return new Roster(w, account, size);
    }

    private void picture(World w, Listing listing, int position, String status, String text) {
        jdbc.update("""
                INSERT INTO workspace_listing_asset (id,client_id,listing_id,kind,storage,object_key,sha256,mime,bytes,
                    width,height,position,ocr_status,ocr_text,created_at)
                VALUES (gen_random_uuid(),?,?,'DESIGN','LOCAL','synthetic',?,'image/png',1,1,1,?,?,?,now())
                """, w.client(), listing.id(), "%064x".formatted(position + 1), position, status, text);
    }

    private SourcePair importPair(List<String> before, List<String> after, boolean hf) throws Exception {
        if (hf) {
            return new SourcePair(
                    HfSnapshotFixtures.write(directory, "a".repeat(40), DAY, HfSnapshotFixtures.COVERAGE, before).importWith(importer, trademarkRulesets),
                    HfSnapshotFixtures.write(directory, "b".repeat(40), DAY.plusDays(1), HfSnapshotFixtures.COVERAGE, after).importWith(importer, trademarkRulesets));
        }
        String prefix = "{\"2026-01-01\":\"" + "a".repeat(64) + "\",\"2026-01-02\":\"" + "b".repeat(64) + "\"}";
        return new SourcePair(importCatalog(DAY, prefix, before), importCatalog(DAY.plusDays(1), prefix, after));
    }

    private List<String> records(JsonNode rows) {
        var out = new ArrayList<String>();
        rows.forEach(row -> out.add(record(row.get(0).asInt(), row.get(1).asText(), row.get(2).asText(), row.get(3).asInt())));
        return out;
    }

    private String record(int serial, String mark, String status, int nice) {
        var node = mapper.createObjectNode().put("source_id", "%08d".formatted(90000000 + serial))
                .put("mark", mark).put("status", status);
        node.putArray("nice_classes").add(nice);
        return node.toString();
    }

    private void appendGenerated(long seed, List<String> before, List<String> after, List<Case> cases) {
        var random = new Random(seed);
        for (int index = 0; index < 12; index++) {
            var tokens = new ArrayList<String>();
            for (int word = 0; word < 2 + index % 3; word++) {
                int length = 5 + random.nextInt(4);
                var token = new StringBuilder();
                for (int j = 0; j < length; j++) {
                    token.append((char) ('a' + random.nextInt(26)));
                }
                tokens.add(token.toString());
            }
            String mark = String.join(" ", tokens);
            (index % 2 == 0 ? after : before).add(record(30 + index, mark, "REGISTERED", 25));
            String first = tokens.getFirst();
            tokens.set(0, first.substring(0, 1) + "\u0301" + first.substring(1));
            cases.add(new Case("generated-" + index, index % 2 == 0 ? "title" : "description",
                    String.join(index % 2 == 0 ? "—" : " / ", tokens)));
        }
    }

    private static String hash(List<String> lines) throws Exception {
        return sha((String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
