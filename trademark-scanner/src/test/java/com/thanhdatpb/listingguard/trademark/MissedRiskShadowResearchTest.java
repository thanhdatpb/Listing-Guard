package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.match.PhraseMatcher;
import com.thanhdatpb.listingguard.trademark.match.Similarity;
import com.thanhdatpb.listingguard.trademark.match.SoundAlikeMatcher;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * AI-RISK02, shadow research only: candidate signals beside the deterministic scan of TM-QA02, and beside the noise reduction ruleset,
 * measured on the labelled sets. A candidate is a mark of the register that the scan did not report for a listing: a question for a reviewer, never a
 * finding and never a level, and nothing here is served.
 * Writes {@code target/missed-risk-shadow.json}, and {@code target/missed-high-adjudication.csv} for a reviewer (AI-DATA01). The sets are public and
 * synthetic; the held-out ones name no mark and give totals only.
 * It takes minutes and guards nothing, so it runs only on request: {@code -Dtm.risk02=true -Dtest=MissedRiskShadowResearchTest}.
 */
@EnabledIfSystemProperty(named = "tm.risk02", matches = "true")
class MissedRiskShadowResearchTest {

    private static final String MUST_CATCH = "must-catch.jsonl";
    /**
     * What the server serves when noise reduction is on (application.yml; off by default, then it serves 11b, of which 12n is the long-window
     * candidate). Unlike 12n it has the rule famous_name, names of the scanner's own lists.
     */
    private static final String NOISE_REDUCTION = "rulesets/trademark-risk-2026-12m.yaml";
    /** The most words read together. A mark written one letter at a time is longer: a run of single letters may reach the longest mark. */
    private static final int MAX_WINDOW = 4;
    /** The hard set writes a misspelling and no mark; for these rows the mark is read from the spelling itself (Adldas, Gucc1, Supr3me...). */
    private static final Map<String, String> HARD_MISSPELT = Map.of("HARD-032", "Adidas", "HARD-037", "Gucci", "HARD-038", "Supreme",
            "HARD-039", "Starbucks", "HARD-042", "Barbie");

    /** The printed text of a listing is not a signal here: the product already scans it (ListingAuditor), so it is measured apart. */
    enum Signal { SPACING, DIGIT_LETTER, WORD_ORDER, PHONETIC, ONE_EDIT }

    /** Why a listing labelled "Cần sửa ngay" is not; the first that applies. */
    enum Cohort {
        NO_MARK_NAMED, REPORTED_AT_A_LOWER_LEVEL, MARK_NOT_RECORDED, NOT_IN_REGISTER, ONLY_IN_PRINTED_TEXT, WRITTEN_AS_THE_MARK, SPACING_OR_DIGITS,
        SPELLING_OR_SOUND, WORD_ORDER, NO_SIGNAL_FINDS_IT
    }

    /**
     * {@code longest} is the length of the longest mark without its spaces. A {@code noiseReduction} register is scanned as the server scans an
     * Amazon listing with that switch on: with the classes of the product its title names and the cues of its printed text.
     */
    private record Register(Set<String> marks, Map<String, String> squashed, int longest, TrademarkScanner scanner, TrademarkRuleset rules,
                            boolean noiseReduction) {
    }

    /** {@code reportedHigh} are the marks of the findings that are HIGH; {@code signalBytes} is what the signals allocated. */
    private record Result(GoldenSets.Row row, String level, String labelled, Set<String> reported, Set<String> reportedHigh,
                          Map<Signal, Set<String>> candidates, Set<String> printed, String printedLevel, long scanNanos, long signalNanos,
                          long signalBytes) {
        Set<String> all() {
            Set<String> all = new TreeSet<>();
            candidates.values().forEach(all::addAll);
            return all;
        }
    }

    private final ObjectMapper json = new ObjectMapper();
    private final com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private final TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());
    private final CommonWordFilter words = CommonWordFilter.shipped();
    private final SoundAlikeMatcher soundAlike = new SoundAlikeMatcher(words);
    private final TrademarkRuleset ruleset = TrademarkRulesetLoader.loadClasspath(LongExactPhraseTest.CANDIDATE);
    /** For a misspelling, the labels of the open sets write the listing's spelling as the mark and the mark itself as its owner. */
    private final Map<String, String> misspelt = new HashMap<>();
    /** The rows whose own label asks to be looked at again. */
    private final Set<String> uncertain = new HashSet<>();
    /** The label confidence of a row; the generator says medium and low are not ground truth (eval/synthetic/README.md). */
    private final Map<String, String> confidence = new HashMap<>();

    MissedRiskShadowResearchTest() {
        misspelt.putAll(HARD_MISSPELT);
        for (String file : GoldenSets.OPEN) {
            TestRulesets.text("matching/" + file).lines().filter(line -> !line.isBlank()).map(this::node).forEach(row -> {
                String id = row.path("id").asText();
                if (row.path("case_type").asText().equals("lookalike_spelling") && !row.path("mark_owner").asText().isBlank()) {
                    misspelt.put(id, row.path("mark_owner").asText());
                }
                confidence.put(id, row.path("label_confidence").asText(row.path("confidence").asText("not given")).toLowerCase(Locale.ROOT));
                if (row.path("needs_lookup").asBoolean() || row.path("needs_human_verification").asBoolean()
                        || row.path("confidence").asText().equalsIgnoreCase("low") || row.path("label_confidence").asText().equalsIgnoreCase("low")) {
                    uncertain.add(id);
                }
            });
        }
    }

    @Test
    void candidateSignalsBesideTheScanAreMeasured() throws IOException {
        List<String> brands = TestRulesets.text("eval/synthetic/reference-register.txt").lines().map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
        // the second register separates a mark the register does not hold from a spelling the matching does not reach
        List<String> covered = new ArrayList<>(brands);
        for (String file : GoldenSets.OPEN) {
            GoldenSets.read(file).stream()
                    // only rows labelled "Cần sửa ngay": the mark column of other rows also holds ordinary words ("Perfect", "Dog Mom")
                    .filter(row -> row.expected().equals(GoldenSets.NOW))
                    .filter(row -> !row.markText().isBlank() && (misspelt.containsKey(row.id()) || !row.caseType().contains("evasion")))
                    .forEach(row -> covered.add(misspelt.getOrDefault(row.id(), row.markText())));
        }

        var report = json.createObjectNode().put("ruleset", ruleset.version()).put("evidence", "synthetic public sets; not production accuracy");
        Register reference = register(brands, ruleset, false);
        List<Result> baseline = study(report.putObject("referenceRegister"), reference);
        study(report.putObject("registerWithTheLabelledMarks"), register(covered, ruleset, false));
        // the list the noise reduction names is the server's own; the committed SCOWL words stand in for it
        List<Result> reduced = study(report.putObject("noiseReductionReferenceRegister"),
                register(brands, GoldenSets.ruleset(NOISE_REDUCTION), true));
        report.set("baselineMissesUnderNoiseReduction", json.valueToTree(underNoiseReduction(reference, baseline, reduced)));

        // the baseline is that of TM-QA02 (12n, the reference register); had it drifted, the numbers beside it would compare with nothing
        List<Result> high = baseline.stream().filter(result -> result.row().expected().equals(GoldenSets.NOW)).toList();
        assertThat(high).hasSize(339);
        assertThat(high.stream().filter(result -> result.level().equals(GoldenSets.NOW))).hasSize(184);
        assertThat(high.stream().filter(result -> result.level().equals(GoldenSets.OK))).hasSize(118);
        // which rows of the open sets got which question, so that each one can be read; never for the held-out sets
        report.set("goldenCandidates", json.valueToTree(baseline.stream().filter(result -> !result.all().isEmpty())
                .map(result -> Map.of("id", result.row().id(), "expected", result.row().expected(), "scanned", result.level(),
                        "labelledMark", result.labelled(), "candidates", result.candidates().entrySet().stream()
                                .filter(entry -> !entry.getValue().isEmpty()).map(entry -> entry.getKey() + " " + entry.getValue()).toList()))
                .toList()));
        Path out = Path.of("target", "missed-risk-shadow.json");
        json.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), report);
        assertThat(Files.size(out)).isPositive();
        String adjudication = adjudication(reference, baseline, reduced);
        assertThat(adjudication.lines()).hasSize(1 + 155); // the header and the 339 - 184 listings the baseline misses
        Files.writeString(Path.of("target", "missed-high-adjudication.csv"), adjudication);
    }

    /**
     * The open-set listings labelled "Cần sửa ngay" that the baseline misses, for a reviewer to adjudicate: the label, what the two scans say and an
     * empty verdict (docs/quality/trademark/data-quality.md). Held-out rows are never written. The byte order mark lets a spreadsheet read UTF-8.
     */
    private String adjudication(Register register, List<Result> baseline, List<Result> reduced) {
        Map<String, String> under12m = reduced.stream().collect(Collectors.toMap(result -> result.row().id(), Result::level));
        var csv = new StringBuilder("\uFEFFid,case_type,label_confidence,needs_check,mark_as_written,mark_normalized,level_12n,level_12m,cause,title,"
                + "reviewer_verdict,reviewer_note\r\n");
        baseline.stream().filter(result -> result.row().expected().equals(GoldenSets.NOW) && !result.level().equals(GoldenSets.NOW))
                .forEach(result -> csv.append(Stream.of(result.row().id(), result.row().caseType(),
                                confidence.getOrDefault(result.row().id(), "not given"), Boolean.toString(uncertain.contains(result.row().id())),
                                result.row().markText(), result.labelled(), result.level(), under12m.get(result.row().id()),
                                cohort(register, result).name(), result.row().title(), "", "")
                        .map(MissedRiskShadowResearchTest::cell).collect(Collectors.joining(","))).append("\r\n"));
        return csv.toString();
    }

    /** A quoted cell; text that a spreadsheet would run as a formula stays text. */
    private static String cell(String value) {
        String text = value.isEmpty() || "=+-@\t\r".indexOf(value.charAt(0)) < 0 ? value : "'" + value;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    /** @return the results of the golden sets, those of TM-QA02 */
    private List<Result> study(com.fasterxml.jackson.databind.node.ObjectNode report, Register register) {
        run(register, List.of(MUST_CATCH)); // warms the matchers up, so that the times are not those of the first use
        List<Result> golden = run(register, GoldenSets.OPEN.stream().filter(file -> !file.equals(MUST_CATCH)).toList());
        List<Result> mustCatch = run(register, List.of(MUST_CATCH));
        report.put("marks", register.marks().size());
        report.set("golden", json.valueToTree(measure(golden, true)));
        report.set("mustCatch", json.valueToTree(measure(mustCatch, true)));
        report.set("heldOutTotals", json.valueToTree(measure(run(register, GoldenSets.HELD_OUT), false)));
        report.set("missedHighCohortsOfGolden", json.valueToTree(cohorts(register, golden)));
        report.set("missedHighCohortsOfMustCatch", json.valueToTree(cohorts(register, mustCatch)));
        return golden;
    }

    /** What the noise reduction ruleset makes of the rows 12n misses, by their cohort, and of the rows the signals would recover. */
    private Map<String, Object> underNoiseReduction(Register register, List<Result> baseline, List<Result> reduced) {
        Map<String, String> level = new HashMap<>();
        reduced.forEach(result -> level.put(result.row().id(), result.level()));
        Map<String, List<Long>> cohorts = new TreeMap<>();
        List<Long> recovered = new ArrayList<>(List.of(0L, 0L));
        baseline.stream().filter(result -> result.row().expected().equals(GoldenSets.NOW) && !result.level().equals(GoldenSets.NOW))
                .forEach(result -> {
                    long high = level.get(result.row().id()).equals(GoldenSets.NOW) ? 1 : 0;
                    List<Long> counts = cohorts.computeIfAbsent(cohort(register, result).name(), key -> new ArrayList<>(List.of(0L, 0L)));
                    counts.set(0, counts.get(0) + 1);
                    counts.set(1, counts.get(1) + high);
                    if (holds(result.all(), result.labelled())) {
                        recovered.set(0, recovered.get(0) + 1);
                        recovered.set(1, recovered.get(1) + high);
                    }
                });
        // the other direction: rows 12n rates HIGH and this does not; and of those, the ones where 12n named the labelled mark at HIGH
        List<Long> lost = new ArrayList<>(List.of(0L, 0L));
        baseline.stream().filter(result -> result.row().expected().equals(GoldenSets.NOW) && result.level().equals(GoldenSets.NOW)
                        && !level.get(result.row().id()).equals(GoldenSets.NOW))
                .forEach(result -> {
                    lost.set(0, lost.get(0) + 1);
                    if (holds(result.reportedHigh(), result.labelled())) {
                        lost.set(1, lost.get(1) + 1);
                    }
                });
        return Map.of("missedByCohortRowsAndHigh", cohorts, "recoveredBySignalsRowsAndHigh", recovered, "highOfBaselineNotHighRowsAndNamed", lost);
    }

    private Register register(Collection<String> names, TrademarkRuleset rules, boolean noiseReduction) {
        Map<String, CatalogMark> marks = new LinkedHashMap<>();
        names.forEach(name -> {
            String normalized = normalizer.normalizeMark(name);
            if (!normalized.isEmpty()) {
                marks.putIfAbsent(normalized, new CatalogMark(normalized, name));
            }
        });
        Map<String, String> squashed = new HashMap<>();
        marks.keySet().forEach(mark -> squashed.putIfAbsent(squash(mark), mark));
        int longest = squashed.keySet().stream().mapToInt(String::length).max().orElse(0);
        return new Register(marks.keySet(), squashed, longest,
                new TrademarkScanner(rules, new InMemoryTrademarkCatalog("study", new LinkedHashSet<>(marks.values()))), rules, noiseReduction);
    }

    private List<Result> run(Register register, List<String> files) {
        List<Result> results = new ArrayList<>();
        for (String file : files) {
            for (GoldenSets.Row row : GoldenSets.read(file)) {
                ListingClasses classes = register.noiseReduction() ? ListingClasses.resolve(register.rules().noise(), "AMAZON",
                        new ListingClasses.Product(null, null, row.title()), Set.of()).orElse(null) : null;
                long start = System.nanoTime();
                TrademarkResult scan = register.noiseReduction()
                        ? register.scanner().scan(row.listing(), Watchlist.EMPTY, classes, register.scanner().cuesIn(row.imageText()))
                        : register.scanner().scan(row.listing());
                long scanned = System.nanoTime();
                Set<String> reported = marksOf(scan);
                long allocated = threads.getCurrentThreadAllocatedBytes();
                Map<Signal, Set<String>> candidates = candidates(register, row, reported);
                long bytes = threads.getCurrentThreadAllocatedBytes() - allocated;
                long signalled = System.nanoTime();
                TrademarkResult design = row.imageText().isBlank() ? null : register.noiseReduction()
                        ? register.scanner().scanPrinted(row.printed(), Watchlist.EMPTY, classes, row.texts())
                        : register.scanner().scanPrinted(row.printed(), Watchlist.EMPTY);
                Set<String> printed = design == null ? new TreeSet<>() : marksOf(design);
                printed.removeAll(reported);
                Set<String> reportedHigh = new TreeSet<>();
                scan.findings().stream().filter(finding -> finding.risk() == RiskLevel.HIGH)
                        .forEach(finding -> reportedHigh.add(normalizer.normalizeMark(finding.evidence().matchedMark())));
                Result result = new Result(row, GoldenSets.level(scan), normalizer.normalizeMark(misspelt.getOrDefault(row.id(), row.markText())),
                        reported, reportedHigh, candidates, printed, design == null ? "" : GoldenSets.level(design), scanned - start,
                        signalled - scanned, bytes);
                // a candidate is only ever a mark of the register that the scan did not report
                assertThat(register.marks()).containsAll(result.all());
                assertThat(result.all()).noneMatch(reported::contains);
                results.add(result);
            }
        }
        return results;
    }

    private Set<String> marksOf(TrademarkResult result) {
        Set<String> found = new TreeSet<>();
        result.findings().forEach(finding -> found.add(normalizer.normalizeMark(finding.evidence().matchedMark())));
        return found;
    }

    /** Each signal looks only for the marks of the register, so the work of one listing is bounded by its length and the register. */
    private Map<Signal, Set<String>> candidates(Register register, GoldenSets.Row row, Set<String> reported) {
        Map<Signal, Set<String>> found = new EnumMap<>(Signal.class);
        for (Signal signal : Signal.values()) {
            found.put(signal, new TreeSet<>());
        }
        for (String text : row.texts()) {
            List<String> tokens = normalizer.tokenTexts(text);
            for (int from = 0; from < tokens.size(); from++) {
                boolean letterByLetter = true; // "A D I D A S" is six words of one letter
                for (int to = from + 1; to <= tokens.size(); to++) {
                    letterByLetter &= tokens.get(to - 1).length() == 1;
                    if (to - from > MAX_WINDOW && (!letterByLetter || to - from > register.longest())) {
                        break;
                    }
                    String spaced = String.join(" ", tokens.subList(from, to));
                    String mark = register.squashed().get(squash(spaced));
                    if (mark != null && !mark.equals(spaced)) {
                        found.get(Signal.SPACING).add(mark);
                    }
                    for (String read : List.of(digitsAsLetters(spaced, 'l'), digitsAsLetters(spaced, 'i'))) {
                        if (!read.equals(spaced) && register.marks().contains(read)) {
                            found.get(Signal.DIGIT_LETTER).add(read);
                        }
                    }
                }
            }
            for (String mark : register.marks()) {
                String[] parts = mark.split(" ");
                if (parts.length > 1) {
                    PhraseMatcher.find(tokens, new PhraseMatcher.MarkPhrase(List.of(parts), Set.of()))
                            .filter(match -> match.type() == PhraseMatcher.Type.WORD_ORDER_VARIANT)
                            .ifPresent(match -> found.get(Signal.WORD_ORDER).add(mark));
                    continue;
                }
                for (String token : tokens) {
                    if (token.equals(mark)) {
                        continue;
                    }
                    if (mark.length() >= SoundAlikeMatcher.MIN_MARK_LENGTH && soundAlike.isSoundAlike(token, mark)) {
                        found.get(Signal.PHONETIC).add(mark);
                    }
                    if (mark.length() >= 5 && token.length() >= 4 && !words.isCommonWord(token) && Similarity.osaDistance(token, mark) == 1) {
                        found.get(Signal.ONE_EDIT).add(mark);
                    }
                }
            }
        }
        found.values().forEach(set -> set.removeAll(reported));
        return found;
    }

    /** Digits that stand for letters, only in words that hold a letter too: "z0lven", not "100". */
    private static String digitsAsLetters(String spaced, char one) {
        StringBuilder read = new StringBuilder();
        for (String token : spaced.split(" ")) {
            boolean letters = token.chars().anyMatch(Character::isLetter);
            String mapped = letters ? token.replace('0', 'o').replace('1', one).replace('3', 'e').replace('4', 'a')
                    .replace('5', 's').replace('7', 't') : token;
            read.append(read.isEmpty() ? "" : " ").append(mapped);
        }
        return read.toString();
    }

    private static String squash(String mark) {
        return mark.replace(" ", "");
    }

    private static boolean holds(Set<String> found, String mark) {
        return !mark.isEmpty() && found.stream().anyMatch(candidate -> squash(candidate).equals(squash(mark)));
    }

    /** Per signal: what a reviewer would gain and what it would cost. A held-out set names no mark, so nothing can be counted as recovered there. */
    private Map<String, Object> measure(List<Result> results, boolean marksNamed) {
        List<Result> high = results.stream().filter(result -> result.row().expected().equals(GoldenSets.NOW)).toList();
        List<Result> missed = high.stream().filter(result -> !result.level().equals(GoldenSets.NOW)).toList();
        List<Result> missedReview = results.stream()
                .filter(result -> result.row().expected().equals(GoldenSets.WATCH) && result.level().equals(GoldenSets.OK)).toList();
        List<Result> fine = results.stream().filter(result -> result.row().expected().equals(GoldenSets.OK)).toList();
        Map<String, Object> measured = new LinkedHashMap<>();
        measured.put("rows", results.size());
        measured.put("labelledHigh", high.size());
        measured.put("highFoundByScan", high.size() - missed.size());
        if (marksNamed) {
            // rows that are HIGH for some other word than the labelled mark: they count as found, and no signal looks at them
            Map<String, Long> other = new TreeMap<>();
            high.stream().filter(result -> result.level().equals(GoldenSets.NOW) && !result.labelled().isEmpty()
                            && !holds(result.reportedHigh(), result.labelled()))
                    .forEach(result -> other.merge(String.join(" + ", result.reportedHigh()), 1L, Long::sum));
            measured.put("highFoundOnlyThroughAnotherMark", other);
        }
        measured.put("labelledReviewScannedOk", missedReview.size());
        measured.put("labelledOk", fine.size());
        measured.put("labelledOkScannedHigh", fine.stream().filter(result -> result.level().equals(GoldenSets.NOW)).count());
        measured.put("missedHighWithPrintedText", missed.stream().filter(result -> !result.row().imageText().isBlank()).count());
        measured.put("ofThoseHighInThePrintedScan", missed.stream().filter(result -> result.printedLevel().equals(GoldenSets.NOW)).count());
        Map<String, Function<Result, Set<String>>> sources = new LinkedHashMap<>();
        for (Signal signal : Signal.values()) {
            sources.put(signal.name(), result -> result.candidates().get(signal));
        }
        sources.put("ALL_TEXT_SIGNALS", Result::all);
        sources.put("PRINTED_TEXT", Result::printed);
        sources.forEach((name, of) -> {
            Map<String, Long> gain = new TreeMap<>();
            gain.put("candidates", results.stream().mapToLong(result -> of.apply(result).size()).sum());
            gain.put("missedHighWithCandidate", missed.stream().filter(result -> !of.apply(result).isEmpty()).count());
            gain.put("okRowsWithCandidate", fine.stream().filter(result -> !of.apply(result).isEmpty()).count());
            if (marksNamed) {
                gain.put("candidatesNamingTheLabelledMark", results.stream()
                        .mapToLong(result -> of.apply(result).stream().filter(mark -> holds(Set.of(mark), result.labelled())).count()).sum());
                gain.put("missedHighRecovered", missed.stream().filter(result -> holds(of.apply(result), result.labelled())).count());
                gain.put("missedReviewRecovered", missedReview.stream().filter(result -> holds(of.apply(result), result.labelled())).count());
            }
            measured.put(name, gain);
        });
        measured.put("microsPerListing", new TreeMap<>(Map.of("scanP50", percentile(results, Result::scanNanos, 0.50),
                "scanP95", percentile(results, Result::scanNanos, 0.95), "signalsP50", percentile(results, Result::signalNanos, 0.50),
                "signalsP95", percentile(results, Result::signalNanos, 0.95))));
        measured.put("kiloBytesAllocatedPerListing", new TreeMap<>(Map.of("signalsP50", percentile(results, Result::signalBytes, 0.50),
                "signalsP95", percentile(results, Result::signalBytes, 0.95))));
        return measured;
    }

    /** In thousands: nanoseconds become microseconds and bytes become kilobytes. */
    private static long percentile(List<Result> results, Function<Result, Long> value, double share) {
        List<Long> sorted = new ArrayList<>(results.stream().map(value).toList());
        Collections.sort(sorted);
        return sorted.get((int) Math.ceil(sorted.size() * share) - 1) / 1_000;
    }

    private Map<String, Object> cohorts(Register register, List<Result> results) {
        Map<Cohort, List<String>> ids = new EnumMap<>(Cohort.class);
        Map<String, String> caseTypes = new HashMap<>();
        results.stream().filter(result -> result.row().expected().equals(GoldenSets.NOW) && !result.level().equals(GoldenSets.NOW))
                .forEach(result -> {
                    ids.computeIfAbsent(cohort(register, result), key -> new ArrayList<>()).add(result.row().id());
                    caseTypes.put(result.row().id(), result.row().caseType());
                });
        Map<String, Object> cohorts = new LinkedHashMap<>();
        ids.forEach((cohort, of) -> cohorts.put(cohort.name(),
                Map.of("rows", of.size(), "labelUncertain", of.stream().filter(uncertain::contains).count(), "labelConfidence",
                        of.stream().collect(Collectors.groupingBy(id -> confidence.getOrDefault(id, "not given"), TreeMap::new,
                                Collectors.counting())), "caseType",
                        of.stream().collect(Collectors.groupingBy(caseTypes::get, TreeMap::new, Collectors.counting())), "ids", of)));
        return cohorts;
    }

    private Cohort cohort(Register register, Result result) {
        String mark = result.labelled();
        if (mark.isEmpty()) {
            return Cohort.NO_MARK_NAMED;
        }
        if (holds(result.reported(), mark)) {
            return Cohort.REPORTED_AT_A_LOWER_LEVEL;
        }
        if (!register.squashed().containsKey(squash(mark))) {
            // the hard set writes a misspelling and not the mark it stands for, so the register cannot be asked about it
            return result.row().caseType().contains("evasion") && !misspelt.containsKey(result.row().id())
                    ? Cohort.MARK_NOT_RECORDED : Cohort.NOT_IN_REGISTER;
        }
        String written = result.row().markText();
        if (result.row().location().equals("image_text")
                || !written(result.row().texts(), written) && written(List.of(result.row().imageText()), written)) {
            return Cohort.ONLY_IN_PRINTED_TEXT;
        }
        if (register.marks().contains(mark) && written(result.row().texts(), mark)) {
            return Cohort.WRITTEN_AS_THE_MARK;
        }
        if (holds(result.candidates().get(Signal.SPACING), mark) || holds(result.candidates().get(Signal.DIGIT_LETTER), mark)) {
            return Cohort.SPACING_OR_DIGITS;
        }
        if (holds(result.candidates().get(Signal.PHONETIC), mark) || holds(result.candidates().get(Signal.ONE_EDIT), mark)) {
            return Cohort.SPELLING_OR_SOUND;
        }
        return holds(result.candidates().get(Signal.WORD_ORDER), mark) ? Cohort.WORD_ORDER : Cohort.NO_SIGNAL_FINDS_IT;
    }

    private boolean written(List<String> texts, String mark) {
        String phrase = " " + normalizer.normalizeMark(mark) + " ";
        return texts.stream().anyMatch(text -> (" " + String.join(" ", normalizer.tokenTexts(text)) + " ").contains(phrase));
    }

    private JsonNode node(String line) {
        try {
            return json.readTree(line);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a labelled set holds a line that is not JSON", e);
        }
    }
}
