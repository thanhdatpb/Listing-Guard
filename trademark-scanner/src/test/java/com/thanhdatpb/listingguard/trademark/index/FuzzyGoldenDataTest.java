package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.TestRulesets;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.match.CommonWordFilter;
import com.thanhdatpb.listingguard.trademark.match.SoundAlikeMatcher;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Data-driven gate over {@code fuzzy-tests.v1.1.jsonl} (360 rows, ADR-095 Step 3).
 *
 * <p>Scope of this layer: RETRIEVAL. The index must find, for every row the reference flags
 * ({@code should_flag=true}, 149 rows), the candidate mark from the row's raw listing text through
 * token windows: position-aligned windows of the text where each text token retrieves the
 * corresponding mark token by exact match, plural strip, fuzzy match within the length-adaptive
 * Damerau-Levenshtein budget of the index, or the Step 4 sound-alike gate when the token is not a
 * common English word. The dictionary-word gate on its own, the Jaro-Winkler floor and the step-6
 * context levels belong to the later scoring steps and are NOT asserted here.
 *
 * <p>{@code fuzzy-known-gaps.jsonl} holds the flagged rows this index cannot retrieve today (for
 * example rows the python reference v1.1 catches only through its Jaro-Winkler 0.80 floor, which the
 * Java index does not implement). It may only shrink: a gap row that starts retrieving fails the
 * test, and so does a flagged-row miss that is not in the file. CI checks both gap files against
 * origin/main ({@code KnownGapsShrinkTest}).
 */
class FuzzyGoldenDataTest {

    private static final String TESTS_FILE =
            "matching/fuzzy-trademark-tests.v1.2/fuzzy-v1.2/fuzzy-tests.v1.1.jsonl";
    private static final String GAPS_FILE = "matching/fuzzy-known-gaps.jsonl";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TrademarkRuleset RULESET = TestRulesets.shipped();
    private static final TextNormalizer NORMALIZER = new TextNormalizer(RULESET.normalization());
    private static final CommonWordFilter COMMON_WORDS = CommonWordFilter.shipped();
    private static final SoundAlikeMatcher SOUND_ALIKE = new SoundAlikeMatcher(COMMON_WORDS);
    /** Span-aligned retrieval on flagged rows before the Step 4 signals; the gate only lets it grow. */
    private static final int SPAN_ALIGNED_BEFORE_SIGNALS = 142;

    private static FuzzyTrademarkIndex INDEX;
    private static List<String> MARKS;                 // normalized token lists, one per distinct mark
    private static Map<String, Integer> TOKEN_TO_ID;   // normalized token -> key id
    private static List<JsonNode> ROWS;
    private static Map<String, JsonNode> GAPS;        // gap id -> gap row

    @BeforeAll
    static void setUp() throws IOException {
        ROWS = readJsonl(TESTS_FILE);
        assertThat(ROWS).hasSize(360);

        // one record per distinct candidate mark, in first-seen order
        Map<String, Integer> markToRecord = new LinkedHashMap<>();
        MARKS = new ArrayList<>();
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        for (JsonNode row : ROWS) {
            String mark = row.path("candidate_mark").asText();
            if (!markToRecord.containsKey(mark)) {
                List<String> tokens = NORMALIZER.tokenTexts(mark);
                markToRecord.put(mark, MARKS.size());
                MARKS.add(String.join(" ", tokens));
                builder.addMark(MARKS.size() - 1, tokens);
            }
        }
        INDEX = builder.build(1);

        TOKEN_TO_ID = new HashMap<>();
        for (int keyId = 0; keyId < INDEX.numTokens(); keyId++) {
            TOKEN_TO_ID.putIfAbsent(INDEX.keyArena().getKey(keyId), keyId);
        }

        GAPS = new LinkedHashMap<>();
        for (JsonNode gap : readJsonl(GAPS_FILE)) {
            GAPS.put(gap.path("id").asText(), gap);
        }
        // every gap id must exist in the dataset and must reference a flagged row
        for (Map.Entry<String, JsonNode> e : GAPS.entrySet()) {
            int rowNo = rowNumber(e.getKey());
            JsonNode row = ROWS.get(rowNo - 1);
            if (!row.path("should_flag").asBoolean()) {
                fail("fuzzy-known-gaps.jsonl id " + e.getKey() + " is not a should_flag=true row");
            }
            assertThat(row.path("candidate_mark").asText())
                    .as("gap id %s names another mark", e.getKey())
                    .isEqualTo(e.getValue().path("candidate_mark").asText());
        }
    }

    @Test
    void retrievalOverFuzzyDataset() {
        int total = ROWS.size();
        int flaggedTotal = 0;
        int retrieved = 0;
        int knownGapMiss = 0;
        int unexpectedMiss = 0;
        int unflagged = 0;
        int unflaggedRetrievedAnyway = 0;
        int spanAlignedRetrieved = 0;
        List<String> unexpectedMisses = new ArrayList<>();
        List<String> shrinkViolations = new ArrayList<>();

        for (int rowNo = 1; rowNo <= total; rowNo++) {
            JsonNode row = ROWS.get(rowNo - 1);
            String id = idOf(rowNo);
            String text = row.hasNonNull("raw_input") ? row.path("raw_input").asText() : row.path("input").asText();
            String mark = row.path("candidate_mark").asText();
            boolean hits = markRetrieved(text, mark);

            if (row.path("should_flag").asBoolean()) {
                flaggedTotal++;
                if (spanAlignedWindowRetrieved(text, mark)) {
                    spanAlignedRetrieved++;
                }
                if (hits) {
                    retrieved++;
                    if (GAPS.containsKey(id)) {
                        shrinkViolations.add(id + " (now retrieves; remove it from fuzzy-known-gaps.jsonl)");
                    }
                } else if (GAPS.containsKey(id)) {
                    knownGapMiss++;
                } else {
                    unexpectedMiss++;
                    unexpectedMisses.add(id + " [" + mark + "] text=" + text);
                }
            } else {
                unflagged++;
                if (hits) {
                    unflaggedRetrievedAnyway++;
                }
            }
        }

        System.out.println("=== FUZZY DATA-DRIVEN REPORT (fuzzy-tests.v1.1.jsonl) ===");
        System.out.printf("Flagged retrieved: %d/%d%n", retrieved, flaggedTotal);
        System.out.printf("  known gaps: %d, unexpected misses: %d%n", knownGapMiss, unexpectedMiss);
        System.out.printf("Span-aligned window retrieval on flagged rows: %d/%d%n", spanAlignedRetrieved, flaggedTotal);
        System.out.printf("Rows: total %d, flagged %d, unflagged %d (retrieved anyway: %d)%n",
                total, flaggedTotal, unflagged, unflaggedRetrievedAnyway);
        System.out.printf("Distinct marks indexed: %d, tokens: %d, keys: %d%n",
                MARKS.size(), INDEX.numTokens(), INDEX.numKeys());

        assertThat(spanAlignedRetrieved)
                .as("span-aligned retrieval on flagged rows: %d before the Step 4 signals, must grow",
                        SPAN_ALIGNED_BEFORE_SIGNALS)
                .isGreaterThan(SPAN_ALIGNED_BEFORE_SIGNALS);

        if (!shrinkViolations.isEmpty()) {
            fail("fuzzy-known-gaps.jsonl must only shrink - these ids retrieve now: " + String.join("; ", shrinkViolations));
        }
        if (!unexpectedMisses.isEmpty()) {
            fail(unexpectedMisses.size() + " flagged rows are not retrieved and are not in fuzzy-known-gaps.jsonl: "
                    + String.join("; ", unexpectedMisses));
        }
    }

    // retrieval -----------------------------------------------------------

    /**
     * The mark is retrieved from the text when ANY of its tokens is reachable from ANY text token -
     * this is the recall side of the index; the phrase-only decision (W1), the dictionary-word gate
     * and the context levels belong to the scoring steps. The v1.1 reference behaves the same way:
     * "orchid lover gift" returns the Orchid Maison match on the lone "orchid".
     */
    private boolean markRetrieved(String text, String candidateMark) {
        List<String> tokens = NORMALIZER.tokenTexts(text);
        List<String> markTokens = NORMALIZER.tokenTexts(candidateMark);
        Integer recordId = markRecordId(candidateMark);
        if (recordId == null || markTokens.isEmpty() || tokens.isEmpty()) {
            return false;
        }
        for (String markToken : markTokens) {
            Integer markTokenId = TOKEN_TO_ID.get(markToken);
            for (String queryToken : tokens) {
                if (tokenRetrieves(queryToken, markToken, recordId, markTokenId)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Informational: a position-aligned window of the text in which every token retrieves the mark
     * token at the same position (the full multi-word window of the reference). The window is the whole
     * mark phrase (W1); the signals are exact, plural strip, fuzzy and sound-alike, with the common-word
     * filter on the fuzzy/sound-alike branches only.
     */
    private boolean spanAlignedWindowRetrieved(String text, String candidateMark) {
        List<String> tokens = NORMALIZER.tokenTexts(text);
        List<String> markTokens = NORMALIZER.tokenTexts(candidateMark);
        Integer recordId = markRecordId(candidateMark);
        if (recordId == null || markTokens.isEmpty() || tokens.size() < markTokens.size()) {
            return false;
        }
        int width = markTokens.size();
        int markLength = markTokens.stream().mapToInt(String::length).sum();
        for (int start = 0; start + width <= tokens.size(); start++) {
            boolean all = true;
            for (int j = 0; j < width && all; j++) {
                if (!signalRetrieves(tokens.get(start + j), markTokens.get(j), markLength, recordId,
                        TOKEN_TO_ID.get(markTokens.get(j)))) {
                    all = false;
                }
            }
            if (all) {
                return true;
            }
        }
        return false;
    }

    /**
     * The signal path of a span-aligned window. Exact and plural retrieval is never filtered; the
     * common-word filter applies only to the fuzzy and sound-alike branches (common-word-filter.v1.md
     * rule 4). Sound-alike adds the phonetic evasions the index's Damerau-Levenshtein budget cannot reach.
     */
    private boolean signalRetrieves(String queryToken, String markToken, int markLength, int recordId,
            Integer markTokenId) {
        if (containsRecord(INDEX.exactLookup(queryToken), recordId)) {
            return true;
        }
        if (!queryToken.equals(markToken)) {
            for (String base : pluralStripCandidates(queryToken)) {
                if (!base.equals(queryToken) && containsRecord(INDEX.exactLookup(base), recordId)) {
                    return true;
                }
            }
        }
        if (COMMON_WORDS.isCommonWord(queryToken)) {
            return false;
        }
        if (markTokenId != null && INDEX.fuzzyTokenLookup(queryToken).contains(markTokenId)) {
            return true;
        }
        return SOUND_ALIKE.isSoundAlike(queryToken, markToken, markLength);
    }

    private boolean tokenRetrieves(String queryToken, String markToken, int recordId, Integer markTokenId) {
        // exact (the record is posted under its token keys)
        if (containsRecord(INDEX.exactLookup(queryToken), recordId)) {
            return true;
        }
        // plural strips: accepted only when the base is the mark token being compared (reference v1.1)
        if (!queryToken.equals(markToken)) {
            for (String base : pluralStripCandidates(queryToken)) {
                if (!base.equals(queryToken) && containsRecord(INDEX.exactLookup(base), recordId)) {
                    return true;
                }
            }
        }
        // fuzzy within the length-adaptive Damerau-Levenshtein budget
        return markTokenId != null && INDEX.fuzzyTokenLookup(queryToken).contains(markTokenId);
    }

    /**
     * Plural/possessive strip candidates of a token (reference v1.1: -ies -> -y, -es -> base,
     * -s -> base; possessives arrive apostrophe-free from the normalizer).
     */
    private static List<String> pluralStripCandidates(String token) {
        List<String> candidates = new ArrayList<>(3);
        if (token.endsWith("ies") && token.length() >= 4) {
            candidates.add(token.substring(0, token.length() - 3) + "y");
        }
        if (token.endsWith("es") && token.length() >= 3) {
            candidates.add(token.substring(0, token.length() - 2));
        }
        if (token.endsWith("s") && token.length() >= 2) {
            candidates.add(token.substring(0, token.length() - 1));
        }
        return candidates;
    }

    private static boolean containsRecord(int[] recordIds, int recordId) {
        for (int id : recordIds) {
            if (id == recordId) {
                return true;
            }
        }
        return false;
    }

    private static Integer markRecordId(String candidateMark) {
        for (int i = 0; i < MARKS.size(); i++) {
            if (MARKS.get(i).equals(String.join(" ", NORMALIZER.tokenTexts(candidateMark)))) {
                return i;
            }
        }
        return null;
    }

    // helpers -----------------------------------------------------------

    private static String idOf(int rowNumber) {
        return String.format("FT-%03d", rowNumber);
    }

    private static int rowNumber(String id) {
        if (!id.startsWith("FT-") || id.length() != 6) {
            fail("gap id must have the form FT-<row number 001..360>: " + id);
        }
        try {
            int rowNo = Integer.parseInt(id.substring(3));
            if (rowNo < 1 || rowNo > ROWS.size()) {
                fail("gap id " + id + " is out of range");
            }
            return rowNo;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad gap id " + id);
        }
    }

    private static List<JsonNode> readJsonl(String path) {
        try {
            List<JsonNode> rows = new ArrayList<>();
            for (String line : TestRulesets.text(path).lines().filter(l -> !l.isBlank()).toList()) {
                rows.add(JSON.readTree(line));
            }
            return rows;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
