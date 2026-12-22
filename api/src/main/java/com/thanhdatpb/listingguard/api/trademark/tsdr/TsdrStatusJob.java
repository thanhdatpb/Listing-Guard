package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.TrademarkProperties;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Candidate;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Mode;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Row;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.RunStatus;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Source;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code tsdr-status} job (ADR-009, "TSDR status check"): asks the USPTO TSDR for the status of marks of the served catalog
 * and reports the ones that findings still name although they are dead. It never edits a catalog, never activates a version and
 * never changes a finding: the report only proposes leaving a mark out at the next sync.
 *
 * <ul>
 *   <li><b>Live run</b>: picks marks of the served catalog (a source id {@code uspto:<8 digits>}) that listing findings, design
 *       checks or recent trademark checks name (ADR-113), the highest finding level first and then the most listings and designs
 *       (it reads serial numbers, levels and what it counts, never text), skips those asked about within the configured
 *       intervals, and asks the TSDR for at most {@code max-marks-per-run} of them, slowly. A mark is "not found" only when the
 *       same run proved the key ({@link TsdrCalls}).</li>
 *   <li><b>Offline run</b> ({@code --input-dir}): reads TSDR documents the operator saved by hand (JSON or XML, named
 *       {@code <serial>.xml}, {@code sn<serial>.json}, ...) and stores their status. No network, no key.</li>
 *   <li>One run at a time (an advisory lock), so two runs never ask about the same mark; the worker of the on-demand check
 *       (ADR-113) takes the same lock for a few seconds at a time, so a run waits up to {@code lock-wait} for it.</li>
 * </ul>
 */
public class TsdrStatusJob {

    private static final Logger log = LoggerFactory.getLogger(TsdrStatusJob.class);

    /** The options of a run. {@code maxMarks} can only lower the setting. */
    public record Options(String inputDir, Integer maxMarks, boolean dryRun) {
    }

    /** The catalog version the API serves. */
    public record ServedCatalog(long id, String version) {
    }

    /**
     * @param runId          null for a dry run, which writes nothing
     * @param needsAttention the run could not finish what it started (a refused key, a limit that lasts, a lock held): exit non-zero
     * @param reportDir      the folder of the report, or null when none was written
     */
    public record Result(Long runId, RunStatus status, String message, List<String> notes, boolean needsAttention,
                         Path reportDir) {
    }

    private static final Pattern OFFLINE_NAME = Pattern.compile("(?i)(?:sn)?([0-9]{8})\\.(xml|json)");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private static final long LOCK_POLL_MILLIS = 500;

    private final TsdrProperties properties;
    private final TrademarkProperties trademark;
    private final TsdrStatusStore store;
    private final TsdrStatusLock lock;
    private final Supplier<ServedCatalog> served;
    private final TsdrClient client;
    private final Clock clock;
    private final TsdrAnswers answers;

    /** @param client null when no call may be made (an offline run, a dry run, or the calls are off) */
    public TsdrStatusJob(TsdrProperties properties, TrademarkProperties trademark, UsptoStatusMap statusMap,
                         TsdrStatusStore store, TsdrStatusLock lock, Supplier<ServedCatalog> served, TsdrClient client,
                         Clock clock) {
        this.properties = properties;
        this.trademark = trademark;
        this.store = store;
        this.lock = lock;
        this.served = served;
        this.client = client;
        this.clock = clock;
        this.answers = new TsdrAnswers(properties.fields(), statusMap, clock);
    }

    public Result run(Options options) throws IOException {
        Mode mode = options.inputDir() != null ? Mode.OFFLINE : Mode.LIVE;
        int limit = properties.maxMarksPerRun();
        if (options.maxMarks() != null) {
            if (options.maxMarks() < 1) {
                throw new IllegalArgumentException("--max-marks must be at least 1.");
            }
            limit = Math.min(limit, options.maxMarks());
        }
        if (mode == Mode.LIVE && !options.dryRun() && client == null) {
            throw new IllegalArgumentException("A live run asks the TSDR: set listing-guard.trademark.tsdr.download.enabled=true "
                    + "and LISTING_GUARD_TSDR_API_KEY, or give --input-dir=<folder inside catalogs/raw> with TSDR files you "
                    + "saved yourself, or use --dry-run to only list the marks.");
        }
        Path input = mode == Mode.OFFLINE ? inputFolder(options.inputDir()) : null;
        ServedCatalog catalog = served.get();

        Optional<TsdrStatusLock.Held> held = acquire();
        if (held.isEmpty()) {
            return new Result(null, RunStatus.FAILED, "Another tsdr-status run or the on-demand worker holds the lock; this one "
                    + "did nothing.", List.of(), true, null);
        }
        try (var ignored = held.get()) {
            return mode == Mode.OFFLINE ? offline(input, catalog, options.dryRun()) : live(catalog, limit, options.dryRun());
        }
    }

    /** The lock, waiting up to {@code lock-wait} for a short holder; empty when it is still held then. */
    private Optional<TsdrStatusLock.Held> acquire() {
        long deadline = System.nanoTime() + properties.lockWait().toNanos();
        while (true) {
            Optional<TsdrStatusLock.Held> held = lock.tryAcquire();
            if (held.isPresent() || System.nanoTime() - deadline >= 0) {
                return held;
            }
            try {
                Thread.sleep(LOCK_POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
    }

    // --- live ---

    private Result live(ServedCatalog catalog, int limit, boolean dryRun) throws IOException {
        Instant now = clock.instant();
        Instant matchedFrom = now.minus(properties.matchWindow());
        Instant answeredCutoff = now.minus(properties.recheckInterval());
        Instant failedCutoff = now.minus(properties.errorRetryInterval());

        Map<String, Candidate> picked = new LinkedHashMap<>();
        for (Candidate c : store.selectMatched(catalog.id(), now, matchedFrom, answeredCutoff, failedCutoff, limit)) {
            picked.putIfAbsent(c.serial(), c);
        }
        int matched = picked.size();
        int room = Math.min(properties.unmatchedPerRun(), limit - matched);
        if (room > 0) {
            for (Candidate c : store.selectUnmatched(catalog.id(), answeredCutoff, failedCutoff, room + matched)) {
                if (picked.size() - matched >= room) {
                    break;
                }
                picked.putIfAbsent(c.serial(), c);
            }
        }
        List<Candidate> selected = List.copyOf(picked.values());
        List<String> notes = new ArrayList<>();
        notes.add("Catalog " + catalog.version() + ": " + selected.size() + " mark(s) to ask about (" + matched
                + " named by listing findings, design checks or trademark checks of the last " + properties.matchWindow() + ", "
                + (selected.size() - matched) + " not), limit " + limit + ".");
        if (dryRun) {
            selected.forEach(c -> notes.add("  would ask: uspto:" + c.serial() + " (" + c.listings() + " listing(s), "
                    + c.designs() + " design(s), " + c.checkFindings() + " check finding(s))"));
            return new Result(null, RunStatus.DONE, "Dry run: nothing was asked and nothing was written.", notes, false, null);
        }

        store.lastCallAt().ifPresent(client::lastCalledAt);
        long runId = store.startRun(Mode.LIVE, catalog.id(), catalog.version(), now);
        int recorded = 0;
        int failed = 0;
        int consecutive = 0;
        RunStatus stopped = null;
        String stopReason = null;
        TsdrCalls calls = new TsdrCalls(client, answers);
        try {
            for (Candidate c : selected) {
                if (recorded > 0 && recorded + calls.probes() >= limit) {
                    notes.add("The probe counts as a call: " + (selected.size() - recorded) + " mark(s) wait for the next run.");
                    break;
                }
                TsdrCalls.Answer answer = calls.ask(c.serial());
                Row row = answer.row();
                store.insert(runId, row);
                recorded++;
                boolean answered = row.result() == CallResult.OK || row.result() == CallResult.NOT_FOUND;
                if (answered) {
                    consecutive = 0;
                } else {
                    failed++;
                    consecutive++;
                    log.warn("tsdr-status: uspto:{} {} ({})", c.serial(), row.result(), row.error());
                }
                if (answer.endsRun()) {
                    stopped = answer.refused() ? RunStatus.REFUSED : RunStatus.STOPPED;
                    stopReason = row.error();
                    break;
                }
                if (consecutive >= properties.maxConsecutiveFailures()) {
                    stopped = RunStatus.STOPPED;
                    stopReason = consecutive + " marks in a row failed; the TSDR may be down or the settings wrong.";
                    break;
                }
            }
        } catch (RuntimeException e) {
            store.finishRun(runId, RunStatus.FAILED, selected.size(), recorded, failed, "Failed: " + e.getClass().getSimpleName(),
                    clock.instant());
            throw e;
        }
        if (calls.probes() > 0) {
            notes.add("One probe call to uspto:" + properties.download().probeSerial() + " checked whether a 404 can be believed.");
        }
        if (stopped != null) {
            notes.add("The run stopped early: " + stopReason);
        }
        RunStatus status = stopped != null ? stopped : failed > 0 ? RunStatus.INCOMPLETE : RunStatus.DONE;
        return finish(runId, Mode.LIVE, status, catalog, selected.size(), recorded, failed, notes, stopReason);
    }

    // --- offline ---

    private Result offline(Path input, ServedCatalog catalog, boolean dryRun) throws IOException {
        Instant now = clock.instant();
        List<Path> files;
        try (Stream<Path> list = Files.list(input)) {
            files = list.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .sorted((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString())).toList();
        }
        List<String> notes = new ArrayList<>();
        Long runId = dryRun ? null : store.startRun(Mode.OFFLINE, catalog.id(), catalog.version(), now);
        int selected = 0;
        int recorded = 0;
        int failed = 0;
        int unchanged = 0;
        long max = properties.download().maxResponseSize().toBytes();
        try {
            for (Path file : files) {
                String name = file.getFileName().toString();
                Matcher m = OFFLINE_NAME.matcher(name);
                if (!m.matches()) {
                    notes.add("Left out " + name + ": the name is not <8 digits>.xml|json or sn<8 digits>.xml|json.");
                    continue;
                }
                selected++;
                String serial = m.group(1);
                Row row;
                if (Files.size(file) > max) {
                    row = new Row(serial, Source.FILE, CallResult.UNPARSEABLE, null, null, null, null, null, null, null, null,
                            clock.instant(), "The file is larger than max-response-size (" + max + " bytes).");
                } else {
                    byte[] bytes = Files.readAllBytes(file);
                    if (store.hasFile(serial, TsdrAnswers.sha256(bytes))) {
                        unchanged++;
                        continue;
                    }
                    row = answers.read(serial, Source.FILE, bytes, null, null);
                }
                if (row.result() != CallResult.OK) {
                    failed++;
                    notes.add("Could not read " + name + ": " + row.error());
                }
                if (runId != null) {
                    store.insert(runId, row);
                    recorded++;
                } else {
                    notes.add("  would read " + name);
                }
            }
        } catch (RuntimeException | IOException e) {
            if (runId != null) {
                store.finishRun(runId, RunStatus.FAILED, selected, recorded, failed, "Failed: " + e.getClass().getSimpleName(),
                        clock.instant());
            }
            throw e;
        }
        notes.add(0, files.size() + " file(s) in the folder: " + selected + " named like a TSDR file, " + unchanged
                + " already stored unchanged, " + recorded + " stored.");
        if (runId == null) {
            return new Result(null, RunStatus.DONE, "Dry run: nothing was read into the database.", notes, false, null);
        }
        RunStatus status = failed > 0 ? RunStatus.INCOMPLETE : RunStatus.DONE;
        return finish(runId, Mode.OFFLINE, status, catalog, selected, recorded, failed, notes, null);
    }

    // --- common ---

    /** @param stopReason why the run ended before its last mark, or null when it did not */
    private Result finish(long runId, Mode mode, RunStatus status, ServedCatalog catalog, int selected, int recorded,
                          int failed, List<String> notes, String stopReason) {
        Instant now = clock.instant();
        Instant matchedFrom = now.minus(properties.matchWindow());
        List<TsdrStatusStore.MarkReport> marks = store.matchedMarks(catalog.id(), now, matchedFrom);
        Path outDir = reportsDir();
        Path dir = null;
        String message = status.name() + ": " + recorded + " answer(s) stored, " + failed + " failed, "
                + TsdrStatusReport.dead(marks).size() + " dead mark(s) still named by findings."
                + (stopReason == null ? "" : " Stopped: " + stopReason);
        try {
            dir = TsdrStatusReport.write(outDir.resolve(STAMP.format(now)), new TsdrStatusReport.Data(now, runId, mode,
                    catalog.version(), matchedFrom, now, answers.statusMapVersion(), selected, recorded, failed,
                    stopReason != null, marks, notes, properties));
            TsdrStatusReport.prune(outDir, properties.keepReports());
        } catch (IOException e) {
            notes.add("The report could not be written: " + e.getClass().getSimpleName());
            status = status == RunStatus.DONE ? RunStatus.INCOMPLETE : status;
        }
        store.finishRun(runId, status, selected, recorded, failed, message, now);
        return new Result(runId, status, message, notes, status == RunStatus.STOPPED || status == RunStatus.REFUSED, dir);
    }

    private Path catalogsDir() {
        return Path.of(trademark.catalogsDir()).toAbsolutePath().normalize();
    }

    private Path tsdrDir() {
        Path catalogs = catalogsDir();
        Path dir = catalogs.resolve(properties.dir()).normalize();
        if (!dir.startsWith(catalogs) || dir.equals(catalogs)) {
            throw new IllegalArgumentException("listing-guard.trademark.tsdr.dir must be a folder inside " + catalogs + ".");
        }
        return dir;
    }

    private Path reportsDir() {
        return tsdrDir().resolve("out");
    }

    private Path inputFolder(String inputDir) {
        Path raw = catalogsDir().resolve("raw").normalize();
        Path input = raw.resolve(inputDir).normalize();
        if (!input.startsWith(raw) || input.equals(raw)) {
            throw new IllegalArgumentException("--input-dir must be a folder inside " + raw + ", got '" + inputDir + "'.");
        }
        if (input.startsWith(tsdrDir())) {
            throw new IllegalArgumentException("--input-dir must not be inside the report folder " + tsdrDir()
                    + "; put the TSDR files you saved in a folder of their own.");
        }
        if (!Files.isDirectory(input)) {
            throw new IllegalArgumentException("--input-dir is not a folder: " + raw.relativize(input));
        }
        return input;
    }
}
