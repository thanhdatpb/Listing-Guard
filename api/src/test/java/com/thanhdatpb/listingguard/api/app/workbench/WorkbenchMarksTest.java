package com.thanhdatpb.listingguard.api.app.workbench;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** ADR-081 §2.7: a place is marked only when the text of the input at it is the text that was matched. The marks are invented. */
class WorkbenchMarksTest {

    /** Two UTF-16 units, as in a JavaScript string. */
    private static final String EMOJI = new String(Character.toChars(0x1F600));

    private static StoredFinding finding(Level level, String field, int start, int end) {
        return new StoredFinding(0, 0, "pack", "rule", level, Source.WATCHLIST, field, start, end, "mark", null, null, null, null, "message", null, false);
    }

    private static List<WorkbenchMarks.Mark> marks(String text, String value, boolean whole, String path, StoredFinding... findings) {
        return WorkbenchMarks.compute(List.of(findings), Map.of(path, text), field -> new WorkbenchMarks.Input("in", value, whole)).get("in");
    }

    @Test
    void thePlaceCountsTheSpacesTheAuditTookOffAndUtf16Units() {
        assertThat(marks(EMOJI + " Zorvex", "  " + EMOJI + " Zorvex ", false, "title", finding(Level.HIGH, "title", 3, 9)))
                .containsExactly(new WorkbenchMarks.Mark(5, 11, "high"));
    }

    @Test
    void nothingIsMarkedForInfoOrForAPlaceThatCannotBeShown() {
        assertThat(marks("Zorvex", "Zorvex", false, "title", finding(Level.INFO, "title", 0, 6))).isNull();
        assertThat(marks("Zorvex", "another text", false, "title", finding(Level.HIGH, "title", 0, 6))).isNull();
        assertThat(marks("Zorvex", "Zorvex", false, "title", finding(Level.HIGH, "title", 0, 60))).isNull();
        // a place that starts in the middle of a character
        assertThat(marks(EMOJI + "x", EMOJI + "x", false, "title", finding(Level.HIGH, "title", 1, 3))).isNull();
    }

    @Test
    void anEntryOfAListInOneInputIsFoundByItsNumber() {
        assertThat(marks("Zorvex mug", "plain mug, Zorvex mug", true, "tags[1]", finding(Level.MEDIUM, "tags[1]", 0, 6)))
                .containsExactly(new WorkbenchMarks.Mark(11, 17, "warn"));
    }

    @Test
    void theWorseFindingKeepsAPlaceTwoShare() {
        assertThat(marks("Zorvex mug", "Zorvex mug", false, "title", finding(Level.WARNING, "title", 0, 10), finding(Level.ERROR, "title", 0, 6)))
                .containsExactly(new WorkbenchMarks.Mark(0, 6, "high"));
    }

    @Test
    void anEntryIsReplacedOrDroppedOnlyWhereItIsTheExpectedOne() {
        assertThat(WorkbenchMarks.withEntry("a, bb ,c", 1, "bb", "d")).isEqualTo("a, d, c");
        assertThat(WorkbenchMarks.withEntry("a, bb, c", 1, "bb", null)).isEqualTo("a, c");
        assertThat(WorkbenchMarks.withEntry("a, bb, c", 1, "zz", "d")).isNull();
        assertThat(WorkbenchMarks.withEntry("a", 4, "a", "d")).isNull();
        assertThat(WorkbenchMarks.lineBreaks("a\r\nb\rc")).isEqualTo("a\nb\nc");
    }
}
