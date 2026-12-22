package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.queue.EvidenceService.Evidence;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Exposure;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Score;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Tier;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueScoring;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/** The words of the work queue and of the evidence, in the language of the request (ADR-073). Every sentence is a key of both bundles. */
@Component
@QueueEnabled
public class QueueViews {

    /** The level of a group: its code, its word and the shape of its chip. */
    public record TierView(String code, String label, String severity) {
    }

    /** One card of the queue. */
    public record Card(String id, String kind, String key, UUID projectId, String projectName, TierView tier, String title, String sourceLine, String owners,
                       String age, String statuses, boolean fresh, String freshText, List<String> why, String score, int sets, int children, boolean fixable,
                       boolean mayBulk, boolean mayAssign, boolean mayImpact, boolean evidence, String query) {
    }

    private final ConsoleMessages messages;

    private final ListingLinks links;

    public QueueViews(ConsoleMessages messages, ListingLinks links) {
        this.links = links;
        this.messages = messages;
    }

    public TierView tier(Tier tier) {
        String code = tier.name().toLowerCase(Locale.ROOT);
        String severity = switch (tier) {
            case TRADEMARK_HIGH, ERROR -> "severe";
            case TRADEMARK_MEDIUM, WARNING -> "caution";
            case REVIEW -> "note";
        };
        return new TierView(code, messages.get("queue.tier." + code), severity);
    }

    /** {@code kind=&key=&project=} of a group, for the address of its actions. */
    public static String query(UUID projectId, Kind kind, String key, boolean own) {
        return "project=" + projectId + "&kind=" + kind.name() + "&key=" + URLEncoder.encode(key, StandardCharsets.UTF_8) + "&scope=" + (own ? "mine" : "all");
    }

    public String ruleName(String ruleId) {
        return messages.getOrDefault("rules.name." + ruleId, ruleId);
    }

    public String marketplace(String marketplace) {
        return marketplace == null ? "" : messages.getOrDefault("queue.market." + marketplace.toLowerCase(Locale.ROOT), marketplace);
    }

    /** "Số bộ" and "số child" as they are said everywhere: "37 child ở 5 bộ". */
    public String counts(int children, int sets) {
        return messages.get("queue.counts", children, sets);
    }

    /** The mark a group is about, as it is shown: the watchlist entry's, else the catalog's. */
    public String markOf(Group group, Map<UUID, QueueStore.WatchEntry> entries) {
        Unit lead = group.lead();
        QueueStore.WatchEntry entry = lead.watchlistEntry() == null ? null : entries.get(lead.watchlistEntry());
        return entry != null ? entry.mark() : lead.mark();
    }

    /** The sentence that names the cause (ADR-073 §9). */
    public String title(Group group, Map<UUID, QueueStore.WatchEntry> entries, Map<UUID, String> projects) {
        String counts = counts(group.children(), group.sets());
        Unit lead = group.lead();
        return switch (group.kind()) {
            case MARK -> {
                String mark = markOf(group, entries);
                if (mark == null) {
                    yield messages.get("queue.title.context", ruleName(lead.ruleId()), counts);
                }
                String where = "WATCHLIST".equals(lead.source()) ? watchlistName(lead.watchlistEntry(), entries, projects)
                        : messages.get("queue.source.catalog", lead.catalogVersion() == null ? "—" : lead.catalogVersion());
                yield messages.get(group.fresh() ? "queue.title.mark.new" : "queue.title.mark", mark, where, counts);
            }
            case ERROR -> messages.get("queue.title.error", ruleName(lead.ruleId()), marketplace(lead.marketplace().name()), counts);
            case WARNING -> messages.get("queue.title.warning", ruleName(lead.ruleId()), marketplace(lead.marketplace().name()), counts);
            case COMMENTS -> messages.get("queue.title.comments", group.sentBack(), group.sets() - group.sentBack(), group.openComments());
            case WAITING -> messages.get("queue.title.waiting", group.sets(), group.rows());
            case CHANGES -> messages.get("queue.title.changes", group.rows(), group.sets());
            case EXPORT -> messages.get("queue.title.export", group.rows(), group.sets());
        };
    }

    private String watchlistName(UUID entryId, Map<UUID, QueueStore.WatchEntry> entries, Map<UUID, String> projects) {
        QueueStore.WatchEntry entry = entryId == null ? null : entries.get(entryId);
        if (entry == null) {
            return messages.get("queue.source.watchlist.gone");
        }
        return entry.projectId() == null ? messages.get("queue.source.watchlist.client")
                : messages.get("queue.source.watchlist.project", projects.getOrDefault(entry.projectId(), "—"));
    }

    /** Where a trademark group comes from: who added the watchlist entry and when, or the catalog version. */
    public String sourceLine(Group group, Map<UUID, QueueStore.WatchEntry> entries, Map<UUID, String> emails) {
        if (group.kind() != Kind.MARK) {
            return null;
        }
        Unit lead = group.lead();
        QueueStore.WatchEntry entry = lead.watchlistEntry() == null ? null : entries.get(lead.watchlistEntry());
        if (entry != null) {
            return messages.get("queue.source.added", actor(entry.addedBy(), emails), date(entry.addedAt()));
        }
        return "CATALOG".equals(lead.source()) && lead.catalogVersion() != null ? messages.get("queue.source.catalog.line", lead.catalogVersion()) : null;
    }

    /** {@code console:<account id>} as the e-mail, {@code api-key:<id>} as the key. */
    public String actor(String actor, Map<UUID, String> emails) {
        if (actor == null) {
            return "—";
        }
        if (actor.startsWith("console:")) {
            try {
                return emails.getOrDefault(UUID.fromString(actor.substring("console:".length())), messages.get("watchlist.actor.removed"));
            } catch (IllegalArgumentException e) {
                return actor;
            }
        }
        return actor.startsWith("api-key:") ? messages.get("watchlist.actor.key", actor.substring("api-key:".length())) : actor;
    }

    public String date(Instant instant) {
        return instant == null ? "—" : ConsoleDates.dateTime(messages, instant);
    }

    /** Who is responsible for the sets of a group: up to two e-mails, then how many more; and how many sets nobody has. */
    public String owners(Group group, Map<UUID, String> emails) {
        List<String> names = group.owners().stream().map(id -> emails.getOrDefault(id, "—")).sorted().toList();
        List<String> parts = new ArrayList<>();
        if (!names.isEmpty()) {
            parts.add(names.stream().limit(2).collect(Collectors.joining(", ")) + (names.size() > 2 ? " " + messages.get("queue.owners.more", names.size() - 2) : ""));
        }
        if (group.unowned() > 0) {
            parts.add(messages.get("queue.owners.none", group.unowned()));
        }
        return String.join(" · ", parts);
    }

    public String age(long days) {
        return days <= 0 ? messages.get("queue.age.today") : messages.get("queue.age.days", days);
    }

    public String exposure(Exposure exposure) {
        return messages.get("queue.exposure." + exposure.name().toLowerCase(Locale.ROOT));
    }

    /** How the sets of a group stand, the most exposed first: "Đang bán 2 · Nháp 3". */
    public String statuses(Map<Exposure, Integer> sets) {
        return sets.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e -> exposure(e.getKey()) + " " + number(e.getValue()))
                .collect(Collectors.joining(" · "));
    }

    public String number(long value) {
        return NumberFormat.getIntegerInstance(LocaleContextHolder.getLocale()).format(value);
    }

    private String decimal(double value) {
        NumberFormat format = NumberFormat.getNumberInstance(LocaleContextHolder.getLocale());
        format.setMaximumFractionDigits(2);
        return format.format(value);
    }

    /** "Vì sao ở đây": each part of the score (ADR-073 §4). */
    public List<String> why(Group group) {
        Score score = group.score();
        List<String> lines = new ArrayList<>();
        lines.add(messages.get("queue.why.base", tier(group.tier()).label(), messages.get("queue.why.kind." + group.kind().name().toLowerCase(Locale.ROOT)),
                score.base()));
        lines.add(messages.get("queue.why.factor", decimal(score.factor()), exposure(score.top()), score.topSets()));
        lines.add(messages.get("queue.why.age", score.ageBonus(), age(score.ageDays()), QueueScoring.AGE_CAP));
        lines.add(messages.get("queue.why.size", score.sizeBonus(), group.children(), QueueScoring.CHILDREN_PER_POINT, QueueScoring.SIZE_CAP));
        lines.add(messages.get("queue.why.total", score.base(), decimal(score.factor()), score.ageBonus(), score.sizeBonus(), decimal(score.total())));
        return lines;
    }

    public String scoreText(Group group) {
        return decimal(group.score().total());
    }

    // ------------------------------------------------------------------ the evidence

    /** One line of the evidence: a label and a value, with an address when the value is a link. */
    public record Fact(String label, String value, String href) {
    }

    public record VerdictLine(String verdict, String who, String at, String note, String sku, String href) {
    }

    public record EvidenceView(String title, String sku, String listingHref, String message, List<Fact> rule, List<Fact> trademark, List<Fact> watchlist,
                               List<Fact> template, String rate, List<VerdictLine> recent) {
    }

    public EvidenceView evidence(Evidence evidence, String ruleSource, String levelWhy, String sentence, Map<UUID, String> emails) {
        String rule = evidence.finding().ruleId();
        List<Fact> facts = new ArrayList<>();
        facts.add(new Fact(messages.get("evidence.rule.id"), ruleName(rule) + " (" + rule + ")", null));
        String source = evidence.finding().source().name().toLowerCase(Locale.ROOT);
        facts.add(new Fact(messages.get("evidence.rule.source"), ruleSource != null ? ruleSource
                : messages.get("workspace.audit.source." + (RuleIds.FAMOUS_NAME.equals(rule) ? rule : source)), null));
        String level = evidence.finding().level().code();
        facts.add(new Fact(messages.get("evidence.rule.level"), messages.get("reaudit.level." + level), null));
        facts.add(new Fact(messages.get("evidence.rule.why"), levelWhy != null ? levelWhy : messages.get("evidence.rule.why." + source), null));
        List<Fact> trademark = new ArrayList<>();
        var mark = evidence.trademark();
        if (mark != null) {
            trademark.add(new Fact(messages.get("evidence.tm.mark"), orDash(mark.mark()), null));
            trademark.add(new Fact(messages.get("evidence.tm.serial"), orDash(mark.serial()), null));
            trademark.add(new Fact(messages.get("evidence.tm.status"), mark.catalogStatus() == null ? messages.get("evidence.tm.unknown")
                    : messages.getOrDefault("evidence.tm.status." + mark.catalogStatus().toLowerCase(Locale.ROOT), mark.catalogStatus()), null));
            if (mark.tsdrStatus() != null) {
                trademark.add(new Fact(messages.get("evidence.tm.tsdr"), mark.tsdrStatus() + (mark.tsdrDate() == null ? "" : " (" + mark.tsdrDate() + ")"), null));
            }
            trademark.add(new Fact(messages.get("evidence.tm.classes"), mark.classes().isEmpty() ? messages.get("evidence.tm.unknown")
                    : mark.classes().stream().map(String::valueOf).collect(Collectors.joining(", ")), null));
            trademark.add(new Fact(messages.get("evidence.tm.owner"), messages.get("evidence.tm.notkept"), null));
            trademark.add(new Fact(messages.get("evidence.tm.filed"), messages.get("evidence.tm.notkept"), null));
            if (mark.catalogVersion() != null) {
                trademark.add(new Fact(messages.get("evidence.tm.catalog"), mark.catalogVersion(), null));
            }
            trademark.add(new Fact(messages.get("evidence.tm.official"), mark.officialUrl() == null ? messages.get("evidence.tm.nolink")
                    : messages.get("evidence.tm.official.open"), mark.officialUrl()));
        }
        List<Fact> watch = new ArrayList<>();
        var entry = evidence.watch();
        if (entry != null) {
            watch.add(new Fact(messages.get("evidence.watch.list"), messages.get(entry.projectId() == null ? "queue.source.watchlist.client"
                    : "evidence.watch.list.project"), null));
            watch.add(new Fact(messages.get("evidence.watch.mark"), entry.mark() + (entry.aliases().isEmpty() ? "" : " (" + String.join(", ", entry.aliases()) + ")"),
                    null));
            watch.add(new Fact(messages.get("evidence.watch.by"), actor(entry.addedBy(), emails), null));
            watch.add(new Fact(messages.get("evidence.watch.at"), date(entry.addedAt()), null));
            watch.add(new Fact(messages.get("evidence.watch.reason"), entry.note() == null ? messages.get("evidence.watch.noreason") : entry.note(), null));
        }
        List<Fact> template = new ArrayList<>();
        var column = evidence.template();
        if (column != null) {
            template.add(new Fact(messages.get("evidence.template.column"), column.column(), null));
            template.add(new Fact(messages.get("evidence.template.raw"), column.raw() == null ? "—" : column.raw(), null));
            template.add(new Fact(messages.get("evidence.template.file"), orDash(column.template()), null));
            template.add(new Fact(messages.get("evidence.template.version"), "v" + column.version(), null));
            template.add(new Fact(messages.get("evidence.template.sheet"), orDash(column.sheet()), null));
            if (column.manual()) {
                template.add(new Fact(messages.get("evidence.template.manual"), orDash(column.by()) + " — " + orDash(column.reason()), null));
            }
        }
        long[] counts = evidence.verdicts();
        String rate = counts[0] == 0 ? messages.get("evidence.rate.none", evidence.feedbackDays())
                : messages.get("evidence.rate", decimal(100.0 * counts[1] / counts[0]), counts[1], counts[0], evidence.feedbackDays());
        List<VerdictLine> recent = evidence.recent().stream().map(v -> new VerdictLine(messages.getOrDefault("evidence.verdict." + v.verdict().toLowerCase(Locale.ROOT),
                v.verdict()), v.by() == null ? "—" : emails.getOrDefault(v.by(), "—"), date(v.at()), v.note(), v.sku(),
                links.open(v.listingId()))).toList();
        return new EvidenceView(messages.get("evidence.title", ruleName(rule)), evidence.sku(),
                evidence.listingId() == null ? null : links.open(evidence.listingId()), sentence, facts, trademark, watch, template, rate, recent);
    }

    // ------------------------------------------------------------------ the impact (component impactPreview)

    public record Figure(String code, String label, String value, String severity) {
    }

    public record StatusLine(String label, int sets, int rows) {
    }

    public record CellView(String column, String before, String after) {
    }

    public record SampleRow(String sku, String account, String href, String result, String severity, List<CellView> cells) {
    }

    /**
     * What the component impactPreview shows: a sentence, figures (each a word and a number, a severity for its shape), how the sets stand, sentences about what
     * would happen, and a sample of rows with their cells.
     */
    public record ImpactView(String headline, List<Figure> figures, List<StatusLine> statuses, List<String> notes, List<SampleRow> sample) {
    }

    public Figure figure(String code, long value, String severity) {
        return new Figure(code, messages.get("impact.figure." + code), number(value), severity);
    }

    public List<StatusLine> statusLines(Map<Exposure, Integer> sets, Map<Exposure, Integer> rows) {
        List<StatusLine> lines = new ArrayList<>();
        for (Exposure exposure : Exposure.values()) {
            if (sets.containsKey(exposure) || rows.containsKey(exposure)) {
                lines.add(new StatusLine(exposure(exposure), sets.getOrDefault(exposure, 0), rows.getOrDefault(exposure, 0)));
            }
        }
        return lines;
    }

    private static String orDash(String text) {
        return text == null || text.isBlank() ? "—" : text;
    }
}
