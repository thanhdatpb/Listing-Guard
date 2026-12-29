package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogManifest;
import com.thanhdatpb.listingguard.trademark.catalog.load.NormalizationIdentity;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.file.Path;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * One-shot job: {@code --spring.profiles.active=trademark-import --catalog=<version label>} imports one catalog of
 * {@code catalogs/manifest.yaml} from its local file or files in {@code catalogs/raw/} (one or several sources, ADR-009
 * PR A2b), then the application exits (the profile turns the web server off). It reads local files and the database
 * and makes no network call. It prints the
 * catalog version to configure as {@code listing-guard.trademark.catalog-version}. A refused file or an invalid
 * manifest makes the process exit with a non-zero code.
 *
 * <p>A runner and not an HTTP endpoint on purpose, like the policy ingest and the admin job: it is operator work on
 * local files and an endpoint would be attack surface for no benefit.
 */
@Component
@Profile("trademark-import")
public class TrademarkImportRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TrademarkImportRunner.class);
    private static final int REVIEWED_IMPORT_TIMEOUT_SECONDS = 900;

    private final TrademarkProperties properties;
    private final TrademarkRulesets rulesets;
    private final TrademarkCatalogImporter importer;
    private final DataBundleImporter bundleImporter;
    private final TrademarkCatalogLock lock;

    public TrademarkImportRunner(TrademarkProperties properties, TrademarkRulesets rulesets,
                                 TrademarkCatalogImporter importer, DataBundleImporter bundleImporter, TrademarkCatalogLock lock) {
        this.properties = properties;
        this.rulesets = rulesets;
        this.importer = importer;
        this.bundleImporter = bundleImporter;
        this.lock = lock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (args.containsOption("hf-review")) {
            try (var catalog = lock.tryAcquire().orElseThrow(() -> new IllegalStateException("Catalog operation is busy."))) {
                importWithHeavySlot(args);
            }
            return;
        }
        importWithHeavySlot(args);
    }

    private void importWithHeavySlot(ApplicationArguments args) {
        try (var slot = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.IMPORT).orElseThrow(
                () -> new IllegalStateException("Heavy job slot busy; retry later."))) {
            importRequested(args);
        }
    }

    private void importRequested(ApplicationArguments args) {
        Path dir = Path.of(properties.catalogsDir());
        List<String> labels = args.getOptionValues("catalog");
        List<String> bundles = args.getOptionValues("bundle");
        List<String> review = args.getOptionValues("hf-review");
        if (args.containsOption("hf-review") && (review == null || review.size() != 1
                || labels == null || labels.size() != 1 || args.containsOption("bundle"))) {
            throw new IllegalArgumentException("Use --catalog=<label> --hf-review=<review file inside catalogs/raw>.");
        }
        if ((labels == null || labels.isEmpty()) && (bundles == null || bundles.isEmpty())) {
            CatalogManifest manifest = CatalogManifest.load(dir);
            throw new IllegalArgumentException("Pass the catalog to import as --catalog=<version>; the manifest has "
                    + manifest.catalogs().stream().map(CatalogManifest.Entry::version).toList());
        }
        if (labels != null && !labels.isEmpty()) {
            if (labels.size() != 1) {
                CatalogManifest manifest = CatalogManifest.load(dir);
                throw new IllegalArgumentException("Pass the catalog to import as --catalog=<version>; the manifest has "
                        + manifest.catalogs().stream().map(CatalogManifest.Entry::version).toList());
            }
            CatalogManifest manifest = CatalogManifest.load(dir);
            log.info("Importing trademark catalog '{}' from {}", labels.get(0), dir.toAbsolutePath());
            var entry = manifest.entry(labels.getFirst());
            var raw = dir.resolve("raw");
            var normalizer = new TextNormalizer(rulesets.ruleset().normalization());
            var identity = NormalizationIdentity.of(rulesets.ruleset());
            TrademarkCatalogImporter.Result result = review == null ? importer.importCatalog(entry, raw, normalizer, identity)
                    : importer.importReviewedSnapshot(entry, raw, normalizer, identity,
                            HfSnapshotReview.verify(raw, review.getFirst(), entry), () -> {}, REVIEWED_IMPORT_TIMEOUT_SECONDS);
            if (review != null) {
                log.info("Trademark catalog version {} ({}). Reviewed third-party candidate.", result.catalog().version(), result.outcome());
                return;
            }
            log.info("Trademark catalog version {} ({}). To serve it set LISTING_GUARD_TRADEMARK_CATALOG_VERSION "
                    + "(listing-guard.trademark.catalog-version) to that version.", result.catalog().version(),
                    result.outcome());
        }
        if (bundles != null && !bundles.isEmpty()) {
            if (bundles.size() != 1) {
                throw new IllegalArgumentException("Pass at most one --bundle=<folder inside catalogs/raw>");
            }
            Path rawDir = dir.resolve("raw").toAbsolutePath().normalize();
            Path bundleDir = rawDir.resolve(bundles.get(0)).normalize();
            if (!bundleDir.startsWith(rawDir) || bundleDir.equals(rawDir)) {
                throw new IllegalArgumentException("--bundle must name a subfolder inside " + rawDir);
            }
            log.info("Importing trademark data bundle from {}", bundleDir);
            DataBundleImporter.Result result = bundleImporter.importBundle(bundleDir);
            log.info("Trademark data bundle {} ({}).", result.manifest().version(), result.outcome());
        }
    }
}
