package com.thanhdatpb.listingguard.api.app.overview;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.check.MarketplaceNotYetSupportedException;
import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.check.UnknownMarketplaceException;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.PhraseConsoleMetrics;
import com.thanhdatpb.listingguard.api.console.StatsCsv;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Table;
import com.thanhdatpb.listingguard.api.feedback.FeedbackStats;
import com.thanhdatpb.listingguard.api.feedback.FeedbackStatsService;
import com.thanhdatpb.listingguard.api.report.HealthReport;
import com.thanhdatpb.listingguard.api.report.HealthReportService;
import com.thanhdatpb.listingguard.api.report.InvalidReportPeriodException;
import com.thanhdatpb.listingguard.api.report.ReportPeriodTooLongException;
import com.thanhdatpb.listingguard.api.report.ReportQuery;
import com.thanhdatpb.listingguard.api.rewrite.RewriteRunStore;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * "Tổng quan · Báo cáo": the health report of the client (ADR-018) and the verdicts of the reviewers on the findings (ADR-034) for one period, as parts a screen
 * only has to draw. The numbers are those of {@code GET /api/v1/reports/summary} and {@code GET /api/v1/feedback/stats}; the sentences are written here, in the
 * language of the viewer, so the screen holds no rule. The client is the viewer's own: there is no parameter that names another. A period or a marketplace that
 * cannot be used is an {@code error} of the answer, not a failure.
 */
@Service
@AppNavEnabled
public class ReportScreen {

    /** The longest date text echoed back into the form after a refusal. */
    private static final int ECHO_LIMIT = 32;
    private static final String DASH = "—";
    private static final String PATH = "/app-api/overview/report.csv";

    private final HealthReportService reports;
    private final FeedbackStatsService stats;
    private final NormalizerRegistry normalizers;
    private final TrademarkRulesets trademarkRulesets;
    private final ConsoleMessages messages;
    private final ScreenAccess screens;
    private final Environment environment;
    private final ObjectProvider<PhraseConsoleMetrics> phrases;
    private final ObjectProvider<RewriteRunStore> rewrites;

    ReportScreen(HealthReportService reports, FeedbackStatsService stats, NormalizerRegistry normalizers, TrademarkRulesets trademarkRulesets,
                 ConsoleMessages messages, ScreenAccess screens, Environment environment, ObjectProvider<PhraseConsoleMetrics> phrases,
                 ObjectProvider<RewriteRunStore> rewrites) {
        this.reports = reports;
        this.stats = stats;
        this.normalizers = normalizers;
        this.trademarkRulesets = trademarkRulesets;
        this.messages = messages;
        this.screens = screens;
        this.environment = environment;
        this.phrases = phrases;
        this.rewrites = rewrites;
    }

    public boolean enabled() {
        return AppWebRoutes.OVERVIEW.enabled(environment);
    }

    /** The file of the statistics for a period; {@code ok} is false when the period was refused and the body then says why, as text. */
    public record Download(boolean ok, String name, byte[] body) {
    }

    /**
     * The health report for the period, from the API's own summary (about fifteen statements by itself). Empty: this person may not read the report. The
     * verdicts are another request ({@link #readVerdicts}), so no single request of the screen carries both.
     */
    public Optional<OverviewViews.Report> read(Viewer viewer, String from, String to, String marketplace) {
        if (!screens.open(viewer, ScreenId.REPORT)) {
            return Optional.empty();
        }
        List<OverviewViews.Choice> choices = choices();
        String limit = messages.get("report.note.days", reports.limits().maxDays());
        try {
            ReportQuery query = query(from, to, marketplace);
            HealthReport report = reports.summary(viewer.clientId(), query);
            return Optional.of(new OverviewViews.Report(query.from().toString(), query.to().toString(), query.marketplace() == null ? "" : query.marketplace(),
                    choices, limit, null, period(report), coverage(report.coverageNote(), query.from()), report.coverageNote().complete(), csvAddress(query),
                    health(report)));
        } catch (InvalidReportPeriodException | ReportPeriodTooLongException | UnknownMarketplaceException | MarketplaceNotYetSupportedException e) {
            return Optional.of(refused(choices, limit, from, to, e));
        }
    }

    /** The verdicts of the reviewers on the findings for the period (ADR-034), the use of the rewrite and the phrase screening of its weeks. */
    public Optional<OverviewViews.Report> readVerdicts(Viewer viewer, String from, String to, String marketplace) {
        if (!screens.open(viewer, ScreenId.REPORT)) {
            return Optional.empty();
        }
        List<OverviewViews.Choice> choices = choices();
        String limit = messages.get("report.note.days", reports.limits().maxDays());
        try {
            ReportQuery query = query(from, to, marketplace);
            FeedbackStats feedback = stats.stats(viewer.clientId(), query);
            return Optional.of(new OverviewViews.Report(query.from().toString(), query.to().toString(), query.marketplace() == null ? "" : query.marketplace(),
                    choices, limit, null, null, null, true, csvAddress(query), verdicts(viewer, feedback, query)));
        } catch (InvalidReportPeriodException | ReportPeriodTooLongException | UnknownMarketplaceException | MarketplaceNotYetSupportedException e) {
            return Optional.of(refused(choices, limit, from, to, e));
        }
    }

    private List<OverviewViews.Choice> choices() {
        List<OverviewViews.Choice> choices = new ArrayList<>();
        choices.add(new OverviewViews.Choice("", messages.get("report.form.all")));
        normalizers.supported().forEach(code -> choices.add(new OverviewViews.Choice(code, code)));
        return choices;
    }

    private OverviewViews.Report refused(List<OverviewViews.Choice> choices, String limit, String from, String to, RuntimeException e) {
        return new OverviewViews.Report(echo(from), echo(to), "", choices, limit, problem(e), null, null, false, null, List.of());
    }

    /** The statistics of the verdicts as the CSV the console gave, for a report to a manager. Empty: this person may not read the report. */
    public Optional<Download> csv(Viewer viewer, String from, String to, String marketplace) {
        if (!screens.open(viewer, ScreenId.REPORT)) {
            return Optional.empty();
        }
        try {
            ReportQuery query = query(from, to, marketplace);
            String csv = StatsCsv.csv(messages, stats.stats(viewer.clientId(), query));
            PhraseConsoleMetrics metrics = phrases.getIfAvailable();
            if (metrics != null) {
                StringBuilder both = new StringBuilder(csv).append("\r\n");
                PhraseConsoleMetrics.appendCsv(both, messages, metrics.weeks(viewer.clientId(), query));
                csv = both.toString();
            }
            return Optional.of(new Download(true, "listing-guard-feedback-" + query.from() + "-" + query.to() + ".csv", csv.getBytes(StandardCharsets.UTF_8)));
        } catch (InvalidReportPeriodException | ReportPeriodTooLongException | UnknownMarketplaceException | MarketplaceNotYetSupportedException e) {
            return Optional.of(new Download(false, null, problem(e).getBytes(StandardCharsets.UTF_8)));
        }
    }

    private ReportQuery query(String from, String to, String marketplace) {
        return blank(from) && blank(to) ? reports.defaultQuery(marketplace) : reports.query(from, to, marketplace);
    }

    private static String csvAddress(ReportQuery query) {
        return PATH + "?from=" + query.from() + "&to=" + query.to() + (query.marketplace() == null ? "" : "&marketplace=" + query.marketplace());
    }

    // ------------------------------------------------------------------ the health report

    private List<OverviewViews.Section> health(HealthReport report) {
        HealthReport.ListingRulesView rules = report.packs().listingRules();
        HealthReport.TrademarkRiskView trademark = report.packs().trademarkRisk();
        HealthReport.VariationChecksView variation = report.packs().variationChecks();
        HealthReport.PersonalizationView personalization = report.packs().personalizationScreening();
        List<OverviewViews.Section> sections = new ArrayList<>();
        sections.add(section("figures", messages.get("report.figures.heading"), null,
                List.of(Figure.of("fig-listing", messages.get("report.fig.listing"), String.valueOf(rules.checks())),
                        new Figure("fig-error", messages.get("report.fig.error"), String.valueOf(rules.findings().get(0).checksAffected()), null, null,
                                messages.get("report.fig.error.note", rules.findings().get(0).findings())),
                        Figure.of("fig-ready", messages.get("report.fig.ready"), rate(rules.readiness().readyRate())),
                        Figure.of("fig-trademark", messages.get("report.fig.trademark"), String.valueOf(trademark.checks())),
                        Figure.of("fig-high", messages.get("report.fig.high"), String.valueOf(trademark.riskLevels().get("HIGH"))),
                        new Figure("fig-rate", messages.get("report.fig.rate"), percent(report.feedback().falsePositiveRate()), null, null,
                                messages.get("report.fig.rate.note", report.feedback().verdicts()))),
                List.of(), List.of()));
        sections.add(section("packs", messages.get("report.overview.heading"), messages.get("report.overview.note"), List.of(),
                List.of(new Table("packs", messages.get("report.overview.heading"),
                        List.of(new Column(messages.get("report.col.pack"), false), new Column(messages.get("report.col.results"), true),
                                new Column(messages.get("report.col.status"), false)),
                        List.of(pack("listing-rules", rules.checks(), rules.statuses()), pack("trademark-risk", trademark.checks(), trademark.completeness()),
                                pack("variation-checks", variation.checks(), variation.completeness()),
                                pack("personalization-screening", personalization.checks(), personalization.completeness())),
                        null)), List.of()));
        sections.add(weeks(report));
        sections.add(section("listing-rules", "listing-rules", messages.get("report.readiness.note"), List.of(),
                List.of(severities("listing-rules-severity", rules.findings()), readiness(rules.readiness()), rules("listing-rules-top", rules.topRules())),
                List.of()));
        sections.add(section("trademark-risk", "trademark-risk", messages.get("report.trademark.unknown.note"), List.of(),
                List.of(counts("risk-levels", messages.get("report.trademark.levels.heading"), messages.get("report.col.risklevel"), trademark.riskLevels()),
                        marks(trademark.topMarks()), disclaimer()), List.of()));
        sections.add(section("variation-checks", "variation-checks", null, List.of(),
                List.of(severities("variation-severity", variation.findings()), rules("variation-top", variation.topRules())), List.of()));
        sections.add(section("personalization-screening", "personalization-screening", messages.get("report.pers.nomarks"), List.of(),
                List.of(new Table("personalization-scan", messages.get("report.pers.scan"),
                                List.of(new Column(messages.get("report.col.pack"), false), new Column(messages.get("report.col.status"), false)),
                                List.of(List.of(Cell.text(messages.get("report.pers.scan")), Cell.text(join(personalization.trademarkStatus()))),
                                        List.of(Cell.text(messages.get("report.pers.risk")), Cell.text(join(personalization.trademarkRiskLevels())))), null),
                        severities("personalization-severity", personalization.findings()), rules("personalization-top", personalization.topRules())),
                List.of()));
        sections.add(feedback(report.feedback()));
        sections.add(reaudit(report.reaudit()));
        sections.add(versions(report.versions()));
        return sections;
    }

    private OverviewViews.Section weeks(HealthReport report) {
        List<HealthReport.WeekView> weeks = report.byWeek();
        OverviewViews.Chart chart = new OverviewViews.Chart("weeks", messages.get("report.week.heading"), false,
                weeks.stream().map(HealthReport.WeekView::isoWeek).toList(),
                List.of(new OverviewViews.Series(messages.get("report.week.col.ruleresults"), weeks.stream().map(week -> week.listingRules().checks()).toList())));
        List<Column> columns = List.of(new Column(messages.get("report.week.col.week"), false), new Column(messages.get("report.week.col.days"), false),
                new Column(messages.get("report.week.col.partial"), false), new Column(messages.get("report.week.col.ruleresults"), true), new Column("ERROR", true),
                new Column("WARNING", true), new Column(messages.get("report.week.col.ready"), true), new Column(messages.get("report.week.col.mean"), true),
                new Column(messages.get("report.week.col.trademark"), true), new Column("HIGH", true), new Column("MEDIUM", true), new Column("LOW", true),
                new Column("UNKNOWN", true), new Column(messages.get("report.week.col.variation"), true), new Column(messages.get("report.week.col.screenings"), true));
        List<List<Cell>> rows = weeks.stream().map(week -> List.of(Cell.text(week.isoWeek()),
                Cell.text(week.from() + " " + messages.get("report.overview.to") + " " + week.to()),
                Cell.text(messages.get(week.partial() ? "report.week.yes" : "report.week.no")),
                Cell.number(String.valueOf(week.listingRules().checks())), Cell.number(String.valueOf(week.listingRules().findings().get(0).findings())),
                Cell.number(String.valueOf(week.listingRules().findings().get(1).findings())), Cell.number(rate(week.listingRules().readiness().readyRate())),
                Cell.number(score(week.listingRules().readiness().averageScore())), Cell.number(String.valueOf(week.trademarkRisk().checks())),
                Cell.number(String.valueOf(week.trademarkRisk().riskLevels().get("HIGH"))), Cell.number(String.valueOf(week.trademarkRisk().riskLevels().get("MEDIUM"))),
                Cell.number(String.valueOf(week.trademarkRisk().riskLevels().get("LOW"))), Cell.number(String.valueOf(week.trademarkRisk().riskLevels().get("UNKNOWN"))),
                Cell.number(String.valueOf(week.variationChecks().checks())), Cell.number(String.valueOf(week.personalizationScreening().checks())))).toList();
        return section("by-week", messages.get("report.week.heading"), messages.get("report.week.note") + " " + messages.get("report.chart.note"), List.of(),
                List.of(new Table("weeks-table", messages.get("report.week.table"), columns, rows, null)), weeks.isEmpty() ? List.of() : List.of(chart));
    }

    private OverviewViews.Section feedback(HealthReport.FeedbackSummaryView feedback) {
        HealthReport.FalsePositiveRankingView top = feedback.topFalsePositiveRules();
        List<List<Cell>> rows = top.items().stream().map(item -> List.of(Cell.text(item.pack()), Cell.text(rule(item.ruleId())),
                Cell.number(String.valueOf(item.falsePositives())), Cell.number(String.valueOf(item.verdicts())), Cell.number(percent(item.falsePositiveRate())))).toList();
        return section("feedback", messages.get("report.feedback.heading"), messages.get("report.feedback.note"),
                List.of(Figure.of("verdicts", messages.get("report.feedback.verdicts"), String.valueOf(feedback.verdicts())),
                        Figure.of("correct", messages.get("feedback.verdict.correct"), String.valueOf(feedback.byVerdict().get("CORRECT"))),
                        Figure.of("false-positive", messages.get("feedback.verdict.false-positive"), String.valueOf(feedback.byVerdict().get("FALSE_POSITIVE"))),
                        Figure.of("not-useful", messages.get("feedback.verdict.not-useful"), String.valueOf(feedback.byVerdict().get("NOT_USEFUL"))),
                        Figure.of("rate", messages.get("report.feedback.rate"), percent(feedback.falsePositiveRate()))),
                List.of(new Table("feedback-top", messages.get("report.feedback.top"),
                        List.of(new Column(messages.get("report.col.pack"), false), new Column(messages.get("report.col.rule"), false),
                                new Column(messages.get("stats.col.falsepositive"), true), new Column(messages.get("stats.col.verdicts"), true),
                                new Column(messages.get("stats.col.rate"), true)), rows, messages.get("report.feedback.none"))), List.of());
    }

    private OverviewViews.Section reaudit(HealthReport.ReauditSummaryView reaudit) {
        return section("reaudit", messages.get("report.reaudit.heading"), messages.get("report.reaudit.note"),
                List.of(Figure.of("runs", messages.get("report.reaudit.runs"), String.valueOf(reaudit.runs())),
                        Figure.of("clients", messages.get("report.reaudit.clients"), String.valueOf(reaudit.clients())),
                        Figure.of("listings", messages.get("report.reaudit.listings"), String.valueOf(reaudit.listingsChecked())),
                        Figure.of("findings", messages.get("report.reaudit.findings"), String.valueOf(reaudit.findings())),
                        Figure.of("new", messages.get("report.reaudit.new"), String.valueOf(reaudit.newFindings())),
                        Figure.of("catalog", messages.get("report.reaudit.catalog"),
                                reaudit.servedCatalog() == null ? messages.get("reaudit.catalog.none") : reaudit.servedCatalog()),
                        Figure.of("due", messages.get("report.reaudit.due"), reaudit.scopesToReaudit() == null ? DASH : String.valueOf(reaudit.scopesToReaudit()))),
                List.of(), List.of());
    }

    private OverviewViews.Section versions(HealthReport.VersionsView versions) {
        List<List<Cell>> rows = versions.rulesets().stream()
                .map(ruleset -> List.of(Cell.text(ruleset.pack()), Cell.text(ruleset.marketplace()), Cell.text(ruleset.version()))).toList();
        HealthReport.CatalogView catalog = versions.trademarkCatalog();
        return section("versions", messages.get("report.versions.heading"),
                messages.get("report.versions.catalog") + " " + catalog.state() + (catalog.version() == null ? "" : " (" + catalog.version() + ")") + ". "
                        + messages.get("report.versions.older"),
                List.of(), List.of(new Table("versions-table", messages.get("report.versions.heading"),
                        List.of(new Column(messages.get("report.col.pack"), false), new Column(messages.get("report.col.marketplace"), false),
                                new Column(messages.get("report.col.ruleset"), false)), rows, null)), List.of());
    }

    // ------------------------------------------------------------------ the verdicts

    private List<OverviewViews.Section> verdicts(Viewer viewer, FeedbackStats feedback, ReportQuery query) {
        List<OverviewViews.Section> sections = new ArrayList<>();
        FeedbackStats.VerdictTotalsView totals = feedback.totals();
        sections.add(section("stats-totals", messages.get("stats.totals.heading"), messages.get("stats.note"),
                List.of(Figure.of("stat-verdicts", messages.get("stats.col.verdicts"), String.valueOf(totals.verdicts())),
                        Figure.of("stat-correct", messages.get("feedback.verdict.correct"), String.valueOf(totals.byVerdict().get("CORRECT"))),
                        Figure.of("stat-false-positive", messages.get("feedback.verdict.false-positive"), String.valueOf(totals.byVerdict().get("FALSE_POSITIVE"))),
                        Figure.of("stat-not-useful", messages.get("feedback.verdict.not-useful"), String.valueOf(totals.byVerdict().get("NOT_USEFUL"))),
                        Figure.of("stat-rate", messages.get("stats.col.rate"), percent(totals.falsePositiveRate()))), List.of(), List.of()));
        RewriteRunStore rewrite = rewrites.getIfAvailable();
        if (rewrite != null) {
            RewriteRunStore.Usage usage = rewrite.usage(viewer.clientId(), query.start(), query.endExclusive());
            sections.add(section("stats-rewrite", messages.get("stats.rewrite.heading"),
                    messages.get("stats.rewrite.note") + " " + messages.get("stats.rewrite.rounds.note", usage.safeInRoundOne(), usage.runs(),
                            usage.reachedLaterRound(), usage.safeInLaterRound()),
                    List.of(Figure.of("stat-rewrite-runs", messages.get("stats.rewrite.runs"), String.valueOf(usage.runs())),
                            Figure.of("stat-rewrite-safe", messages.get("stats.rewrite.safe"), String.valueOf(usage.withSafe())),
                            Figure.of("stat-rewrite-used", messages.get("stats.rewrite.used"), String.valueOf(usage.used())),
                            Figure.of("stat-rewrite-rate", messages.get("stats.rewrite.rate"), percent(usage.rate())),
                            Figure.of("stat-rewrite-round1", messages.get("stats.rewrite.round1"), percent(usage.roundOneRate())),
                            Figure.of("stat-rewrite-later", messages.get("stats.rewrite.later"), percent(usage.laterRoundRate()))), List.of(), List.of()));
        }
        List<List<Cell>> rules = feedback.byRule().stream().map(rule -> List.of(Cell.text(rule.pack()), Cell.text(rule(rule.ruleId())), Cell.text(rule.source()),
                Cell.number(String.valueOf(rule.findings())), Cell.number(String.valueOf(rule.verdicts())), Cell.number(String.valueOf(rule.correct())),
                Cell.number(String.valueOf(rule.falsePositive())), Cell.number(String.valueOf(rule.notUseful())), Cell.number(percent(rule.falsePositiveRate())))).toList();
        sections.add(section("stats-rules", messages.get("stats.byrule.heading"), null, List.of(),
                List.of(new Table("stats-rule-table", messages.get("stats.byrule.heading"),
                        List.of(new Column(messages.get("report.col.pack"), false), new Column(messages.get("report.col.rule"), false),
                                new Column(messages.get("stats.col.source"), false), new Column(messages.get("report.col.findings"), true),
                                new Column(messages.get("stats.col.verdicts"), true), new Column(messages.get("feedback.verdict.correct"), true),
                                new Column(messages.get("feedback.verdict.false-positive"), true), new Column(messages.get("feedback.verdict.not-useful"), true),
                                new Column(messages.get("stats.col.rate"), true)), rules, messages.get("stats.byrule.none"))), List.of()));
        List<List<Cell>> reviewers = feedback.byReviewer().stream().map(reviewer -> List.of(Cell.text(reviewer.display()),
                Cell.text(messages.get("ACCOUNT".equals(reviewer.kind()) ? "stats.kind.account" : "stats.kind.apikey")),
                Cell.number(String.valueOf(reviewer.verdicts())), Cell.number(String.valueOf(reviewer.correct())), Cell.number(String.valueOf(reviewer.falsePositive())),
                Cell.number(String.valueOf(reviewer.notUseful())))).toList();
        sections.add(section("stats-reviewers", messages.get("stats.byreviewer.heading"), null, List.of(),
                List.of(new Table("stats-reviewer-table", messages.get("stats.byreviewer.heading"),
                        List.of(new Column(messages.get("stats.col.reviewer"), false), new Column(messages.get("stats.col.kind"), false),
                                new Column(messages.get("stats.col.verdicts"), true), new Column(messages.get("feedback.verdict.correct"), true),
                                new Column(messages.get("feedback.verdict.false-positive"), true), new Column(messages.get("feedback.verdict.not-useful"), true)),
                        reviewers, messages.get("stats.byreviewer.none"))), List.of()));
        PhraseConsoleMetrics metrics = phrases.getIfAvailable();
        if (metrics != null) {
            List<List<Cell>> weeks = metrics.weeks(viewer.clientId(), query).stream().map(week -> List.of(Cell.text(day(week.week())),
                    Cell.number(String.valueOf(week.runs())), Cell.number(String.valueOf(week.submitted())), Cell.number(percent(week.share(week.block()))),
                    Cell.number(percent(week.share(week.review()))), Cell.number(percent(week.share(week.clear()))))).toList();
            sections.add(section("phrase-weekly", messages.get("phrase.stats.heading"), messages.get("phrase.stats.note"), List.of(),
                    List.of(new Table("phrase-weeks", messages.get("phrase.stats.heading"),
                            List.of(new Column(messages.get("phrase.stats.week"), false), new Column(messages.get("phrase.stats.runs"), true),
                                    new Column(messages.get("phrase.stats.submitted"), true), new Column(messages.get("phrase.verdict.BLOCK"), true),
                                    new Column(messages.get("phrase.verdict.REVIEW"), true), new Column(messages.get("phrase.verdict.CLEAR"), true)),
                            weeks, messages.get("phrase.stats.empty"))), List.of()));
        }
        return sections;
    }

    // ------------------------------------------------------------------ small tables

    private List<Cell> pack(String name, long checks, Map<String, Long> states) {
        return List.of(Cell.text(name), Cell.number(String.valueOf(checks)), Cell.text(join(states)));
    }

    private Table severities(String id, List<HealthReport.SeverityCountView> severities) {
        return new Table(id, messages.get("report.severity.heading"), List.of(new Column(messages.get("report.col.severity"), false),
                new Column(messages.get("report.col.findings"), true), new Column(messages.get("report.col.affected"), true)),
                severities.stream().map(s -> List.of(Cell.text(s.severity()), Cell.number(String.valueOf(s.findings())), Cell.number(String.valueOf(s.checksAffected())))).toList(),
                null);
    }

    private Table counts(String id, String caption, String label, Map<String, Long> counts) {
        return new Table(id, caption, List.of(new Column(label, false), new Column(messages.get("report.col.results"), true)),
                counts.entrySet().stream().map(entry -> List.of(Cell.text(entry.getKey()), Cell.number(String.valueOf(entry.getValue())))).toList(), null);
    }

    private Table rules(String id, HealthReport.RuleRankingView ranking) {
        List<List<Cell>> rows = ranking.items().stream().map(item -> List.of(Cell.text(rule(item.ruleId())), Cell.text(item.severity()),
                Cell.number(String.valueOf(item.findings())), Cell.number(String.valueOf(item.checksAffected())))).toList();
        String caption = messages.get("report.rules.heading") + (rows.isEmpty() ? "" : " (" + messages.get("report.rules.footer", ranking.items().size(), ranking.distinctRules()) + ")");
        return new Table(id, caption, List.of(new Column(messages.get("report.col.rule"), false), new Column(messages.get("report.col.severity"), false),
                new Column(messages.get("report.col.findings"), true), new Column(messages.get("report.col.affected"), true)), rows, messages.get("report.rules.none"));
    }

    private Table marks(HealthReport.MarkRankingView ranking) {
        return new Table("top-marks", messages.get("report.trademark.marks.heading"), List.of(new Column(messages.get("report.col.mark"), false),
                new Column(messages.get("report.col.findings"), true), new Column(messages.get("report.col.affected"), true), new Column(messages.get("report.col.highest"), false)),
                ranking.items().stream().map(item -> List.of(Cell.text(item.mark()), Cell.number(String.valueOf(item.findings())),
                        Cell.number(String.valueOf(item.checksAffected())), Cell.text(item.highestRisk()))).toList(), messages.get("report.trademark.marks.none"));
    }

    /** What the catalog is not: the text of the ruleset, and its note in the language of the page when there is one. */
    private Table disclaimer() {
        String disclaimer = trademarkRulesets.ruleset().disclaimer();
        String note = messages.disclaimerNote(disclaimer);
        List<List<Cell>> rows = new ArrayList<>();
        if (note != null) {
            rows.add(List.of(Cell.text(note)));
            rows.add(List.of(Cell.text(messages.get("editor.disclaimer.original") + " " + disclaimer)));
        } else {
            rows.add(List.of(Cell.text(disclaimer)));
        }
        return new Table("trademark-disclaimer", messages.get("report.fig.trademark"), List.of(new Column(messages.get("report.fig.trademark"), false)), rows, null);
    }

    private Table readiness(HealthReport.ReadinessSummaryView readiness) {
        List<String> versions = readiness.versions();
        return new Table("readiness", messages.get("report.readiness.heading"),
                List.of(new Column(messages.get("report.readiness.heading"), false), new Column(messages.get("report.col.results"), true)),
                List.of(List.of(Cell.text(messages.get("report.readiness.withreadiness")), Cell.number(String.valueOf(readiness.checksWithReadiness()))),
                        List.of(Cell.text(messages.get("report.readiness.scored")), Cell.number(String.valueOf(readiness.scoredChecks()))),
                        List.of(Cell.text(messages.get("report.readiness.incomplete")), Cell.number(String.valueOf(readiness.incompleteChecks()))),
                        List.of(Cell.text(messages.get("report.readiness.ready")), Cell.number(String.valueOf(readiness.readyChecks()))),
                        List.of(Cell.text(messages.get("report.readiness.readyrate")), Cell.number(rate(readiness.readyRate()))),
                        List.of(Cell.text(messages.get("report.readiness.mean")), Cell.number(score(readiness.averageScore()))),
                        List.of(Cell.text(messages.get("report.readiness.without")), Cell.number(String.valueOf(readiness.checksWithoutReadiness()))),
                        List.of(Cell.text(messages.get("report.readiness.versions")), Cell.number(versions == null || versions.isEmpty() ? "-" : String.join(", ", versions)))),
                null);
    }

    private static OverviewViews.Section section(String id, String title, String note, List<Figure> figures, List<Table> tables, List<OverviewViews.Chart> charts) {
        return new OverviewViews.Section(id, title, note, figures, tables, charts);
    }

    // ------------------------------------------------------------------ words

    private String period(HealthReport report) {
        String text = day(report.period().from()) + " " + messages.get("report.overview.to") + " " + day(report.period().to()) + " ("
                + messages.get("report.overview.days", report.period().days()) + ")";
        if (report.marketplace() != null) {
            text += " · " + messages.get("report.overview.marketplace") + " " + report.marketplace();
        }
        return text + ". " + messages.get("report.overview.generated.at", messages.dateTime(report.generatedAt()));
    }

    private String day(LocalDate date) {
        return messages.utcDate(date.atStartOfDay(ZoneOffset.UTC).toInstant());
    }

    /**
     * The coverage note of the report in the language of the page, built from the same figures as the API's English sentence: a pack is incomplete when the
     * period starts before the first day it still has every result of.
     */
    private String coverage(HealthReport.CoverageView coverage, LocalDate periodStart) {
        List<String> kept = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        for (HealthReport.RetentionView pack : coverage.retention()) {
            kept.add(messages.get("report.coverage.kept", pack.pack(), pack.period()));
            if (periodStart.isBefore(pack.coveredFrom())) {
                gaps.add(messages.get("report.coverage.gap", pack.pack(), pack.period(), pack.coveredFrom()));
            }
        }
        return gaps.isEmpty() ? messages.get("report.coverage.complete", String.join(", ", kept)) : messages.get("report.coverage.incomplete", String.join(", ", gaps));
    }

    /**
     * What the refusal says, in the language of the page. The API's own sentence (the exception's message) is English and part of its contract; the screen
     * writes its own from what is wrong, and never repeats what the caller sent.
     */
    private String problem(RuntimeException e) {
        if (e instanceof InvalidReportPeriodException period) {
            return switch (period.reason()) {
                case FROM_AFTER_TO -> messages.get("report.error.fromafterto");
                case REQUIRED -> messages.get("report.error.required", period.parameter());
                case NOT_A_DATE -> messages.get("report.error.notadate", period.parameter());
                case NOT_A_CALENDAR_DATE -> messages.get("report.error.notarealdate", period.parameter());
                case OTHER -> messages.get("report.error.period");
            };
        }
        if (e instanceof ReportPeriodTooLongException tooLong) {
            return messages.get("report.error.toolong", tooLong.requestedDays(), tooLong.maxDays());
        }
        String supported = String.join(", ", normalizers.supported());
        return messages.get(e instanceof MarketplaceNotYetSupportedException ? "report.error.marketplace.planned" : "report.error.marketplace.unknown", supported);
    }

    /** A rule id, and after it what the rule checks when a sentence exists (ADR-028). */
    private String rule(String ruleId) {
        String explanation = messages.ruleExplanation(ruleId);
        return explanation == null ? ruleId : ruleId + " — " + explanation;
    }

    private static String join(Map<String, Long> counts) {
        return String.join(" · ", counts.entrySet().stream().map(entry -> entry.getKey() + " " + entry.getValue()).toList());
    }

    /** A share written as a percentage in the number format of the language; a dash when there is none. */
    private String percent(Double share) {
        if (share == null) {
            return DASH;
        }
        NumberFormat format = NumberFormat.getPercentInstance(LocaleContextHolder.getLocale());
        format.setMinimumFractionDigits(1);
        format.setMaximumFractionDigits(1);
        return format.format(share);
    }

    private static String rate(Double share) {
        return share == null ? DASH : String.format(Locale.ROOT, "%.1f%%", share * 100);
    }

    private static String score(Double score) {
        return score == null ? "-" : String.format(Locale.ROOT, "%.1f", score);
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    private static String echo(String text) {
        return text == null || text.length() > ECHO_LIMIT ? "" : text;
    }
}
