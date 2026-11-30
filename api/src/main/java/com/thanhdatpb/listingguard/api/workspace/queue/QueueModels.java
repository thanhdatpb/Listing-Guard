package com.thanhdatpb.listingguard.api.workspace.queue;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The records of the work queue (ADR-073): a unit of a set under one cause, and the groups of work made of them. Ids, counts, codes and times only. */
public final class QueueModels {

    private QueueModels() {
    }

    /** What a group of work is about. */
    public enum Kind {
        /** a trademark found in listings: a watchlist entry, a catalog mark, or a place or colour rule */
        MARK,
        /** a rule whose findings are errors (the template's requirements among them) */
        ERROR,
        /** a rule whose findings are warnings in the project */
        WARNING,
        /** comments nobody resolved, and sets sent back */
        COMMENTS,
        /** sets waiting for a reviewer */
        WAITING,
        /** approved or posted sets with rows changed since they were approved */
        CHANGES,
        /** approved rows (or rows ready to export) that were not exported as they are */
        EXPORT;

        /** A group of findings: its listings can be fixed in bulk. */
        public boolean fixable() {
            return this == MARK || this == ERROR || this == WARNING;
        }

        /** What a REVIEWER of a project sees. */
        public boolean reviewerSees() {
            return this == COMMENTS || this == WAITING;
        }

        public static Kind parse(String text) {
            for (Kind kind : values()) {
                if (kind.name().equalsIgnoreCase(text)) {
                    return kind;
                }
            }
            return null;
        }
    }

    /** The level a group is shown with, and the chip that filters by it; the order is the order of risk. */
    public enum Tier {
        TRADEMARK_HIGH, ERROR, TRADEMARK_MEDIUM, WARNING, REVIEW;

        public static Tier parse(String text) {
            for (Tier tier : values()) {
                if (tier.name().equalsIgnoreCase(text)) {
                    return tier;
                }
            }
            return null;
        }
    }

    /** Where the listings of a set stand, the most exposed first: the marketplace has them, or will soon, or not yet. */
    public enum Exposure {
        LIVE, EXPORTED, APPROVED, WAITING, DRAFT;

        public static Exposure of(ListingStatus status) {
            if (status == null) {
                return DRAFT;
            }
            return switch (status) {
                case LIVE -> LIVE;
                case EXPORTED -> EXPORTED;
                case APPROVED, READY_TO_EXPORT -> APPROVED;
                case IN_REVIEW -> WAITING;
                case DRAFT, CHANGES_REQUESTED -> DRAFT;
            };
        }
    }

    /**
     * One set (or one listing on its own) under one cause.
     *
     * @param rows      the rows of the set the cause is about (of findings: the listings that have them)
     * @param children  those of them that are not the parent of the set
     * @param high      a trademark finding of high risk is among them
     * @param freshRows the rows with a risk nobody has seen yet
     * @param since     when the cause appeared on this set; null when nothing says
     *
     * A unit can also stand for several sets of one cause that share a status and a person responsible, already added up ({@link #summary}): it names no account
     * and no set ({@code family} is null), and {@code sets} says how many it stands for.
     */
    public record Unit(UUID projectId, Kind kind, String key, UUID accountId, String accountName, Marketplace marketplace, String family, UUID rootId,
                       String rootSku, ListingStatus status, UUID ownerId, int rows, int children, boolean high, int freshRows, Instant since, String mark,
                       UUID watchlistEntry, String catalogVersion, String source, String pack, String ruleId, int openComments, int sets) {

        /** One set. */
        public Unit(UUID projectId, Kind kind, String key, UUID accountId, String accountName, Marketplace marketplace, String family, UUID rootId, String rootSku,
                    ListingStatus status, UUID ownerId, int rows, int children, boolean high, int freshRows, Instant since, String mark, UUID watchlistEntry,
                    String catalogVersion, String source, String pack, String ruleId, int openComments) {
            this(projectId, kind, key, accountId, accountName, marketplace, family, rootId, rootSku, status, ownerId, rows, children, high, freshRows, since, mark,
                    watchlistEntry, catalogVersion, source, pack, ruleId, openComments, 1);
        }

        /** Several sets of one cause with one status and one person responsible, added up. */
        public static Unit summary(UUID projectId, Kind kind, String key, Marketplace marketplace, ListingStatus status, UUID ownerId, int sets, int rows,
                                   int children, boolean high, int freshRows, Instant since, String mark, UUID watchlistEntry, String catalogVersion,
                                   String source, String pack, String ruleId) {
            return new Unit(projectId, kind, key, null, null, marketplace, null, null, null, status, ownerId, rows, children, high, freshRows, since, mark,
                    watchlistEntry, catalogVersion, source, pack, ruleId, 0, sets);
        }
    }

    /**
     * The score of a group and each of its parts, so the page can say why a group is where it is (ADR-073 §4).
     *
     * @param base       the points of the level
     * @param factor     the factor of the most exposed listing of the group
     * @param top        that exposure
     * @param topSets    how many sets of the group are that exposed
     * @param ageDays    whole days since the cause appeared
     * @param ageBonus   the points of the age
     * @param sizeBonus  the points of the number of children
     * @param total      {@code base * factor + ageBonus + sizeBonus}
     */
    public record Score(int base, double factor, Exposure top, int topSets, long ageDays, int ageBonus, int sizeBonus, double total) {
    }

    /** A group of work: one cause in one project. */
    public record Group(UUID projectId, Kind kind, String key, Tier tier, List<Unit> units, int sets, int children, int rows, int freshRows, Instant since,
                        Map<Exposure, Integer> exposure, List<UUID> owners, int unowned, int sentBack, int openComments, Score score) {

        public boolean fresh() {
            return freshRows > 0;
        }

        /** The first unit of the group: its mark, rule and source stand for the group. */
        public Unit lead() {
            return units.get(0);
        }

        public String id() {
            return projectId + "|" + kind + "|" + key;
        }
    }

    /** The groups made from the units of the queue, scored, in the order of the queue. */
    public static List<Group> groups(List<Unit> units, Instant now) {
        Map<String, List<Unit>> byCause = new LinkedHashMap<>();
        for (Unit unit : units) {
            byCause.computeIfAbsent(unit.projectId() + "|" + unit.kind() + "|" + unit.key(), k -> new ArrayList<>()).add(unit);
        }
        List<Group> groups = new ArrayList<>(byCause.size());
        byCause.values().forEach(list -> groups.add(QueueScoring.group(list, now)));
        groups.sort(QueueScoring.ORDER);
        return groups;
    }
}
