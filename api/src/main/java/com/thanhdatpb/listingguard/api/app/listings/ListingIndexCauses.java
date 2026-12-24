package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.listings.ListingAttention.Cause;
import com.thanhdatpb.listingguard.api.app.listings.ListingAttention.Item;
import com.thanhdatpb.listingguard.api.app.listings.ListingAttention.Severity;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.Action;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView.CauseRow;
import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.QueueViews;
import com.thanhdatpb.listingguard.api.trademark.CatalogDates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Tier;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueScoring;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * The list of listings by cause (ADR-125): one row for a mark, a rule or the comments of the reviewers, how many of the listings the person looks at have it, and the one
 * step that deals with all of them. It is made of the units of the work queue the list by listing is made of ({@link ListingAttention}), so the two never disagree, and it
 * leads to the bulk fix of ADR-073, which shows every change before anything is written.
 */
@Service
@AppNavEnabled
class ListingIndexCauses {

    static final String VIEW = "cause";

    /**
     * What the person looks at.
     *
     * @param sets      the sets the filters and the tab keep, by the id of their root
     * @param attention whether only what a set needs attention for counts: the tab "Cần xử lý"
     * @param cause     the cause the person chose, null for all of them
     * @param account   the account they chose, null for all of them
     * @param own       whether they look at their own listings
     * @param project   the project of the list, null when it is of several
     * @param comments  the address of the listings a reviewer wrote on, under the same filters; the project goes at its end
     */
    record Asked(Set<UUID> sets, boolean attention, Cause cause, UUID account, boolean own, UUID project, String comments) {
    }

    record Found(List<CauseRow> rows, int total) {
    }

    /** What to fix now first, then what a person wrote, then what is worth a look; within one of them the order of the queue. */
    private static final Comparator<Group> WORST = Comparator.<Group>comparingInt(group -> fix(group) ? 0 : group.tier() == Tier.REVIEW ? 1 : 2)
            .thenComparing(QueueScoring.ORDER);

    private final ObjectProvider<QueueService> queue;
    private final ObjectProvider<QueueViews> views;
    private final WorkspaceAccess access;
    private final CatalogDates dates;
    private final ConsoleMessages messages;

    ListingIndexCauses(ObjectProvider<QueueService> queue, ObjectProvider<QueueViews> views, WorkspaceAccess access, CatalogDates dates, ConsoleMessages messages) {
        this.queue = queue;
        this.views = views;
        this.access = access;
        this.dates = dates;
        this.messages = messages;
    }

    /** Whether the list can be shown by cause: there is a queue to make it of. */
    boolean on() {
        return queue.getIfAvailable() != null && views.getIfAvailable() != null;
    }

    private static boolean fix(Group group) {
        return group.tier() == Tier.TRADEMARK_HIGH || group.tier() == Tier.ERROR;
    }

    /** The units of the sets the person looks at, of the cause they chose. */
    static List<Unit> kept(List<Unit> units, Asked asked, Instant now) {
        return units.stream().filter(unit -> {
            Item item = unit.rootId() != null && asked.sets().contains(unit.rootId()) ? ListingAttention.item(unit, now) : null;
            return item != null && (!asked.attention() || item.severity() != Severity.WATCH)
                    && (asked.cause() == null || (asked.cause() == Cause.BLOCKED ? item.severity() == Severity.NOW : item.cause() == asked.cause()));
        }).toList();
    }

    /** One page of the causes; at most one statement, for the days of the data. */
    Found page(Actor actor, List<Unit> units, Asked asked, Instant now, int number, int size) {
        List<Group> groups = QueueModels.groups(kept(units, asked, now), now).stream().sorted(WORST).toList();
        List<Group> shown = groups.stream().skip((long) (number - 1) * size).limit(size).toList();
        Map<String, LocalDate> days = dates.of(shown.stream().flatMap(group -> group.units().stream()).map(Unit::catalogVersion).filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        Map<UUID, String> projects = asked.project() != null ? Map.of()
                : access.projects().visibleProjects(actor).stream().collect(Collectors.toMap(Project::id, Project::name));
        return new Found(shown.stream().map(group -> row(actor, group, units, asked, days, projects)).toList(), groups.size());
    }

    /**
     * How many sets the page behind the next step is about. A bulk fix is of a cause in a project: the tab, the brand and the words that were searched for narrow the list
     * and not the fix.
     */
    private static int covers(Actor actor, Group group, List<Unit> units, boolean own, UUID account) {
        return (int) units.stream().filter(unit -> unit.kind() == group.kind() && unit.key().equals(group.key()) && unit.projectId().equals(group.projectId())
                && (!own || actor.accountId().equals(unit.ownerId())) && (account == null || account.equals(unit.accountId())))
                .map(Unit::rootId).filter(Objects::nonNull).distinct().count();
    }

    private CauseRow row(Actor actor, Group group, List<Unit> units, Asked asked, Map<String, LocalDate> days, Map<UUID, String> projects) {
        boolean fix = fix(group);
        Action action = action(actor, group, asked);
        int covers = group.kind() == Kind.COMMENTS ? 0 : covers(actor, group, units, asked.own(), action.code().equals("BULK") ? asked.account() : null);
        return new CauseRow(group.id(), new Coded(fix ? "FIX" : "WATCH", messages.get(fix ? "app.level.fix" : "app.level.watch")), title(group), source(group, days),
                projects.getOrDefault(group.projectId(), ""), group.sets(), count(group), views.getObject().statuses(group.exposure()), action,
                covers > group.sets() ? messages.get("app.listings.by.covers", covers) : null);
    }

    private String title(Group group) {
        Unit lead = group.lead();
        if (group.kind() == Kind.COMMENTS) {
            return messages.get("app.listings.by.comments");
        }
        if (group.kind() == Kind.MARK && lead.mark() != null) {
            return messages.get("app.causes.mark", lead.mark().strip());
        }
        String rule = views.getObject().ruleName(lead.ruleId());
        // a rule belongs to a marketplace, and what a copy left behind does not
        return group.kind() == Kind.MARK || group.key().contains(":ANY:") ? rule
                : messages.get("app.listings.by.rule", rule, views.getObject().marketplace(lead.marketplace().name()));
    }

    private String count(Group group) {
        if (group.kind() == Kind.COMMENTS) {
            return group.openComments() == 0 ? "" : messages.get("app.listings.by.comments.open", group.openComments());
        }
        return group.rows() == 1 ? messages.get("app.causes.row.one") : messages.get("app.causes.row.many", group.rows());
    }

    /** Where the cause comes from, and the oldest day of the data its listings were checked with. */
    private String source(Group group, Map<String, LocalDate> days) {
        Unit lead = group.lead();
        if (group.kind() == Kind.COMMENTS) {
            return "";
        }
        String source = TemplateFinding.PACK.equals(lead.pack()) ? messages.get("app.listings.by.template")
                : messages.get("workspace.audit.source." + (ListingAuditor.TAKEDOWN_PACK.equals(lead.pack()) ? "taken_down"
                        : RuleIds.FAMOUS_NAME.equals(lead.ruleId()) ? RuleIds.FAMOUS_NAME : lead.source().toLowerCase(Locale.ROOT)));
        return group.units().stream().map(Unit::catalogVersion).filter(Objects::nonNull).map(days::get).filter(Objects::nonNull).min(Comparator.naturalOrder())
                .map(day -> messages.get("app.causes.at", source, messages.get("app.finding.data_of", messages.date(day.atStartOfDay(messages.zone()).toInstant()))))
                .orElse(source);
    }

    /** The bulk fix for whoever may fix the cause in what they look at, else what it is in. A picture has no text a bulk fix could change. */
    private Action action(Actor actor, Group group, Asked asked) {
        if (group.kind() == Kind.COMMENTS) {
            return new Action("LIST", messages.get("app.listings.by.comments.list"), asked.comments() + group.projectId());
        }
        String page = AppWebRoutes.LISTINGS.path() + "/bulk-fix";
        String query = "?" + QueueViews.query(group.projectId(), group.kind(), group.key(), asked.own());
        return queue.getObject().mayFix(actor, group.projectId(), asked.own()) && !ListingAuditor.TAKEDOWN_PACK.equals(group.lead().pack())
                ? new Action("BULK", messages.get("app.listings.bulk.fix"), page + query + (asked.account() == null ? "" : "&account=" + asked.account()))
                : new Action("IMPACT", messages.get("app.listings.by.impact"), page + "/impact" + query);
    }
}
