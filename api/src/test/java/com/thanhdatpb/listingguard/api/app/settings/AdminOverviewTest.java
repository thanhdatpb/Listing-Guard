package com.thanhdatpb.listingguard.api.app.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Part;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Register;
import com.thanhdatpb.listingguard.api.app.settings.AdminChecks.Running;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.llm.LlmDiagnostics;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.look.PictureLooks.LogoSearch;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

/** What waits for an owner or an admin (ADR-126), on both sides of each limit. */
class AdminOverviewTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);
    private static final Viewer OWNER = new Viewer(UUID.randomUUID(), UUID.randomUUID(), "owner@example.test", ConsoleRole.OWNER, List.of(), Locale.ENGLISH, ZoneOffset.UTC);

    private final ScreenAccess screens = mock(ScreenAccess.class);
    private final AdminChecks checks = mock(AdminChecks.class);
    private final ProjectStore projects = mock(ProjectStore.class);
    private final WorkspaceAccounts accounts = mock(WorkspaceAccounts.class);
    private final LlmDiagnostics ai = mock(LlmDiagnostics.class);
    private AdminOverview overview;

    @BeforeEach
    void setUp() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        when(screens.open(any(), any())).thenReturn(true);
        overview = new AdminOverview(screens, new AdminMenu(screens, source), checks, projects, accounts, new ConsoleMessages(source),
                // no quality of the check: the block of ADR-132 has tests of its own with a database
                Clock.fixed(Instant.parse("2026-12-24T10:00:00Z"), ZoneOffset.UTC), mock(ObjectProvider.class),
                mock(com.thanhdatpb.listingguard.api.llm.CustomLlmProperties.class), ai);
    }

    @AfterEach
    void tearDown() {
        LocaleContextHolder.resetLocaleContext();
    }

    private Block waiting(boolean plan, Register register) {
        when(checks.read(any())).thenReturn(new Running(Part.READY, plan, register, false, false, false, false, false, Part.OFF, Part.OFF, LogoSearch.OFF, false, false,
                Part.OFF, false, false, Part.OFF, false));
        return overview.page(OWNER).orElseThrow().blocks().get(0);
    }

    private static Register dataOf(LocalDate day) {
        return new Register(Part.READY, true, day);
    }

    @Test
    void nothingWaitsWhileEverybodyHasAProjectAndTheDataIsNew() {
        Block block = waiting(true, dataOf(TODAY.minusDays(AdminOverview.OLD_DATA_DAYS - 1)));
        assertThat(block.figures()).isEmpty();
        assertThat(block.note()).isEqualTo("Nothing is waiting.");
        when(screens.open(any(), any())).thenReturn(false);
        assertThat(overview.page(OWNER)).as("closed to whoever may not open it").isEmpty();
    }

    @Test
    void theTrademarkDataWaitsWhenItIsOldOrCannotBeUsedAndSomebodyKeepsIt() {
        assertThat(waiting(true, dataOf(TODAY.minusDays(AdminOverview.OLD_DATA_DAYS))).figures()).singleElement().satisfies(figure -> {
            assertThat(figure.value()).isEqualTo("45 days old");
            assertThat(figure.href()).isEqualTo("/app/admin/trademark-data");
            assertThat(figure.note()).isEqualTo("Marks that are newer than Nov 9, 2026 are not in the data yet. "
                    + "Whoever runs the server can renew it: bash scripts/vps/trademark-setup.sh catalog latest");
            assertThat(figure.severity()).isEqualTo("caution");
        });
        assertThat(waiting(true, new Register(Part.FAILING, true, null)).figures()).singleElement().extracting(Figure::value).isEqualTo("Not in use");
        assertThat(waiting(true, dataOf(null)).figures()).as("a day nobody knows is not an old one").isEmpty();
        assertThat(waiting(true, new Register(Part.OFF, false, null)).figures()).as("an installation without trademark data").isEmpty();
        assertThat(waiting(true, new Register(Part.READY, false, TODAY.minusYears(1))).figures()).as("the demo of a client").isEmpty();
        assertThat(waiting(false, dataOf(TODAY.minusYears(1))).figures()).as("a plan that has no use for it").isEmpty();
    }

    @Test
    void peopleWithoutAProjectAndAccountsWithoutATemplateAreCountedAndLedTo() {
        when(projects.withoutProject(OWNER.clientId())).thenReturn(2);
        when(accounts.withoutTemplate(OWNER.clientId())).thenReturn(List.of("Shop A", "Shop B", "Shop C", "Shop D", "Shop E"));
        Block block = waiting(true, dataOf(TODAY));
        assertThat(block.note()).isNull();
        assertThat(block.figures()).extracting(Figure::code, Figure::value, Figure::href, Figure::note).containsExactly(
                org.assertj.core.groups.Tuple.tuple("people", "2", "/app/admin/people?show=none", "They can sign in, but they see no listing yet."),
                org.assertj.core.groups.Tuple.tuple("accounts", "5", "/app/projects/accounts", "Shop A, Shop B, Shop C and 2 more"));
        when(accounts.withoutTemplate(OWNER.clientId())).thenReturn(List.of("Shop A", "Shop B", "Shop C"));
        assertThat(waiting(true, dataOf(TODAY)).figures().get(1).note()).isEqualTo("Shop A, Shop B, Shop C");
    }

    /** AI-INT04: absent while AI is off; with it on, the routes and the company's own figures. */
    @Test
    void theAiRoutesAndUseAreShownOnlyWhileAiIsOn() {
        assertThat(waiting(OWNER).blocks()).extracting(Block::id).doesNotContain("ai");

        when(ai.report(OWNER.clientId())).thenReturn(Optional.of(new LlmDiagnostics.Report(true,
                List.of(new LlmDiagnostics.Route("groq", "model-a", LlmDiagnostics.State.COOLING)),
                List.of(new LlmDiagnostics.Usage("groq", "model-a", 3, 2, 1, 0, 1, 120L, Instant.parse("2026-12-24T09:30:00Z")),
                        new LlmDiagnostics.Usage("gemini", "model-b", 0, 1, 1, 0, 0, null, null)),
                6, 60, 900, 5000L)));
        Block block = waiting(OWNER).blocks().stream().filter(each -> each.id().equals("ai")).findFirst().orElseThrow();

        assertThat(block.figures()).extracting(Figure::value).containsExactly("6 / 60", "900 / 5000");
        assertThat(block.tables().get(0).rows().get(0)).extracting(Cell::text).containsExactly("groq", "model-a", "Paused after a failure");
        assertThat(block.tables().get(0).rows().get(0).get(2).chip()).isEqualTo("warning");
        assertThat(block.tables().get(1).rows().get(0)).extracting(Cell::text)
                .containsExactly("groq", "model-a", "3", "2", "1", "0", "1", "120", "Dec 24, 2026 09:30");
        assertThat(block.tables().get(1).rows().get(1)).extracting(Cell::text).endsWith("–", "–");
        assertThat(block.tables().get(1).columns()).hasSize(9);
    }

    /** The menu beside the pages: the first pages without a heading, then the groups in their order, and only what {@link ScreenAccess} opens. */
    @Test
    void theMenuKeepsItsGroupsTogetherAndHoldsOnlyWhatIsOpen() {
        List<SettingsViews.Tab> tabs = waiting(OWNER).tabs();
        assertThat(tabs).extracting(SettingsViews.Tab::group).filteredOn(java.util.Objects::nonNull).containsSubsequence("People and access", "Projects", "Rules", "System");
        assertThat(tabs.stream().map(SettingsViews.Tab::group).distinct().count()).as("no group comes twice").isEqualTo(5);
        assertThat(tabs).filteredOn(SettingsViews.Tab::current).singleElement().extracting(SettingsViews.Tab::href).isEqualTo("/app/admin");
        assertThat(tabs).extracting(SettingsViews.Tab::href).as("an owner has the report in the row").doesNotContain("/app/overview/report").contains("/app/import");
        when(screens.open(any(), org.mockito.ArgumentMatchers.eq(ScreenId.API_KEYS))).thenReturn(false);
        assertThat(waiting(OWNER).tabs()).extracting(SettingsViews.Tab::href).doesNotContain("/app/projects/keys");
        assertThat(new AdminMenu(screens, new ResourceBundleMessageSource()).pages(new Viewer(UUID.randomUUID(), OWNER.clientId(), "member@example.test",
                ConsoleRole.MEMBER, List.of(), Locale.ENGLISH, ZoneOffset.UTC))).as("a member has no such menu, whatever is open").isEmpty();
    }

    private SettingsViews.Page waiting(Viewer viewer) {
        waiting(true, dataOf(TODAY));
        return overview.page(viewer).orElseThrow();
    }
}
