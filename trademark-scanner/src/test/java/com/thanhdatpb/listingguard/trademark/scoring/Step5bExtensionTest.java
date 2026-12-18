package com.thanhdatpb.listingguard.trademark.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.TestRulesets;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntityLookup;
import com.thanhdatpb.listingguard.trademark.catalog.KnownEnforcerLookup;
import com.thanhdatpb.listingguard.trademark.catalog.MarkRegister;
import com.thanhdatpb.listingguard.trademark.catalog.SongLyricEntry;
import com.thanhdatpb.listingguard.trademark.catalog.SongLyricLookup;
import com.thanhdatpb.listingguard.trademark.catalog.SongTitleListLoader;
import com.thanhdatpb.listingguard.trademark.index.FuzzyTrademarkIndex;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class Step5bExtensionTest {

    private static final LocalDate DATA_DATE = LocalDate.of(2026, 12, 14);

    private final TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());

    @Test
    void w1RequiresTheWholeMultiWordPhrase() {
        TrademarkRecord record = record(1, "Blue Harbor Tools", List.of(25), "LIVE", false);
        Step5Scorer scorer = scorer(List.of(record), FamousEntityLookup.EMPTY);

        assertThat(scorer.score("I love this shirt", "tshirt")).isEmpty();
        Step5Finding finding = finding(scorer, "blue harbor tools poster", "poster");
        assertThat(finding.matchType()).isEqualTo(MatchType.PHRASE);
    }

    @Test
    void w2LowersAnExactCommonWordToOkWithANote() {
        TrademarkRecord record = record(2, "Love", List.of(25), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(record), FamousEntityLookup.EMPTY),
                "love poster", "poster");

        assertThat(finding.level()).isEqualTo("Ổn");
        assertThat(finding.needsLookup()).isFalse();
        assertThat(finding.reason()).contains("Từ thông dụng");
    }

    @Test
    void explicitOwnerCueOverridesCommonWordDowngrade() {
        TrademarkRecord record = record(301, "Cedar", List.of(), "", false);
        Step5Scorer scorer = scorer(List.of(record), FamousEntityLookup.EMPTY);
        assertThat(finding(scorer, "genuine cedar logo hoodie", "hoodie").level())
                .isEqualTo("Cần sửa ngay");
        assertThat(finding(scorer, "cedar tree sketch hoodie", "hoodie").level())
                .isEqualTo("Ổn");
    }

    @Test
    void distinctiveScreeningNameRequiresKnownProduct() {
        TrademarkRecord record = record(302, "Velmora", List.of(), "", false);
        Step5bExtension extension = new Step5bExtension(normalizer, List.of(record), Step5bExtension.AS_OF,
                KnownEnforcerLookup.EMPTY, FamousEntityLookup.EMPTY, SongLyricLookup.EMPTY,
                new FamousScreeningMarks(List.of("Velmora")));
        Step5Scorer scorer = scorer(List.of(record), FamousEntityLookup.EMPTY, List.of(extension));
        assertThat(finding(scorer, "Velmora logo hoodie", "hoodie").level())
                .isEqualTo("Cần sửa ngay");
        assertThat(finding(scorer, "Velmora sample", "unknown product").level())
                .isEqualTo("Ổn");
    }

    @Test
    void standaloneInventedScreeningNameOnPodProductEscalates() {
        TrademarkRecord record = record(304, "Solvanta", List.of(), "", false);
        Step5bExtension extension = new Step5bExtension(normalizer, List.of(record), Step5bExtension.AS_OF,
                KnownEnforcerLookup.EMPTY, FamousEntityLookup.EMPTY, SongLyricLookup.EMPTY,
                new FamousScreeningMarks(List.of("Solvanta")));
        Step5Scorer scorer = scorer(List.of(record), FamousEntityLookup.EMPTY, List.of(extension));
        assertThat(finding(scorer, "Solvanta ceramic mug", "mug").level())
                .isEqualTo("Cần sửa ngay");
    }

    @Test
    void w3ClearsAScowlWordOnItsOrdinaryMeaning() {
        TrademarkRecord record = record(17, "Boss", List.of(25), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(record), FamousEntityLookup.EMPTY),
                "boss poster", "poster");

        assertThat(finding.level()).isEqualTo("Ổn");
        assertThat(finding.needsLookup()).isFalse();
        assertThat(finding.reason()).contains("Từ thông dụng");
    }

    @Test
    void w3DoesNotClearAKnownEnforcer() {
        TrademarkRecord record = record(18, "Boss", List.of(25), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(record), FamousEntityLookup.EMPTY,
                        (owner, mark) -> true),
                "boss poster", "poster");

        assertThat(finding.level()).isEqualTo("Nên xem");
        assertThat(finding.needsLookup()).isTrue();
    }

    @Test
    void w3RaisesARecentStandardCharacterClass25Phrase() {
        TrademarkRecord record = new TrademarkRecord(3, "Best Dad Ever", "SERIAL-3", "Owner", List.of(25),
                "", "LIVE", DATA_DATE, false, Set.of(), 0, DATA_DATE.minusMonths(1), MarkRegister.PRINCIPAL);

        Step5Finding finding = finding(scorer(List.of(record), FamousEntityLookup.EMPTY),
                "best dad ever poster", "poster");

        assertThat(finding.level()).isEqualTo("Cần sửa ngay");
        assertThat(finding.reason()).contains("dạng chữ chuẩn");
    }

    @Test
    void w4DoesNotCountOnlyADisclaimedPart() {
        TrademarkRecord record = new TrademarkRecord(4, "Blue Harbor", "SERIAL-4", "Owner", List.of(25),
                "", "LIVE", DATA_DATE, false, Set.of(1), null, null, MarkRegister.PRINCIPAL);
        Step5Scorer scorer = scorer(List.of(record), FamousEntityLookup.EMPTY);

        assertThat(scorer.score("harbor", "poster")).isEmpty();
        assertThat(scorer.score("blue harbor poster", "poster")).hasSize(1);
    }

    @Test
    void w5KeepsSupplementalExactPhraseAtReviewAndAddsItsNote() {
        TrademarkRecord record = new TrademarkRecord(5, "Narrow Phrase", "SERIAL-5", "Owner", List.of(25),
                "", "LIVE", DATA_DATE, false, Set.of(), null, null, MarkRegister.SUPPLEMENTAL);

        Step5Finding finding = finding(scorer(List.of(record), FamousEntityLookup.EMPTY),
                "narrow phrase poster", "poster");

        assertThat(finding.level()).isEqualTo("Nên xem");
        assertThat(finding.reason()).contains("Đăng ký phụ, phạm vi hẹp");
    }

    @Test
    void w6CrowdednessAddsOnlyANoteAndDoesNotChangeTheLevel() {
        TrademarkRecord target = record(6, "Zorvex", List.of(25), "LIVE", false);
        TrademarkRecord neighbour = record(7, "Zorvex Peak", List.of(25), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(target, neighbour), FamousEntityLookup.EMPTY),
                "zorvex poster", "poster");

        assertThat(finding.level()).isEqualTo("Nên xem");
        assertThat(finding.reason()).contains("2 nhãn hiệu đang sống trong nhóm 25");
    }

    @Test
    void w7UsesTheFamousFloorEvenWhenClassesDoNotOverlap() {
        TrademarkRecord record = record(8, "Famous Ember", List.of(1), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(record), lookupFor("Famous Ember")),
                "famous ember poster", "poster");

        assertThat(finding.goodsRelatedness()).isEqualTo(1.0);
        assertThat(finding.level()).isEqualTo("Cần sửa ngay");
        assertThat(finding.reason()).contains("nổi bật");
    }

    @Test
    void step6OrdinaryCueClearsAnOrdinaryUse() {
        TrademarkRecord record = record(9, "Apple", List.of(1), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(record), FamousEntityLookup.EMPTY),
                "apple orchard poster", "poster");

        assertThat(finding.level()).isEqualTo("Ổn");
        assertThat(finding.needsLookup()).isFalse();
        assertThat(finding.reason()).contains("nghĩa thường");
    }

    @Test
    void famousInApparelIsNeverClearedByAnOrdinaryCue() {
        TrademarkRecord record = record(10, "Champion", List.of(1), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(record), lookupFor("Champion")),
                "champion winner tshirt", "tshirt");

        assertThat(finding.level()).isEqualTo("Nên xem");
        assertThat(finding.needsLookup()).isTrue();
        assertThat(finding.reason()).contains("không bỏ qua");
    }

    @Test
    void step6OwnerCueEscalatesAFamousLexiconMark() {
        TrademarkRecord record = record(11, "Apple", List.of(1), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(record), FamousEntityLookup.EMPTY),
                "apple smartphone poster", "poster");

        assertThat(finding.level()).isEqualTo("Cần sửa ngay");
        assertThat(finding.needsLookup()).isFalse();
    }

    @Test
    void sportsNicknameAloneIsReview() {
        TrademarkRecord record = record(12, "Yankees", List.of(1), "LIVE", false);

        Step5Finding finding = finding(scorer(List.of(record), FamousEntityLookup.EMPTY),
                "yankees poster", "poster");

        assertThat(finding.level()).isEqualTo("Nên xem");
        assertThat(finding.needsLookup()).isTrue();
        assertThat(finding.reason()).contains("Tên đội");
    }

    @Test
    void sportsNicknameWithATeamCueEscalates() {
        TrademarkRecord record = record(13, "Yankees", List.of(1), "LIVE", false);

        Step5Scorer scorer = scorer(List.of(record), FamousEntityLookup.EMPTY);
        assertThat(scorer.overallLevel(scorer.score("yankees baseball poster", "poster")).vietnamese())
                .isEqualTo("Cần sửa ngay");
    }

    @Test
    void eventTermIsFoundWithoutACatalogRecord() {
        Step5Scorer scorer = scorer(List.of(), FamousEntityLookup.EMPTY);

        List<Step5Finding> findings = scorer.score("super bowl mug", "mug");

        assertThat(findings).hasSize(1);
        Step5Finding finding = findings.get(0);
        assertThat(finding.mark()).isEqualTo("Super Bowl");
        assertThat(finding.level()).isEqualTo("Cần sửa ngay");
        assertThat(finding.needsLookup()).isTrue();
        assertThat(finding.dataDate()).isEqualTo(Step5bExtension.AS_OF);
    }

    @Test
    void deadIsNoteOnlyAndNeverRaisesALevel() {
        TrademarkRecord record = record(14, "Dead Mark", List.of(25), "400", true);

        Step5Finding finding = finding(scorer(List.of(record), lookupFor("Dead Mark")),
                "dead mark tshirt", "tshirt");

        assertThat(finding.status()).isEqualTo("DEAD");
        assertThat(finding.noteOnly()).isTrue();
        assertThat(finding.level()).isEqualTo("Ổn");
        assertThat(finding.needsLookup()).isFalse();
        assertThat(finding.reason()).contains("DEAD", "không nâng mức");
    }

    @Test
    void famousFlagComesFromFamousEntityLookupNotTrademarkRecord() {
        TrademarkRecord falselyFlagged = record(15, "Lookup Brand", List.of(1), "LIVE", true);
        Step5Finding withoutLookup = finding(coreScorer(List.of(falselyFlagged), FamousEntityLookup.EMPTY),
                "lookup brand poster", "poster");
        assertThat(withoutLookup.goodsRelatedness()).isEqualTo(0.15);
        assertThat(withoutLookup.level()).isEqualTo("Ổn");

        TrademarkRecord sourceRecord = record(16, "Lookup Brand", List.of(1), "LIVE", false);
        Step5Finding withLookup = finding(coreScorer(List.of(sourceRecord), lookupFor("Lookup Brand")),
                "lookup brand poster", "poster");
        assertThat(withLookup.goodsRelatedness()).isEqualTo(1.0);
        assertThat(withLookup.level()).isEqualTo("Cần sửa ngay");
    }

    @Test
    void exactSnapshotBrandNeedsOwnershipAndLogoCueInOneField() {
        String normalized = normalizer.normalizeMark("Velmora Atelier");
        FamousEntity brand = new FamousEntity("Q-BRAND-TEST", "Velmora Atelier", normalized,
                List.of(), List.of(), FamousEntity.Kind.BRAND, "V87-test");
        FamousEntityLookup lookup = forms -> forms.contains(normalized)
                ? Map.of(normalized, List.of(brand)) : Map.of();
        Step5Scorer scorer = personScorer(lookup);

        assertThat(scorer.score("official Velmora Atelier logo mug", "mug"))
                .anySatisfy(finding -> assertThat(finding.level()).isEqualTo("Cần sửa ngay"));
        assertThat(scorer.score("Velmora Atelier logo mug", "mug")).isEmpty();
        assertThat(scorer.score("official Velmora Atelier mug", "mug")).isEmpty();
        assertThat(scorer.score("licensed Velmora Atelier brand mug", "mug"))
                .anySatisfy(finding -> assertThat(finding.level()).isEqualTo("Cần sửa ngay"));
    }

    @Test
    void celebrityNameWithLikenessCueIsFixNow() {
        FamousEntityLookup lookup = lookupForCelebrity("Jordan Rivers");
        Step5Scorer scorer = personScorer(lookup);

        List<Step5Finding> findings = scorer.score("jordan rivers signature artwork poster", "poster");

        assertThat(findings).hasSize(1);
        assertThat(findings.get(0).level()).isEqualTo("Cần sửa ngay");
        assertThat(findings.get(0).needsLookup()).isFalse();
    }

    @Test
    void commonPhraseCelebrityAliasNeedsAnotherCatalogMarkInField() {
        FamousEntityLookup lookup = lookupForCelebrity("The Garden");
        TrademarkRecord other = record(303, "Velmora", List.of(), "", false);
        Step5bExtension extension = new Step5bExtension(normalizer, List.of(other), Step5bExtension.AS_OF,
                KnownEnforcerLookup.EMPTY, lookup);
        Step5Scorer scorer = scorer(List.of(other), lookup, List.of(extension));
        assertThat(scorer.score("Hang it in the garden wall art", "poster"))
                .noneMatch(finding -> finding.serial().startsWith("PERSON:"));
        assertThat(scorer.score("Velmora The Garden graphic tee", "tshirt"))
                .anyMatch(finding -> finding.serial().startsWith("PERSON:"));
    }

    @Test
    void commonPhraseAliasWithSecondCatalogMarkEscalates() {
        FamousEntityLookup lookup = lookupForCelebrity("The Meadow");
        TrademarkRecord other = record(307, "Solvanta", List.of(), "", false);
        Step5bExtension extension = new Step5bExtension(normalizer, List.of(other), Step5bExtension.AS_OF,
                KnownEnforcerLookup.EMPTY, lookup);
        Step5Scorer scorer = scorer(List.of(other), lookup, List.of(extension));
        assertThat(scorer.score("Solvanta The Meadow hoodie", "hoodie").stream()
                .filter(finding -> finding.serial().startsWith("PERSON:"))
                .map(Step5Finding::level).toList()).containsExactly("Cần sửa ngay");
    }

    @Test
    void celebrityNameAloneIsReview() {
        FamousEntityLookup lookup = lookupForCelebrity("Jordan Rivers");
        Step5Scorer scorer = personScorer(lookup);

        List<Step5Finding> findings = scorer.score("jordan rivers coffee mug", "mug");

        assertThat(findings).hasSize(1);
        assertThat(findings.get(0).level()).isEqualTo("Nên xem");
        assertThat(findings.get(0).needsLookup()).isTrue();
    }

    @Test
    void ordinaryNameThatIsNotFamousStaysOk() {
        Step5Scorer scorer = personScorer(lookupForCelebrity("Jordan Rivers"));

        List<Step5Finding> findings = scorer.score("john smith coffee mug", "mug");

        assertThat(findings).isEmpty();
    }

    @Test
    void loadedSongTitleAloneIsReview() throws IOException {
        SongLyricLookup lookup = SongTitleListLoader.load(
                new StringReader(TestRulesets.text("matching/synthetic-song-titles.csv")), normalizer);
        Step5Scorer scorer = lyricScorer(lookup);

        String normalizedTitle = normalizer.normalizeMark("A Map, Unfolding");
        SongLyricEntry loaded = lookup.findByNormalizedForms(List.of(normalizedTitle)).get(normalizedTitle).get(0);
        assertThat(loaded.artist()).isEqualTo("The Quiet Comets");
        assertThat(loaded.source()).isEqualTo("synthetic-fixture-v1");
        assertThat(loaded.kind()).isEqualTo(SongLyricEntry.Kind.TITLE);

        List<Step5Finding> findings = scorer.score("a map unfolding coffee mug", "mug");

        assertThat(findings).hasSize(1);
        assertThat(findings.get(0).level()).isEqualTo("Nên xem");
        assertThat(findings.get(0).needsLookup()).isTrue();
    }

    @Test
    void verbatimLyricLineIsFixNow() {
        SongLyricLookup lookup = lyricLookupFor(
                new SongLyricEntry("Midnight Static", "The Lowlights", SongLyricEntry.Kind.LYRIC_LINE));
        Step5Scorer scorer = lyricScorer(lookup);

        List<Step5Finding> findings = scorer.score(
                "we are the midnight static burning bright tonight t-shirt", "t-shirt");

        assertThat(findings).hasSize(1);
        assertThat(findings.get(0).level()).isEqualTo("Cần sửa ngay");
        assertThat(findings.get(0).needsLookup()).isFalse();
    }

    private SongLyricLookup lyricLookupFor(SongLyricEntry entry) {
        String normalized = entry.kind() == SongLyricEntry.Kind.TITLE
                ? normalizer.normalizeMark("midnight static")
                : normalizer.normalizeMark("we are the midnight static burning bright tonight");
        Map<String, List<SongLyricEntry>> entities = Map.of(normalized, List.of(entry));
        return forms -> {
            Map<String, List<SongLyricEntry>> result = new LinkedHashMap<>();
            if (forms != null) {
                for (String form : forms) {
                    if (entities.containsKey(form)) {
                        result.put(form, entities.get(form));
                    }
                }
            }
            return result;
        };
    }

    private Step5Scorer lyricScorer(SongLyricLookup lyricLookup) {
        Step5bExtension extension = new Step5bExtension(normalizer, List.of(), Step5bExtension.AS_OF,
                KnownEnforcerLookup.EMPTY, FamousEntityLookup.EMPTY, lyricLookup);
        return scorer(List.of(), FamousEntityLookup.EMPTY, List.of(extension));
    }

    private Step5Finding finding(Step5Scorer scorer, String listing, String productType) {
        return scorer.score(listing, productType).stream()
                .filter(candidate -> candidate.recordId() > 0)
                .findFirst()
                .orElseThrow();
    }

    private Step5Scorer scorer(Collection<TrademarkRecord> records, FamousEntityLookup famousLookup) {
        return scorer(records, famousLookup, List.of(new Step5bExtension(normalizer, records)));
    }

    private Step5Scorer scorer(Collection<TrademarkRecord> records, FamousEntityLookup famousLookup,
                               KnownEnforcerLookup enforcerLookup) {
        return scorer(records, famousLookup,
                List.of(new Step5bExtension(normalizer, records, Step5bExtension.AS_OF, enforcerLookup)));
    }

    private Step5Scorer coreScorer(Collection<TrademarkRecord> records, FamousEntityLookup famousLookup) {
        return scorer(records, famousLookup, List.of());
    }

    private Step5Scorer scorer(Collection<TrademarkRecord> records, FamousEntityLookup famousLookup,
                               Collection<Step5Extension> extensions) {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        for (TrademarkRecord record : records) {
            builder.addMark(record.recordId(), normalizer.tokenTexts(record.mark()));
        }
        FuzzyIndexMatcher matcher = new FuzzyIndexMatcher(builder.build(1L), records, normalizer);
        return new Step5Scorer(matcher, new GoodsRelatedness(), new UsptoStatusCodes(), extensions, famousLookup);
    }

    private FamousEntityLookup lookupFor(String... marks) {
        Map<String, List<FamousEntity>> entities = new LinkedHashMap<>();
        int id = 1;
        for (String mark : marks) {
            String normalized = normalizer.normalizeMark(mark);
            FamousEntity entity = new FamousEntity("Q-TEST-" + id++, mark, normalized, List.of(), List.of(),
                    FamousEntity.Kind.BRAND, "V87-test");
            entities.put(normalized, List.of(entity));
        }
        return forms -> {
            Map<String, List<FamousEntity>> result = new LinkedHashMap<>();
            if (forms != null) {
                for (String form : forms) {
                    if (entities.containsKey(form)) {
                        result.put(form, entities.get(form));
                    }
                }
            }
            return result;
        };
    }

    private FamousEntityLookup lookupForCelebrity(String... names) {
        Map<String, List<FamousEntity>> entities = new LinkedHashMap<>();
        int id = 1;
        for (String name : names) {
            String normalized = normalizer.normalizeMark(name);
            FamousEntity entity = new FamousEntity("Q-PERSON-" + id++, name, normalized, List.of(), List.of(),
                    FamousEntity.Kind.CELEBRITY, "V87-test");
            entities.put(normalized, List.of(entity));
        }
        return forms -> {
            Map<String, List<FamousEntity>> result = new LinkedHashMap<>();
            if (forms != null) {
                for (String form : forms) {
                    if (entities.containsKey(form)) {
                        result.put(form, entities.get(form));
                    }
                }
            }
            return result;
        };
    }

    private Step5Scorer personScorer(FamousEntityLookup famousLookup) {
        Step5bExtension extension = new Step5bExtension(normalizer, List.of(), Step5bExtension.AS_OF,
                KnownEnforcerLookup.EMPTY, famousLookup);
        return scorer(List.of(), famousLookup, List.of(extension));
    }

    private TrademarkRecord record(int id, String mark, List<Integer> classes, String status, boolean famous) {
        return new TrademarkRecord(id, mark, "SERIAL-" + id, "Owner " + id, classes, "", status, DATA_DATE,
                famous, Set.of(), null, null, MarkRegister.PRINCIPAL);
    }
}
