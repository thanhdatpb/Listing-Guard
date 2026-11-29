package com.thanhdatpb.listingguard.api.workspace.family;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.family.FamilyOps.Column;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyOps.Plan;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyOps.Row;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What a person can do to a column of the grid of a family in one step (ADR-069 §3), without a server: the same functions make the preview and the values. */
class FamilyOpsTest {

    private static final List<Column> COLUMNS = List.of(new Column("item_name", "Title", "title"), new Column("color_name", "Color Name", "attribute"),
            new Column("size_name", "size_name", "attribute"), new Column("bullet_point1", "Bullet 1", "bullet_points"));

    private static Row row(String sku, boolean parent, String title, String color, String size, String bullet) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("item_name", title);
        values.put("color_name", color);
        values.put("size_name", size);
        values.put("bullet_point1", bullet);
        return new Row(UUID.nameUUIDFromBytes(sku.getBytes()), sku, parent, values);
    }

    private static List<Row> family() {
        List<Row> rows = new ArrayList<>();
        rows.add(row("P", true, "Jersey", "", "", "Warm"));
        rows.add(row("P-1", false, "Jersey old", "Red", "S", "Warm"));
        rows.add(row("P-2", false, "Jersey old", "Blue", "M", "Warm"));
        rows.add(row("P-3", false, "Jersey old", "Green", "L", "Warm"));
        return rows;
    }

    @Test
    void aColumnIsCommonWhenEveryChildHasTheSameValueAndTheParentIsNotCounted() {
        List<Row> rows = family();
        assertThat(FamilyOps.commonValue(rows, "bullet_point1")).isEqualTo("Warm");
        assertThat(FamilyOps.commonValue(rows, "item_name")).isEqualTo("Jersey old");
        assertThat(FamilyOps.commonValue(rows, "color_name")).isNull();
        // the parent differs here and the column is still common: it is the children's
        rows.set(0, row("P", true, "Jersey", "", "", "Something else"));
        assertThat(FamilyOps.commonValue(rows, "bullet_point1")).isEqualTo("Warm");
        // a line break a browser sends is the same value
        rows.set(1, row("P-1", false, "Jersey old", "Red", "S", "Warm"));
        assertThat(FamilyOps.commonValue(List.of(row("P", true, "", "", "", ""), row("A", false, "", "", "", "a\r\nb"), row("B", false, "", "", "", "a\nb")), "bullet_point1"))
                .isEqualTo("a\nb");
        // a family of one child has no common column to speak of
        assertThat(FamilyOps.commonValue(List.of(row("P", true, "", "", "", ""), row("A", false, "", "", "", "x")), "bullet_point1")).isNull();
    }

    @Test
    void theSameValueForEveryChildChangesOnlyTheCellsThatDiffer() {
        List<Row> rows = family();
        rows.set(2, row("P-2", false, "Jersey old", "Blue", "M", "Cold"));
        Plan plan = FamilyOps.common(rows, "bullet_point1", "Warm and soft");
        assertThat(plan.changes()).hasSize(3).allSatisfy(c -> assertThat(c.after()).isEqualTo("Warm and soft"));
        assertThat(plan.changes()).extracting(FamilyOps.Change::sku).containsExactly("P-1", "P-2", "P-3");
        assertThat(plan.rows()).isEqualTo(3);
        // the parent is not touched; a child that has it is not in the plan
        assertThat(FamilyOps.common(rows, "bullet_point1", "Warm").changes()).extracting(FamilyOps.Change::sku).containsExactly("P-2");
        assertThat(FamilyOps.common(rows, "item_name", "Jersey old").changes()).isEmpty();
    }

    @Test
    void aCellIsCopiedToEveryOtherRowOfTheFamilyTheParentToo() {
        List<Row> rows = family();
        UUID source = rows.get(1).id();
        Plan plan = FamilyOps.cell(rows, source, "item_name");
        // the parent has another title; the two other children have it already
        assertThat(plan.changes()).extracting(FamilyOps.Change::sku).containsExactly("P");
        assertThat(plan.changes()).allSatisfy(c -> assertThat(c.after()).isEqualTo("Jersey old"));
        assertThat(plan.rows()).isEqualTo(3);
        Plan colors = FamilyOps.cell(rows, source, "color_name");
        assertThat(colors.changes()).extracting(FamilyOps.Change::sku).containsExactly("P", "P-2", "P-3");
        // a row that is not in the family is a problem, not a silent nothing
        Plan missing = FamilyOps.cell(rows, UUID.randomUUID(), "item_name");
        assertThat(missing.changes()).isEmpty();
        assertThat(missing.problems()).extracting(FamilyOps.Problem::code).containsExactly("row");
    }

    @Test
    void aTemplateFillsEachChildFromTheParentAndTheNamedColumns() {
        List<Row> rows = family();
        Map<String, String> names = FamilyOps.names(COLUMNS);
        Plan plan = FamilyOps.pattern(rows, "item_name", "{base} - {color}", names);
        assertThat(plan.problems()).isEmpty();
        assertThat(plan.changes()).extracting(FamilyOps.Change::sku, FamilyOps.Change::after)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("P-1", "Jersey - Red"), org.assertj.core.groups.Tuple.tuple("P-2", "Jersey - Blue"),
                        org.assertj.core.groups.Tuple.tuple("P-3", "Jersey - Green"));
        assertThat(plan.changes()).extracting(FamilyOps.Change::before).containsOnly("Jersey old");
        // a size column that is named by its key, in any case, with the words around it kept as typed
        Plan size = FamilyOps.pattern(rows, "item_name", "{BASE} {Size_Name} pack", names);
        assertThat(size.changes()).extracting(FamilyOps.Change::after).containsExactly("Jersey S pack", "Jersey M pack", "Jersey L pack");
    }

    @Test
    void aNameNoColumnHasFillsNothingAndAChildWithAGapIsLeftOut() {
        List<Row> rows = family();
        rows.set(2, row("P-2", false, "Jersey old", "", "M", "Warm"));
        Map<String, String> names = FamilyOps.names(COLUMNS);
        Plan typo = FamilyOps.pattern(rows, "item_name", "{base} - {colour}", names);
        assertThat(typo.changes()).isEmpty();
        assertThat(typo.problems()).extracting(FamilyOps.Problem::code, FamilyOps.Problem::name).containsExactly(org.assertj.core.groups.Tuple.tuple("pattern.unknown", "colour"));
        assertThat(typo.blocked()).isTrue();
        // a child whose colour is empty would get "Jersey - ": it is left out and named, the others are filled
        Plan gap = FamilyOps.pattern(rows, "item_name", "{base} - {color}", names);
        assertThat(gap.changes()).extracting(FamilyOps.Change::sku).containsExactly("P-1", "P-3");
        assertThat(gap.problems()).extracting(FamilyOps.Problem::sku, FamilyOps.Problem::code, FamilyOps.Problem::name).containsExactly(org.assertj.core.groups.Tuple.tuple("P-2", "pattern.value", "color"));
        // no template, a template with no place to fill, and {base} in a family without a parent
        assertThat(FamilyOps.pattern(rows, "item_name", "  ", names).problems()).extracting(FamilyOps.Problem::code).containsExactly("pattern.empty");
        assertThat(FamilyOps.pattern(rows, "item_name", "plain words", names).problems()).extracting(FamilyOps.Problem::code).containsExactly("pattern.none");
        List<Row> orphans = new ArrayList<>(rows.subList(1, rows.size()));
        assertThat(FamilyOps.pattern(orphans, "item_name", "{base} {color}", names).problems()).extracting(FamilyOps.Problem::code).containsExactly("pattern.noparent");
    }

    @Test
    void aNameIsComparedLikeAHeaderIsWhenAColumnIsGuessed() {
        assertThat(FamilyOps.normalize("Color Name")).isEqualTo("colorname");
        assertThat(FamilyOps.normalize("  Màu sắc ")).isEqualTo("mausac");
        Map<String, String> names = FamilyOps.names(COLUMNS);
        assertThat(names).containsEntry("color", "color_name").containsEntry("colorname", "color_name").containsEntry("size", "size_name").containsEntry("title", "item_name");
        assertThat(FamilyOps.placeholders("{base} - {color} / {size}")).containsExactly("base", "color", "size");
    }
}
