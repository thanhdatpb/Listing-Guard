package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.console.workspace.QueueViews;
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

    public record Cell(String id, String name, String value, boolean changed, boolean editable, String mark, String markLabel, String markText) {
    }

    public record Note(String anchor, int open, String href, String text, String aria, String row, String column) {
    }

    @Test
    void aGridCellIsAnInputOrItsTextWithTheMarksOfFindingsCommentsAndTheDifference() {
        String cells = case_(render("en"), "case-gridcell");
        assertThat(cells).contains("name=\"v.row.item_name\"").contains("value=\"" + TITLE_ESCAPED + "\"").contains("list=\"dl-1\"").contains("aria-label=\"MUG item_name\"");
        assertThat(count(cells, "<input")).isEqualTo(1);
        assertThat(cells).contains("class=\"lg-fam-cell--severe ").contains("<del>Old &lt;i&gt;text&lt;/i&gt;</del>").contains("<div class=\"lg-fam-ro\" id=\"c-0-1\">New text</div>")
                .contains("lg-fam-mark--severe").contains(">Error</span>").contains("id=\"cn-1\"").contains("href=\"#comment-1\"").contains("lg-cell-note--open")
                .contains("aria-label=\"2 open comments\"").contains("data-note-column=\"item_name\"");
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
        context.setVariable("boardCard", new BoardViews.ProjectCard(java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"), TITLE, "/board", true, true,
                List.of(new BoardViews.Block("stuck", "Waiting and blocked", List.of(new BoardViews.Figure("waiting", "Waiting", "7", "/review", null, null),
                        new BoardViews.Figure("blocked", "Blocked", "3", "/list", "severe", null),
                        new BoardViews.Figure("oldest", "Oldest", "4 d", null, "caution", "a note"))))));
        context.setVariable("boardTable", new BoardViews.Table("t-board", "By account", List.of(new BoardViews.Column("Account", false),
                new BoardViews.Column("Sets", true), new BoardViews.Column("State", false)), List.of(List.of(BoardViews.Cell.link(TITLE, "/a"),
                BoardViews.Cell.number("12", "/b"), BoardViews.Cell.chip("warning", "To review"))), "Nothing"));
        context.setVariable("boardEmpty", new BoardViews.Table("t-empty", "By brand", List.of(new BoardViews.Column("Brand", false)), List.of(), "No brand"));
        context.setVariable("tabs", List.of(new Tab("One", "/one", null), new Tab("Two", "/two", 9L)));
        context.setVariable("steps", List.of(new Step("Upload"), new Step("Map"), new Step("Review")));
        context.setVariable("options", List.of(new Option("a", "Ant"), new Option("b", "Bee")));
        context.setVariable("rows", List.of("first", "second"));
        context.setVariable("diff", List.of(new Diff("Title", "Old <i>text</i>", "New text", true), new Diff("Brand", "Same", "Same", false),
                new Diff("Bullet", null, "Added", true)));
        context.setVariable("comments", List.of(new Comment("Ann <x>", "Reviewer", "Today", "2026-11-20T09:30:00Z", "<script>alert(1)</script> done"),
                new Comment("Bob", null, "Later", "2026-11-20T10:00:00Z", "ok")));
        context.setVariable("none", List.of());
        FindingsPanel.Item first = new FindingsPanel.Item(1, "error", "severe", "Error", "Title", "Quantity <b>differs</b>", "Say it once", null, "Rule", "quantity_conflict", "Policy page", null, false, null, null, null);
        FindingsPanel.Item second = new FindingsPanel.Item(2, "warning", "caution", "Warning", "Title", "Still the old value", null, null, "Rule", "clone_leftover_from_source", null, "Level note", false, null, null, null);
        FindingsPanel.Item third = new FindingsPanel.Item(3, "warning", "caution", "Warning", "Bullet", "Too long", null, null, "Rule", "bullet_length", null, null, false, null, null, null);
        List<FindingsPanel.Entry> entries = List.of(new FindingsPanel.Entry(List.of(first, second), 8, 14));
        FindingsPanel.Group bound = new FindingsPanel.Group("title", "Title", "title-one", false, entries);
        FindingsPanel.Group whole = new FindingsPanel.Group("bullet_points[0]", "Bullet 1", "bullet-one", true, List.of(new FindingsPanel.Entry(List.of(third), null, null)));
        FindingsPanel.Group loose = new FindingsPanel.Group("", "In general", null, false, List.of(new FindingsPanel.Entry(List.of(third), null, null)));
        context.setVariable("entries", entries);
        context.setVariable("panel", new FindingsPanel(false, false, "20 Nov", null, 1, 2, true, List.of(bound, whole, loose), 4));
        FindingsPanel.Item missing = new FindingsPanel.Item(4, "error", "severe", "Error", "item_type_keyword", "Column \"<i>item_type_keyword</i>\" is empty", null, null, "Rule", "template_required_missing",
                "Template <b>t.xlsx</b> v3, sheet Data Definitions, original word 'Required'", null, false, null, null, null);
        FindingsPanel.Group other = new FindingsPanel.Group("title", "Title", "title-one", false, entries, false);
        FindingsPanel.Group ofTemplate = new FindingsPanel.Group("col:5", "item_type_keyword", null, false, List.of(new FindingsPanel.Entry(List.of(missing), null, null)), true);
        context.setVariable("templatePanel", new FindingsPanel(false, false, "20 Nov", null, 2, 0, true, List.of(other, ofTemplate), 3));
        context.setVariable("draftPanel", new FindingsPanel(true, false, "10:41", null, 0, 0, false, List.of(), 0));
        List<String> days = List.of("Mon", "Tue", "Wed");
        List<ChartModel.Input> inputs = List.of(new ChartModel.Input("Checked", List.of(12L, 18L, 9L)), new ChartModel.Input("Held", List.of(2L, 5L, 1L)));
        context.setVariable("line", ChartModel.line(days, inputs));
        context.setVariable("columns", ChartModel.columns(days, inputs));
        context.setVariable("cellEditable", new Cell("c-0-0", "v.row.item_name", TITLE, false, true, null, null, null));
        context.setVariable("cellMarked", new Cell("c-0-1", "v.row.bullet", "New text", false, false, "severe", "Error", "Error"));
        context.setVariable("cellNote", new Note("cn-1", 2, "#comment-1", "2", "2 open comments", "row-1", "item_name"));
        context.setVariable("impact", new QueueViews.ImpactView(TITLE, List.of(new QueueViews.Figure("clean", "Clean", "35", "success"),
                new QueueViews.Figure("new_risk", "New risk", "2", "severe"), new QueueViews.Figure("sets", "Sets", "5", "note")),
                List.of(new QueueViews.StatusLine("Approved", 5, 37)), List.of("Reviewed <again>"),
                List.of(new QueueViews.SampleRow("SKU<1>", "Shop", null, "Clean", "success", List.of(new QueueViews.CellView("item_name", "Old <b>word</b>", ""),
                        new QueueViews.CellView("colour", "Only the cell", null))))));
        context.setVariable("bareImpact", new QueueViews.ImpactView("Nothing changes", List.of(), List.of(), List.of(), List.of()));
        context.setVariable("evidence", new QueueViews.EvidenceView("Evidence: <rule>", "SKU<1>", "listings/1", "A <script>x()</script> word",
                List.of(new QueueViews.Fact("Rule", "quantity_conflict", null)),
                List.of(new QueueViews.Fact("Official lookup", "Open", "https://tsdr.uspto.gov/#caseNumber=1")), List.of(), List.of(), "No verdict yet",
                List.of(new QueueViews.VerdictLine("False positive", "ann@example.test", "20 Nov", "<i>note</i>", "SKU-2", "listings/2"))));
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
    void aProjectCardFlagsAFigureInAWordLinksOnlyWhatHasAListAndSaysThatItHasNoLead() {
        String card = case_(render("en"), "case-board-card");
        assertThat(card).contains(TITLE_ESCAPED).contains("No lead yet").contains("Project switched off").contains("href=\"/review\"")
                .contains("aria-label=\"Open the list: Waiting, 7\"").contains("data-severity=\"severe\"").contains("Needs action").contains("Needs attention")
                .contains("#lg-i-risk-severe").contains("#lg-i-warn").contains("a note").doesNotContain("<b>");
        assertThat(count(card, "<a ")).as("the title and the two figures that have a list").isEqualTo(3);
        assertThat(case_(render("vi"), "case-board-card")).contains("Chưa có lead").contains("Cần xử lý");
    }

    @Test
    void aFigureTableHasItsCaptionItsRowHeadingsItsNumbersToTheRightAndASentenceWhenEmpty() {
        String tables = case_(render("en"), "case-board-table");
        assertThat(tables).contains("<caption id=\"t-board-caption\">By account</caption>").contains("scope=\"row\"").contains("class=\"lg-num\"")
                .contains("To review").contains("lg-pill--warn").contains("No brand").contains("tabindex=\"0\"").contains(TITLE_ESCAPED);
        assertThat(count(tables, "<thead")).as("an empty table has no head over nothing").isEqualTo(1);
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
    void aLoadingIndicatorIsAHiddenSentenceThatHtmxShows() {
        assertThat(case_(render("en"), "case-loading")).contains("class=\"lg-loading htmx-indicator\"").contains("role=\"status\"").contains("id=\"load-one\"")
                .contains("class=\"lg-loading__spin\" aria-hidden=\"true\"").contains("<span>" + TITLE_ESCAPED + "</span>");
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
    void theFindingsPanelGroupsByFieldJoinsTwoFindingsAndSaysWhenItIsATestOfUnsavedText() {
        String html = case_(render("en"), "case-findings");
        // the text of a finding is escaped, and two findings that say the same are one entry that says so
        assertThat(html).contains("Quantity &lt;b&gt;differs&lt;/b&gt;").doesNotContain("<b>differs");
        assertThat(html).contains("data-merged=\"true\"").contains("Two findings say the same here (2); shown once.").contains("data-rule=\"clone_leftover_from_source\"");
        // a field with an input has a button to go to it, with the place of the words; a list inside one input has the field but no place; a finding with no input has no button
        assertThat(html).contains("data-goto=\"title-one\" data-start=\"8\" data-end=\"14\"").contains("data-goto=\"bullet-one\"");
        assertThat(count(html, "data-goto=")).as("one button for an entry, even a joined one").isEqualTo(2);
        assertThat(html).contains("<h3 class=\"lg-fpanel__field\"><span>In general</span></h3>");
        // the source and the level of each, the note on a level and the suggestion
        assertThat(html).contains("Policy page").contains("Level note").contains("Say it once").contains("lg-chip--audit-error").contains("lg-chip--audit-warning");
        // a stored result is not a draft; a draft says it is not saved and has nothing under it that asks for feedback
        assertThat(html).contains("data-draft=\"false\"").contains("data-draft=\"true\"").contains("id=\"findings-draft\"").contains("Test of text that is not saved (10:41).");
        assertThat(count(html, "id=\"findings-draft\"")).isEqualTo(1);
        assertThat(html).contains("Nothing found in what was checked.").contains("The trademark part has not been fully checked");
        // the same words in Vietnamese
        assertThat(case_(render("vi"), "case-findings")).contains("Kiểm thử nội dung CHƯA LƯU (10:41).");
    }

    @Test
    void theTemplateGroupOfTheFindingsPanelHasAHeadingOfItsOwnAndSaysWhereItComesFrom() {
        String html = case_(render("en"), "case-template-findings");
        // the findings of the template's requirements come after the others, under their own heading, and each says where it comes from, escaped
        assertThat(count(html, "lg-fpanel__section")).isEqualTo(1);
        assertThat(html.indexOf("data-template=\"false\"")).isLessThan(html.indexOf("lg-fpanel__section")).isLessThan(html.indexOf("data-template=\"true\""));
        assertThat(html).contains(">Template</h3>").contains("data-rule=\"template_required_missing\"");
        assertThat(html).contains("Template &lt;b&gt;t.xlsx&lt;/b&gt; v3, sheet Data Definitions, original word &#39;Required&#39;").doesNotContain("<b>t.xlsx");
        assertThat(html).contains("Column &quot;&lt;i&gt;item_type_keyword&lt;/i&gt;&quot; is empty").doesNotContain("<i>item_type_keyword");
        // a panel with no finding of the template has no such heading (the other panel of the case has none: it is not in this case)
        assertThat(case_(render("en"), "case-findings")).doesNotContain("lg-fpanel__section");
        assertThat(case_(render("vi"), "case-template-findings")).contains(">Template</h3>");
    }

    @Test
    void aCoverageBarSaysItsStateInAWordNamesItsProgressAndReadsItsNumbers() {
        String html = case_(render("en"), "case-coverage");
        assertThat(count(html, "<progress")).isEqualTo(3);
        assertThat(html).contains("id=\"cov-full\"").contains("data-state=\"complete\"").contains("data-state=\"partial\"").contains("data-state=\"none\"");
        // the label of the progress is escaped text, the numbers are the ones given, and the state is a word in a chip of its kind
        assertThat(html).contains("aria-label=\"" + TITLE_ESCAPED + "\"").contains("value=\"5\"").contains("max=\"8\"").contains("value=\"8\"");
        assertThat(html).contains("lg-pill lg-pill--clean\">Complete<").contains("lg-pill lg-pill--warn\">Partial<").contains("lg-pill\">None yet<");
        assertThat(html).contains("Read 8/8 columns").contains("Read 5/8 columns");
    }

    @Test
    void theLineUnderAnInputHasOneLinePerEntryAndEmptiesWhenThereIsNone() {
        String html = case_(render("en"), "case-field-findings");
        assertThat(html).contains("id=\"ff-title-one\"").contains("Quantity &lt;b&gt;differs&lt;/b&gt;").contains("lg-chip--audit-error");
        assertThat(count(html, "lg-field-findings__item")).isEqualTo(1);
        // out of band, for the answer of a test of unsaved text; with nothing to say the box is there and empty, so the old lines go
        assertThat(html).contains("id=\"ff-title-two\"").contains("hx-swap-oob=\"true\"");
        assertThat(html.substring(html.indexOf("id=\"ff-title-two\""))).doesNotContain("<ul");
        assertThat(count(html, "hx-swap-oob")).isEqualTo(1);
    }

    @Test
    void theStickyAsideIsNamedAndHoldsItsBody() {
        String aside = case_(render("en"), "case-aside");
        assertThat(aside).contains("<aside class=\"lg-aside lg-aside--sticky\" id=\"aside-one\" aria-label=\"" + TITLE_ESCAPED + "\">").contains("<a class=\"lg-btn\" href=\"/y\">Do</a>");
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
    void anImpactPreviewSaysEveryFigureInWordsShowsTheCellsBeforeAndAfterAndLeavesNothingForWhatIsEmpty() {
        String html = render("en");
        String full = case_(html, "case-impact");
        assertThat(full).contains("id=\"impact-one\"").contains("aria-labelledby=\"impact-one-heading\"").contains(TITLE_ESCAPED)
                .contains("data-figure=\"clean\"").contains("data-severity=\"severe\"").contains("#lg-i-risk-severe").contains("#lg-i-ok")
                .contains("<del class=\"lg-impact__old\">Old &lt;b&gt;word&lt;/b&gt;</del>").contains("<ins class=\"lg-impact__new\">")
                .contains("<dd>Only the cell</dd>").contains("SKU&lt;1&gt;").contains("Reviewed &lt;again&gt;").doesNotContain("<b>");
        // a figure that is only a note has no shape
        assertThat(count(full, "#lg-i-warn")).isZero();
        assertThat(case_(html, "case-impact-bare")).contains("Nothing changes").doesNotContain("lg-impact__figures").doesNotContain("<table")
                .doesNotContain("lg-impact__notes").doesNotContain("<details");
    }

    @Test
    void theEvidencePanelShowsOnlyTheSectionsItHasAndSaysWhenTheFindingIsOfAnOlderText() {
        String html = render("en");
        String full = case_(html, "case-evidence");
        assertThat(full).contains("Evidence: &lt;rule&gt;").contains("data-evidence=\"rule\"").contains("data-evidence=\"trademark\"").contains("data-evidence=\"feedback\"")
                .doesNotContain("data-evidence=\"watchlist\"").doesNotContain("data-evidence=\"template\"").contains("rel=\"noopener noreferrer\"")
                .contains("&lt;i&gt;note&lt;/i&gt;").doesNotContain("<script>");
        assertThat(case_(html, "case-evidence-stale")).contains("role=\"status\"").doesNotContain("data-evidence");
        assertThat(case_(html, "case-evidence-drawer")).contains("id=\"evidence-drawer\"").contains("id=\"evidence-body\"").contains("aria-live=\"polite\"");
        assertThat(case_(render("vi"), "case-evidence-drawer")).contains("Bằng chứng");
    }

    @Test
    void noPartWritesAnInlineStyleOrAScriptOfItsOwn() {
        String html = render("en");
        assertThat(html).doesNotContain("style=\"").doesNotContain("<script");
    }
}
