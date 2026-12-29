package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.api.trademark.CatalogActivations.Activation;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations.CatalogVersion;
import java.io.PrintStream;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

/**
 * The {@code catalog} commands of the admin job (ADR-009, PR A2d): list the stored catalog versions and the activation log,
 * activate a version, roll back to the one before, count the words of the marks of a version imported before the counts were kept (ADR-134).
 * {@code activate}, {@code rollback} and {@code word-counts} hold {@link TrademarkCatalogLock},
 * so they never interleave with a {@code uspto-sync} run, and refuse while one runs.
 *
 * <pre>
 * catalog list
 * catalog activate &lt;version&gt; [--note=&lt;text&gt;]
 * catalog rollback [--to=&lt;version&gt;] [--note=&lt;text&gt;]
 * catalog word-counts [&lt;version&gt;]
 * </pre>
 */
@Component
public class CatalogAdminCommands {

    /** The usage lines, indented like the other admin commands. */
    public static final String USAGE = """
              catalog list
              catalog activate <version> [--note=<text>]
              catalog rollback [--to=<version>] [--note=<text>]
              catalog common-words <file>
              catalog word-counts [<version>]
              catalog sync-status
              catalog compare <previous-version> <candidate-version> [--max-batches=<count>]
              catalog compare-status <previous-version> <candidate-version>\
            """;

    // the word list of the noise reduction (ADR-082); set by the container, absent where the commands are built by hand
    private CommonWordList commonWords;
    private TrademarkNoiseProperties noise;
    private org.springframework.core.io.ResourceLoader resources;

    @org.springframework.beans.factory.annotation.Autowired
    void noiseReduction(CommonWordList commonWords, TrademarkNoiseProperties noise, org.springframework.core.io.ResourceLoader resources) {
        this.commonWords = commonWords;
        this.noise = noise;
        this.resources = resources;
    }

    private void commonWords(List<String> args, PrintStream out) {
        if (args.isEmpty()) {
            throw new IllegalArgumentException("Missing the word list file (scripts/build-common-words.py makes it).");
        }
        var ruleset = TrademarkRulesets.read(resources, noise.ruleset());
        var result = commonWords.load(java.nio.file.Path.of(args.get(0)), ruleset);
        String action = result.inserted() ? "Stored the common word list " : "The common word list is already loaded: ";
        out.println(action + ruleset.noise().listVersion() + " (" + result.words() + " words, SHA-256 "
                + ruleset.noise().listSha256() + "). Set listing-guard.trademark.noise-reduction.enabled=true and restart to use it.");
    }

    private static final int HISTORY = 10;

    private final CatalogActivations activations;
    private final CatalogChanges changes;
    private final TrademarkCatalogLock lock;
    private final com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore sync;
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired
    void database(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }
    private final org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.trademark.sync.OdpKeyIdle>
            keyIdle;

    public CatalogAdminCommands(CatalogActivations activations, TrademarkCatalogLock lock, CatalogChanges changes,
            com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore sync,
            org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.trademark.sync.OdpKeyIdle>
                    keyIdle) {
        this.activations = activations;
        this.changes = changes;
        this.lock = lock;
        this.sync = sync;
        this.keyIdle = keyIdle;
    }

    /**
     * @param command {@code list}, {@code activate} or {@code rollback}
     * @param args    the arguments after the command
     * @throws IllegalArgumentException for a missing or refused argument
     * @throws IllegalStateException    when a sync holds the lock or there is nothing to roll back
     */
    public void execute(String command, List<String> args, ApplicationArguments arguments, PrintStream out) {
        switch (command) {
            case "list" -> list(out);
            case "sync-status" -> {
                sync.printStatus(out);
                out.println("heavy_job_slot_owner=" + lock.heavyOwner(jdbc).map(Enum::name).orElse("NONE_OR_UNKNOWN"));
                out.println("activated_version=" + activations.current().map(Activation::catalogVersion).orElse("UNKNOWN"));
            }
            case "activate" -> {
                if (args.isEmpty()) {
                    throw new IllegalArgumentException("Missing a catalog version; `catalog list` shows them.");
                }
                activate(args.get(0), option(arguments, "note"), out);
            }
            case "rollback" -> rollback(option(arguments, "to"), option(arguments, "note"), out);
            case "common-words" -> commonWords(args, out);
            case "word-counts" -> wordCounts(args, out);
            case "compare", "compare-status" -> comparison(command, args, arguments, out);
            default -> throw new IllegalArgumentException("Unknown command 'catalog " + command + "'.");
        }
    }

    private void comparison(String command, List<String> args, ApplicationArguments arguments, PrintStream out) {
        if (args.size() != 2) {
            throw new IllegalArgumentException("Supply the previous and candidate catalog versions.");
        }
        String previous = args.get(0);
        String candidate = args.get(1);
        CatalogChanges.Report report;
        if ("compare".equals(command)) {
            String limit = option(arguments, "max-batches");
            report = changes.compare(previous, candidate, limit == null ? 100 : Integer.parseInt(limit));
        } else {
            report = changes.status(previous, candidate).orElseThrow(
                    () -> new IllegalArgumentException("This comparison has not been requested."));
        }

        var activation = activations.current().orElse(null);
        out.printf("comparison=%d schema=%d previous=%s candidate=%s status=%s reason=%s%n",
                report.id(), report.schemaVersion(), previous, candidate, report.status(),
                report.reason() == null ? "NONE" : report.reason());
        out.println("compatibility=" + ("BLOCKED".equals(report.status()) ? "BLOCKED" : "COMPATIBLE_AT_START"));
        if ("COMPLETE".equals(report.status())) {
            out.println("preview_inputs=" + (changes.previewPair(report.id()).isPresent() ? "AVAILABLE" : "STALE_OR_REMOVED"));
        }
        out.printf("attempts=%d last_serial=%s duration_ms=%d work_ms=%d compared=%d new=%d changed=%d removed=%d duplicates_prevented=%d%n",
                report.attempts(), report.cursor(), java.time.Duration.between(report.createdAt(), report.updatedAt()).toMillis(),
                report.workingMillis(), report.compared(), report.added(), report.changed(), report.removed(), report.duplicates());
        out.println("status_transitions=" + report.statusTransitions());
        out.println("previous_evidence=" + report.previousEvidence());
        out.println("candidate_evidence=" + report.candidateEvidence());
        out.printf("activation_at_completion_id=%s activation_at_completion_version=%s activation_at_completion_reason=%s%n",
                report.observedActivationId(), report.observedActivationVersion(), report.observedActivationReason());
        out.printf("db_activation_id=%s activated_version=%s activation_association=%s serving_verification=NOT_OBSERVED consumption=%s%n",
                activation == null ? "NONE" : activation.id(), activation == null ? "NONE" : activation.catalogVersion(),
                report.activationAssociation(activation), report.consumption());
        if ("compare".equals(command) && "BLOCKED".equals(report.status())) {
            throw new IllegalStateException("Catalog comparison is blocked: " + report.reason());
        }
    }

    private void list(PrintStream out) {
        List<CatalogVersion> versions = activations.catalogs();
        Optional<Activation> current = activations.current();
        Long served = current.map(Activation::catalogVersionId).orElse(null);
        if (versions.isEmpty()) {
            out.println("No catalog version is stored.");
        } else {
            out.println("Catalog versions, newest first (* = the version of the latest activation):");
            out.println(String.format("  %-56s %10s  %-11s  %-6s  %s", "VERSION", "ENTRIES", "SOURCE DATE", "MADE BY",
                    "IMPORTED"));
            for (CatalogVersion version : versions) {
                out.println(String.format("%s %-56s %10d  %-11s  %-7s  %s", served != null && served == version.id() ? "*"
                        : " ", version.version(), version.entries(), version.sourceDate(),
                        version.madeBySync() ? "sync" : "import", version.importedAt()));
            }
        }
        List<Activation> history = activations.history(HISTORY);
        if (history.isEmpty()) {
            out.println("No catalog version has been activated.");
        } else {
            out.println("Latest activations, newest first:");
            for (Activation activation : history) {
                out.println(String.format("  %-24s %-9s %s%s%s", activation.activatedAt(), activation.reason(),
                        activation.catalogVersion(), activation.catalogVersionId() == null ? " (deleted)" : "",
                        activation.syncRunId() == null ? "" : "  uspto-sync run " + activation.syncRunId()));
            }
        }
        out.println("The activation log decides what is served only where listing-guard.trademark.activation.follow is "
                + "true (TRADEMARK_FOLLOW_ACTIVATION); elsewhere listing-guard.trademark.catalog-version does.");
        com.thanhdatpb.listingguard.api.trademark.sync.OdpKeyIdle idle = keyIdle.getIfAvailable();
        if (idle != null) {
            idle.warning().ifPresent(text -> out.println("WARNING: " + text));
        }
    }

    private void activate(String version, String note, PrintStream out) {
        try (var held = acquire(); var slot = acquireHeavy(TrademarkCatalogLock.Job.ACTIVATION)) {
            Activation activation = activations.activate(version, CatalogActivations.Reason.MANUAL, null, note);
            out.println("Catalog version " + activation.catalogVersion() + " activated (activation " + activation.id()
                    + "). A runtime that follows the activation log serves it within its refresh interval; one that "
                    + "serves listing-guard.trademark.catalog-version is not changed.");
        }
    }

    private void rollback(String to, String note, PrintStream out) {
        try (var held = acquire(); var slot = acquireHeavy(TrademarkCatalogLock.Job.ACTIVATION)) {
            String before = activations.current().map(Activation::catalogVersion).orElse(null);
            Activation activation = activations.rollback(to, note);
            out.println("Rolled back from " + before + " to " + activation.catalogVersion() + " (activation "
                    + activation.id() + "). The uspto-sync job imports new versions but does not activate one by itself "
                    + "until `catalog activate <version>` ends this rollback.");
        }
    }

    /** Counts the words of the marks of the named version, or of every stored version that was not counted yet. */
    private void wordCounts(List<String> args, PrintStream out) {
        try (var held = acquire(); var slot = acquireHeavy(TrademarkCatalogLock.Job.WORD_COUNTS)) {
            List<CatalogVersion> versions = args.isEmpty() ? activations.catalogs() : List.of(activations.find(args.get(0))
                    .orElseThrow(() -> new IllegalArgumentException("Catalog version '" + args.get(0) + "' does not exist; "
                            + "`admin catalog list` shows the stored versions.")));
            for (CatalogVersion version : versions) {
                if (CatalogWordCounts.counted(jdbc, version.id())) {
                    out.println("Already counted: " + version.version());
                } else {
                    int words = CatalogWordCounts.count(jdbc, version.id());
                    out.println("Counted: " + version.version() + " (" + words + " words in at least "
                            + com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog.COUNTED_FROM_MARKS + " marks)");
                }
            }
            if (versions.isEmpty()) {
                out.println("No catalog version is stored.");
            }
        }
        out.println("A running API reads the counts when it loads a catalog: restart it to use them for the served version.");
    }

    private TrademarkCatalogLock.Held acquireHeavy(TrademarkCatalogLock.Job job) {
        return lock.tryAcquireHeavy(job).orElseThrow(() -> new IllegalStateException("Heavy job slot busy; retry later."));
    }

    private TrademarkCatalogLock.Held acquire() {
        return lock.tryAcquire().orElseThrow(() -> new IllegalStateException("A uspto-sync run or another catalog command "
                + "holds the catalog lock; try again when it has finished."));
    }

    private static String option(ApplicationArguments arguments, String name) {
        List<String> values = arguments.getOptionValues(name);
        if (values == null || values.isEmpty()) {
            return null;
        }
        if (values.size() != 1 || values.get(0).isBlank()) {
            throw new IllegalArgumentException("Pass --" + name + "=<value> once.");
        }
        return values.get(0);
    }
}
