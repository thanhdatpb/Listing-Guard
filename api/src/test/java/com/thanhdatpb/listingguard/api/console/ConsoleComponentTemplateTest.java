package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.templatemode.TemplateMode;

/**
 * Each part of the component library renders what it promises (ADR-065), held apart from the style guide: the templates of {@code console/components/} are run by a template engine of
 * their own (no Spring context, no database) over {@code templates/console-test/component-cases.html}, which calls every part with the values this test gives it. What a part does with a
 * value is checked: text is escaped, an empty slot leaves nothing behind, a state is a word, the current item is marked, and both languages say their own words.
 */
class ConsoleComponentTemplateTest {

    private static SpringTemplateEngine engine;

    @BeforeAll
    static void engine() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(false);
        ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
        messages.setBasenames("messages");
        messages.setDefaultEncoding("UTF-8");
        messages.setFallbackToSystemLocale(false);
        engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        engine.setTemplateEngineMessageSource(messages);
    }

    public record Tab(String label, String href, Long count) {
    }

    public record Step(String label) {
    }

    public record Option(String value, String label) {
    }

    public record Diff(String label, String before, String after, boolean changed) {
    }

    public record Comment(String author, String role, String at, String iso, String body) {
    }

    private static final String TITLE = "<b>\"Title\" & more</b>";
    private static final String TITLE_ESCAPED = "&lt;b&gt;&quot;Title&quot; &amp; more&lt;/b&gt;";

    private static String render(String language) {
        Context context = new Context(Locale.forLanguageTag(language));
        context.setVariable("title", TITLE);
        context.setVariable("subtitle", "A 'sub' line");
        context.setVariable("crumb", "Week 47");
        context.setVariable("trail", List.<String[]>of(new String[] {"Console", "/console"}, new String[] {"Lists", "/console/lists"}, new String[] {"This one", null}));
        context.setVariable("kinds", List.of("neutral", "success", "warning", "error", "info"));
        context.setVariable("tabs", List.of(new Tab("One", "/one", null), new Tab("Two", "/two", 9L)));
        context.setVariable("steps", List.of(new Step("Upload"), new Step("Map"), new Step("Review")));
        context.setVariable("options", List.of(new Option("a", "Ant"), new Option("b", "Bee")));
        context.setVariable("rows", List.of("first", "second"));
        context.setVariable("diff", List.of(new Diff("Title", "Old <i>text</i>", "New text", true), new Diff("Brand", "Same", "Same", false),
                new Diff("Bullet", null, "Added", true)));
        context.setVariable("comments", List.of(new Comment("Ann <x>", "Reviewer", "Today", "2026-11-20T09:30:00Z", "<script>alert(1)</script> done"),
                new Comment("Bob", null, "Later", "2026-11-20T10:00:00Z", "ok")));
        context.setVariable("none", List.of());
        List<String> days = List.of("Mon", "Tue", "Wed");
        List<ChartModel.Input> inputs = List.of(new ChartModel.Input("Checked", List.of(12L, 18L, 9L)), new ChartModel.Input("Held", List.of(2L, 5L, 1L)));
        context.setVariable("line", ChartModel.line(days, inputs));
        context.setVariable("columns", ChartModel.columns(days, inputs));
        return engine.process("console-test/component-cases", context);
    }

    private static String case_(String html, String id) {
        // a case is the text from its own line to the line of the next case
        assertThat(html).as("case " + id).contains("<div id=\"" + id + "\">");
        int start = html.indexOf("<div id=\"" + id + "\">");
        int end = html.indexOf("\n<div id=\"case-", start + 1);
        return html.substring(start, end < 0 ? html.length() : end);
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            n++;
        }
        return n;
    }

    @Test
    void thePageHeaderEscapesItsTextAndLeavesNothingForWhatIsNotGiven() {
        String html = render("en");
        String header = case_(html, "case-header");
        assertThat(header).contains("<h1>" + TITLE_ESCAPED + "</h1>").contains("<p class=\"lg-page__sub\">A &#39;sub&#39; line</p>").contains("<p class=\"lg-page__crumb\">Week 47</p>")
                .contains("<div class=\"lg-actions\">").contains("<a class=\"lg-btn\" href=\"/x\">Act</a>").doesNotContain("<b>");
        assertThat(header).contains("<a href=\"/console\">Console</a>").contains("<a href=\"/console/lists\">Lists</a>").contains("aria-current=\"page\">This one</span>")
                .contains("aria-label=\"You are here\"");
        String bare = case_(html, "case-header-bare");
        assertThat(bare).contains("<h1>").doesNotContain("lg-actions").doesNotContain("lg-page__sub").doesNotContain("lg-page__crumb").doesNotContain("lg-breadcrumb");
    }

    @Test
    void aStatusChipIsAWordInTheClassOfItsKind() {
        String chips = case_(render("en"), "case-chips");
        assertThat(chips).contains("<span class=\"lg-pill\">" + TITLE_ESCAPED + "</span>").contains("class=\"lg-pill lg-pill--clean\"").contains("class=\"lg-pill lg-pill--warn\"")
                .contains("class=\"lg-pill lg-pill--error\"").contains("class=\"lg-pill lg-pill--info\"");
        assertThat(count(chips, TITLE_ESCAPED)).as("every chip says its word").isEqualTo(5);
    }

    @Test
    void anEmptyStateNamesItselfAndDropsWhatIsNull() {
        String html = render("en");
        String full = case_(html, "case-empty");
        assertThat(full).contains("class=\"lg-empty\" id=\"empty-one\"").contains("<h2 class=\"lg-empty__title\" id=\"empty-head\">").contains("<p class=\"lg-empty__text\">")
                .contains("<a class=\"lg-btn\" href=\"/y\">Do</a>");
        String bare = case_(html, "case-empty-bare");
        assertThat(bare).contains("id=\"empty-two\"").doesNotContain("lg-empty__text").doesNotContain("<p>").doesNotContain("id=\"empty-head\"");
    }

    @Test
    void aKpiCardShowsItsFigureItsClassAndItsNoteOnlyWhenGiven() {
        String kpi = case_(render("en"), "case-kpi");
        assertThat(kpi).contains("class=\"lg-card lg-stat\" id=\"kpi-one\"").contains("class=\"lg-stat__value lg-stat__value--error\">42<").contains("<p class=\"lg-stat__note\">A &#39;sub&#39; line</p>");
        assertThat(count(kpi, "lg-stat__note")).isEqualTo(1);
        assertThat(kpi).contains("<p class=\"lg-stat__value\">7</p>");
    }

    @Test
    void tabsMarkTheOpenOneAndShowACount() {
        String tabs = case_(render("en"), "case-tabs");
        assertThat(tabs).contains("aria-label=\"Views\"").contains("<a class=\"lg-seg__item\" href=\"/one\"><span>One</span></a>")
                .contains("<a class=\"lg-seg__item\" href=\"/two\" aria-current=\"page\"><span>Two</span><span class=\"lg-seg__count\">9</span></a>");
        assertThat(count(tabs, "aria-current")).isEqualTo(1);
    }

    @Test
    void aStepperMarksTheCurrentStepAndSaysWhatTheOthersAreInBothLanguages() {
        String english = case_(render("en"), "case-stepper");
        assertThat(english).contains("aria-label=\"Steps\"").contains("lg-stepper__item lg-stepper__item--done\"").contains("aria-current=\"step\"")
                .contains(">done</span>").contains(">current step</span>").contains(">not started</span>");
        assertThat(count(english, "lg-stepper__item--done")).isEqualTo(1);
        String vietnamese = case_(render("vi"), "case-stepper");
        assertThat(vietnamese).contains(">đã xong</span>").contains(">bước hiện tại</span>").contains(">chưa làm</span>");
    }

    @Test
    void aScopeSwitcherIsAFormWithASelectOrAWordWhenTheScopeIsFixed() {
        String scope = case_(render("en"), "case-scope");
        assertThat(scope).contains("<option value=\"a\">Ant</option>").contains("<option value=\"b\" selected=\"selected\">Bee</option>").contains("name=\"scope\"").contains("data-autosubmit");
        assertThat(scope).contains("<span class=\"lg-pill\">Only one</span>");
        assertThat(count(scope, "<select")).isEqualTo(1);
    }

    @Test
    void aFilterBarKeepsItsStateInTheAddressOnlyWhenItHasAResultsBlock() {
        String filters = case_(render("en"), "case-filter");
        int cut = filters.lastIndexOf("<form", filters.indexOf("id=\"filters-two\""));
        String first = filters.substring(0, cut);
        String second = filters.substring(cut);
        assertThat(first).contains("hx-get=\"/list\"").contains("hx-target=\"#results\"").contains("hx-select=\"#results\"").contains("hx-push-url=\"true\"").contains("hx-swap=\"outerHTML\"")
                .contains("role=\"search\"").contains("<a class=\"lg-btn lg-btn--link\" href=\"/list\">Reset filters</a>").contains("<button type=\"submit\"");
        assertThat(second).doesNotContain("hx-").doesNotContain("Reset filters").contains("method=\"get\"");
    }

    @Test
    void aTableFrameKeepsItsCaptionItsClassesAndTheTwoSlots() {
        String table = case_(render("en"), "case-table");
        assertThat(table).contains("<table class=\"lg-table lg-table--scroll lg-table--dense\" id=\"table-one\">").contains("<caption class=\"lg-sr-only\">Rows</caption>")
                .contains("<thead><tr><th scope=\"col\">One</th>").contains("<td>first</td>").contains("<td>second</td>");
        assertThat(table).contains("<table class=\"lg-table\"").contains("<caption class=\"lg-sr-only\">Plain rows</caption>");
    }

    @Test
    void theBulkBarCarriesWhatTheScriptNeedsInBothLanguages() {
        String english = case_(render("en"), "case-bar");
        assertThat(english).contains("data-selection-bar").contains("data-total=\"120\"").contains("data-page=\"50\"").contains("data-filter-allowed=\"true\"")
                .contains("data-i18n-count=\"{n} rows selected\"").contains("data-i18n-none=\"No row selected\"").contains("data-i18n-filter=\"All {n} rows that match the filter are selected\"")
                .contains("All 50 rows of this page are selected.").contains("Select all 120 rows that match the filter").contains("Clear the selection")
                .contains("<input type=\"hidden\" name=\"selection\" value=\"filter\" disabled data-select-filter-input>").contains("href=\"/x\"");
        String vietnamese = case_(render("vi"), "case-bar");
        assertThat(vietnamese).contains("data-i18n-count=\"Đã chọn {n} dòng\"").contains("Chọn tất cả 120 dòng khớp bộ lọc").contains("Bỏ chọn");
    }

    @Test
    void thePagerDisablesWhatIsNotThereAndHidesItselfOnOnePage() {
        String html = render("en");
        String first = case_(html, "case-pager-first");
        assertThat(first).contains("id=\"shown-one\"").contains("<span class=\"lg-btn lg-btn--small\" aria-disabled=\"true\">Previous</span>").contains("rel=\"next\"")
                .contains("hx-get=\"/list?page=1\"").contains("Page 1 of 3");
        String last = case_(html, "case-pager-last");
        assertThat(last).contains("rel=\"prev\"").contains("href=\"/list?page=1\"").contains("<span class=\"lg-btn lg-btn--small\" aria-disabled=\"true\">Next</span>").contains("Page 3 of 3")
                .doesNotContain("hx-get");
        assertThat(case_(html, "case-pager-single")).contains("Showing 1 to 5").doesNotContain("<nav");
    }

    @Test
    void aSkeletonHasTheCellsItWasAskedForAndOneSentenceForAScreenReader() {
        String skeleton = case_(render("en"), "case-skeleton");
        assertThat(count(skeleton, "<span class=\"lg-skeleton")).isEqualTo(6);
        assertThat(skeleton).contains("role=\"status\" aria-busy=\"true\"").contains("Loading the list").contains("aria-hidden=\"true\"");
    }

    @Test
    void aDialogAndADrawerAreNativeDialogsNamedByTheirHeadingWithACloseButtonThatHasAName() {
        String dialogs = case_(render("en"), "case-dialog");
        assertThat(dialogs).contains("<dialog class=\"lg-dialog\" id=\"dialog-one\" aria-labelledby=\"dialog-one-title\">").contains("<h2 class=\"lg-dialog__title\" id=\"dialog-one-title\">" + TITLE_ESCAPED)
                .contains("<dialog class=\"lg-dialog lg-dialog--drawer\" id=\"drawer-one\"").contains("data-dialog-close aria-label=\"Close\"").contains("lg-dialog__foot");
        assertThat(count(dialogs, "lg-dialog__foot")).as("the drawer has no footer").isEqualTo(1);
        assertThat(case_(render("vi"), "case-dialog")).contains("aria-label=\"Đóng\"");
    }

    @Test
    void anErrorToastIsAnnouncedAtOnceAndASuccessOneHasItsCheck() {
        String toasts = case_(render("en"), "case-toasts");
        assertThat(toasts).contains("class=\"lg-banner lg-banner--success lg-toast\"").contains("class=\"lg-banner lg-banner--error\" role=\"alert\"").contains("class=\"lg-banner lg-banner--info\">");
        assertThat(count(toasts, "role=\"alert\"")).isEqualTo(1);
        assertThat(count(toasts, "data-toast-dismiss")).isEqualTo(3);
    }

    @Test
    void theDiffShowsOldAndNewByColumnAndEscapesBoth() {
        String diff = case_(render("en"), "case-diff");
        assertThat(diff).contains("<del>Old &lt;i&gt;text&lt;/i&gt;</del>").contains("<ins>New text</ins>").contains("data-changed=\"true\"").contains("data-changed=\"false\"")
                .contains("<span class=\"lg-diff__same\">Same</span></td>").contains("<span class=\"lg-text-muted\">(empty)</span>").contains("<ins>Added</ins>").doesNotContain("<i>");
        assertThat(count(diff, "lg-pill lg-pill--info\">Changed")).isEqualTo(2);
        assertThat(count(diff, "lg-pill\">Unchanged")).isEqualTo(1);
    }

    @Test
    void aThreadPrintsTheTextOfPeopleEscapedAndSaysWhenItIsEmpty() {
        String html = render("en");
        String thread = case_(html, "case-thread");
        assertThat(thread).contains("&lt;script&gt;alert(1)&lt;/script&gt; done").doesNotContain("<script>").contains("Ann &lt;x&gt;").contains("<span class=\"lg-pill\">Reviewer</span>")
                .contains("<time datetime=\"2026-11-20T09:30:00Z\">Today</time>").contains("No comments yet.").contains("<a class=\"lg-btn\" href=\"/y\">Do</a>");
        assertThat(count(thread, "<li class=\"lg-comment\"")).isEqualTo(2);
        assertThat(count(thread, "<span class=\"lg-pill\">")).as("a comment with no role has no chip").isEqualTo(1);
    }

    @Test
    void theChartsDrawTheSeriesWithDifferentShapesAndKeepTheNumbersInATable() {
        String html = render("en");
        String line = case_(html, "case-line");
        assertThat(count(line, "<polyline")).isEqualTo(2);
        assertThat(line).contains("<polyline class=\"lg-chart__line\" points=\"").contains("lg-chart__line lg-chart__line--b").contains("<title>Mon: 12</title>").contains("<title>Wed: 1</title>")
                .contains("aria-labelledby=\"line-one-title\"").contains("id=\"line-one-table\"").contains("Show the numbers as a table").contains("lg-legend__key lg-legend__key--b");
        assertThat(count(line, "<circle")).isEqualTo(6);
        assertThat(line).contains("<th scope=\"row\">Tue</th>");
        String columns = case_(html, "case-columns");
        assertThat(count(columns, "<rect")).isEqualTo(6);
        assertThat(columns).contains("lg-chart__bar lg-chart__bar--now").contains("lg-chart__bar lg-chart__bar--b").contains("id=\"columns-one-table\"");
    }

    @Test
    void theChartModelScalesFromZeroAndRefusesWhatItCannotDraw() {
        ChartModel chart = ChartModel.columns(List.of("a", "b"), List.of(new ChartModel.Input("x", List.of(0L, 10L))));
        assertThat(chart.max()).isEqualTo(10);
        assertThat(chart.series().get(0).bars().get(0).height()).as("zero has no height").isZero();
        assertThat(chart.series().get(0).bars().get(1).y()).as("the tallest fills the scale").isEqualTo(ChartModel.TOP);
        assertThat(chart.ticks()).extracting(ChartModel.Tick::value).containsExactly(0L, 5L, 10L);
        assertThatThrownBy(() -> ChartModel.line(List.of("a"), List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ChartModel.line(List.of("a"), List.of(new ChartModel.Input("x", List.of(1L)), new ChartModel.Input("y", List.of(1L)),
                new ChartModel.Input("z", List.of(1L)), new ChartModel.Input("w", List.of(1L))))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ChartModel.line(List.of("a", "b"), List.of(new ChartModel.Input("x", List.of(1L))))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noPartWritesAnInlineStyleOrAScriptOfItsOwn() {
        String html = render("en");
        assertThat(html).doesNotContain("style=\"").doesNotContain("<script");
    }
}
