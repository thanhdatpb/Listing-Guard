package com.thanhdatpb.listingguard.api.trademark.tsdr;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Settings of the TSDR status check (ADR-009, "TSDR status check"): the one-shot job {@code tsdr-status} and the optional
 * display of the last status next to a trademark finding. Nothing here changes the ruleset, the matcher, the canonical input
 * hash or the analysis fingerprint.
 *
 * <p><b>What is verified.</b> The base URL, the path of the XML status document and the rate limit (60 requests per key per
 * minute) are read from USPTO's own page https://tsdr.uspto.gov/faqview. The name of the key header
 * ({@code USPTO-API-KEY}) comes from a third-party README and a search snippet quoting the key-manager guide, which could not
 * be read; the names of the elements that hold the status are from memory of the document format. All of those are settings so
 * a correction needs no code, and none is marked verified in the ADR beyond what the page says. That an unknown serial number
 * answers {@code 404} is from memory too, and a third party reports that a key of another USPTO service gets {@code 404} for
 * every serial number: see {@link TsdrCalls}.
 *
 * @param dir                    folder of the job's reports, relative to {@code listing-guard.trademark.catalogs-dir}
 * @param maxMarksPerRun         the most marks one live run asks the TSDR about
 * @param unmatchedPerRun        of those, how many may be marks no recent finding named (matched marks come first)
 * @param matchWindow            a finding counts as "recent" for this long (a result is kept 30 days, so more changes nothing)
 * @param recheckInterval        a mark with an {@code OK} or {@code NOT_FOUND} answer of the job is not asked again within this time
 * @param errorRetryInterval     a mark whose last try failed is not tried again within this time
 * @param maxConsecutiveFailures the run stops after this many marks in a row that failed
 * @param keepReports            how many report folders are kept
 * @param lockWait               how long a run of the job waits for the lock: the worker of the on-demand check holds it for a
 *                               few seconds at a time
 * @param recheck                the check a person asks for on one finding (ADR-113)
 */
@ConfigurationProperties(prefix = "listing-guard.trademark.tsdr")
public record TsdrProperties(
        @DefaultValue("raw/tsdr") String dir,
        @DefaultValue("100") int maxMarksPerRun,
        @DefaultValue("0") int unmatchedPerRun,
        @DefaultValue("30d") Duration matchWindow,
        @DefaultValue("30d") Duration recheckInterval,
        @DefaultValue("1d") Duration errorRetryInterval,
        @DefaultValue("5") int maxConsecutiveFailures,
        @DefaultValue("12") int keepReports,
        @DefaultValue("2m") Duration lockWait,
        @DefaultValue Fields fields,
        @DefaultValue Download download,
        @DefaultValue FindingStatus findingStatus,
        @DefaultValue Recheck recheck) {

    public TsdrProperties {
        if (lockWait.isNegative()) {
            throw new IllegalArgumentException("listing-guard.trademark.tsdr.lock-wait must not be negative.");
        }
        if (dir == null || dir.isBlank()) {
            throw new IllegalArgumentException("listing-guard.trademark.tsdr.dir must name a folder.");
        }
        if (maxMarksPerRun < 1 || maxConsecutiveFailures < 1 || keepReports < 1) {
            throw new IllegalArgumentException("listing-guard.trademark.tsdr: max-marks-per-run, max-consecutive-failures and "
                    + "keep-reports must be at least 1.");
        }
        if (unmatchedPerRun < 0 || unmatchedPerRun > maxMarksPerRun) {
            throw new IllegalArgumentException("listing-guard.trademark.tsdr.unmatched-per-run must be from 0 to "
                    + "max-marks-per-run (" + maxMarksPerRun + "), got " + unmatchedPerRun + ".");
        }
        for (Map.Entry<String, Duration> entry : Map.of("match-window", matchWindow, "recheck-interval", recheckInterval,
                "error-retry-interval", errorRetryInterval).entrySet()) {
            if (entry.getValue().isNegative() || entry.getValue().isZero()) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr." + entry.getKey() + " must be positive.");
            }
        }
    }

    /**
     * Names that hold the status in an answer, and what is shown beside it, matched without regard to case on an XML element's
     * local name or a JSON field.
     * A name may also say what it is in, outermost first and with a slash between ({@code *} for any one element), so that a value
     * is not taken from elsewhere. The first name (in list order) that has a plain value anywhere in the document wins. Unverified:
     * {@code tsdr-status --check} says which of them have a value in a real document.
     *
     * @param serialNumberNames       the serial number the document is about; one that differs from the number asked about makes
     *                                the answer unreadable, and a document without one is believed
     * @param ownerNames              the name of a party that owns the mark or did, never of its attorney or its address
     * @param ownerWhenSeveral        whose name is the current owner's when a document names different ones; which one it is, is
     *                                not known yet, so by default none is
     * @param registrationNumberNames the registration number of the mark itself
     * @param goodsClassNames         the class of goods or services; it belongs to the text that is in the same element or object
     * @param goodsTextNames          the text of the goods or services of a class
     */
    public record Fields(
            @DefaultValue({"MarkCurrentStatusCode", "status"}) List<String> statusCodeNames,
            @DefaultValue({"MarkCurrentStatusExternalDescriptionText", "extStatusDesc"}) List<String> statusDescriptionNames,
            @DefaultValue({"MarkCurrentStatusDate", "statusDate"}) List<String> statusDateNames,
            @DefaultValue({"ApplicationNumber/ApplicationNumberText", "serialNumber"}) List<String> serialNumberNames,
            @DefaultValue({"Applicant/Contact/Name/EntityName", "Applicant/Contact/Name/OrganizationName/OrganizationStandardName",
                    "Applicant/Contact/Name/PersonName/PersonFullName", "ownerGroups/*/name"}) List<String> ownerNames,
            @DefaultValue("NONE") WhenSeveral ownerWhenSeveral,
            @DefaultValue({"Trademark/RegistrationNumber", "usRegistrationNumber"}) List<String> registrationNumberNames,
            @DefaultValue({"ClassDescription/ClassNumber", "gsList/primeClassCode"}) List<String> goodsClassNames,
            @DefaultValue({"ClassDescription/GoodsServicesDescriptionText", "gsList/description"}) List<String> goodsTextNames) {

        /** Which of several different names is taken, in document order. */
        public enum WhenSeveral { NONE, FIRST, LAST }

        private static final Pattern NAME = Pattern.compile("(?:(?:[^/\\s*]+|\\*)/)*[^/\\s*]+");

        public Fields {
            statusCodeNames = clean("status-code-names", statusCodeNames);
            statusDescriptionNames = clean("status-description-names", statusDescriptionNames);
            statusDateNames = clean("status-date-names", statusDateNames);
            serialNumberNames = clean("serial-number-names", serialNumberNames);
            ownerNames = clean("owner-names", ownerNames);
            registrationNumberNames = clean("registration-number-names", registrationNumberNames);
            goodsClassNames = clean("goods-class-names", goodsClassNames);
            goodsTextNames = clean("goods-text-names", goodsTextNames);
        }

        /** The names by their setting, in the order an operator reads them. */
        Map<String, List<String>> all() {
            Map<String, List<String>> all = new LinkedHashMap<>();
            all.put("status-code-names", statusCodeNames);
            all.put("status-description-names", statusDescriptionNames);
            all.put("status-date-names", statusDateNames);
            all.put("serial-number-names", serialNumberNames);
            all.put("owner-names", ownerNames);
            all.put("registration-number-names", registrationNumberNames);
            all.put("goods-class-names", goodsClassNames);
            all.put("goods-text-names", goodsTextNames);
            return all;
        }

        private static List<String> clean(String key, List<String> names) {
            List<String> cleaned = names.stream().map(n -> n.trim().toLowerCase(Locale.ROOT)).filter(n -> !n.isEmpty()).toList();
            if (cleaned.isEmpty() || !cleaned.stream().allMatch(NAME.asMatchPredicate())) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.fields." + key + " needs at least one name, and each is "
                        + "a name, or names with a slash between and * for any one.");
            }
            return cleaned;
        }
    }

    /**
     * The calls to the TSDR. Off by default: the job refuses a live run unless {@code enabled} and a key are set.
     *
     * @param apiKey      the key, only from {@code LISTING_GUARD_TSDR_API_KEY}; sent only to the host of {@code baseUrl}
     * @param imagePath   the drawing of a mark, from USPTO's FAQ page; the type and the size of the answer are unverified (ADR-118)
     * @param probeSerial a serial number that exists (the example of USPTO's FAQ page), asked about to tell a missing mark from a key
     *                    that gets {@code 404} for everything
     */
    public record Download(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("") String apiKey,
            @DefaultValue("USPTO-API-KEY") String apiKeyHeader,
            @DefaultValue("https://tsdrapi.uspto.gov") String baseUrl,
            @DefaultValue("/ts/cd/casestatus/sn{serial}/info.xml") String statusPath,
            @DefaultValue("/ts/cd/rawImage/{serial}") String imagePath,
            @DefaultValue("tsdrapi.uspto.gov") List<String> allowedHosts,
            @DefaultValue("2s") Duration minInterval,
            @DefaultValue("4") int maxAttempts,
            @DefaultValue("5s") Duration initialBackoff,
            @DefaultValue("2m") Duration maxBackoff,
            @DefaultValue("15s") Duration connectTimeout,
            @DefaultValue("60s") Duration readTimeout,
            @DefaultValue("4MB") DataSize maxResponseSize,
            @DefaultValue("listing-guard-tsdr-status") String userAgent,
            @DefaultValue("78787878") String probeSerial) {

        public Download {
            apiKey = apiKey == null ? "" : apiKey.trim();
            if (!probeSerial.matches("[0-9]{8}")) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.download.probe-serial must be eight digits.");
            }
            allowedHosts = allowedHosts.stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).filter(h -> !h.isEmpty()).toList();
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.download.max-attempts must be at least 1.");
            }
            if (minInterval.isNegative() || initialBackoff.isNegative() || maxBackoff.isNegative()) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.download: intervals must not be negative.");
            }
            path("status-path", statusPath);
            path("image-path", imagePath);
            URI base = URI.create(baseUrl);
            String host = base.getHost() == null ? "" : base.getHost().toLowerCase(Locale.ROOT);
            boolean https = "https".equalsIgnoreCase(base.getScheme());
            boolean loopbackHttp = "http".equalsIgnoreCase(base.getScheme()) && TsdrClient.isLoopback(host);
            if (!(https || loopbackHttp) || base.getRawUserInfo() != null || base.getRawQuery() != null) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.download.base-url must be https (plain http "
                        + "only to this machine), without a user name or a query.");
            }
            if (!allowedHosts.contains(host)) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.download.allowed-hosts must contain the host "
                        + "of base-url (" + host + ").");
            }
        }

        private static void path(String key, String path) {
            if (path.indexOf("{serial}") < 0 || path.indexOf("{serial}") != path.lastIndexOf("{serial}")
                    || !path.startsWith("/") || path.contains("?") || path.contains("#")
                    || path.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.download." + key + " must start with / and "
                        + "contain {serial} once, with no query, fragment or space.");
            }
        }

        public boolean hasKey() {
            return !apiKey.isEmpty();
        }

        /** The same address, key and pace, with the fewer tries and shorter waits of a check a person waits for. */
        Download within(Recheck recheck) {
            return tried(Math.min(maxAttempts, recheck.callAttempts()), recheck.callTimeout());
        }

        /** The same address, key and pace, with one try for each call. */
        Download once() {
            return tried(1, longer(maxBackoff, longer(connectTimeout, readTimeout)));
        }

        private Download tried(int attempts, Duration atMost) {
            return new Download(enabled, apiKey, apiKeyHeader, baseUrl, statusPath, imagePath, allowedHosts, minInterval, attempts,
                    initialBackoff, shorter(maxBackoff, atMost), shorter(connectTimeout, atMost), shorter(readTimeout, atMost),
                    maxResponseSize, userAgent, probeSerial);
        }

        private static Duration longer(Duration one, Duration other) {
            return one.compareTo(other) >= 0 ? one : other;
        }

        private static Duration shorter(Duration one, Duration other) {
            return one.compareTo(other) <= 0 ? one : other;
        }

        /** Never prints the key. */
        @Override
        public String toString() {
            return "Download[enabled=" + enabled + ", apiKey=" + (hasKey() ? "(set)" : "(empty)") + ", apiKeyHeader="
                    + apiKeyHeader + ", baseUrl=" + baseUrl + ", statusPath=" + statusPath + ", minInterval=" + minInterval
                    + ", maxAttempts=" + maxAttempts + "]";
        }
    }

    /**
     * Whether a trademark finding shows the last TSDR status of its source records. Off by default; off means the answer is
     * what it was, byte for byte. On, it is added when the answer is given (never stored with the result), so it changes no
     * level, no cache identity and no analysis version.
     */
    public record FindingStatus(@DefaultValue("false") boolean enabled) {
    }

    /**
     * "Kiểm tra trạng thái USPTO" on one finding (ADR-113): a person asks, and a worker of the API asks the TSDR. Off by default;
     * on, it needs {@code download.enabled} and a key, and the workspace and the Console. It shows the status and changes nothing
     * else.
     *
     * @param enabled      whether the button and the worker exist
     * @param hourlyLimit  the most requests one person makes in an hour
     * @param freshFor     an answer newer than this is shown at once, with no call
     * @param pollInterval how often the worker looks for a request
     * @param lease        how long a request the worker took stays its own; after that it is taken again (a crashed worker)
     * @param batchSize    the most requests the worker answers while it holds the lock of the job
     * @param maxAttempts  the most times a request is taken before it is given up
     * @param callAttempts the most tries of one call, instead of {@code download.max-attempts} when that is more
     * @param callTimeout  the most one step of a call takes (to connect, to answer, to wait before another try), instead of the
     *                     longer times of {@code download}: a person waits, and so may the job for the lock
     * @param pause        how long nothing is asked after the TSDR refused the key or limited the calls for longer than that; a
     *                     longer wait the TSDR asks for is kept, up to a day
     * @param autoStart    whether the worker's thread starts with the application (a test turns it off and runs it itself)
     */
    public record Recheck(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("20") int hourlyLimit,
            @DefaultValue("24h") Duration freshFor,
            @DefaultValue("2s") Duration pollInterval,
            @DefaultValue("5m") Duration lease,
            @DefaultValue("5") int batchSize,
            @DefaultValue("3") int maxAttempts,
            @DefaultValue("2") int callAttempts,
            @DefaultValue("20s") Duration callTimeout,
            @DefaultValue("5m") Duration pause,
            @DefaultValue("true") boolean autoStart) {

        public Recheck {
            if (hourlyLimit < 1 || batchSize < 1 || maxAttempts < 1 || callAttempts < 1) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.recheck: hourly-limit, batch-size, "
                        + "max-attempts and call-attempts must be at least 1.");
            }
            for (Map.Entry<String, Duration> entry : Map.of("fresh-for", freshFor, "poll-interval", pollInterval, "lease", lease,
                    "call-timeout", callTimeout).entrySet()) {
                if (entry.getValue().isNegative() || entry.getValue().isZero()) {
                    throw new IllegalArgumentException("listing-guard.trademark.tsdr.recheck." + entry.getKey()
                            + " must be positive.");
                }
            }
            if (pause.isNegative()) {
                throw new IllegalArgumentException("listing-guard.trademark.tsdr.recheck.pause must not be negative.");
            }
        }
    }
}
