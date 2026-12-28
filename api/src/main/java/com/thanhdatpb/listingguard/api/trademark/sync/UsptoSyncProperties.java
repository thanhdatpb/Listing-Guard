package com.thanhdatpb.listingguard.api.trademark.sync;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Settings of the {@code uspto-sync} job (ADR-009, PR A2d). Nothing here changes the API or the checks. Every name of the
 * USPTO Open Data Portal below (products, paths, parameters, fields, file names) is <b>unverified</b>: no ODP page could be
 * read, so each is a setting and a wrong one is fixed in configuration.
 *
 * @param dir                 the folder of the sync, relative to {@code listing-guard.trademark.catalogs-dir}
 * @param keepVersions        the newest catalog versions the sync made that it keeps (at least 2); the served one is always kept
 * @param pruneGrace          a version that was served within this time is kept, so an API that has not refreshed yet keeps it
 * @param requireBackfile     require a backfile before downloading dailies outside HF mode; conversion always needs a backfile
 * @param minLoadedRatio      a new version with fewer entries than this share of the served one's is imported, not activated
 * @param stagingReserve         extra disk headroom required before conversion or import
 * @param minAvailableMemory     optional minimum reported OS/JVM-container memory before admitting a run
 * @param jobTimeout             cooperative limit for a sync attempt
 * @param minFreeDisk         stop before a copy, a download or a conversion that would leave less than this free
 * @param verifyStoredSha256  legacy setting retained for binding compatibility; conversion verifies the stored hashes regardless
 * @param dailyGapWarningDays warn when two stored daily files are more days apart than this (the release calendar is unknown)
 * @param dailyNamePattern    the whole name of a daily file; groups {@code year} or {@code yy}, {@code month}, {@code day}
 * @param backfileNamePattern the whole name of a backfile file; the date groups give the last day covered, an optional
 *                            {@code part} group the part number (parts must then run from 1 without a gap)
 * @param dailyFrom           download boundary in HF collection mode or when collecting daily files without a backfile
 * @param hfBase              the served catalog is the Hugging Face base (ADR-030) and this job only fetches and stores the
 *                            daily files that come after the base's last day (ADR-079); it needs no backfile, converts and
 *                            imports nothing yet, and ends with {@code NO_CHANGE}. Off by default: the job is as it was
 */
@ConfigurationProperties(prefix = "listing-guard.trademark.uspto.sync")
public record UsptoSyncProperties(
        @DefaultValue("raw/uspto-sync") String dir,
        @DefaultValue("3") int keepVersions,
        @DefaultValue("1d") Duration pruneGrace,
        @DefaultValue("true") boolean requireBackfile,
        @DefaultValue("0.9") double minLoadedRatio,
        @DefaultValue("5GB") DataSize minFreeDisk,
        @DefaultValue("512MB") DataSize stagingReserve,
        @DefaultValue("0B") DataSize minAvailableMemory,
        @DefaultValue("2h") Duration jobTimeout,
        @DefaultValue("true") boolean verifyStoredSha256,
        @DefaultValue("4") int dailyGapWarningDays,
        @DefaultValue(DEFAULT_DAILY_PATTERN) String dailyNamePattern,
        @DefaultValue(DEFAULT_BACKFILE_PATTERN) String backfileNamePattern,
        @DefaultValue("") String dailyFrom,
        @DefaultValue("false") boolean hfBase,
        @DefaultValue Archive archive,
        @DefaultValue Catalog catalog,
        @DefaultValue Download download) {

    /** {@code apcYYMMDD.zip}: the name the daily applications product is believed to use (unverified). */
    public static final String DEFAULT_DAILY_PATTERN =
            "(?i)apc(?<yy>[0-9]{2})(?<month>[0-9]{2})(?<day>[0-9]{2})\\.(?:zip|xml)";
    /** {@code apc18840407-YYYYMMDD-NN.zip}: the name the annual applications product is believed to use (unverified). */
    public static final String DEFAULT_BACKFILE_PATTERN =
            "(?i)apc[0-9]{8}-(?<year>[0-9]{4})(?<month>[0-9]{2})(?<day>[0-9]{2})-(?<part>[0-9]{1,3})\\.(?:zip|xml)";

    public UsptoSyncProperties {
        if (minFreeDisk.toBytes() < 0 || stagingReserve.toBytes() < 0 || minAvailableMemory.toBytes() < 0
                || jobTimeout.isZero() || jobTimeout.isNegative() || jobTimeout.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalArgumentException("Invalid sync resource thresholds or timeout (maximum 24 hours).");
        }
        if (keepVersions < 2) {
            throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.keep-versions must be at least 2, got "
                    + keepVersions + ": the version served before the newest one is kept until every API has refreshed.");
        }
        if (minLoadedRatio < 0 || minLoadedRatio > 1) {
            throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.min-loaded-ratio must be from 0 to 1.");
        }
        if (pruneGrace == null || pruneGrace.isNegative()) {
            throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.prune-grace must not be negative.");
        }
        if (dailyGapWarningDays < 1) {
            throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.daily-gap-warning-days must be at least 1.");
        }
        requireDateGroups("daily-name-pattern", dailyNamePattern);
        requireDateGroups("backfile-name-pattern", backfileNamePattern);
        if (dir == null || dir.isBlank()) {
            throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.dir must name a folder.");
        }
    }

    private static void requireDateGroups(String key, String pattern) {
        Pattern compiled;
        try {
            compiled = Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("listing-guard.trademark.uspto.sync." + key + " is not a regular expression: "
                    + e.getDescription());
        }
        var groups = compiled.namedGroups().keySet();
        if (!(groups.contains("year") || groups.contains("yy")) || !groups.contains("month") || !groups.contains("day")) {
            throw new IllegalArgumentException("listing-guard.trademark.uspto.sync." + key
                    + " needs the named groups year (or yy), month and day.");
        }
    }

    /** The limits of {@code UsptoArchive}: entries, bytes an entry may produce, and the compression ratio. */
    public record Archive(
            @DefaultValue("16") int maxEntries,
            @DefaultValue("64GB") DataSize maxEntrySize,
            @DefaultValue("200") long maxRatio) {
    }

    /**
     * What the job writes as the source of every catalog it makes ({@code trademark_catalog_source}). The source key is
     * always {@value UsptoSyncProperties.Catalog#SOURCE_KEY}, so the ruleset's TSDR links apply.
     *
     * @param license the terms the operator checked; required: the job refuses to run without it
     */
    public record Catalog(
            @DefaultValue("uspto") String labelPrefix,
            @DefaultValue("USPTO Trademark Full Text XML (No Images), applications; converted by uspto-sync")
            String sourceName,
            @DefaultValue("https://data.uspto.gov/bulkdata/datasets/trtdxfap") String url,
            @DefaultValue("") String license) {

        public static final String SOURCE_KEY = "uspto";

        public Catalog {
            if (!labelPrefix.matches("[a-z0-9][a-z0-9-]{0,20}")) {
                throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.catalog.label-prefix must match "
                        + "[a-z0-9][a-z0-9-]{0,20}, got '" + labelPrefix + "'.");
            }
            if (labelPrefix.startsWith("demo")) {
                throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.catalog.label-prefix must not start "
                        + "with 'demo': a catalog named demo-... is the DEMO catalog and is never activated.");
            }
        }
    }

    /** Field names of one file in the listing; {@code checksum} empty means the listing gives none. */
    public record Fields(
            @DefaultValue("fileName") String name,
            @DefaultValue("fileSize") String size,
            @DefaultValue("fileDownloadURI") String url,
            @DefaultValue("") String checksum) {
    }

    /**
     * The download from the ODP Bulk Datasets API, off by default and unverified (ADR-009, PR A2d, Decision 5).
     *
     * @param apiKey the key, only from {@code LISTING_GUARD_USPTO_ODP_API_KEY}; sent only to the host of {@code baseUrl}
     * @param allowedHosts the hosts a request or a redirect may use; an entry {@code *.example.com} also allows every
     *                     sub-domain. The ODP answers a file request with a 302 to a <b>signed</b> address that lives about
     *                     5 seconds, on a host the public documentation does not name (unverified), so the defaults allow
     *                     the USPTO's own domain and the two big storage domains; the key is never sent to them
     * @param minInterval  at least this long between the starts of two requests to the API; the ODP allows 5 files per
     *                     10 seconds from one address, 3 s keeps under it. A redirect to the signed address is not
     *                     delayed: the address would expire
     * @param useListedUri use the address in the listing's {@code fileDownloadURI} instead of {@code file-path}; off: the
     *                     documented path is asked for every download, so no address (which may be signed and short-lived)
     *                     is ever kept from a listing
     * @param maxDownloadsPerFile the most downloads of one file the job asks for, over all its runs; the ODP allows 20 a year
     *                     for the same file and key (XML files more, the number is not published), so 15 leaves a margin
     * @param keyIdleWarning warn the operator when the last run that reached the ODP is older than this: an ODP key that is
     *                     not used for 90 days is deleted
     */
    public record Download(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("") String apiKey,
            @DefaultValue("X-API-KEY") String apiKeyHeader,
            @DefaultValue("https://api.uspto.gov") String baseUrl,
            @DefaultValue("/api/v1/datasets/products/{product}") String productPath,
            @DefaultValue("/api/v1/datasets/products/files/{product}/{file}") String filePath,
            @DefaultValue("TRTDXFAP") String dailyProduct,
            @DefaultValue("TRTYRAP") String backfileProduct,
            @DefaultValue("fileDataFromDate={from}&fileDataToDate={to}&includeFiles=true") String dailyQuery,
            @DefaultValue("includeFiles=true") String backfileQuery,
            @DefaultValue("31") int listWindowDays,
            @DefaultValue("/bulkDataProductBag/0/productFileBag/fileDataBag") String filesPointer,
            @DefaultValue Fields fields,
            @DefaultValue("SHA-256") String checksumAlgorithm,
            @DefaultValue({"api.uspto.gov", "*.uspto.gov", "*.amazonaws.com", "*.cloudfront.net"})
            List<String> allowedHosts,
            @DefaultValue("5") int maxRedirects,
            @DefaultValue("3s") Duration minInterval,
            @DefaultValue("5") int maxAttempts,
            @DefaultValue("5s") Duration initialBackoff,
            @DefaultValue("5m") Duration maxBackoff,
            @DefaultValue("30s") Duration connectTimeout,
            @DefaultValue("120s") Duration readTimeout,
            @DefaultValue("60") int maxFilesPerRun,
            @DefaultValue("20GB") DataSize maxFileSize,
            @DefaultValue("32MB") DataSize maxListingSize,
            @DefaultValue("listing-guard-uspto-sync") String userAgent,
            @DefaultValue("false") boolean useListedUri,
            @DefaultValue("15") int maxDownloadsPerFile,
            @DefaultValue("60d") Duration keyIdleWarning) {

        public Download {
            apiKey = apiKey == null ? "" : apiKey.trim();
            allowedHosts = allowedHosts.stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).filter(h -> !h.isEmpty())
                    .toList();
            if (maxDownloadsPerFile < 1 || maxDownloadsPerFile > 20 || keyIdleWarning == null
                    || keyIdleWarning.isNegative() || keyIdleWarning.compareTo(Duration.ofDays(89)) > 0) {
                throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.download: max-downloads-per-file is "
                        + "from 1 to 20 (the ODP allows 20 downloads of one file a year) and key-idle-warning from 0 to 89 "
                        + "days (an ODP key unused for 90 days is deleted).");
            }
            if (maxAttempts < 1 || maxRedirects < 0 || listWindowDays < 1 || maxFilesPerRun < 1) {
                throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.download: max-attempts, "
                        + "list-window-days and max-files-per-run must be at least 1, max-redirects at least 0.");
            }
            if (!checksumAlgorithm.equals("SHA-256") && !checksumAlgorithm.equals("MD5")) {
                throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.download.checksum-algorithm must be "
                        + "SHA-256 or MD5.");
            }
            if (!productPath.contains("{product}") || !filePath.contains("{product}") || !filePath.contains("{file}")) {
                throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.download: product-path needs "
                        + "{product}, file-path needs {product} and {file}.");
            }
            URI base = URI.create(baseUrl);
            String host = base.getHost() == null ? "" : base.getHost().toLowerCase(Locale.ROOT);
            boolean https = "https".equalsIgnoreCase(base.getScheme());
            boolean loopbackHttp = "http".equalsIgnoreCase(base.getScheme()) && UsptoBulkClient.isLoopback(host);
            if (!(https || loopbackHttp) || base.getRawUserInfo() != null) {
                throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.download.base-url must be https "
                        + "(plain http only to this machine), without a user name.");
            }
            if (!hostAllowed(allowedHosts, host)) {
                throw new IllegalArgumentException("listing-guard.trademark.uspto.sync.download.allowed-hosts must "
                        + "contain the host of base-url (" + host + ").");
            }
        }

        public boolean hasKey() {
            return !apiKey.isEmpty();
        }

        /** True when {@code host} is listed, or is a sub-domain of a listed {@code *.suffix}. */
        public static boolean hostAllowed(List<String> allowed, String host) {
            String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
            for (String entry : allowed) {
                if (entry.equals(h) || (entry.startsWith("*.") && h.length() > entry.length() - 1
                        && h.endsWith(entry.substring(1)))) {
                    return true;
                }
            }
            return false;
        }

        /** Never prints the key. */
        @Override
        public String toString() {
            return "Download[enabled=" + enabled + ", apiKey=" + (hasKey() ? "(set)" : "(empty)") + ", apiKeyHeader="
                    + apiKeyHeader + ", baseUrl=" + baseUrl + ", productPath=" + productPath + ", filePath=" + filePath
                    + ", dailyProduct=" + dailyProduct + ", backfileProduct=" + backfileProduct + ", allowedHosts="
                    + allowedHosts + ", maxAttempts=" + maxAttempts + ", minInterval=" + minInterval + "]";
        }
    }
}
