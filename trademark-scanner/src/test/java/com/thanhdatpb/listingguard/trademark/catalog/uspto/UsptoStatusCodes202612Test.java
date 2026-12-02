package com.thanhdatpb.listingguard.trademark.catalog.uspto;

import static com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoTestXml.caseFileOn;
import static com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoTestXml.file;
import static com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoTestXml.source;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.TestRulesets;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap.Mapped;
import com.thanhdatpb.listingguard.trademark.catalog.uspto.UsptoStatusMap.Target;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The 2026-12 status map and filters: the 22 codes of the newer Table 1 that the 2005 table did not have. Before them, a
 * record with one of those codes was {@code status_unmapped}, so a live registered mark whose latest record said
 * "Section 71 accepted" (706, 707, 708, 739) was left out of the catalog. Every file is synthetic XML following the
 * public DTD V2.0; the marks and serial numbers are invented.
 */
class UsptoStatusCodes202612Test {

    private static final String MAP_NEW = "uspto/uspto-status-map-2026-12.yaml";
    private static final String MAP_OLD = "uspto/uspto-status-map-2026-11.yaml";
    private static final String FILTERS_NEW = "uspto/uspto-convert-filters-2026-12.yaml";
    private static final String FILTERS_OLD = "uspto/uspto-convert-filters-2026-11.yaml";

    /** The new files are immutable like the old ones (ADR-002): a change is a new version, so a new hash here. */
    private static final String MAP_NEW_HASH = "03e9a0171a17be0728483866a7f7e9693709c37da8eeecd5caec5355ff2b5ee3";
    private static final String FILTERS_NEW_HASH = "b21bd47c7539e05a076e6f258422daea0c1fa91157c2245f3ac809402a20bc28";

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The 22 codes, and what each becomes. */
    private static final Map<String, Target> ADDED = new TreeMap<>(Map.ofEntries(
            Map.entry("706", Target.REGISTERED), Map.entry("707", Target.REGISTERED),
            Map.entry("708", Target.REGISTERED), Map.entry("739", Target.REGISTERED),
            Map.entry("410", Target.PENDING), Map.entry("413", Target.PENDING),
            Map.entry("404", Target.CANCELLED), Map.entry("405", Target.CANCELLED), Map.entry("406", Target.CANCELLED),
            Map.entry("411", Target.CANCELLED), Map.entry("412", Target.CANCELLED), Map.entry("414", Target.CANCELLED),
            Map.entry("415", Target.CANCELLED), Map.entry("416", Target.CANCELLED), Map.entry("417", Target.CANCELLED),
            Map.entry("610", Target.CANCELLED), Map.entry("709", Target.CANCELLED), Map.entry("781", Target.CANCELLED),
            Map.entry("782", Target.CANCELLED), Map.entry("783", Target.CANCELLED), Map.entry("901", Target.CANCELLED),
            Map.entry("968", Target.CANCELLED)));

    private final UsptoStatusMap newMap = UsptoStatusMap.loadClasspath(MAP_NEW);
    private final UsptoStatusMap oldMap = UsptoStatusMap.loadClasspath(MAP_OLD);
    private final UsptoConvertFilters newFilters = UsptoConvertFilters.loadClasspath(FILTERS_NEW);
    private final UsptoConvertFilters oldFilters = UsptoConvertFilters.loadClasspath(FILTERS_OLD);
    private final TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());

    // --- the files ---

    @Test
    void theNewMapHasTheOldCodesUnchangedAndTheTwentyTwoNewOnes() {
        assertThat(ADDED).hasSize(22);
        assertThat(newMap.entries()).hasSize(171);
        assertThat(oldMap.entries().keySet()).doesNotContainAnyElementsOf(ADDED.keySet());
        assertThat(newMap.entries().keySet()).containsAll(oldMap.entries().keySet()).containsAll(ADDED.keySet());
        oldMap.entries().forEach((code, entry) -> assertThat(newMap.entries().get(code))
                .as("code %s keeps its target, basis and meaning", code).isEqualTo(entry));
        ADDED.forEach((code, target) -> assertThat(newMap.entries().get(code).target())
                .as("code %s", code).isEqualTo(target));
    }

    @Test
    void theNewFilesAreVersionedAndPinned() {
        assertThat(newMap.version()).isEqualTo("uspto-status-map-2026-12");
        assertThat(newMap.contentHash()).as("a published version is immutable (ADR-002)").isEqualTo(MAP_NEW_HASH);
        assertThat(newFilters.version()).isEqualTo("uspto-convert-filters-2026-12");
        assertThat(newFilters.contentHash()).as("a published version is immutable (ADR-002)")
                .isEqualTo(FILTERS_NEW_HASH);
        assertThat(oldMap.version()).as("the old files are still there, unchanged").isEqualTo("uspto-status-map-2026-11");
        assertThat(oldFilters.version()).isEqualTo("uspto-convert-filters-2026-11");
    }

    @Test
    void theNewLiveCodesAreExactlyWhatTheNewMapSendsToRegisteredOrPending() {
        Set<String> expected = newMap.entries().entrySet().stream()
                .filter(e -> e.getValue().target() == Target.REGISTERED || e.getValue().target() == Target.PENDING)
                .map(Map.Entry::getKey).collect(Collectors.toCollection(TreeSet::new));

        assertThat(newFilters.liveStatusCodes()).isEqualTo(expected).hasSize(127);
        newFilters.requireCodesIn(newMap); // does not throw
        Set<String> gained = new TreeSet<>(newFilters.liveStatusCodes());
        gained.removeAll(oldFilters.liveStatusCodes());
        assertThat(gained).containsExactly("410", "413", "706", "707", "708", "739");
        assertThat(oldFilters.liveStatusCodes()).isSubsetOf(newFilters.liveStatusCodes());
        assertThat(newFilters.niceClasses()).isEqualTo(oldFilters.niceClasses());
        assertThat(newFilters.textOnly()).isEqualTo(oldFilters.textOnly());
    }

    // --- the converter ---

    private record Converted(ConversionReport report, String output) {
        List<JsonNode> records() throws IOException {
            List<JsonNode> records = new ArrayList<>();
            for (String line : output.split("\n")) {
                if (!line.isEmpty()) {
                    records.add(JSON.readTree(line));
                }
            }
            return records;
        }
    }

    private Converted convert(UsptoStatusMap map, UsptoConvertFilters filters,
                              List<UsptoCatalogConverter.Source> sources) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ConversionReport report = new UsptoCatalogConverter(map, filters, normalizer,
                UsptoCatalogConverter.Options.defaults()).convert(sources, out);
        return new Converted(report, out.toString(StandardCharsets.UTF_8));
    }

    private Converted convertNew(UsptoCatalogConverter.Source... sources) throws IOException {
        return convert(newMap, newFilters, List.of(sources));
    }

    @Test
    void aRegisteredCodeOfSectionSeventyOneIsWrittenAsRegistered() throws IOException {
        List<String> codes = List.of("706", "707", "708", "739");
        String[] cases = new String[codes.size()];
        for (int i = 0; i < codes.size(); i++) {
            cases[i] = caseFileOn("9710000" + i, "20241101", "Mark" + i, "4000", codes.get(i), "025");
        }

        Converted converted = convertNew(source("apc241101.xml", file(cases)));

        assertThat(converted.records()).hasSize(4);
        assertThat(converted.records()).allSatisfy(r -> assertThat(r.get("status").asText()).isEqualTo("REGISTERED"));
        assertThat(converted.report().unmappedStatusCodes()).isEmpty();
        assertThat(converted.report().completeness()).isEqualTo(Completeness.COMPLETE);
    }

    @Test
    void theSameRecordWasMissedBeforeAndIsCountedAsUnmapped() throws IOException {
        UsptoCatalogConverter.Source day = source("apc241101.xml", file(
                caseFileOn("97100001", "20241101", "Zorvex", "4000", "706", "025")));

        Converted before = convert(oldMap, oldFilters, List.of(day));

        assertThat(before.records()).as("the 2005 table does not know 706: a live registered mark is left out").isEmpty();
        assertThat(before.report().unmappedStatusCodes()).containsExactly(Map.entry("706", 1L));
    }

    @Test
    void aPendingCodeOfAnInternationalRegistrationIsWrittenAsPending() throws IOException {
        Converted converted = convertNew(source("apc241101.xml", file(
                caseFileOn("97100010", "20241101", "Brask", "4000", "410", "025"),
                caseFileOn("97100011", "20241101", "Quill", "4000", "413", "025"))));

        assertThat(converted.records()).extracting(r -> r.get("status").asText()).containsExactly("PENDING", "PENDING");
    }

    @Test
    void everyNewDeadCodeRemovesTheMarkItReplaces() throws IOException {
        List<String> dead = ADDED.entrySet().stream().filter(e -> e.getValue() == Target.CANCELLED)
                .map(Map.Entry::getKey).toList();
        assertThat(dead).hasSize(16);
        List<String> day1 = new ArrayList<>();
        List<String> day2 = new ArrayList<>();
        for (int i = 0; i < dead.size(); i++) {
            String serial = String.format("972%05d", i);
            day1.add(caseFileOn(serial, "20241101", "Zed" + i, "4000", "700", "025"));
            day2.add(caseFileOn(serial, "20241102", "Zed" + i, "4000", dead.get(i), "025"));
        }

        Converted converted = convertNew(source("apc241101.xml", file(day1.toArray(String[]::new))),
                source("apc241102.xml", file(day2.toArray(String[]::new))));

        assertThat(converted.records()).as("registered, then dead: no longer in the catalog").isEmpty();
        assertThat(converted.report().deadRemoved()).isEqualTo(16);
        assertThat(converted.report().deadByStatus().keySet()).containsExactlyInAnyOrderElementsOf(dead);
        assertThat(converted.report().unmappedStatusCodes()).isEmpty();
    }

    @Test
    void aDeadCodeTheOldMapDidNotKnowLeftTheOldRegistrationAlive() throws IOException {
        UsptoCatalogConverter.Source day1 = source("apc241101.xml", file(
                caseFileOn("97300001", "20241101", "Zed", "4000", "700", "025")));
        UsptoCatalogConverter.Source day2 = source("apc241102.xml", file(
                caseFileOn("97300001", "20241102", "Zed", "4000", "709", "025")));

        Converted before = convert(oldMap, oldFilters, List.of(day1, day2));

        assertThat(before.records()).as("a stale registration: a false alarm, never a miss").hasSize(1);
        assertThat(before.report().unmappedStatusCodes()).containsExactly(Map.entry("709", 1L));
    }

    @Test
    void aCodeNoMapKnowsIsCountedInTheReportAndNeverDroppedQuietly() throws IOException {
        Converted converted = convertNew(source("apc241101.xml", file(
                caseFileOn("97400001", "20241101", "Aaa", "4000", "999", "025"),
                caseFileOn("97400002", "20241101", "Bbb", "4000", "999", "025"),
                caseFileOn("97400003", "20241101", "Ccc", "4000", "ABC", "025"),
                caseFileOn("97400004", "20241101", "Ddd", "4000", null, "025"),
                caseFileOn("97400005", "20241101", "Eee", "4000", "700", "025"))));

        ConversionReport report = converted.report();
        assertThat(converted.records()).hasSize(1);
        assertThat(report.unmappedStatusCodes()).containsExactly(Map.entry("999", 2L), Map.entry("invalid", 1L),
                Map.entry("missing", 1L));
        assertThat(report.unmappedStatusTotal()).isEqualTo(4);
        JsonNode json = JSON.readTree(report.toJson());
        assertThat(json.get("statusUnmappedTotal").asLong()).isEqualTo(4);
        assertThat(json.get("statusUnmapped").get("999").asLong()).isEqualTo(2);
        assertThat(json.get("format").asText()).isEqualTo("listing-guard/uspto-convert-report/v2");
        assertThat(json.toString()).as("a report holds no mark and no serial number")
                .doesNotContain("Aaa").doesNotContain("97400001");
    }

    @Test
    void theNewMapConvertsTheOldCodesLikeTheOldMap() throws IOException {
        List<String> cases = new ArrayList<>();
        int i = 0;
        for (Map.Entry<String, UsptoStatusMap.Entry> e : oldMap.entries().entrySet()) {
            if (e.getValue().target() != Target.DROP) {
                cases.add(caseFileOn(String.format("974%05d", i++), "20241101", "Mk" + i, "4000", e.getKey(), "025"));
            }
        }
        UsptoCatalogConverter.Source day = source("apc241101.xml", file(cases.toArray(String[]::new)));

        Converted before = convert(oldMap, UsptoTestXml.permissive(oldMap), List.of(day));
        Converted after = convert(newMap, UsptoTestXml.permissive(newMap), List.of(day));

        assertThat(after.output()).isEqualTo(before.output());
        assertThat(oldMap.outcome("700")).isEqualTo(new Mapped(MarkStatus.REGISTERED));
    }
}
