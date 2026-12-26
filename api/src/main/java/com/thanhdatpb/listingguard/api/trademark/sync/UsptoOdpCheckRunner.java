package com.thanhdatpb.listingguard.api.trademark.sync;

import com.thanhdatpb.listingguard.api.trademark.UsptoConvertProperties;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoArchive;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoCatalogConverter;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoConvertFilters;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoDailyProfile;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

/**
 * {@code --spring.profiles.active=uspto-odp-check}: the one command to run when the USPTO Open Data Portal key exists
 * (docs/trademark-odp-key.md). It reads the key from {@code LISTING_GUARD_USPTO_ODP_API_KEY} (never printed), lists the
 * latest daily files, downloads the smallest of the latest seven into {@code --out-dir} (default {@code data/daily}),
 * checks its size and SHA-256 (the listing gives no checksum), reads it as a stream and prints how many records it holds
 * by event for the Nice classes of the converter's filters. It writes nothing to the database and nothing to the catalog.
 * It ends with exit code 0 when every step worked, and with a non-zero code and the reason when one did not.
 *
 * <p>Every endpoint and name it uses comes from the public ODP documentation and was <b>not</b> run against the real API.
 * This command is how that gets checked.
 */
@Component
@Profile("uspto-odp-check")
public class UsptoOdpCheckRunner implements ApplicationRunner {

    private static final int LATEST = 7;
    private static final int WINDOW_DAYS = 21;

    private final UsptoSyncProperties properties;
    private final UsptoConvertProperties convert;
    private final ResourceLoader resources;
    private final PrintStream out;
    private final Clock clock;

    // two constructors: the container has to be told which one is its own
    @org.springframework.beans.factory.annotation.Autowired
    public UsptoOdpCheckRunner(UsptoSyncProperties properties, UsptoConvertProperties convert, ResourceLoader resources) {
        this(properties, convert, resources, System.out, Clock.systemUTC());
    }

    UsptoOdpCheckRunner(UsptoSyncProperties properties, UsptoConvertProperties convert, ResourceLoader resources,
                        PrintStream out, Clock clock) {
        this.properties = properties;
        this.convert = convert;
        this.resources = resources;
        this.out = out;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        List<String> dirs = args.getOptionValues("out-dir");
        Path outDir = Path.of(dirs == null || dirs.isEmpty() ? "data/daily" : dirs.get(0)).toAbsolutePath().normalize();
        check(outDir);
    }

    /** Runs the checks; throws {@link IllegalStateException} with the reason at the first one that fails. */
    void check(Path outDir) throws IOException {
        UsptoSyncProperties.Download download = properties.download();
        if (!download.hasKey()) {
            throw new IllegalStateException("LISTING_GUARD_USPTO_ODP_API_KEY is empty: put the ODP key in the environment "
                    + "(.env) and run again. Nothing was requested.");
        }
        out.println("ODP check: " + download.baseUrl() + ", product " + download.dailyProduct() + ", key header "
                + download.apiKeyHeader() + ", key set (not shown), at most one request every " + download.minInterval());
        UsptoBulkClient client = new UsptoBulkClient(download, clock, duration -> Thread.sleep(duration.toMillis()));
        UsptoFileNames names = new UsptoFileNames(properties.dailyNamePattern(), properties.backfileNamePattern());

        // 1. the listing
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        String query = download.dailyQuery().replace("{from}", today.minusDays(WINDOW_DAYS).toString())
                .replace("{to}", today.toString());
        UsptoBulkClient.Listing listing;
        try {
            listing = client.list(download.dailyProduct(), query);
        } catch (UsptoBulkClient.DownloadException e) {
            throw new IllegalStateException("1. the listing failed (" + e.reason() + "): " + e.getMessage());
        }
        if (!listing.listPresent()) {
            throw new IllegalStateException("1. the listing answered but has no file list at " + download.filesPointer()
                    + " (download.files-pointer): the answer is not shaped as the public documentation says.");
        }
        List<UsptoBulkClient.RemoteFile> latest = listing.files().stream()
                .sorted(Comparator.comparing((UsptoBulkClient.RemoteFile f) -> day(names, f)).reversed()
                        .thenComparing(UsptoBulkClient.RemoteFile::name, Comparator.reverseOrder()))
                .limit(LATEST).toList();
        if (latest.isEmpty()) {
            throw new IllegalStateException("1. the listing for " + today.minusDays(WINDOW_DAYS) + " to " + today
                    + " names no file.");
        }
        out.println("1. Listing OK: " + listing.files().size() + " file(s) in the last " + WINDOW_DAYS + " days, the latest "
                + latest.size() + ":");
        out.println(String.format("   %-28s %-12s %12s  %-23s %s", "FILE", "DAY", "BYTES", "DATA FROM - TO", "RELEASED"));
        int unmatched = 0;
        for (UsptoBulkClient.RemoteFile file : latest) {
            Optional<UsptoFileNames.Parsed> parsed = names.daily(file.name());
            unmatched += parsed.isPresent() ? 0 : 1;
            out.println(String.format("   %-28s %-12s %12s  %-23s %s", file.name(),
                    parsed.map(p -> p.date().toString()).orElse("(name?)"), file.size() == null ? "?" : file.size(),
                    (file.dataFrom() == null ? "?" : file.dataFrom()) + " - " + (file.dataTo() == null ? "?" : file.dataTo()),
                    file.released() == null ? "?" : file.released()));
        }
        if (unmatched > 0) {
            out.println("   NOTE: " + unmatched + " name(s) do not match sync.daily-name-pattern ("
                    + properties.dailyNamePattern() + "); the sync job skips them. Set the pattern from the names above.");
        }
        if (listing.skipped() > 0) {
            out.println("   NOTE: " + listing.skipped() + " entr(ies) of the listing had no file name.");
        }

        // 2. the smallest of the latest seven
        UsptoBulkClient.RemoteFile smallest = latest.stream()
                .min(Comparator.comparingLong((UsptoBulkClient.RemoteFile f) -> f.size() == null ? Long.MAX_VALUE : f.size())
                        .thenComparing(UsptoBulkClient.RemoteFile::name)).orElseThrow();
        if (!UsptoFileNames.plain(smallest.name())) {
            throw new IllegalStateException("2. the file name in the listing is not a plain file name; refusing to write it.");
        }
        Files.createDirectories(outDir);
        Path target = outDir.resolve(smallest.name());
        UsptoArchive.Limits limits = new UsptoArchive.Limits(properties.archive().maxEntries(),
                properties.archive().maxEntrySize().toBytes(), properties.archive().maxRatio());
        UsptoBulkClient.Downloaded downloaded;
        try {
            downloaded = client.download(download.dailyProduct(), smallest, target, path -> {
                if (UsptoArchive.isArchive(smallest.name())) {
                    UsptoArchive.inspect(path, limits);
                }
            });
        } catch (UsptoBulkClient.DownloadException e) {
            throw new IllegalStateException("2. the download of " + smallest.name() + " failed (" + e.reason() + "): "
                    + e.getMessage());
        }
        out.println("2. Download OK: " + smallest.name() + " -> " + target + ", " + downloaded.sizeBytes() + " bytes, "
                + downloaded.attempts() + " attempt(s). The signed address was followed at once and is not kept.");

        // 3. the checks the listing allows
        if (smallest.size() != null && smallest.size() != downloaded.sizeBytes()) {
            throw new IllegalStateException("3. the size is " + downloaded.sizeBytes() + " bytes, the listing says "
                    + smallest.size() + ".");
        }
        out.println("3. Size matches the listing" + (smallest.size() == null ? " (the listing gave no size)" : "")
                + ". SHA-256 " + downloaded.sha256() + (smallest.checksum() == null
                ? " (computed here; the listing gives no checksum)" : " (matches the listed " + download.checksumAlgorithm()
                + ")") + ".");

        // 4. read the stream
        UsptoStatusMap map = UsptoStatusMap.parse(resources.getResource(convert.statusMap())
                .getContentAsString(StandardCharsets.UTF_8));
        UsptoConvertFilters filters = UsptoConvertFilters.parse(resources.getResource(convert.filters())
                .getContentAsString(StandardCharsets.UTF_8));
        List<UsptoCatalogConverter.Source> sources = UsptoArchive.isArchive(smallest.name())
                ? UsptoArchive.sources(target, smallest.name(), limits)
                : List.of(UsptoCatalogConverter.Source.file(smallest.name(), target));
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            pool.resetPeakUsage();
        }
        long started = System.nanoTime();
        UsptoDailyProfile.Profile profile;
        try {
            profile = UsptoDailyProfile.profile(sources, map, filters, convert.allowOtherVersion());
        } catch (RuntimeException | IOException e) {
            throw new IllegalStateException("4. UsptoXmlReader could not read " + smallest.name() + ": "
                    + e.getClass().getSimpleName() + ": " + e.getMessage()
                    + " (another DTD or another structure than V2.0? the message says where).");
        }
        Duration took = Duration.ofNanos(System.nanoTime() - started);
        long peak = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                peak += pool.getPeakUsage().getUsed();
            }
        }
        out.println("4. Read OK in " + took.toMillis() + " ms, peak heap about " + peak / (1024 * 1024) + " MB, from "
                + downloaded.sizeBytes() + " bytes compressed.");
        profile.files().forEach(f -> out.println("   " + f.name() + ": version-no " + f.versionNo() + " (" + f.versionDate()
                + "), " + f.records() + " records, " + f.bytes() + " bytes of XML"
                + (f.dataAvailable() ? "" : ", says it holds no data")));
        out.println("   Records: " + profile.records() + ", of them " + profile.inScope() + " in the classes "
                + filters.niceClasses() + ".");
        out.println("   In those classes, by event (the maintainer's reading of the status code; unverified):");
        Map<String, String> labels = Map.of(UsptoDailyProfile.GRANTED, "registration granted (700)",
                UsptoDailyProfile.ENDED, "cancelled or expired", UsptoDailyProfile.RENEWED, "renewed",
                UsptoDailyProfile.NEW_APPLICATION, "new application", UsptoDailyProfile.REGISTERED_OTHER,
                "registered, other (Section 8, 15, 71 ...)", UsptoDailyProfile.PENDING_OTHER, "pending, other",
                UsptoDailyProfile.NO_STATUS, "code without a status", UsptoDailyProfile.UNMAPPED,
                "code the map does not list");
        for (String event : List.of(UsptoDailyProfile.GRANTED, UsptoDailyProfile.ENDED, UsptoDailyProfile.RENEWED,
                UsptoDailyProfile.NEW_APPLICATION, UsptoDailyProfile.REGISTERED_OTHER, UsptoDailyProfile.PENDING_OTHER,
                UsptoDailyProfile.NO_STATUS, UsptoDailyProfile.UNMAPPED)) {
            out.println(String.format("     %-42s %8d", labels.get(event), profile.byEvent().getOrDefault(event, 0L)));
        }
        out.println("   By status code: " + profile.byStatusCode());
        if (!profile.unmappedCodes().isEmpty()) {
            out.println("   WARNING: codes the status map does not list (a new version of the map is needed): "
                    + profile.unmappedCodes());
        }
        out.println("   Serial numbers repeated inside the file: " + profile.duplicateSerials()
                + "; records without a transaction-date: " + profile.missingTransactionDate() + ".");
        out.println("ODP check passed. The key worked, the listing and the download are as the public documentation says, and "
                + "the file reads. Nothing was written to the database or the catalog.");
    }

    private static LocalDate day(UsptoFileNames names, UsptoBulkClient.RemoteFile file) {
        return names.daily(file.name()).map(UsptoFileNames.Parsed::date).orElse(LocalDate.MIN);
    }
}
