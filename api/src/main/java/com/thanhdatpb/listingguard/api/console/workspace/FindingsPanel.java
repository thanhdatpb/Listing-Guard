package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews.StateView;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the panel of findings shows (ADR-068 §4b): the findings of one listing or of one row of a grid, grouped by the field they are in, each with its
 * source and its effective level, a place to scroll to, and (for a stored result, never for a test of unsaved text) the widget of feedback. Records
 * only: {@link WorkspaceAuditViews#panel} makes it, the fragment {@code console/components/review :: findingsPanel} prints it. A merged entry is two
 * findings that say the same thing in the same place (ADR-039 open question 1), shown once; the data is not changed.
 */
public record FindingsPanel(boolean draft, boolean stale, String checkedAt, StateView state, int errors, int warnings, boolean trademarkRan,
                            List<Group> groups, int total) {

    /** Where the input of a field is: its id on the page, and whether a position in the text of the field is a position in the input (a list inside one input is not). */
    public record Binding(String inputId, boolean whole) {
    }

    /** One finding. {@code target} is the address of its feedback widget, null when there is none (a draft, or a result of text that has since changed). */
    public record Item(int number, String level, String severity, String levelLabel, String fieldLabel, String message, String suggestion, String mark,
                       String sourceLabel, String ruleId, String ruleSource, String levelNote, boolean fresh, String serial, String tsdrUrl,
                       FeedbackTarget target, String evidence, String image) {

        /** A finding of the listing's own content: of no picture. */
        public Item(int number, String level, String severity, String levelLabel, String fieldLabel, String message, String suggestion, String mark,
                    String sourceLabel, String ruleId, String ruleSource, String levelNote, boolean fresh, String serial, String tsdrUrl, FeedbackTarget target,
                    String evidence) {
            this(number, level, severity, levelLabel, fieldLabel, message, suggestion, mark, sourceLabel, ruleId, ruleSource, levelNote, fresh, serial, tsdrUrl,
                    target, evidence, null);
        }

        /** A finding without the address of its evidence (ADR-073): the work queue is off, or the finding is not stored. */
        public Item(int number, String level, String severity, String levelLabel, String fieldLabel, String message, String suggestion, String mark,
                    String sourceLabel, String ruleId, String ruleSource, String levelNote, boolean fresh, String serial, String tsdrUrl, FeedbackTarget target) {
            this(number, level, severity, levelLabel, fieldLabel, message, suggestion, mark, sourceLabel, ruleId, ruleSource, levelNote, fresh, serial, tsdrUrl,
                    target, null, null);
        }
    }

    /** One line of the panel: a finding, or two findings that say the same in the same place ({@code items} has two, the worse first). */
    public record Entry(List<Item> items, Integer start, Integer end) {

        public boolean merged() {
            return items.size() > 1;
        }

        public Item primary() {
            return items.get(0);
        }

        public boolean positioned() {
            return start != null && end != null;
        }
    }

    /** The findings of one field. {@code inputId} is null when the field has no input on the page (it is then listed without a link to scroll to). */
    public record Group(String field, String label, String inputId, boolean whole, List<Entry> entries, boolean template) {

        /** A group of before the template requirements (ADR-071): none of its findings is the template's. */
        public Group(String field, String label, String inputId, boolean whole, List<Entry> entries) {
            this(field, label, inputId, whole, entries, false);
        }

        public boolean bound() {
            return inputId != null;
        }
    }

    /** True when some group holds a finding of the template's requirements: the panel then shows them under their own heading "Template". */
    public boolean hasTemplate() {
        return groups.stream().anyMatch(Group::template);
    }

    public boolean empty() {
        return total == 0;
    }

    private static final String CLONE_RULE = "clone_leftover_from_source";

    /** Whether two findings of the same field say the same thing about the same place: the clone comparison and a "conflict" rule whose spans overlap. */
    static boolean sameThing(StoredFinding a, StoredFinding b) {
        // ADR-071 §5: the legacy "required field" and the template's own finding of the same field
        if (com.thanhdatpb.listingguard.api.workspace.requirements.TemplateMerge.pair(a.ruleId(), a.field(), a.level().weight(), b.ruleId(), b.field(), b.level().weight())) {
            return true;
        }
        boolean clone = CLONE_RULE.equals(a.ruleId()) || CLONE_RULE.equals(b.ruleId());
        boolean conflict = a.ruleId().endsWith("_conflict") || b.ruleId().endsWith("_conflict");
        if (!clone || !conflict || CLONE_RULE.equals(a.ruleId()) == CLONE_RULE.equals(b.ruleId())) {
            return false;
        }
        return a.hasSpan() && b.hasSpan() && a.spanStart() < b.spanEnd() && b.spanStart() < a.spanEnd();
    }

    /**
     * The findings of one field in the order they are shown (worst first, then the one that starts first), with the findings that {@link #sameThing} say the
     * same joined: a finding joins the first earlier entry it matches. Returns indexes into {@code findings}, one list per entry, the worse finding first.
     */
    static List<List<Integer>> entries(List<StoredFinding> findings, List<Integer> mine) {
        List<Integer> order = new ArrayList<>(mine);
        order.sort(Comparator.<Integer>comparingInt(i -> -findings.get(i).level().weight())
                .thenComparingInt(i -> findings.get(i).spanStart() == null ? Integer.MAX_VALUE : findings.get(i).spanStart()).thenComparingInt(i -> i));
        List<List<Integer>> entries = new ArrayList<>();
        for (int i : order) {
            List<Integer> joined = null;
            for (List<Integer> entry : entries) {
                if (entry.size() == 1 && sameThing(findings.get(entry.get(0)), findings.get(i))) {
                    joined = entry;
                    break;
                }
            }
            if (joined != null) {
                joined.add(i);
            } else {
                entries.add(new ArrayList<>(List.of(i)));
            }
        }
        return entries;
    }

    /** The findings of a panel by field path, in the order of the first finding of each; a finding with no field is under the empty path, the last group. */
    static Map<String, List<Integer>> byField(List<StoredFinding> findings) {
        Map<String, List<Integer>> map = new LinkedHashMap<>();
        for (int i = 0; i < findings.size(); i++) {
            map.computeIfAbsent(findings.get(i).field() == null ? "" : findings.get(i).field(), k -> new ArrayList<>()).add(i);
        }
        // what has no field of its own (a count, a price, a missing field) is the last group
        List<Integer> general = map.remove("");
        if (general != null) {
            map.put("", general);
        }
        return map;
    }

    /** True when the finding is one the page marks in the text: any level but INFO. */
    static boolean marks(StoredFinding finding) {
        return finding.level() != Level.INFO;
    }
}
