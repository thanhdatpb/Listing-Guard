package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.CatalogChanges;
import com.thanhdatpb.listingguard.api.trademark.CatalogSnapshotEvidence;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogManifest;
import com.thanhdatpb.listingguard.trademark.catalog.load.NormalizationIdentity;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

abstract class CatalogShadowFixtureBase extends ProjectAlertsBase {
    @Autowired CatalogChanges comparisons;
    @Autowired NormalizerRegistry normalizers;
    @Autowired TrademarkCatalogLock lock;
    @Autowired ListingAuditor auditor;
    @Autowired AuditContexts contexts;
    @Autowired WorkspaceTemplates templates;
    @Autowired PlatformTransactionManager transactions;
    @TempDir Path directory;

    static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    CatalogShadow shadow() {
        return new CatalogShadow(jdbc, transactions, lock, comparisons, runtime, auditor, contexts, accounts, listings, templates, store, trademarkRulesets, normalizers, "test");
    }

    CatalogShadow.Request request(long pair, World w, String name, int batches) {
        return new CatalogShadow.Request(pair, w.client(), w.shopA().id(), name, batches);
    }

    Listing listing(World w, String sku, String title) {
        return insert(w.team(), w.shopA(), w.templateA(), sku, fields(title, "Ivory gift", "mug"), w.sellerA().getId());
    }

    int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    long pair() throws Exception {
        String stable = AuditCatalogFixtures.registered("Varnolisk", "90000001");
        return pairWith(List.of(stable), List.of(stable, AuditCatalogFixtures.registered("Zephyr Quince", "90000002")));
    }

    long pairWith(List<String> previous, List<String> candidate) throws Exception {
        return pairWith(previous, candidate, false);
    }

    long pairWith(List<String> previous, List<String> candidate, boolean incompatible) throws Exception {
        LocalDate a = LocalDate.parse("2026-01-01");
        LocalDate b = a.plusDays(1);
        String prefixes = "{\"2026-01-01\":\"" + "a".repeat(64) + "\",\"2026-01-02\":\"" + "b".repeat(64) + "\"}";
        String old = importCatalog(a, prefixes, previous);
        String next = importCatalog(b, incompatible ? prefixes.replace("a".repeat(64), "d".repeat(64)) : prefixes, candidate);
        activations.activate(old, CatalogActivations.Reason.MANUAL, null, null);
        runtime.evaluate();
        return comparisons.compare(old, next, 1).id();
    }

    private String importCatalog(LocalDate day, String prefix, List<String> records) throws Exception {
        String label = "shadow-" + UUID.randomUUID().toString().substring(0, 8);
        String name = label + ".jsonl";
        byte[] bytes = (String.join("\n", records) + "\n").getBytes(StandardCharsets.UTF_8);
        Files.write(directory.resolve(name), bytes);
        var source = new CatalogManifest.Source("uspto", name, "synthetic", "https://example.invalid/shadow",
                "test-only", day, sha(bytes));
        var entry = new CatalogManifest.Entry(label, "jsonl-1", List.of(source), Set.of(21, 25), Set.of(MarkStatus.REGISTERED, MarkStatus.PENDING));
        var evidence = new CatalogSnapshotEvidence("fixture-" + day, day, "b".repeat(64), "c".repeat(64), prefix);
        return importer.importReviewedSnapshot(entry, directory, new TextNormalizer(trademarkRulesets.ruleset().normalization()),
                NormalizationIdentity.of(trademarkRulesets.ruleset()), evidence, () -> {}, 60).catalog().version();
    }
}
