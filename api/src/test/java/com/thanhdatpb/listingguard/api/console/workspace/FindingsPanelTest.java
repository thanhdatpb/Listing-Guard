package com.thanhdatpb.listingguard.api.console.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The panel of findings joins two findings that say the same thing in the same place and only those (ADR-068 §4b, ADR-039 open question 1); the data is not changed. */
class FindingsPanelTest {

    private static StoredFinding finding(int position, String ruleId, Level level, String field, Integer start, Integer end) {
        return new StoredFinding(0, position, ruleId.equals("clone_leftover_from_source") ? "clone-leftover" : "listing-rules", ruleId, level, Source.RULE, field, start, end,
                null, null, null, null, null, "message", null, false);
    }

    private static List<List<Integer>> entries(StoredFinding... findings) {
        List<StoredFinding> list = List.of(findings);
        // a panel joins the findings of one field only: the field is the group
        List<List<Integer>> entries = new ArrayList<>();
        FindingsPanel.byField(list).values().forEach(mine -> entries.addAll(FindingsPanel.entries(list, mine)));
        return entries;
    }

    @Test
    void aCloneLeftoverAndAConflictRuleOnTheSameWordsAreOneEntryTheWorseFirst() {
        List<List<Integer>> entries = entries(
                finding(0, "clone_leftover_from_source", Level.WARNING, "title", 10, 14),
                finding(1, "quantity_conflict", Level.ERROR, "title", 8, 16));
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0)).containsExactly(1, 0);
    }

    @Test
    void whatDoesNotOverlapOrIsNotThatPairStaysApart() {
        // the same pair in another place
        assertThat(entries(finding(0, "clone_leftover_from_source", Level.WARNING, "title", 0, 4), finding(1, "size_unit_conflict", Level.WARNING, "title", 10, 14))).hasSize(2);
        // the same place in another field
        assertThat(entries(finding(0, "clone_leftover_from_source", Level.WARNING, "title", 0, 4), finding(1, "size_unit_conflict", Level.WARNING, "description", 0, 4))).hasSize(2);
        // two conflict rules, or two leftovers, are not each other
        assertThat(entries(finding(0, "quantity_conflict", Level.WARNING, "title", 0, 4), finding(1, "size_unit_conflict", Level.WARNING, "title", 0, 4))).hasSize(2);
        assertThat(entries(finding(0, "clone_leftover_from_source", Level.WARNING, "title", 0, 4), finding(1, "clone_leftover_from_source", Level.WARNING, "title", 0, 4))).hasSize(2);
        // a finding with no place cannot be said to be in the same place
        assertThat(entries(finding(0, "clone_leftover_from_source", Level.WARNING, "title", null, null), finding(1, "size_unit_conflict", Level.WARNING, "title", null, null))).hasSize(2);
        // a rule that only ends alike is not a conflict of ADR-039
        assertThat(entries(finding(0, "clone_leftover_from_source", Level.WARNING, "title", 0, 4), finding(1, "title_length", Level.WARNING, "title", 0, 4))).hasSize(2);
    }

    @Test
    void theEntriesOfAFieldAreInTheOrderTheyAreShown() {
        List<List<Integer>> entries = entries(finding(0, "title_length", Level.WARNING, "title", 5, 9), finding(1, "x", Level.ERROR, "title", 20, 22), finding(2, "y", Level.WARNING, "title", 1, 2));
        assertThat(entries).extracting(e -> e.get(0)).containsExactly(1, 2, 0);
    }

    @Test
    void theFindingsOfAPanelAreGroupedByFieldWithNoFieldAtTheEnd() {
        var byField = FindingsPanel.byField(List.of(finding(0, "a", Level.WARNING, "title", null, null), finding(1, "b", Level.WARNING, null, null, null),
                finding(2, "c", Level.WARNING, "title", null, null), finding(3, "d", Level.WARNING, "description", null, null)));
        assertThat(byField.keySet()).containsExactly("title", "description", "");
        assertThat(byField.get("title")).containsExactly(0, 2);
        assertThat(FindingsPanel.marks(finding(0, "a", Level.INFO, "title", 0, 1))).isFalse();
    }
}
