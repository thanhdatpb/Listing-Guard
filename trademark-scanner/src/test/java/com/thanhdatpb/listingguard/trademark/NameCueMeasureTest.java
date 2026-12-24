package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.trademark.GoldenSets.Pair;
import com.thanhdatpb.listingguard.trademark.GoldenSets.Row;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.normalize.Token;
import com.thanhdatpb.listingguard.trademark.rules.ScanContext;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames.Group;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The measurement of ADR-129: {@code trademark-risk-2026-12g} (before) against {@code trademark-risk-2026-12h} (after), with characters, teams and slogans apart. The
 * fields and the printed text of a row are also read as one listing, because that is what changed. The gate, on the open sets with every register: no row labelled
 * "Ổn" rises to "Cần sửa ngay", and at most two points of them rise to "Nên xem". The held-out sets are measured and hold nothing back. The report goes to
 * {@code target/name-cues-measure.md}.
 */
class NameCueMeasureTest {

    private static final double MOST_POINTS_TO_REVIEW = 2.0;
    private static final Map<String, Set<Group>> KINDS = new LinkedHashMap<>();

    static {
        KINDS.put("characters", EnumSet.of(Group.CHARACTER, Group.CHARACTER_ORDINARY_SENSE));
        KINDS.put("teams", EnumSet.of(Group.TEAM, Group.TEAM_NICKNAME));
        KINDS.put("slogans, products, fan names, catchphrases", Group.OF_PHRASES);
    }

    @Test
    void measureAndHoldTheGate() throws IOException {
        LevelComparison comparison = new LevelComparison(PhraseListTest.SHIPPED, NameCueTest.SHIPPED, true);
        comparison.write(Path.of("target", "name-cues-measure.md"), kinds() + besideEveryCue() + "\n## Levels\n");

        assertThat(comparison.blocks()).filteredOn(LevelComparison.Block::open).isNotEmpty().allSatisfy(block -> {
            assertThat(block.risen(GoldenSets.OK, GoldenSets.NOW)).as(block.name()).isZero();
            assertThat(block.risen(GoldenSets.OK, GoldenSets.WATCH)).as(block.name()).isLessThanOrEqualTo(MOST_POINTS_TO_REVIEW);
        });
        assertThat(comparison.blocks()).filteredOn(LevelComparison.Block::open).filteredOn(LevelComparison.Block::falls).extracting(LevelComparison.Block::name).isEmpty();
    }

    /** The names of one ruleset alone, whatever a register finds at the same place. */
    private record Names(TrademarkRuleset ruleset, FamousNames names, TextNormalizer normalizer) {

        static Names of(String resource) {
            TrademarkRuleset ruleset = GoldenSets.ruleset(resource);
            return new Names(ruleset, new FamousNames(ruleset.famousName(), ruleset.normalization()), new TextNormalizer(ruleset.normalization()));
        }

        private List<List<String>> tokens(TrademarkCheckInput input) {
            return ScanContext.create(ruleset, new InMemoryTrademarkCatalog("empty", List.of()), normalizer, CanonicalInput.of(input)).fields().stream()
                    .map(field -> field.tokens().stream().map(Token::text).toList()).toList();
        }

        /** The highest level of a name of the kind, in the fields or in the printed text, each with the other beside it when the row has both. */
        String level(Row row, boolean printed, Set<Group> kind) {
            List<List<String>> fields = tokens(row.listing());
            List<List<String>> text = row.imageText().isBlank() ? List.of() : tokens(row.printed());
            // what 12g reads beside the fields is nothing
            List<List<String>> beside = printed ? fields : ruleset.famousName().allTexts() ? text : List.of();
            List<String> levels = names.find(printed ? text : fields, () -> beside).stream().filter(match -> kind.contains(match.group()))
                    .map(match -> ruleset.famousName().of(match.group()).risk() == RiskLevel.HIGH ? GoldenSets.NOW : GoldenSets.WATCH).toList();
            return levels.contains(GoldenSets.NOW) ? GoldenSets.NOW : levels.isEmpty() ? GoldenSets.OK : GoldenSets.WATCH;
        }
    }

    private static String kinds() {
        Names before = Names.of(PhraseListTest.SHIPPED);
        Names after = Names.of(NameCueTest.SHIPPED);
        List<String> files = new ArrayList<>(GoldenSets.OPEN);
        files.addAll(GoldenSets.HELD_OUT);
        StringBuilder report = new StringBuilder("\n## By kind of name, no register\n");
        KINDS.forEach((kind, groups) -> {
            report.append("\n### ").append(kind).append("\n\n").append(GoldenSets.TABLE_HEAD);
            for (String file : files) {
                List<Row> rows = GoldenSets.read(file);
                GoldenSets.table(report, file, "fields", pairs(rows, before, after, false, groups));
                List<Row> printed = rows.stream().filter(row -> !row.imageText().isBlank()).toList();
                if (!printed.isEmpty()) {
                    GoldenSets.table(report, file, "printed", pairs(printed, before, after, true, groups));
                }
            }
        });
        return report.toString();
    }

    /**
     * The open rows labelled "Ổn" hold no cue at all, so they are also read beside every cue there is: the most a name in them can rise when the rest of the listing
     * names the owner, the franchise, the league, the sport or the city. Measured, not gated: that a name is found then is what ADR-129 wants. The older version is
     * asked the same with the cues in one more bullet point, because it read them in the other fields already.
     */
    private static String besideEveryCue() {
        TrademarkScanner scanner = new TrademarkScanner(GoldenSets.ruleset(NameCueTest.SHIPPED), new InMemoryTrademarkCatalog("empty", List.of()));
        StringBuilder lists = new StringBuilder();
        for (String list : List.of("characters.v2.json", "us-sports-teams.v1.json", "slogans-and-nicknames.v2.json")) {
            texts(NameCueTest.json(list), lists);
        }
        lists.append("nfl nba mlb nhl mls wnba nwsl football basketball baseball hockey soccer");
        SortedSet<String> every = scanner.cuesIn(lists.toString());
        List<Row> rows = GoldenSets.OPEN.stream().flatMap(file -> GoldenSets.read(file).stream()).filter(row -> row.expected().equals(GoldenSets.OK)).toList();
        long withCue = rows.stream().filter(row -> !scanner.cuesIn(String.join(" . ", row.texts()) + " . " + row.imageText()).isEmpty()).count();
        TrademarkScanner older = new TrademarkScanner(GoldenSets.ruleset(PhraseListTest.SHIPPED), new InMemoryTrademarkCatalog("empty", List.of()));
        String bullet = String.join(". ", every);
        StringBuilder moved = new StringBuilder();
        int risen = 0;
        int before = 0;
        for (Row row : rows) {
            List<String> bullets = new ArrayList<>(row.bullets());
            bullets.add(bullet);
            TrademarkCheckInput longer = new TrademarkCheckInput(row.title(), List.of(), bullets, row.description(), row.brand(), null, row.searchTerms(), null);
            before += older.scan(longer).findings().stream().anyMatch(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME) && finding.risk() == RiskLevel.HIGH
                    && !finding.evidence().field().equals("bullet_points[" + row.bullets().size() + "]")) ? 1 : 0;
            String alone = GoldenSets.level(scanner.scan(row.listing()));
            TrademarkResult beside = scanner.scan(row.listing(), Watchlist.EMPTY, null, every);
            if (GoldenSets.lower(alone, GoldenSets.level(beside))) {
                risen++;
                moved.append("| ").append(row.id()).append(" | ").append(GoldenSets.level(beside)).append(" | ")
                        .append(beside.findings().stream().map(finding -> finding.evidence().matchedMark() + " (" + finding.risk() + ")").distinct().collect(Collectors.joining(", ")))
                        .append(" |\n");
            }
        }
        return "\n## Rows labelled \"Ổn\" beside every cue there is, no register\n\n" + rows.size() + " rows of the open sets, " + withCue + " of them hold a cue. Beside all "
                + every.size() + " cues of the lists " + risen + " rows rise. With 12g and the same cues in one more bullet point, " + before
                + " rows have a name to fix outside it.\n" + (risen == 0 ? "" : "\n| Record | After | Names |\n| --- | --- | --- |\n" + moved);
    }

    private static void texts(JsonNode node, StringBuilder out) {
        if (node.isTextual()) {
            out.append(node.asText()).append(" . ");
        }
        node.forEach(child -> texts(child, out));
    }

    private static List<Pair> pairs(List<Row> rows, Names before, Names after, boolean printed, Set<Group> kind) {
        return rows.parallelStream().map(row -> new Pair(row, before.level(row, printed, kind), after.level(row, printed, kind))).toList();
    }
}
