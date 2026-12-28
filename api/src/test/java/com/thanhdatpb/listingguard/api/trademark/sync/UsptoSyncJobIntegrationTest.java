package com.thanhdatpb.listingguard.api.trademark.sync;

import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.cancelled;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.live;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.write;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.xml;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.zip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.CatalogChanges;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations.Activation;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogImporter;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.api.trademark.TrademarkProperties;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.trademark.UsptoConvertProperties;
import com.thanhdatpb.listingguard.api.trademark.sync.FakeOdpServer.Behaviour;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncJob.Options;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncJob.Result;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore.FileStatus;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore.Kind;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore.Origin;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore.RunStatus;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore.SyncFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@code uspto-sync} job end to end against a real PostgreSQL (ADR-009, PR A2d): offline folders and a backfile, the
 * download from a stand-in of the ODP API on the loopback address (no real network), the state that makes a run after a
 * failure fetch only what is missing, the activation gates, the rollback hold and the retention. Every mark, serial number
 * and file is synthetic.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
class UsptoSyncJobIntegrationTest {

    private static final String LICENSE = "Synthetic test files; no third-party terms";
    private static final String KEY = "odp-sync-test-key-0123456789";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-12T11:00:00Z"), ZoneOffset.UTC);
    private static final String BACKFILE_1 = "apc18840407-20251231-01.zip";
    private static final String BACKFILE_2 = "apc18840407-20251231-02.zip";

    @Autowired
    UsptoConvertProperties convert;

    @Autowired
    TrademarkRulesets rulesets;

    @Autowired
    ResourceLoader resources;

    @Autowired
    UsptoSyncStore store;

    @Autowired
    TrademarkCatalogImporter importer;

    @Autowired
    CatalogActivations activations;

    @Autowired
    CatalogChanges changes;

    @Autowired
    TrademarkCatalogLock lock;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @TempDir
    Path catalogs;

    @BeforeEach
    void cleanState() {
        jdbc.execute("TRUNCATE uspto_sync_file, uspto_sync_run, trademark_catalog_activation");
    }

    // --- set-up ---

    private UsptoSyncProperties properties(Map<String, String> extra) {
        Map<String, String> values = new HashMap<>(Map.of(
                "listing-guard.trademark.uspto.sync.keep-versions", "2",
                "listing-guard.trademark.uspto.sync.prune-grace", "0s",
                "listing-guard.trademark.uspto.sync.min-free-disk", "1MB",
                "listing-guard.trademark.uspto.sync.catalog.license", LICENSE));
        values.putAll(extra);
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("listing-guard.trademark.uspto.sync", UsptoSyncProperties.class);
    }

    private UsptoSyncProperties downloading(FakeOdpServer server, Map<String, String> more) {
        Map<String, String> values = new HashMap<>(downloadingValues(server));
        values.putAll(more);
        return properties(values);
    }

    private UsptoSyncProperties downloading(FakeOdpServer server) {
        return properties(downloadingValues(server));
    }

    private static Map<String, String> downloadingValues(FakeOdpServer server) {
        return (Map.of(
                "listing-guard.trademark.uspto.sync.download.enabled", "true",
                "listing-guard.trademark.uspto.sync.download.api-key", KEY,
                "listing-guard.trademark.uspto.sync.download.base-url", server.baseUrl(),
                "listing-guard.trademark.uspto.sync.download.allowed-hosts", "127.0.0.1",
                "listing-guard.trademark.uspto.sync.download.min-interval", "0s",
                "listing-guard.trademark.uspto.sync.download.initial-backoff", "1ms",
                "listing-guard.trademark.uspto.sync.download.max-backoff", "2s",
                "listing-guard.trademark.uspto.sync.download.max-attempts", "3"));
    }

    private UsptoSyncJob job(UsptoSyncProperties properties) {
        return job(properties, "");
    }

    private UsptoSyncJob job(UsptoSyncProperties properties, String pin) {
        UsptoBulkClient client = properties.download().enabled()
                ? new UsptoBulkClient(properties.download(), CLOCK, duration -> { }) : null;
        return new UsptoSyncJob(properties, convert, new TrademarkProperties(
                "classpath:rulesets/trademark-risk-2026-11b.yaml", List.of("ETSY", "AMAZON"), pin, catalogs.toString()),
                rulesets, resources, store, importer, activations, lock, jdbc, transactions, client, CLOCK);
    }

    private UsptoSyncJob offline() {
        return job(properties(Map.of()));
    }

    private static Options inputDir(String folder) {
        return new Options(folder, false, null, false, false, false, List.of(), null, null);
    }

    private static Options backfile(String folder) {
        return new Options(folder, true, null, false, false, false, List.of(), null, null);
    }

    private Path inbox(String folder) {
        return catalogs.resolve("raw").resolve("inbox").resolve(folder);
    }

    private LocalDate reviewedBaseDate;
    private List<UsptoSourceCoverage.Artifact> reviewedBase;
    private final Map<LocalDate, UsptoSourceCoverage.Artifact> reviewedDaily = new HashMap<>();
    private final UsptoFileNames fixtureNames = new UsptoFileNames(UsptoSyncProperties.DEFAULT_DAILY_PATTERN,
            UsptoSyncProperties.DEFAULT_BACKFILE_PATTERN);

    private void backfileFiles(String folder, String part1, String part2) throws IOException {
        write(inbox(folder), part1, zip(part1, xml(
                live("90000001", "20251201", "Zorvex"),
                live("90000002", "20251202", "Brasktone"))));
        write(inbox(folder), part2, zip(part2, xml(
                live("90000003", "20251203", "Quillfeather"),
                cancelled("90000004", "20251204", "Marlowick"))));
        reviewBackfile(part1, inbox(folder).resolve(part1), inbox(folder).resolve(part2));
    }

    private void reviewBackfile(String name, Path... parts) throws IOException {
        reviewedBaseDate = fixtureNames.backfile(name).orElseThrow().date();
        var files = new ArrayList<UsptoSourceCoverage.Artifact>();
        for (Path part : parts) {
            files.add(UsptoSyncTestFiles.artifact(part));
        }
        reviewedBase = files;
        reviewFixture();
    }

    private void reviewFixture() throws IOException {
        if (reviewedBase != null) {
            UsptoSyncTestFiles.reviewCoverage(syncDir(), reviewedBaseDate, reviewedBase, reviewedDaily);
        }
    }

    private void day(String folder, String name, String... caseFiles) throws IOException {
        byte[] bytes = zip(name, xml(caseFiles));
        write(inbox(folder), name, bytes);
        reviewDaily(name, bytes);
    }

    private void reviewDaily(String name, byte[] bytes) throws IOException {
        reviewedDaily.putIfAbsent(fixtureNames.daily(name).orElseThrow().date(), UsptoSyncTestFiles.artifact(name, bytes));
        reviewFixture();
    }

    private Result loadBackfile() throws IOException {
        backfileFiles("backfile", BACKFILE_1, BACKFILE_2);
        Result candidate = offline().run(backfile("inbox/backfile"));
        assertThat(activations.current()).isEmpty();
        activateReviewed(candidate);
        return candidate;
    }

    private void activateReviewed(Result candidate) {
        assertThat(candidate.status()).isEqualTo(RunStatus.IMPORTED);
        activations.activate(candidate.catalogVersion(), CatalogActivations.Reason.MANUAL, null, "synthetic review");
    }

    private List<String> marks(String version) {
        return jdbc.queryForList("""
                SELECT e.display FROM trademark_entry e JOIN trademark_catalog_version v ON v.id = e.catalog_version_id
                WHERE v.version = ? ORDER BY e.display""", String.class, version);
    }

    private Path syncDir() {
        return catalogs.resolve("raw").resolve("uspto-sync");
    }

    private String label(String version) {
        return jdbc.queryForObject("SELECT label FROM trademark_catalog_version WHERE version = ?", String.class, version);
    }

    @Test
    void reviewedSyncCapturesPreMergeSerialsAndOnlyPreviewsAnExtensionOfTheSameCoverage() throws IOException {
        Result before = loadBackfile();
        day("diff-inbox", "apc260105.zip",
                live("90000001", "20260105", "ZorvexUpdated"),
                cancelled("90000002", "20260105", "Brasktone"),
                live("90000006", "20260105", "Cinderwisp"));
        Result after = offline().run(inputDir("inbox/diff-inbox"));
        assertThat(after.status()).isEqualTo(RunStatus.IMPORTED);
        var preview = changes.compare(before.catalogVersion(), after.catalogVersion(), 1);
        assertThat(preview.status()).isEqualTo("COMPLETE");
        assertThat(preview.added()).isOne();
        assertThat(preview.changed()).isOne();
        assertThat(preview.removed()).isOne();
        assertThat(preview.previousEvidence()).contains("2025-12-31", "manifest_sha256");
        assertThat(preview.candidateEvidence()).contains("2026-01-05", "manifest_sha256");
        assertThat(preview.consumption()).isEqualTo("PREVIEW_ONLY");
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(before.catalogVersion());
        assertThat(jdbc.queryForObject("""
                SELECT change_types::text FROM trademark_catalog_change_preview
                WHERE comparison_id = ? AND serial = '90000002'
                """, String.class, preview.id())).isEqualTo("{REMOVED_FROM_SNAPSHOT}");
    }

    // --- offline ---

    @Test
    void anOfflineBackfileThenDailyFilesKeepTheCatalogCurrentAndOldVersionsGo() throws IOException {
        Result first = loadBackfile();

        assertThat(first.status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(first.needsAttention()).isFalse();
        assertThat(marks(first.catalogVersion())).containsExactly("Brasktone", "Quillfeather", "Zorvex");
        List<SyncFile> backfile = store.files(Kind.BACKFILE);
        assertThat(backfile).extracting(SyncFile::name).containsExactly(BACKFILE_1, BACKFILE_2);
        assertThat(backfile).allSatisfy(file -> {
            assertThat(file.status()).isEqualTo(FileStatus.STORED);
            assertThat(file.origin()).isEqualTo(Origin.OFFLINE);
            assertThat(file.dataDate()).isEqualTo(LocalDate.of(2025, 12, 31));
            assertThat(file.sha256()).hasSize(64);
            assertThat(file.storedAt()).isNotNull();
            assertThat(Files.size(syncDir().resolve("files/backfile").resolve(file.name()))).isEqualTo(file.sizeBytes());
        });
        String firstLabel = label(first.catalogVersion());
        Path catalogDir = syncDir().resolve("catalog").resolve(firstLabel);
        assertThat(catalogDir.resolve("manifest.yaml")).content(StandardCharsets.UTF_8).contains("source_key: \"uspto\"")
                .contains(LICENSE);
        assertThat(catalogDir.resolve("raw").resolve(firstLabel + ".jsonl.report.json")).exists();
        assertThat(Files.readString(catalogDir.resolve(UsptoSourceCoverage.FILE_NAME)))
                .isEqualTo(Files.readString(syncDir().resolve(UsptoSourceCoverage.FILE_NAME)));
        Activation activation = activations.current().orElseThrow();
        assertThat(activation.catalogVersion()).isEqualTo(first.catalogVersion());
        assertThat(activation.reason()).isEqualTo(CatalogActivations.Reason.MANUAL);
        assertThat(activation.syncRunId()).isNull();
        assertThat(jdbc.queryForObject("""
                SELECT e.source_ids[1] FROM trademark_entry e JOIN trademark_catalog_version v ON v.id = e.catalog_version_id
                WHERE v.version = ? AND e.display = 'Zorvex'""", String.class, first.catalogVersion()))
                .as("source ids carry the uspto key, so the TSDR links apply").isEqualTo("uspto:90000001");

        Result again = offline().run(Options.defaults());
        assertThat(again.status()).isEqualTo(RunStatus.NO_CHANGE);
        assertThat(again.notes()).anyMatch(note -> note.contains("is reused, nothing is converted"));

        day("day1", "apc260105.zip", cancelled("90000002", "20260105", "Brasktone"), live("90000005", "20260105", "Flintwave"));
        Result second = offline().run(inputDir("inbox/day1"));
        assertThat(second.status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(marks(second.catalogVersion())).as("Brasktone was cancelled in the later file")
                .containsExactly("Flintwave", "Quillfeather", "Zorvex");

        day("day2", "apc260106.zip", live("90000006", "20260106", "Corvanta"));
        Result third = offline().run(inputDir("inbox/day2"));
        activateReviewed(third);
        Result thirdReplay = offline().run(Options.defaults());
        day("day3", "apc260107.zip", live("90000007", "20260107", "Sylvarine"));
        Result fourth = offline().run(inputDir("inbox/day3"));

        assertThat(fourth.status()).isEqualTo(RunStatus.IMPORTED);
        activateReviewed(fourth);
        Result fourthReplay = offline().run(Options.defaults());
        assertThat(marks(fourth.catalogVersion())).containsExactly("Corvanta", "Flintwave", "Quillfeather", "Sylvarine",
                "Zorvex");
        assertThat(activations.find(fourth.catalogVersion())).isPresent();
        assertThat(activations.find(third.catalogVersion())).as("keep-versions 2").isPresent();
        assertThat(activations.find(second.catalogVersion())).isEmpty();
        assertThat(activations.find(first.catalogVersion())).isEmpty();
        assertThat(catalogDir).as("the files of a deleted version go too").doesNotExist();
        assertThat(thirdReplay.notes()).anyMatch(note -> note.contains("Deleted catalog version " + first.catalogVersion()));
        assertThat(fourthReplay.notes()).anyMatch(note -> note.contains("Deleted catalog version " + second.catalogVersion()));
        assertThat(activations.history(10).get(1).catalogVersion()).isEqualTo(third.catalogVersion());
        assertThat(jdbc.queryForList("SELECT status FROM uspto_sync_run ORDER BY id", String.class))
                .containsExactly("IMPORTED", "NO_CHANGE", "IMPORTED", "IMPORTED", "NO_CHANGE", "IMPORTED", "NO_CHANGE");
    }

    // --- the Hugging Face base plus the daily files (ADR-079) ---

    private static final String HF_BASE = "listing-guard.trademark.uspto.sync.hf-base";

    @Test
    void theHuggingFaceBaseModeStoresTheDailyFilesAfterTheBaseAndConvertsNothing() throws IOException {
        Result base = loadBackfile(); // stands for the served base: its source date is 2025-12-31
        try (FakeOdpServer server = new FakeOdpServer()) {
            server.offer("TRTDXFAP", "apc260105.zip", zip("apc260105.zip", xml(live("90000005", "20260105", "Flintwave"))))
                    .offer("TRTDXFAP", "apc260106.zip", zip("apc260106.zip", xml(live("90000006", "20260106", "Corvanta"))))
                    .offer("TRTDXFAP", "apc251230.zip", zip("apc251230.zip", xml(live("90000007", "20251230", "Olden"))));
            UsptoSyncJob job = job(downloading(server, Map.of(HF_BASE, "true")));

            Result first = job.run(Options.defaults());

            assertThat(first.status()).isEqualTo(RunStatus.NO_CHANGE);
            assertThat(first.needsAttention()).isFalse();
            assertThat(first.message()).contains("2 daily file(s) after 2025-12-31 are stored");
            assertThat(store.files(Kind.DAILY)).extracting(SyncFile::name).containsExactly("apc260105.zip", "apc260106.zip");
            assertThat(activations.current().orElseThrow().catalogVersion()).as("the served catalog is untouched")
                    .isEqualTo(base.catalogVersion());
            assertThat(server.requests().get(0).query()).as("only the days after the base are listed")
                    .contains("fileDataFromDate=2026-01-01");

            Result second = job.run(Options.defaults());

            assertThat(second.status()).isEqualTo(RunStatus.NO_CHANGE);
            assertThat(server.apiDownloads("apc260105.zip")).as("a stored file is never asked for again").isEqualTo(1);
            assertThat(server.apiDownloads("apc260106.zip")).isEqualTo(1);
            assertThat(server.requests()).allSatisfy(r -> assertThat(r.key()).isIn(KEY, null));
            assertThat(first.notes().toString() + first.message()).doesNotContain(KEY);
        }
    }

    @Test
    void theHuggingFaceBaseModeNeedsADayWhenNoCatalogIsServed() throws IOException {
        try (FakeOdpServer server = new FakeOdpServer()) {
            assertThatThrownBy(() -> job(downloading(server, Map.of(HF_BASE, "true"))).run(Options.defaults()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("daily-from");
            server.offer("TRTDXFAP", "apc260105.zip", zip("apc260105.zip", xml(live("90000005", "20260105", "Flintwave"))));

            Result result = job(downloading(server, Map.of(HF_BASE, "true",
                    "listing-guard.trademark.uspto.sync.daily-from", "2026-01-01"))).run(Options.defaults());

            assertThat(result.status()).isEqualTo(RunStatus.NO_CHANGE);
            assertThat(store.files(Kind.DAILY)).extracting(SyncFile::name).containsExactly("apc260105.zip");
        }
    }

    @Test
    void aFileAskedForAsOftenAsTheLimitIsNotAskedForAgainAndNeedsAttention() throws IOException {
        try (FakeOdpServer server = new FakeOdpServer()) {
            server.offer("TRTDXFAP", "apc260105.zip", new byte[] {1}).behave("apc260105.zip", Behaviour.FAIL);
            UsptoSyncJob job = job(downloading(server, Map.of(HF_BASE, "true",
                    "listing-guard.trademark.uspto.sync.daily-from", "2026-01-01",
                    "listing-guard.trademark.uspto.sync.download.max-downloads-per-file", "3")));

            Result first = job.run(Options.defaults());
            assertThat(first.needsAttention()).isTrue();
            assertThat(server.apiDownloads("apc260105.zip")).as("max-attempts 3 downloads in one run").isEqualTo(3);
            assertThat(store.file(Kind.DAILY, "apc260105.zip").orElseThrow().attempts()).isEqualTo(3);

            Result second = job.run(Options.defaults());

            assertThat(second.needsAttention()).isTrue();
            assertThat(server.apiDownloads("apc260105.zip")).as("the ODP allows 20 a year: it is not asked for again")
                    .isEqualTo(3);
            assertThat(second.notes()).anyMatch(note -> note.contains("apc260105.zip was asked for 3 times already")
                    && note.contains("--input-dir"));
        }
    }

    @Test
    void anOdpKeyThatNoRunUsedForSixtyDaysIsWarnedAboutWithoutCallingAnything() throws IOException {
        loadBackfile();
        try (FakeOdpServer server = new FakeOdpServer()) {
            server.offer("TRTDXFAP", "apc260105.zip", zip("apc260105.zip", xml(live("90000005", "20260105", "Flintwave"))));
            UsptoSyncProperties on = downloading(server, Map.of(HF_BASE, "true"));
            Clock soon = Clock.fixed(Instant.now().plusSeconds(10L * 86_400), ZoneOffset.UTC);
            Clock late = Clock.fixed(Instant.now().plusSeconds(61L * 86_400), ZoneOffset.UTC);
            assertThat(new OdpKeyIdle(on, store, late).warning()).as("a key is set but no download run ended yet")
                    .hasValueSatisfying(text -> assertThat(text).contains("no uspto-sync download run has finished"));

            job(on).run(Options.defaults());
            int requests = server.requests().size();

            assertThat(store.lastDownloadRunEnd()).isPresent();
            assertThat(new OdpKeyIdle(on, store, soon).warning()).isEmpty();
            assertThat(new OdpKeyIdle(on, store, late).warning()).hasValueSatisfying(text -> assertThat(text)
                    .contains("days ago").contains("deleted").doesNotContain(KEY));
            assertThat(new OdpKeyIdle(properties(Map.of()), store, late).warning()).as("download off: nothing to warn")
                    .isEmpty();
            assertThat(server.requests()).as("the check only reads the run state").hasSize(requests);
        }
    }

    @Test
    void dailyFilesPlacedByHandAreRegisteredInTheHuggingFaceBaseModeWhateverTheFormat() throws IOException {
        loadBackfile();
        day("hand", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        write(inbox("hand"), "apc260106.xml", xml(live("90000006", "20260106", "Corvanta"))
                .getBytes(StandardCharsets.UTF_8));
        Files.createDirectories(inbox("hand").resolve("2026-01"));
        write(inbox("hand").resolve("2026-01"), "apc260107.zip", zip("apc260107.zip",
                xml(live("90000007", "20260107", "Sylvarine"))));

        Result result = job(properties(Map.of(HF_BASE, "true"))).run(inputDir("inbox/hand"));

        assertThat(result.status()).isEqualTo(RunStatus.NO_CHANGE);
        assertThat(result.needsAttention()).isFalse();
        assertThat(store.files(Kind.DAILY)).extracting(SyncFile::name).containsExactly("apc260105.zip", "apc260106.xml");
        assertThat(store.files(Kind.DAILY)).allSatisfy(f -> assertThat(f.origin()).isEqualTo(Origin.OFFLINE));
        assertThat(result.notes()).anyMatch(note -> note.contains("1 sub-folder(s)") && note.contains("--input-dir"));

        Result sub = job(properties(Map.of(HF_BASE, "true"))).run(inputDir("inbox/hand/2026-01"));

        assertThat(sub.status()).isEqualTo(RunStatus.NO_CHANGE);
        assertThat(store.files(Kind.DAILY)).extracting(SyncFile::name).containsExactly("apc260105.zip", "apc260106.xml",
                "apc260107.zip");
    }

    @Test
    void aStatusCodeTheMapDoesNotListNeedsAttentionAndIsNamed() throws IOException {
        Result served = loadBackfile();
        day("day1", "apc260105.zip",
                UsptoSyncTestFiles.caseFile("90000008", "20260105", "Silvermoor", "4000", "999", "025"),
                live("90000009", "20260105", "Flintwave"));

        Result result = offline().run(inputDir("inbox/day1"));

        assertThat(result.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(result.needsAttention()).as("a code nobody mapped is never dropped quietly").isTrue();
        assertThat(result.notes()).anyMatch(note -> note.contains("999 x1") && note.contains("status map"));
        assertThat(result.notes()).noneMatch(note -> note.contains("Silvermoor"));
        assertThat(result.catalogVersion()).isNull();
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(served.catalogVersion());
        assertThat(offline().run(Options.defaults()).status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(activations.history(10)).hasSize(1);
    }

    @Test
    void retentionAlsoProtectsTheExplicitApiPin() throws IOException {
        Result first = loadBackfile();
        var pinned = job(properties(Map.of()), first.catalogVersion());
        day("day1", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        pinned.run(inputDir("inbox/day1"));
        day("day2", "apc260106.zip", live("90000006", "20260106", "Corvanta"));
        Result latest = pinned.run(inputDir("inbox/day2"));
        activateReviewed(latest);
        assertThat(pinned.run(Options.defaults()).status()).isEqualTo(RunStatus.NO_CHANGE);
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(latest.catalogVersion());
        assertThat(activations.find(first.catalogVersion())).isPresent();
    }

    @Test
    void aSectionSeventyOneRegistrationIsInTheCatalogAndNeedsNoAttention() throws IOException {
        loadBackfile();
        day("day1", "apc260105.zip",
                UsptoSyncTestFiles.caseFile("90000008", "20260105", "Silvermoor", "4000", "706", "025"));

        Result result = offline().run(inputDir("inbox/day1"));

        assertThat(result.status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(result.needsAttention()).isFalse();
        assertThat(marks(result.catalogVersion())).contains("Silvermoor");
    }

    @Test
    void dailyFilesWithoutABackfileAreBlocked() throws IOException {
        day("day1", "apc260105.zip", live("90000005", "20260105", "Flintwave"));

        Result result = offline().run(inputDir("inbox/day1"));

        assertThat(result.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(result.needsAttention()).isTrue();
        assertThat(result.message()).contains("No complete backfile set");
        assertThat(activations.current()).isEmpty();
    }

    @Test
    void dailyOnlyCannotBuildACatalogEvenWhenDailyCollectionIsAllowed() throws IOException {
        day("daily-only", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        Result result = job(properties(Map.of(
                "listing-guard.trademark.uspto.sync.require-backfile", "false",
                "listing-guard.trademark.uspto.sync.daily-from", "2026-01-01"))).run(inputDir("inbox/daily-only"));

        assertThat(result.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(result.message()).contains("No complete backfile");
        assertThat(result.catalogVersion()).isNull();
        assertThat(activations.current()).isEmpty();
    }

    @Test
    void missingExpectedDailyFileCannotReplaceTheServedCatalogEvenWhenForced() throws IOException {
        Result good = loadBackfile();
        byte[] bytes = zip("apc260105.zip", xml(live("90000005", "20260105", "Flintwave")));
        reviewDaily("apc260105.zip", bytes); // the reviewer knows about a file the store has never seen
        Result result = offline().run(new Options(null, false, null, false, true, false, List.of(), null, null));

        assertThat(result.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(result.message()).contains("daily files for 2026-01-05");
        assertThat(result.catalogVersion()).isNull();
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(good.catalogVersion());
    }

    @Test
    void consecutivePartNamesCannotProveTheBackfileHasItsFinalPart() throws IOException {
        Result good = loadBackfile();
        String first = "apc18840407-20260630-01.zip";
        String last = "apc18840407-20260630-02.zip";
        byte[] bytes = zip(first, xml(live("90000001", "20260601", "Zorvex")));
        write(inbox("new-base"), first, bytes);
        UsptoSyncTestFiles.reviewCoverage(syncDir(), LocalDate.parse("2026-06-30"),
                List.of(UsptoSyncTestFiles.artifact(first, bytes),
                        UsptoSyncTestFiles.artifact(last, zip(last, xml(live("90000005", "20260601", "Flintwave"))))),
                Map.of());

        Result result = offline().run(backfile("inbox/new-base"));

        assertThat(result.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(result.message()).contains("source coverage manifest for backfile");
        assertThat(result.catalogVersion()).isNull();
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(good.catalogVersion());
    }

    @Test
    void sourceNameAndBackfileCountWithoutReviewedCoverageCannotActivate() throws IOException {
        Result good = loadBackfile();
        Files.delete(syncDir().resolve(UsptoSourceCoverage.FILE_NAME));

        Result result = offline().run(Options.defaults());

        assertThat(result.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(result.message()).contains("No reviewed source-coverage.json");
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(good.catalogVersion());
    }

    @Test
    void hfReconstructedEvidenceAndIncompatibleWatermarkDoNotReplaceTheServingCatalog() throws IOException {
        Result good = loadBackfile();
        Path path = syncDir().resolve(UsptoSourceCoverage.FILE_NAME);
        String reviewed = Files.readString(path);

        Files.writeString(path, reviewed.replace("USPTO_BACKFILE", "HF_RECONSTRUCTED"));
        Result reconstructed = offline().run(Options.defaults());
        assertThat(reconstructed.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(reconstructed.message()).contains("Reconstructed bases");

        Files.writeString(path, reviewed.replaceFirst("2025-12-31", "2025-12-30"));
        Result mismatched = offline().run(Options.defaults());
        assertThat(mismatched.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(mismatched.message()).contains("base watermark does not match");

        Files.writeString(path, reviewed.replace("synthetic-r1", ""));
        Result unknown = offline().run(Options.defaults());
        assertThat(unknown.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(unknown.message()).contains("source revision");

        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var duplicate = (com.fasterxml.jackson.databind.node.ArrayNode) mapper.readTree(reviewed).get("backfile");
        duplicate.add(duplicate.get(0).deepCopy());
        Files.writeString(path, reviewed.replace(mapper.readTree(reviewed).get("backfile").toString(), duplicate.toString()));
        Result repeated = offline().run(Options.defaults());
        assertThat(repeated.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(repeated.message()).contains("Invalid file evidence");

        Files.writeString(path, reviewed.replaceFirst("[0-9a-f]{64}", "0".repeat(64)));
        Result changed = offline().run(Options.defaults());
        assertThat(changed.status()).isEqualTo(RunStatus.BLOCKED);
        assertThat(changed.message()).contains("source coverage manifest for backfile");

        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(good.catalogVersion());
    }

    @Test
    void aMismatchedHfDownloadBoundaryIsRejectedBeforeRegisteringAnything() throws IOException {
        Result good = loadBackfile();
        day("hand", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        var job = job(properties(Map.of(HF_BASE, "true",
                "listing-guard.trademark.uspto.sync.daily-from", "2026-01-02")), good.catalogVersion());

        assertThatThrownBy(() -> job.run(inputDir("inbox/hand"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("boundary does not match");
        assertThat(store.files(Kind.DAILY)).isEmpty();
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(good.catalogVersion());
    }

    @Test
    void aMaliciousArchiveRegistersNothing() throws IOException {
        write(inbox("evil"), BACKFILE_1, zip(BACKFILE_1, xml(live("90000001", "20251201", "Zorvex"))));
        write(inbox("evil"), BACKFILE_2, zip("../../escape.xml",
                xml(live("90000002", "20251202", "Brasktone")).getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> offline().run(backfile("inbox/evil"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Nothing was registered").hasMessageContaining("'..' segment");

        assertThat(store.files(Kind.BACKFILE)).isEmpty();
        assertThat(syncDir().resolve("files/backfile")).doesNotExist();
        assertThat(jdbc.queryForObject("SELECT status FROM uspto_sync_run", String.class)).isEqualTo("FAILED");
        assertThat(catalogs.resolve("escape.xml")).doesNotExist();
    }

    @Test
    void aStoredFileNeverChangesAndABackfileNeedsAllItsParts() throws IOException {
        loadBackfile();
        day("day1", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        offline().run(inputDir("inbox/day1"));
        day("other", "apc260105.zip", live("90000099", "20260105", "Tessaline"));

        assertThatThrownBy(() -> offline().run(inputDir("inbox/other"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("another SHA-256");

        backfileFiles("gap", "apc18840407-20260630-01.zip", "apc18840407-20260630-03.zip");
        assertThatThrownBy(() -> offline().run(backfile("inbox/gap"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("misses the part(s) [2]");
        assertThat(store.files(Kind.BACKFILE)).extracting(SyncFile::name).containsExactly(BACKFILE_1, BACKFILE_2);
    }

    @Test
    void theTermsMustBeStatedAndOneRunAtATime() throws IOException {
        backfileFiles("backfile", BACKFILE_1, BACKFILE_2);
        UsptoSyncJob withoutTerms = job(properties(Map.of("listing-guard.trademark.uspto.sync.catalog.license", "")));
        assertThatThrownBy(() -> withoutTerms.run(backfile("inbox/backfile"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("USPTO_SYNC_LICENSE");

        try (TrademarkCatalogLock.Held held = lock.tryAcquire().orElseThrow()) {
            assertThatThrownBy(() -> offline().run(backfile("inbox/backfile"))).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("holds the catalog lock");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uspto_sync_run", Integer.class)).isZero();
        assertThat(store.files(Kind.BACKFILE)).isEmpty();
    }

    @Test
    void aBusyHeavySlotDefersSyncAndIsReleasedForTheNextRun() throws IOException {
        backfileFiles("backfile", BACKFILE_1, BACKFILE_2);
        var workerLock = new TrademarkCatalogLock(jdbc.getDataSource(), true);
        try (var held = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.OCR).orElseThrow()) {
            assertThat(workerLock.background(TrademarkCatalogLock.Job.REAUDIT, () -> {
                throw new AssertionError("Queue work must not be claimed when the heavy slot is held");
            })).isFalse();
            assertThat(offline().run(backfile("inbox/backfile")).status()).isEqualTo(RunStatus.BLOCKED);
            assertThat(store.files(Kind.BACKFILE)).isEmpty();
        }
        assertThat(workerLock.background(TrademarkCatalogLock.Job.REAUDIT, () -> true)).isTrue();
        assertThat(offline().run(backfile("inbox/backfile")).status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(activations.current()).isEmpty();
    }

    @Test
    void theDatabaseReleasesAnInterruptedWorkersSlotWithoutALease() {
        try (var held = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.OCR).orElseThrow()) {
            Boolean terminated = jdbc.queryForObject("""
                    SELECT pg_terminate_backend(pid, 5000) FROM pg_stat_activity
                    WHERE application_name = 'lg-heavy:OCR' AND datname = current_database()
                    """, Boolean.class);
            assertThat(terminated).isTrue();
            try (var replacement = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.REAUDIT).orElseThrow()) {
                assertThat(lock.tryAcquireHeavy(TrademarkCatalogLock.Job.OCR)).isEmpty();
            }
        }
    }

    @Test
    void aDeadlineFailureRecordsTheRunAndReleasesTheSlot() throws IOException {
        backfileFiles("backfile", BACKFILE_1, BACKFILE_2);
        var timed = job(properties(Map.of("listing-guard.trademark.uspto.sync.job-timeout", "1ns")));
        assertThatThrownBy(() -> timed.run(backfile("inbox/backfile"))).hasMessageContaining("deadline");
        assertThat(jdbc.queryForObject("SELECT status FROM uspto_sync_run ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("FAILED");
        assertThat(offline().run(backfile("inbox/backfile")).status()).isEqualTo(RunStatus.IMPORTED);
    }

    @Test
    void admissionRejectsInsufficientMemoryAndDiskWithoutReplacingTheServedCatalog() throws IOException {
        Result first = loadBackfile();
        var ram = job(properties(Map.of("listing-guard.trademark.uspto.sync.min-available-memory", "100000GB")));
        assertThat(ram.run(Options.defaults()).message()).contains("Available memory");
        var disk = job(properties(Map.of("listing-guard.trademark.uspto.sync.staging-reserve", "100000GB")));
        day("daily", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        assertThatThrownBy(() -> disk.run(inputDir("inbox/daily"))).hasMessageContaining("Not enough free disk");
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(first.catalogVersion());
    }

    @Test
    void restartAfterImportCommitReusesTheConvertedArtifactAndTheSameCandidate() throws IOException {
        Result served = loadBackfile();
        day("daily", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        Result original = offline().run(inputDir("inbox/daily"));
        assertThat(original.status()).isEqualTo(RunStatus.IMPORTED);
        var valid = jdbc.queryForMap("""
                SELECT source_revision, source_watermark, manifest_sha256, last_successful_stage FROM uspto_sync_run WHERE id = ?
                """, original.runId());
        assertThat(valid.get("source_revision")).isNotNull();
        assertThat(valid.get("source_watermark")).hasToString("2026-01-05");
        assertThat(valid.get("manifest_sha256").toString()).matches("[0-9a-f]{64}");
        assertThat(valid.get("last_successful_stage")).isEqualTo("IMPORTED");

        jdbc.update("""
                UPDATE uspto_sync_run SET status = 'RUNNING', finished_at = NULL, last_successful_stage = 'CONVERTED',
                    catalog_version_id = NULL, catalog_version = NULL WHERE id = ?
                """, original.runId());
        Result replay = offline().run(Options.defaults());
        assertThat(replay.catalogVersion()).isEqualTo(original.catalogVersion());
        assertThat(replay.notes()).anyMatch(note -> note.contains("Resuming a verified conversion checkpoint"));
        assertThat(jdbc.queryForMap("""
                SELECT failure_reason, last_successful_stage FROM uspto_sync_run WHERE id = ?
                """, original.runId())).containsEntry("failure_reason", "INTERRUPTED")
                .containsEntry("last_successful_stage", "CONVERTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trademark_catalog_version WHERE version = ?",
                Integer.class, replay.catalogVersion())).isOne();
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(served.catalogVersion());
    }

    @Test
    void restartRebuildsAnInterruptedConversionAndOnlyCleansItsOwnPartialOutput() throws IOException {
        loadBackfile();
        day("daily", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        Result original = offline().run(inputDir("inbox/daily"));
        Path partial;
        try (var paths = Files.walk(syncDir())) {
            Path output = paths.filter(path -> path.getFileName().toString().equals(label(original.catalogVersion())
                    + ".jsonl")).findFirst().orElseThrow();
            partial = output.resolveSibling(output.getFileName() + ".part");
            Files.delete(output);
        }
        Files.writeString(partial, "incomplete");
        Path unrelated = Files.writeString(partial.resolveSibling("other-candidate.jsonl.part"), "leave intact");
        jdbc.update("""
                UPDATE uspto_sync_run SET status = 'RUNNING', finished_at = NULL, last_successful_stage = 'VALIDATED',
                    output_sha256 = NULL, catalog_version_id = NULL, catalog_version = NULL WHERE id = ?
                """, original.runId());

        Result replay = offline().run(Options.defaults());
        assertThat(replay.catalogVersion()).isEqualTo(original.catalogVersion());
        assertThat(partial).doesNotExist();
        assertThat(unrelated).exists();
        assertThat(marks(replay.catalogVersion())).contains("Flintwave");
    }

    @Test
    void conflictingDuplicateDiscoveryStopsTheRunBeforeDownloads() throws IOException {
        Result served = loadBackfile();
        try (FakeOdpServer server = new FakeOdpServer()) {
            server.listing("""
                    {"bulkDataProductBag":[{"productFileBag":{"fileDataBag":[
                      {"fileName":"apc260105.zip","fileSize":10},
                      {"fileName":"apc260105.zip","fileSize":11}
                    ]}}]}
                    """);
            Result result = job(downloading(server)).run(Options.defaults());
            assertThat(result.status()).isEqualTo(RunStatus.FAILED);
            assertThat(result.message()).contains("conflicting metadata");
            assertThat(store.files(Kind.DAILY)).isEmpty();
            assertThat(server.downloads("apc260105.zip")).isZero();
            assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(served.catalogVersion());
        }
    }

    @Test
    void aSingleRunCannotExceedThePersistedDownloadBudget() throws IOException {
        loadBackfile();
        Path staging = Files.createDirectories(syncDir().resolve("files/daily"));
        Path interrupted = Files.writeString(staging.resolve("apc260105.zip.part"), "interrupted");
        Path unrelated = Files.writeString(staging.resolve("apc260106.zip.part"), "unrelated");
        try (FakeOdpServer server = new FakeOdpServer()) {
            server.offer("TRTDXFAP", "apc260105.zip", new byte[] {1}).behave("apc260105.zip", Behaviour.FAIL);
            var sync = job(downloading(server, Map.of("listing-guard.trademark.uspto.sync.download.max-downloads-per-file", "2")));
            sync.run(Options.defaults());
            sync.run(Options.defaults());
            assertThat(server.downloads("apc260105.zip")).isEqualTo(2);
            assertThat(store.file(Kind.DAILY, "apc260105.zip").orElseThrow().attempts()).isEqualTo(2);
            assertThat(interrupted).doesNotExist();
            assertThat(unrelated).exists();
        }
    }

    @Test
    void aDryRunChangesNothing() throws IOException {
        backfileFiles("backfile", BACKFILE_1, BACKFILE_2);

        Result result = offline().run(new Options("inbox/backfile", true, null, false, false, true, List.of(), null, null));

        assertThat(result.runId()).isNull();
        assertThat(result.notes()).anyMatch(note -> note.startsWith(BACKFILE_1 + ": would be registered (2025-12-31)"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uspto_sync_run", Integer.class)).isZero();
        assertThat(store.files(Kind.BACKFILE)).isEmpty();
        assertThat(syncDir().resolve("files")).doesNotExist();
    }

    // --- activation gates ---

    @Test
    void aRollbackHoldsTheNextActivationUntilAnOperatorActivates() throws IOException {
        Result first = loadBackfile();
        day("day1", "apc260105.zip", live("90000005", "20260105", "Flintwave"));
        activateReviewed(offline().run(inputDir("inbox/day1")));
        activations.rollback(null, "test");

        day("day2", "apc260106.zip", live("90000006", "20260106", "Corvanta"));
        Result held = offline().run(inputDir("inbox/day2"));

        assertThat(held.status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(held.needsAttention()).isFalse();
        assertThat(held.message()).contains("rollback");
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(first.catalogVersion());

        activations.activate(held.catalogVersion(), CatalogActivations.Reason.MANUAL, null, "reviewed");
        day("day3", "apc260107.zip", live("90000007", "20260107", "Sylvarine"));
        Result resumed = offline().run(inputDir("inbox/day3"));
        assertThat(resumed.status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(held.catalogVersion());
    }

    @Test
    void aMuchSmallerCatalogRemainsStagedEvenWithForce() throws IOException {
        Result first = loadBackfile();
        write(inbox("small"), "apc18840407-20260630-01.zip", zip("apc18840407-20260630-01.zip",
                xml(live("90000001", "20260601", "Zorvex"))));

        reviewBackfile("apc18840407-20260630-01.zip", inbox("small").resolve("apc18840407-20260630-01.zip"));
        Result small = offline().run(backfile("inbox/small"));

        assertThat(small.status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(small.needsAttention()).isTrue();
        assertThat(small.message()).contains("has 1 entries").contains("fewer than 0.9");
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(first.catalogVersion());

        Result forced = offline().run(new Options(null, false, null, false, true, false, List.of(), null, null));
        assertThat(forced.status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(forced.catalogVersion()).isEqualTo(small.catalogVersion());
        assertThat(forced.needsAttention()).isTrue();
        assertThat(forced.message()).contains("--force-activate cannot bypass source review");
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(first.catalogVersion());
        assertThat(forced.notes()).anyMatch(note -> note.contains("is reused"));
    }

    @Test
    void importWithoutActivating() throws IOException {
        backfileFiles("backfile", BACKFILE_1, BACKFILE_2);

        Result result = offline().run(new Options("inbox/backfile", true, null, true, false, false, List.of(), null, null));

        assertThat(result.status()).isEqualTo(RunStatus.IMPORTED);
        assertThat(result.message()).contains("admin catalog activate " + result.catalogVersion());
        assertThat(activations.current()).isEmpty();
    }

    // --- download ---

    @Test
    void aRunAfterAFailureFetchesOnlyWhatIsMissing() throws IOException {
        loadBackfile();
        try (FakeOdpServer server = new FakeOdpServer()) {
            byte[] first = zip("apc260105.zip", xml(live("90000005", "20260105", "Flintwave")));
            byte[] second = zip("apc260106.zip", xml(live("90000006", "20260106", "Corvanta")));
            reviewDaily("apc260105.zip", first);
            reviewDaily("apc260106.zip", second);
            server.offer("TRTDXFAP", "apc260105.zip", first)
                    .offer("TRTDXFAP", "apc260106.zip", second).behave("apc260106.zip", Behaviour.FAIL);
            UsptoSyncJob job = job(downloading(server));

            Result blocked = job.run(Options.defaults());

            assertThat(blocked.status()).isEqualTo(RunStatus.BLOCKED);
            assertThat(blocked.needsAttention()).isTrue();
            assertThat(blocked.message()).contains("apc260106.zip").contains("HTTP 500");
            assertThat(store.file(Kind.DAILY, "apc260105.zip").orElseThrow().status()).isEqualTo(FileStatus.STORED);
            SyncFile failed = store.file(Kind.DAILY, "apc260106.zip").orElseThrow();
            assertThat(failed.status()).isEqualTo(FileStatus.FAILED);
            assertThat(failed.attempts()).isEqualTo(3);
            assertThat(failed.error()).doesNotContain(KEY);
            assertThat(server.downloads("apc260105.zip")).isEqualTo(1);
            assertThat(server.downloads("apc260106.zip")).isEqualTo(3);
            assertThat(server.requests()).allSatisfy(request -> assertThat(request.key()).isEqualTo(KEY));
            assertThat(server.requests().get(0).query()).contains("fileDataFromDate=2026-01-01");

            server.behave("apc260106.zip", Behaviour.RATE_LIMITED_ONCE);
            Result resumed = job.run(Options.defaults());

            assertThat(resumed.status()).isEqualTo(RunStatus.IMPORTED);
            assertThat(server.downloads("apc260105.zip")).as("a stored file is never fetched again").isEqualTo(1);
            assertThat(server.downloads("apc260106.zip")).as("429 once, then the file").isEqualTo(5);
            assertThat(marks(resumed.catalogVersion())).contains("Corvanta", "Flintwave");
            SyncFile stored = store.file(Kind.DAILY, "apc260106.zip").orElseThrow();
            assertThat(stored.origin()).isEqualTo(Origin.DOWNLOAD);
            assertThat(stored.attempts()).isEqualTo(5);
        }
    }

    @Test
    void missingOrDamagedFilesStillBlockAfterAnOperatorIgnoresThem() throws IOException {
        Result first = loadBackfile();
        try (FakeOdpServer server = new FakeOdpServer()) {
            server.offer("TRTDXFAP", "apc260105.zip", new byte[] {1}).behave("apc260105.zip", Behaviour.MISSING)
                    .offer("TRTDXFAP", "apc260106.zip", "<html>an error page, not a zip</html>"
                            .getBytes(StandardCharsets.UTF_8));
            UsptoSyncJob job = job(downloading(server));

            Result blocked = job.run(Options.defaults());

            assertThat(blocked.status()).isEqualTo(RunStatus.BLOCKED);
            assertThat(store.file(Kind.DAILY, "apc260105.zip").orElseThrow().error()).contains("HTTP 404");
            assertThat(store.file(Kind.DAILY, "apc260106.zip").orElseThrow().error()).contains("not a readable zip");
            assertThat(server.downloads("apc260105.zip")).as("404 is not tried again").isEqualTo(1);

            Result ignored = job.run(new Options(null, false, null, false, false, false,
                    List.of("apc260105.zip", "apc260106.zip"), "broken at the source", null));

            assertThat(ignored.status()).isEqualTo(RunStatus.BLOCKED);
            assertThat(ignored.message()).contains("were ignored");
            assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(first.catalogVersion());
            assertThat(store.file(Kind.DAILY, "apc260105.zip").orElseThrow().status()).isEqualTo(FileStatus.IGNORED);
        }
    }

    @Test
    void aDryRunOfTheDownloadListsWhatIsMissingAndWritesNothing() throws IOException {
        loadBackfile();
        try (FakeOdpServer server = new FakeOdpServer()) {
            server.offer("TRTDXFAP", "apc260105.zip", zip("apc260105.zip", xml(live("90000005", "20260105", "Flintwave"))));

            Result result = job(downloading(server)).run(new Options(null, false, null, false, false, true, List.of(), null,
                    null));

            assertThat(result.runId()).isNull();
            assertThat(result.notes()).anyMatch(note -> note.contains("1 of them are not stored: apc260105.zip"));
            assertThat(server.downloads("apc260105.zip")).isZero();
            assertThat(store.files(Kind.DAILY)).isEmpty();
        }
    }

    @Test
    void theDownloadNeedsTheKey() throws IOException {
        loadBackfile();
        try (FakeOdpServer server = new FakeOdpServer()) {
            Map<String, String> noKey = new HashMap<>(Map.of(
                    "listing-guard.trademark.uspto.sync.download.enabled", "true",
                    "listing-guard.trademark.uspto.sync.download.base-url", server.baseUrl(),
                    "listing-guard.trademark.uspto.sync.download.allowed-hosts", "127.0.0.1"));
            UsptoSyncJob job = job(properties(noKey));

            assertThatThrownBy(() -> job.run(Options.defaults())).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("LISTING_GUARD_USPTO_ODP_API_KEY is empty");
            assertThat(server.requests()).isEmpty();
        }
    }

    @Test
    void anOfflineRunNeverUsesTheNetworkEvenWithTheDownloadOn() throws IOException {
        try (FakeOdpServer server = new FakeOdpServer()) {
            backfileFiles("backfile", BACKFILE_1, BACKFILE_2);

            Result result = job(downloading(server)).run(backfile("inbox/backfile"));

            assertThat(result.status()).isEqualTo(RunStatus.IMPORTED);
            assertThat(server.requests()).isEmpty();
        }
    }

    @Test
    void storedFilesAreCheckedBeforeEveryConversion() throws IOException {
        loadBackfile();
        Path stored = syncDir().resolve("files/backfile").resolve(BACKFILE_1);
        Files.write(stored, zip(BACKFILE_1, xml(live("90000098", "20251201", "Gravimont"))));
        day("day1", "apc260105.zip", live("90000005", "20260105", "Flintwave"));

        assertThatThrownBy(() -> offline().run(inputDir("inbox/day1"))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("changed since it was stored");
        Optional<Activation> current = activations.current();
        assertThat(current).isPresent();
        try (Stream<Path> files = Files.list(syncDir().resolve("catalog"))) {
            assertThat(files.count()).as("no new catalog was written").isEqualTo(1);
        }
    }
}
