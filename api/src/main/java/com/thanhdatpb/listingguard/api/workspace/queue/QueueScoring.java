package com.thanhdatpb.listingguard.api.workspace.queue;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Exposure;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Score;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Tier;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The order of the work queue (ADR-073 §4), as a pure function so a test can state every figure.
 *
 * <pre>
 * score = base(level) × factor(the most exposed set of the group) + age bonus + size bonus
 *
 * base:   trademark high 100 · error 70 · comments / sent back 60 · trademark medium 45 · waiting 40 · changed after approval 35
 *         · warning 25 · approved not exported 20
 * factor: live or exported × 1.5 · approved (or ready to export) × 1.3 · waiting for review × 1.15 · draft or sent back × 1.0
 * age:    one point for each whole day since the cause appeared, 10 at most
 * size:   one point for each started group of five children, 9 at most
 * </pre>
 *
 * Of two groups with the same score the one with the higher base comes first, then the one with more children, then the key, so the order never moves between two
 * reads of the same data. The two bonuses together are 19 at most and the closest two of the four levels of risk (trademark high, error, trademark medium,
 * warning) are 20 apart, so at the same exposure the bonuses never lift a group over the next level of risk; only the exposure can, which is what the factor is
 * for: a blocking error on a listing the marketplace has comes before a trademark risk of a draft. The bases of the work of the review sit between the levels,
 * and there age and size may move a group.
 */
public final class QueueScoring {

    public static final int AGE_CAP = 10;
    public static final int SIZE_CAP = 9;
    public static final int CHILDREN_PER_POINT = 5;

    public static final Comparator<Group> ORDER = Comparator.<Group>comparingDouble(g -> -g.score().total())
            .thenComparingInt(g -> -g.score().base())
            .thenComparingInt(g -> -g.children())
            .thenComparing(g -> g.projectId().toString())
            .thenComparing(g -> g.kind().name())
            .thenComparing(Group::key);

    private QueueScoring() {
    }

    public static Tier tier(Kind kind, boolean high) {
        return switch (kind) {
            case MARK -> high ? Tier.TRADEMARK_HIGH : Tier.TRADEMARK_MEDIUM;
            case ERROR -> Tier.ERROR;
            case WARNING -> Tier.WARNING;
            case COMMENTS, WAITING, CHANGES, EXPORT -> Tier.REVIEW;
        };
    }

    public static int base(Kind kind, boolean high) {
        return switch (kind) {
            case MARK -> high ? 100 : 45;
            case ERROR -> 70;
            case COMMENTS -> 60;
            case WAITING -> 40;
            case CHANGES -> 35;
            case WARNING -> 25;
            case EXPORT -> 20;
        };
    }

    public static double factor(Exposure exposure) {
        return switch (exposure) {
            case LIVE, EXPORTED -> 1.5;
            case APPROVED -> 1.3;
            case WAITING -> 1.15;
            case DRAFT -> 1.0;
        };
    }

    public static Score score(Kind kind, boolean high, Exposure top, int topSets, long ageDays, int children) {
        int base = base(kind, high);
        double factor = factor(top);
        int age = (int) Math.min(AGE_CAP, Math.max(0, ageDays));
        int size = Math.min(SIZE_CAP, (Math.max(0, children) + CHILDREN_PER_POINT - 1) / CHILDREN_PER_POINT);
        double total = Math.round((base * factor + age + size) * 10.0) / 10.0;
        return new Score(base, factor, top, topSets, Math.max(0, ageDays), age, size, total);
    }

    /** One group from the units of one cause of one project (at least one). */
    static Group group(List<Unit> units, Instant now) {
        Unit first = units.get(0);
        int children = 0;
        int rows = 0;
        int fresh = 0;
        int comments = 0;
        int sentBack = 0;
        int unowned = 0;
        boolean high = false;
        Instant since = null;
        Map<Exposure, Integer> exposure = new EnumMap<>(Exposure.class);
        Set<UUID> owners = new LinkedHashSet<>();
        Set<String> sets = new LinkedHashSet<>();
        int added = 0;
        for (Unit unit : units) {
            // the units of one cause are one per set, but a set can come twice for the comments (sent back and with open comments): count it once. A unit that
            // stands for several sets added up counts each of them once already
            boolean summary = unit.family() == null;
            boolean counted = !summary && !sets.add(unit.accountId() + "|" + unit.family());
            added += summary ? unit.sets() : 0;
            children += counted ? 0 : unit.children();
            rows += counted ? 0 : unit.rows();
            fresh += unit.freshRows();
            comments += unit.openComments();
            high |= unit.high();
            if (!counted) {
                sentBack += unit.status() == ListingStatus.CHANGES_REQUESTED ? 1 : 0;
                exposure.merge(Exposure.of(unit.status()), unit.sets(), Integer::sum);
                if (unit.ownerId() == null) {
                    unowned += unit.sets();
                } else {
                    owners.add(unit.ownerId());
                }
            }
            if (unit.since() != null && (since == null || unit.since().isBefore(since))) {
                since = unit.since();
            }
        }
        Exposure top = exposure.keySet().stream().min(Comparator.naturalOrder()).orElse(Exposure.DRAFT);
        long days = since == null ? 0 : Math.max(0, Duration.between(since, Objects.requireNonNull(now)).toDays());
        Score score = score(first.kind(), high, top, exposure.getOrDefault(top, 0), days, children);
        return new Group(first.projectId(), first.kind(), first.key(), tier(first.kind(), high), List.copyOf(units), sets.size() + added, children, rows, fresh, since,
                exposure, List.copyOf(owners), unowned, sentBack, comments, score);
    }
}
