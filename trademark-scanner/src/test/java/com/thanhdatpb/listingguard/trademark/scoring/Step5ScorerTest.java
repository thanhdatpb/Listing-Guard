package com.thanhdatpb.listingguard.trademark.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.TestRulesets;
import com.thanhdatpb.listingguard.trademark.index.FuzzyTrademarkIndex;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class Step5ScorerTest {

    private final TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());

    @Test
    void completeLiveFindingCarriesTheRequiredFieldsAndVietnameseReason() {
        TrademarkRecord record = record(1, "Nivalis", "12345678", "Nivalis LLC", List.of(25), "T-shirts", "624", true);
        Step5Finding finding = scorer(record).score("Nivalis shirt", "tshirt").get(0);

        assertThat(finding.matchType()).isEqualTo(MatchType.EXACT);
        assertThat(finding.mark()).isEqualTo("Nivalis");
        assertThat(finding.serial()).isEqualTo("12345678");
        assertThat(finding.owner()).isEqualTo("Nivalis LLC");
        assertThat(finding.classes()).containsExactly(25);
        assertThat(finding.status()).isEqualTo("LIVE");
        assertThat(finding.dataDate()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(finding.level()).isEqualTo("Cần sửa ngay");
        assertThat(finding.reason()).contains("Nhãn hiệu").doesNotContain("legal", "pháp lý", "tư vấn");
    }

    @Test
    void deadFindingIsNoteOnlyAndCannotRaiseTheLevel() {
        TrademarkRecord record = record(2, "Nivalis", "12345679", "Old Owner", List.of(25), "T-shirts", "400", true);
        Step5Finding finding = scorer(record).score("Nivalis shirt", "tshirt").get(0);

        assertThat(finding.status()).isEqualTo("DEAD");
        assertThat(finding.noteOnly()).isTrue();
        assertThat(finding.level()).isEqualTo("Ổn");
        assertThat(finding.reason()).contains("DEAD", "không nâng mức");
    }

    @Test
    void repeatedExactWholePhraseRaisesOverallLevel() {
        TrademarkRecord record = new TrademarkRecord(901, "Bloom With Joy");
        Step5Scorer scorer = scorer(record);
        List<Step5Finding> single = scorer.score("Bloom With Joy ceramic cup", "mug");
        List<Step5Finding> repeated = new java.util.ArrayList<>(single);
        repeated.addAll(scorer.score("Bloom With Joy printed on the cup", "mug"));
        repeated.addAll(scorer.score("Bloom With Joy gift", "mug"));
        assertThat(scorer.overallLevel(single)).isEqualTo(Step5Level.OK);
        assertThat(scorer.overallLevel(repeated)).isEqualTo(Step5Level.FIX_NOW);
    }

    @Test
    void repeatedDistinctiveSingleTokenEscalatesButOrdinaryWordDoesNot() {
        Step5Scorer distinctive = scorer(new TrademarkRecord(902, "Velmora"));
        List<Step5Finding> repeatedName = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) repeatedName.addAll(distinctive.score("Velmora printed cup", "mug"));
        assertThat(distinctive.overallLevel(repeatedName)).isEqualTo(Step5Level.FIX_NOW);

        Step5Scorer ordinary = scorer(new TrademarkRecord(903, "Cedar"));
        List<Step5Finding> repeatedWord = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) repeatedWord.addAll(ordinary.score("cedar tree cup", "mug"));
        assertThat(ordinary.overallLevel(repeatedWord)).isEqualTo(Step5Level.OK);
    }

    @Test
    void scoreMappingUsesFixNowReviewAndOkThresholds() {
        Step5Scorer scorer = scorer(record(3, "Nivalis", "123", "Owner", List.of(1), "chemicals", "624", false));

        assertThat(scorer.levelFor(0.85, UsptoStatusCodes.Status.LIVE).vietnamese()).isEqualTo("Cần sửa ngay");
        assertThat(scorer.levelFor(0.40, UsptoStatusCodes.Status.LIVE).vietnamese()).isEqualTo("Nên xem");
        assertThat(scorer.levelFor(0.15, UsptoStatusCodes.Status.LIVE).vietnamese()).isEqualTo("Ổn");
    }

    private Step5Scorer scorer(TrademarkRecord record) {
        FuzzyTrademarkIndex.Builder builder = new FuzzyTrademarkIndex.Builder();
        builder.addMark(record.recordId(), normalizer.tokenTexts(record.mark()));
        return new Step5Scorer(new FuzzyIndexMatcher(builder.build(1), List.of(record), normalizer));
    }

    private static TrademarkRecord record(int id, String mark, String serial, String owner, List<Integer> classes,
                                          String goods, String status, boolean famous) {
        return new TrademarkRecord(id, mark, serial, owner, classes, goods, status,
                LocalDate.of(2026, 12, 14), famous);
    }
}
