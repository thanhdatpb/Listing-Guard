package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.app.nav.AppNav;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * The menu of ADR-080 §3 for each role, as a view model and as the page prints it: the entries and their order, the pages under them, the numbers beside them and
 * the one place marked "you are here". Everything is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.console.mode=workspace", "listing-guard.app.nav.enabled=true"})
class AppNavIntegrationTest extends DashboardBase {

    @Autowired
    ViewerResolver viewers;
    @Autowired
    AppNavService navigation;

    private AppNav navOf(ConsoleAccount who) {
        nextRequest();
        return navigation.of(viewers.of(userOf(who), Locale.ENGLISH).orElseThrow(), AppNavService.NavQuery.NONE);
    }

    private Map<String, List<String>> menu(ConsoleAccount who) {
        Map<String, List<String>> menu = new LinkedHashMap<>();
        navOf(who).groups().forEach(group -> menu.put(group.item().code(), group.tabs().stream().map(tab -> tab.item().code()).toList()));
        return menu;
    }

    private ConsoleAccount newPerson(World w, ConsoleRole role) {
        return console.saveAndFlush(new ConsoleAccount("nav-" + UUID.randomUUID() + "@example.test", w.client(), role));
    }

    @Test
    void aSellerReadsTheNamesOfTheirWork() {
        var w = world();
        assertThat(menu(w.seller())).containsExactly(
                entry("MY_WORK", List.of("MY_WORK", "REVIEW_NOTICES")),
                entry("LISTINGS", List.of("LISTINGS", "LISTING_NEW")),
                entry("EXPORT", List.of("EXPORT", "EXPORT_CHANGES")));
    }

    @Test
    void aLeadHasTheSellersMenuAndTheReviewTheProjectAndTheSettings() {
        var w = world();
        assertThat(menu(w.lead())).containsExactly(
                entry("MY_WORK", List.of("MY_WORK")),
                entry("LISTINGS", List.of("LISTINGS", "LISTING_NEW")),
                entry("EXPORT", List.of("EXPORT", "EXPORT_CHANGES")),
                entry("REVIEW", List.of("REVIEW_QUEUE", "REVIEW_NOTICES")),
                entry("PROJECT_STATUS", List.of("PROJECT_STATUS")),
                entry("SETTINGS", List.of("PROJECT_MEMBERS", "PROJECT_BRANDS", "ACCOUNTS", "RULE_PROFILE")));
    }

    @Test
    void aReviewerStartsAtTheReviewAndExportsNothing() {
        var w = world();
        assertThat(menu(w.reviewer())).containsExactly(
                entry("REVIEW", List.of("REVIEW_QUEUE", "REVIEW_NOTICES")),
                entry("LISTINGS", List.of("LISTINGS")));
    }

    @Test
    void anOwnerHasTheBoardsInPlaceOfTheOverviewAndTheSettings() {
        var w = world();
        // three entries by decision 2; the overview of the risk and the alerts are not built yet
        assertThat(menu(w.owner())).containsExactly(
                entry("PROJECT_STATUS", List.of("PROJECT_STATUS")),
                entry("SETTINGS", List.of("PROJECTS", "PROJECT_MEMBERS", "PROJECT_BRANDS", "ACCOUNTS", "RULE_PROFILE", "IMPORT")));
    }

    @Test
    void anAdminInNoProjectHasTheAdministrationOnly() {
        var w = world();
        var menu = menu(w.team().adminAccount());
        assertThat(menu).containsOnlyKeys("ADMIN");
        assertThat(menu.get("ADMIN")).containsExactly("PROJECTS", "PROJECT_MEMBERS", "PROJECT_BRANDS", "ACCOUNTS", "IMPORT", "WATCHLIST", "AUDIT",
                "POLICY_CHANGES", "POD", "STATS", "REPORT", "API_KEYS", "QUICK_CHECK")
                .as("the tools of a pasted Sheet are in no menu").doesNotContain("BULK_CHECK", "EDIT_COMPARE", "HISTORY", "REAUDIT");
        var headings = navOf(w.team().adminAccount()).groups().get(0).tabs().stream().map(tab -> tab.section().code()).distinct().toList();
        assertThat(headings).containsExactly("SETTINGS", "MONITOR", "TOOLS", "FIGURES", "SYSTEM", "LABS");
    }

    @Test
    void anAdminWhoLeadsAProjectHasTheLeadsMenuToo() {
        var w = world();
        ConsoleAccount both = newPerson(w, ConsoleRole.ADMIN);
        projectStore.putMember(w.client(), w.alpha().id(), both.getId(), ProjectRole.LEAD, null);
        var menu = menu(both);
        assertThat(menu.keySet()).containsExactly("MY_WORK", "LISTINGS", "EXPORT", "REVIEW", "PROJECT_STATUS", "SETTINGS", "ADMIN");
        assertThat(menu.get("LISTINGS")).containsExactly("LISTINGS", "LISTING_NEW", "IMPORT");
        assertThat(menu.get("SETTINGS")).containsExactly("PROJECTS", "PROJECT_MEMBERS", "PROJECT_BRANDS", "ACCOUNTS", "RULE_PROFILE");
        assertThat(menu.get("ADMIN")).doesNotContain("PROJECTS", "ACCOUNTS", "IMPORT").contains("WATCHLIST", "API_KEYS", "QUICK_CHECK");
    }

    @Test
    void aMemberInNoProjectKeepsTheListAndASellerWhoReviewsKeepsTheReview() {
        var w = world();
        assertThat(menu(w.outsider())).containsExactly(entry("LISTINGS", List.of("LISTINGS")));
        ConsoleAccount both = newPerson(w, ConsoleRole.MEMBER);
        projectStore.putMember(w.client(), w.alpha().id(), both.getId(), ProjectRole.SELLER, null);
        projectStore.putMember(w.client(), w.beta().id(), both.getId(), ProjectRole.REVIEWER, null);
        assertThat(menu(both).keySet()).containsExactly("MY_WORK", "LISTINGS", "EXPORT", "REVIEW");
        assertThat(menu(both).get("MY_WORK")).containsExactly("MY_WORK");
    }

    @Test
    void theNumbersBesideTheEntriesAreTheReadersOwn() {
        Set_ s = cleanSet(2);
        sent(s);
        nextRequest();
        reviews.requestChanges(actorOf(s.w().reviewer()), s.parent().id(), waiting(s).id(), "synthetic note");
        var seller = navOf(s.w().seller()).groups().get(0);
        assertThat(seller.item().code()).isEqualTo("MY_WORK");
        assertThat(seller.badges()).extracting(AppNav.Badge::code).containsExactly(AppNav.Badge.OPEN_WORK, AppNav.Badge.UNREAD_NOTICES);
        assertThat(seller.badges().get(0).countPath()).isEqualTo("/console/workspace/queue/badge");
        assertThat(seller.badges().get(1).count()).isPositive();
        var review = navOf(s.w().reviewer()).groups().get(0);
        assertThat(review.badges()).extracting(AppNav.Badge::code).containsExactly(AppNav.Badge.WAITING_REVIEW);
    }

    // ------------------------------------------------------------------ the page

    private String htmlOf(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        var result = mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn();
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String menuOf(String html) {
        int from = html.indexOf("<nav class=\"app-nav app-nav--workspace app-nav--role\"");
        assertThat(from).as("the new menu").isGreaterThanOrEqualTo(0);
        return html.substring(from, html.indexOf("</nav>", from));
    }

    /** The words of the main entries, in order. */
    private static List<String> entries(String menu) {
        List<String> words = new ArrayList<>();
        Matcher link = Pattern.compile("<a class=\"app-nav__link\" href=\"[^\"]*\"[^>]*>([^<]*)<").matcher(menu);
        while (link.find()) {
            words.add(link.group(1).strip());
        }
        return words;
    }

    /** The address of the link marked as the page being read. */
    private static List<String> here(String menu) {
        List<String> addresses = new ArrayList<>();
        Matcher link = Pattern.compile("<a class=\"app-nav__link[^\"]*\" href=\"([^\"?]*)[^\"]*\" aria-current=\"page\"").matcher(menu);
        while (link.find()) {
            addresses.add(link.group(1));
        }
        return addresses;
    }

    private static List<String> openEntries(String menu) {
        List<String> addresses = new ArrayList<>();
        Matcher link = Pattern.compile("<a class=\"app-nav__link\" href=\"([^\"?]*)[^\"]*\" aria-current=\"(?:true|page)\"").matcher(menu);
        while (link.find()) {
            addresses.add(link.group(1));
        }
        return addresses;
    }

    @Test
    void thePagePrintsTheMenuOfTheRoleWithoutTheFoldedList() throws Exception {
        var w = world();
        String seller = htmlOf(w.seller(), "/console/workspace?lang=vi");
        assertThat(entries(menuOf(seller))).containsExactly("Việc của tôi", "Listing", "Xuất file");
        assertThat(entries(menuOf(htmlOf(w.lead(), "/console/workspace?lang=vi"))))
                .containsExactly("Việc của tôi", "Listing", "Xuất file", "Duyệt", "Tình hình project", "Cài đặt");
        assertThat(entries(menuOf(htmlOf(w.reviewer(), "/console/workspace?lang=vi")))).containsExactly("Duyệt", "Listing");
        assertThat(entries(menuOf(htmlOf(w.owner(), "/console/workspace?lang=en")))).containsExactly("Project status", "Settings");
        assertThat(entries(menuOf(htmlOf(w.team().adminAccount(), "/console/workspace?lang=vi")))).containsExactly("Quản trị");
        assertThat(seller).containsPattern("<title>[^<]+ - Listing Guard</title>").contains("Giao diện Listing Guard")
                .doesNotContain("app-nav__more", "??", "Giao diện Console");
        assertThat(Pattern.compile("<a [^>]*>(?:(?!</a>).)*<a ", Pattern.DOTALL).matcher(seller).find()).as("no link inside a link").isFalse();
        assertThat(seller).contains("data-queue-badge=\"/console/workspace/queue/badge\"", "/console/js/queue.js");
    }

    @Test
    void thePageBeingReadIsMarkedOnceWhereTheReaderFindsIt() throws Exception {
        var w = world();
        String list = menuOf(htmlOf(w.lead(), "/console/workspace"));
        assertThat(here(list)).containsExactly("/console/workspace");
        String export = menuOf(htmlOf(w.lead(), "/console/workspace/export"));
        assertThat(openEntries(export)).containsExactly("/console/workspace/export");
        assertThat(here(export)).containsExactly("/console/workspace/export");
        String changes = menuOf(htmlOf(w.lead(), "/console/workspace/changes"));
        assertThat(openEntries(changes)).containsExactly("/console/workspace/export");
        assertThat(here(changes)).containsExactly("/console/workspace/changes");
        // a seller's menu has no entry for reviews: the notices stand under their work, and are marked there
        String notices = menuOf(htmlOf(w.seller(), "/console/workspace/notifications"));
        assertThat(openEntries(notices)).containsExactly("/console/workspace/queue");
        assertThat(here(notices)).containsExactly("/console/workspace/notifications");
        String board = menuOf(htmlOf(w.owner(), "/console/workspace/dashboard"));
        assertThat(here(board)).containsExactly("/console/workspace/dashboard");
        String watchlist = menuOf(htmlOf(w.team().adminAccount(), "/console/watchlist"));
        assertThat(openEntries(watchlist)).containsExactly("/console/projects");
        assertThat(here(watchlist)).containsExactly("/console/watchlist");
    }

    @Test
    void aChosenProjectStaysInTheAddressesOfTheWorkPages() throws Exception {
        var w = world();
        assertThat(menuOf(htmlOf(w.lead(), "/console/workspace?project=" + w.alpha().id())))
                .contains("href=\"/console/workspace/queue?project=" + w.alpha().id() + "\"")
                .doesNotContain("href=\"/console/workspace/export?project=");
    }

    @Test
    void everyPageOfEveryMenuOpensWithTheProductInItsTitle() throws Exception {
        var w = world();
        for (ConsoleAccount who : List.of(w.seller(), w.lead(), w.reviewer(), w.owner(), w.team().adminAccount(), w.outsider())) {
            for (var group : navOf(who).groups()) {
                for (var tab : group.tabs()) {
                    String html = htmlOf(who, tab.href());
                    assertThat(Pattern.compile("<title>[^<]*Listing Guard[^<]*</title>").matcher(html).find()).as(who.getEmail() + " " + tab.href()).isTrue();
                }
            }
        }
    }

    @Test
    void theSignInPageNamesTheProduct() throws Exception {
        String login = mvc.perform(get("/login?lang=vi")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(login).contains("<title>Đăng nhập - Listing Guard</title>", "Giao diện Listing Guard").doesNotContain("Giao diện Console", "??");
    }
}
