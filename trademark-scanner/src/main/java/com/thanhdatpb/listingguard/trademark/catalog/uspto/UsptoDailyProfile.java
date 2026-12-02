package com.thanhdatpb.listingguard.trademark.catalog.uspto;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Counts what a daily applications file holds, without writing a catalog (the {@code uspto odp-check} command and the
 * TM-1 questions of ADR-079): how many records, how many of them touch one of the filter's Nice classes, and what the
 * status code of each says, grouped as the events a person asks about: a new application, a registration that was just
 * granted, a renewal, a cancellation or expiry. It reads each file as a stream once and holds only the serial numbers of
 * a file (to count a serial number that appears twice in it). The result holds no mark and no serial number.
 *
 * <p>The grouping is the maintainer's reading of Table 1 through {@link UsptoStatusMap}: {@code GRANTED} is the code
 * {@code 700} ("REGISTERED"), {@code RENEWED} a code whose wording says so, {@code NEW_APPLICATION} a code whose wording
 * starts with "NEW APPLICATION", {@code ENDED} a code the map sends to {@code CANCELLED} or {@code EXPIRED}. Unverified
 * against a real file, like the map.
 */
public final class UsptoDailyProfile {

    public static final String NEW_APPLICATION = "NEW_APPLICATION";
    public static final String GRANTED = "GRANTED";
    public static final String RENEWED = "RENEWED";
    public static final String ENDED = "ENDED";
    public static final String REGISTERED_OTHER = "REGISTERED_OTHER";
    public static final String PENDING_OTHER = "PENDING_OTHER";
    public static final String NO_STATUS = "NO_STATUS";
    public static final String UNMAPPED = "UNMAPPED";

    private static final Pattern STATUS_CODE = Pattern.compile("\\d{3}");
    private static final Pattern SERIAL = Pattern.compile("\\d{8}");
    private static final Pattern DATE = Pattern.compile("\\d{8}");
    private static final int BUFFER_BYTES = 64 * 1024;

    private UsptoDailyProfile() {
    }

    /** One file as the reader found it. */
    public record FileInfo(String name, String versionNo, String versionDate, boolean dataAvailable, long records,
                           long bytes, String sha256) {
    }

    /**
     * @param records           the {@code case-file} records of all files
     * @param inScope           records with at least one class of the filter
     * @param duplicateSerials  records (in scope or not) whose serial number already appeared in the same file
     * @param missingTransactionDate records without a usable {@code transaction-date}
     * @param byEvent           in-scope records by {@code NEW_APPLICATION}, {@code GRANTED}, {@code RENEWED}, {@code ENDED},
     *                          {@code REGISTERED_OTHER}, {@code PENDING_OTHER}, {@code NO_STATUS} and {@code UNMAPPED}
     * @param byStatusCode      in-scope records by status code ({@code missing} or {@code invalid} when it is not 3 digits)
     * @param unmappedCodes     the codes the map does not list, with how many in-scope records carried each
     */
    public record Profile(List<FileInfo> files, long records, long inScope, long duplicateSerials,
                          long missingTransactionDate, Map<String, Long> byEvent, Map<String, Long> byStatusCode,
                          Map<String, Long> unmappedCodes) {
    }

    public static Profile profile(List<UsptoCatalogConverter.Source> sources, UsptoStatusMap map,
                                  UsptoConvertFilters filters, boolean allowOtherVersion) throws IOException {
        Map<String, UsptoStatusMap.Entry> entries = map.entries();
        Map<String, Long> byEvent = new TreeMap<>();
        Map<String, Long> byCode = new TreeMap<>();
        Map<String, Long> unmapped = new TreeMap<>();
        List<FileInfo> files = new ArrayList<>();
        long[] totals = new long[4]; // records, in scope, duplicates, missing transaction date
        for (UsptoCatalogConverter.Source source : sources) {
            Set<String> seen = new HashSet<>();
            try (InputStream in = new BufferedInputStream(source.open(), BUFFER_BYTES)) {
                UsptoXmlReader.FileScan scan = UsptoXmlReader.read(in, allowOtherVersion, record -> {
                    totals[0]++;
                    String serial = record.serial() == null ? "" : record.serial().trim();
                    if (SERIAL.matcher(serial).matches() && !seen.add(serial)) {
                        totals[2]++;
                    }
                    String date = record.transactionDate() == null ? "" : record.transactionDate().trim();
                    if (!DATE.matcher(date).matches()) {
                        totals[3]++;
                    }
                    if (!filters.includesAnyClass(record.classes())) {
                        return;
                    }
                    totals[1]++;
                    String code = record.status() == null ? "" : record.status().trim();
                    String key = code.isEmpty() ? "missing" : STATUS_CODE.matcher(code).matches() ? code : "invalid";
                    String event = event(entries, key);
                    byCode.merge(key, 1L, Long::sum);
                    byEvent.merge(event, 1L, Long::sum);
                    if (event.equals(UNMAPPED)) {
                        unmapped.merge(key, 1L, Long::sum);
                    }
                });
                files.add(new FileInfo(source.name(), scan.versionNo(), scan.versionDate(), scan.dataAvailable(),
                        scan.records(), scan.bytes(), scan.sha256()));
            }
        }
        return new Profile(List.copyOf(files), totals[0], totals[1], totals[2], totals[3], Map.copyOf(byEvent),
                Map.copyOf(byCode), Map.copyOf(unmapped));
    }

    static String event(Map<String, UsptoStatusMap.Entry> entries, String code) {
        UsptoStatusMap.Entry entry = entries.get(code);
        if (entry == null) {
            return UNMAPPED;
        }
        String meaning = entry.meaning().toUpperCase(Locale.ROOT);
        return switch (entry.target()) {
            case DROP -> NO_STATUS;
            case CANCELLED, EXPIRED -> ENDED;
            case REGISTERED -> code.equals("700") ? GRANTED : meaning.contains("RENEW") ? RENEWED : REGISTERED_OTHER;
            case PENDING -> meaning.startsWith("NEW APPLICATION") ? NEW_APPLICATION : PENDING_OTHER;
        };
    }
}
