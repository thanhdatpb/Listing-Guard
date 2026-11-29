package com.thanhdatpb.listingguard.api.workspace.sku;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern.Kind;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern.Parsed;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern.Values;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The SKU patterns of a project (ADR-070 §1): reading, every problem at once, making a SKU, and telling whether a SKU fits. No database. */
class SkuPatternTest {

    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);

    private static SkuPattern parent(String text) {
        Parsed parsed = SkuPattern.parse(text, Kind.PARENT);
        assertThat(parsed.problems()).as(text).isEmpty();
        return parsed.pattern();
    }

    private static SkuPattern child(String text) {
        Parsed parsed = SkuPattern.parse(text, Kind.CHILD);
        assertThat(parsed.problems()).as(text).isEmpty();
        return parsed.pattern();
    }

    private static List<String> codes(String text, Kind kind) {
        return SkuPattern.parse(text, kind).problems().stream().map(SkuPattern.Problem::code).collect(Collectors.toList());
    }

    @Test
    void theDefaultPatternsMakeTheSkusOfTheExample() {
        SkuPattern parent = parent("{BRAND}{MM}{YY}{SEQ:2}");
        assertThat(parent.render(new Values("HP", NOVEMBER, 7, null, 0))).isEqualTo("HP112607");
        SkuPattern child = child("{PARENT}N{CHILD}");
        assertThat(child.render(new Values("HP", null, 0, "HP112607", 3))).isEqualTo("HP112607N3");
    }

    @Test
    void aNumberIsPaddedToItsWidthAndNeverCut() {
        SkuPattern parent = parent("{BRAND}-{YYYY}{MM}-{SEQ:3}");
        assertThat(parent.render(new Values("AB", NOVEMBER, 4, null, 0))).isEqualTo("AB-202611-004");
        assertThat(parent.render(new Values("AB", NOVEMBER, 1234, null, 0))).isEqualTo("AB-202611-1234");
        assertThat(parent("{SEQ}").render(new Values(null, null, 12, null, 0))).isEqualTo("12");
        assertThat(child("{PARENT}-{CHILD:2}").render(new Values(null, null, 0, "P", 5))).isEqualTo("P-05");
    }

    @Test
    void januaryOfTheYearTwoThousandAndNineIsZeroNine() {
        assertThat(parent("{YY}{MM}{SEQ}").render(new Values(null, YearMonth.of(2009, 1), 5, null, 0))).isEqualTo("09015");
    }

    @Test
    void everyProblemIsToldAtOnce() {
        assertThat(codes("{BRAND}{FOO}{SEQ:0}{", Kind.PARENT)).contains("unknown", "width", "unclosed");
        assertThat(codes("{BRAND}}{SEQ}", Kind.PARENT)).contains("stray");
        assertThat(codes("", Kind.PARENT)).containsExactly("empty");
        assertThat(codes("   ", Kind.CHILD)).containsExactly("empty");
        assertThat(codes("x".repeat(101), Kind.PARENT)).containsExactly("long");
        assertThat(codes("{BRAND}{MM}", Kind.PARENT)).containsExactly("parent.needs_seq");
        assertThat(codes("{PARENT}N", Kind.CHILD)).containsExactly("child.needs_child");
        assertThat(codes("N{CHILD}", Kind.CHILD)).containsExactly("child.needs_parent");
        assertThat(codes("{BRAND}{SEQ:2}{CHILD}", Kind.PARENT)).containsExactly("child_token");
        assertThat(codes("{PARENT}{SEQ}{CHILD}", Kind.CHILD)).containsExactly("parent_token");
        assertThat(codes("{BRAND:2}{SEQ}", Kind.PARENT)).containsExactly("width.not_allowed");
        assertThat(codes("{SEQ:10}", Kind.PARENT)).containsExactly("width");
        assertThat(codes("{SEQ:x}", Kind.PARENT)).containsExactly("width");
        assertThat(codes("{seq}", Kind.PARENT)).containsExactly("unknown");
        assertThat(codes("A B{SEQ}", Kind.PARENT)).containsExactly("space");
    }

    @Test
    void aProblemNamesTheTokenItIsAbout() {
        assertThat(SkuPattern.parse("{BRAND}{COLOR}{SEQ}", Kind.PARENT).problems()).containsExactly(new SkuPattern.Problem("unknown", "{COLOR}"));
    }

    @Test
    void aSkuTypedByHandThatFitsIsAMatch() {
        SkuPattern parent = parent("{BRAND}{MM}{YY}{SEQ:2}");
        assertThat(parent.matches("HP112607", "HP", null)).isTrue();
        assertThat(parent.matches("HP1126107", "HP", null)).as("a set 107 of a pattern that pads to 2").isTrue();
        assertThat(parent.matches("HP132607", "HP", null)).as("month 13").isFalse();
        assertThat(parent.matches("XX112607", "HP", null)).as("another brand").isFalse();
        assertThat(parent.matches("HP11260", "HP", null)).as("too few digits").isFalse();
        assertThat(parent.matches("hp112607", "HP", null)).as("case matters").isFalse();
        assertThat(parent.matches("HP112607X", "HP", null)).isFalse();
    }

    @Test
    void theBrandCodeAndTheParentSkuAreMatchedAsTextNeverAsARegularExpression() {
        assertThat(parent("{BRAND}{SEQ}").matches("A.B1", "A.B", null)).isTrue();
        assertThat(parent("{BRAND}{SEQ}").matches("AXB1", "A.B", null)).isFalse();
        assertThat(child("{PARENT}N{CHILD}").matches("P+1N2", "HP", "P+1")).isTrue();
        assertThat(child("{PARENT}N{CHILD}").matches("PPN2", "HP", "P+1")).isFalse();
    }

    @Test
    void theChildNumberIsReadFromTheSku() {
        SkuPattern child = child("{PARENT}N{CHILD:2}");
        assertThat(child.childNumber("HP112607N03", "HP", "HP112607")).hasValue(3);
        assertThat(child.childNumber("HP112607N103", "HP", "HP112607")).hasValue(103);
        assertThat(child.childNumber("HP112607N3", "HP", "HP112607")).as("one digit is less than the padded width").isEmpty();
        assertThat(child.childNumber("HP112608N03", "HP", "HP112607")).as("another set").isEmpty();
        assertThat(parent("{SEQ}").childNumber("12", null, null)).as("a parent pattern has no child number").isEmpty();
    }

    @Test
    void renderingWithoutAValueTheTokenNeedsIsRefused() {
        assertThatThrownBy(() -> parent("{BRAND}{SEQ}").render(new Values(null, NOVEMBER, 1, null, 0))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parent("{MM}{SEQ}").render(new Values(null, null, 1, null, 0))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> child("{PARENT}{CHILD}").render(new Values(null, null, 0, null, 1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whatThePatternUsesIsKnownBeforeItRenders() {
        SkuPattern parent = parent("{BRAND}{MM}{SEQ}");
        assertThat(parent.usesBrand()).isTrue();
        assertThat(parent.usesMonth()).isTrue();
        assertThat(parent("{SEQ}").usesBrand()).isFalse();
        assertThat(parent("{SEQ}").usesMonth()).isFalse();
    }
}
