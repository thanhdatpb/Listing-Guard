package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Exposure;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueScoring;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What needs attention on each set of the list of listings (ADR-085), made of the units of the work queue (ADR-073) so the two never disagree: a set needs
 * attention when it has a trademark of high risk, an error (the missing columns of the template among them), comments nobody resolved, or is held back from the
 * export by one of the first two. The order is the queue's: the score of its worst cause ({@link QueueScoring}), with a set held back from the export before
 * everything else. A pure function of the units, so a test can state every figure.
 */
public final class ListingAttention {

    /** The causes a person reads in the column "Vì sao cần xử lý", the most urgent first. */
    public enum Cause {
        BLOCKED, TRADEMARK, MISSING, ERROR, FEEDBACK, WATCH
    }

    /** {@code NOW}: fix before anything else (a high risk, an error). {@code FEEDBACK}: a reviewer wrote. {@code WATCH}: worth a look. */
    public enum Severity {
        NOW, FEEDBACK, WATCH
    }

    /**
     * One cause on one set. {@code argument} is the mark or the rule it is about; {@code count} the rows of the set it is on (for comments: the comments).
     */
    public record Item(Cause cause, Severity severity, String argument, int count, double score) {
    }

    /** The causes of one set, the most urgent first, and the score that orders the set among the others. */
    public record SetAttention(UUID rootId, ListingStatus status, double score, List<Item> items) {

        /** A set needs attention for a cause to fix now or a comment nobody resolved; a mark of medium risk and a warning are only worth a look. */
        public boolean needsAttention() {
            return items.stream().anyMatch(item -> item.severity() != Severity.WATCH);
        }

        public boolean has(Cause cause) {
            return items.stream().anyMatch(item -> item.cause() == cause);
        }
    }

    /** Above every score of the queue (the highest is 150): a set the export cannot take is the first thing to fix. */
    static final double BLOCKED_SCORE = 200;
    static final String MISSING_RULE = "template_required_missing";

    private ListingAttention() {
    }

    /** The attention of every set that has a cause, by the id of its root. */
    public static Map<UUID, SetAttention> of(List<Unit> units, Instant now) {
        Map<UUID, List<Item>> items = new LinkedHashMap<>();
        Map<UUID, ListingStatus> statuses = new HashMap<>();
        for (Unit unit : units) {
            if (unit.rootId() == null) {
                continue;
            }
            Item item = item(unit, now);
            if (item != null) {
                items.computeIfAbsent(unit.rootId(), id -> new ArrayList<>()).add(item);
                statuses.put(unit.rootId(), unit.status());
            }
        }
        Map<UUID, SetAttention> found = new LinkedHashMap<>();
        items.forEach((rootId, causes) -> {
            ListingStatus status = statuses.get(rootId);
            boolean fix = causes.stream().anyMatch(item -> item.severity() == Severity.NOW);
            if (fix && (status == ListingStatus.READY_TO_EXPORT || status == ListingStatus.APPROVED)) {
                causes.add(new Item(Cause.BLOCKED, Severity.NOW, "", 0, BLOCKED_SCORE));
            }
            causes.sort(Comparator.comparingDouble(Item::score).reversed().thenComparing(item -> item.cause().ordinal()));
            found.put(rootId, new SetAttention(rootId, status, causes.get(0).score(), List.copyOf(causes)));
        });
        return found;
    }

    /** What one unit of the queue means for its set; null for work of the review that is not the seller's (waiting, changed, not exported). */
    static Item item(Unit unit, Instant now) {
        long days = unit.since() == null ? 0 : Math.max(0, Duration.between(unit.since(), now).toDays());
        double score = QueueScoring.score(unit.kind(), unit.high(), Exposure.of(unit.status()), 1, days, unit.children()).total();
        return switch (unit.kind()) {
            case MARK -> new Item(Cause.TRADEMARK, unit.high() ? Severity.NOW : Severity.WATCH, unit.mark() == null ? "" : unit.mark(), unit.rows(), score);
            case ERROR -> MISSING_RULE.equals(unit.ruleId())
                    ? new Item(Cause.MISSING, Severity.NOW, "", unit.rows(), score)
                    : new Item(Cause.ERROR, Severity.NOW, unit.ruleId() == null ? "" : unit.ruleId(), unit.rows(), score);
            case WARNING -> new Item(Cause.WATCH, Severity.WATCH, unit.ruleId() == null ? "" : unit.ruleId(), unit.rows(), score);
            case COMMENTS -> new Item(Cause.FEEDBACK, Severity.FEEDBACK, "", unit.openComments(), score);
            case WAITING, CHANGES, EXPORT -> null;
        };
    }

    /** The sets that need attention, the most urgent first; a tie goes to the id so the order never moves between two reads. */
    public static List<UUID> ordered(Map<UUID, SetAttention> attention) {
        return attention.values().stream().filter(SetAttention::needsAttention)
                .sorted(Comparator.comparingDouble(SetAttention::score).reversed().thenComparing(set -> set.rootId().toString()))
                .map(SetAttention::rootId).toList();
    }

    /** The sets that have this cause, in the order of {@link #ordered}. */
    public static List<UUID> withCause(Map<UUID, SetAttention> attention, Cause cause) {
        return attention.values().stream().filter(set -> set.has(cause))
                .sorted(Comparator.comparingDouble(SetAttention::score).reversed().thenComparing(set -> set.rootId().toString()))
                .map(SetAttention::rootId).toList();
    }

    /**
     * The one set to put in the strip above the list: a trademark of high risk on a listing that is live. The most urgent such unit, and how many other sets
     * are in the same case.
     */
    public record Live(Unit unit, int others) {
    }

    public static Optional<Live> live(List<Unit> units, Instant now) {
        List<Unit> live = units.stream()
                .filter(unit -> unit.kind() == Kind.MARK && unit.high() && unit.status() == ListingStatus.LIVE && unit.rootId() != null).toList();
        return live.stream().max(Comparator.comparingDouble((Unit unit) -> item(unit, now).score()).thenComparing(unit -> unit.rootId().toString()))
                .map(top -> new Live(top, (int) live.stream().map(Unit::rootId).distinct().filter(id -> !id.equals(top.rootId())).count()));
    }
}
