package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MvcResult;

/** The pages of the boards (ADR-074) as each person of the Console reads them, in both languages, and the lists their numbers open. */
@Import(CountingDataSourceConfig.class)
class DashboardPagesIntegrationTest extends DashboardBase {

    private String read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        MvcResult result = open(who, path);
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        String html = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).as("no message key is missing on " + path).doesNotContain("??");
        return html;
    }

    private int answer(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return status(who, path);
    }

    /** A number of a card with the address it opens: from the markup, as a person finds them. */
    private record Link(String figure, String href, String value) {
    }

    private static String card(String html, String project) {
        int from = html.indexOf("id=\"project-" + project + "\"");
        assertThat(from).as("the card of the project").isPositive();
        return html.substring(from, html.indexOf("</article>", from));
    }

    private static List<Link> links(String card) {
        List<Link> found = new ArrayList<>();
        Matcher item = Pattern.compile("data-figure=\"([a-z_\\-]+)\"[^>]*>\\s*<dt>[^<]*</dt>\\s*<dd>\\s*<a class=\"lg-figures__value\" href=\"([^\"]+)\""
                + "[^>]*>([^<]*)</a>").matcher(card);
        while (item.find()) {
            found.add(new Link(item.group(1), item.group(2).replace("&amp;", "&"), item.group(3)));
        }
        return found;
    }

    @Test
    void onlyAnOwnerAndALeadSeeABoardAndALeadOnlyTheProjectsTheyLead() throws Exception {
        var w = world();
        String alpha = "?project=" + w.alpha().id();
        String beta = "?project=" + w.beta().id();

        for (ConsoleAccount other : List.of(w.seller(), w.reviewer(), w.outsider())) {
            for (String path : List.of(BOARD, BOARD + alpha, BOARD + "/report", BOARD + "/report" + alpha)) {
                assertThat(answer(other, path)).as("%s %s", other.getEmail(), path).isEqualTo(404);
            }
        }
        assertThat(read(w.seller(), "/console/workspace?lang=vi")).doesNotContain("/console/workspace/dashboard");
        // the administrator of the system runs no project by that (ADR-066): no board until they are made a lead
        assertThat(answer(w.team().adminAccount(), BOARD)).isEqualTo(404);

        assertThat(answer(w.lead(), BOARD)).isEqualTo(200);
        assertThat(answer(w.lead(), BOARD + alpha)).isEqualTo(200);
        assertThat(answer(w.lead(), BOARD + beta)).as("a project the lead does not lead").isEqualTo(404);
        assertThat(answer(w.lead(), BOARD + "/report" + beta)).isEqualTo(404);
        assertThat(answer(w.lead(), BOARD + "?project=not-an-id")).isEqualTo(404);
        String own = read(w.lead(), BOARD + "?project=all&lang=vi");
        assertThat(own).contains("id=\"project-" + w.alpha().id() + "\"").doesNotContain(w.beta().id().toString())
                .contains("href=\"/console/workspace/dashboard\"");

        String every = read(w.owner(), BOARD + "?project=all&lang=vi");
        assertThat(every).contains("id=\"project-" + w.alpha().id() + "\"").contains("id=\"project-" + w.beta().id() + "\"").contains("Bảng điều hành");
    }

    @Test
    void theBoardIsReadFromTheTopInBothLanguagesAndKeepsThePeriodInItsAddress() throws Exception {
        Marked m = marked();
        var w = m.w();
        refresher.reconcile();

        String vi = read(w.owner(), BOARD + "?project=all&lang=vi");
        List<String> order = List.of("id=\"board-stuck\"", "id=\"board-trademark\"", "id=\"board-accuracy\"", "id=\"board-template\"", "id=\"board-trend\"",
                "id=\"board-top\"");
        assertThat(order).extracting(vi::indexOf).allMatch(at -> at > 0).isSorted();
        assertThat(vi).contains("Chưa có lead").contains("Chờ duyệt").contains("Child mới chờ xuất").contains("Bị chặn").contains("Cập nhật lúc")
                .contains("Xem số liệu dạng bảng").contains("id=\"board-chart-review-table\"").contains("30 ngày").doesNotContain("id=\"board-partial\"");
        assertThat(card(vi, w.beta().id().toString())).as("beta has no lead").contains("Chưa có lead");
        assertThat(card(vi, w.alpha().id().toString())).doesNotContain("Chưa có lead");

        String en = read(w.owner(), BOARD + "?project=all&days=7&lang=en");
        assertThat(en).contains("lang=\"en\"").contains("Portfolio dashboard").contains("No lead yet").contains("Updated at").contains("Last 7 days");
        assertThat(en).containsPattern("href=\"/console/workspace/dashboard\\?project=all&amp;days=7\"\\s+aria-current=\"page\"")
                .contains("/console/workspace/dashboard/report?project=all&amp;days=7");
        assertThat(read(w.owner(), BOARD + "?project=all&days=4000&lang=en")).contains("Last 30 days");
    }

    /** The total a list says it holds: the number its pager ends with, or none when the list is empty. */
    private static long totalOf(String page, String pattern) {
        Matcher found = Pattern.compile(pattern).matcher(page);
        return found.find() ? Long.parseLong(found.group(1)) : 0;
    }

    @Test
    void everyNumberOfACardOpensTheListThatHoldsAsMany() throws Exception {
        Marked m = worked();
        var w = m.w();
        // the set that was sent back waits again, so the review queue has one to show
        nextRequest();
        reviews.send(actorOf(w.lead()), List.of(m.second().get(0).id()), true, "synthetic");
        refresher.drain();

        String html = read(w.owner(), BOARD + "?project=all&lang=vi");
        List<Link> found = links(card(html, w.alpha().id().toString()));

        assertThat(found).extracting(Link::figure).contains("waiting", "blocked", "changed", "status-in_review", "status-exported", "tier-review");
        for (Link link : found) {
            String page = read(w.owner(), link.href() + "&lang=vi");
            long expected = Long.parseLong(link.value().replace(".", ""));
            if (link.href().startsWith("/console/workspace/review?")) {
                assertThat(totalOf(page, "trên (\\d+) bộ")).as(link.figure()).isEqualTo(expected);
            } else if (link.href().startsWith("/console/workspace/queue?")) {
                assertThat(Pattern.compile("data-kind=\"[A-Z]+\" data-tier=").matcher(page).results().count()).as(link.figure()).isEqualTo(Math.min(expected, 20));
            } else if (link.figure().equals("new-children")) {
                assertThat(page).as(link.figure()).contains("id=\"workspace-changes\"");
            } else if (link.href().startsWith("/console/workspace/changes?")) {
                assertThat(totalOf(page, "trên (\\d+) bộ")).as(link.figure()).isEqualTo(expected);
            } else {
                assertThat(totalOf(page, "\\d+-\\d+ / (\\d+) bộ")).as(link.figure() + " " + link.href()).isEqualTo(expected);
            }
        }
    }

    @Test
    void theBoardOfAProjectIsByBrandAccountAndSellerAndAProjectCanHideThePeople() throws Exception {
        Marked m = worked();
        var w = m.w();
        refresher.drain();
        String path = BOARD + "?project=" + w.alpha().id();

        String lead = read(w.lead(), path + "&lang=vi");

        assertThat(lead).contains("Bảng project Alpha").contains("id=\"board-brands\"").contains("id=\"board-accounts\"").contains("id=\"board-sellers\"")
                .contains("Zeta Brand").contains("Amazon Alpha").contains(w.seller().getEmail())
                .contains("/console/workspace?project=" + w.alpha().id() + "&amp;view=family&amp;account=" + m.shop().id())
                .contains("&amp;owner=" + w.seller().getId());

        projectStore.putSetting(w.client(), w.alpha().id(), ProjectSettings.DASHBOARD_PEOPLE_DEFINITION, "false", w.owner().getId());
        String hidden = read(w.lead(), path + "&lang=vi");
        assertThat(hidden).doesNotContain("id=\"board-sellers\"").doesNotContain("&amp;owner=" + w.seller().getId()).contains("id=\"board-people-hidden\"")
                .contains("id=\"board-accounts\"");
        assertThat(read(w.owner(), "/console/projects/" + w.alpha().id() + "?lang=vi")).contains("dashboard.show-people")
                .contains("Hiển thị số liệu theo từng người");
    }

    @Test
    void theReportIsOneProjectOrAllOfThemAndHasItsPrintButton() throws Exception {
        Marked m = marked();
        var w = m.w();
        refresher.reconcile();

        String all = read(w.owner(), BOARD + "/report?project=all&days=90&lang=vi");
        assertThat(all).contains("Báo cáo cho quản lý").contains("id=\"board-overview\"").contains("Alpha").contains("Beta").contains("id=\"report-print\"")
                .contains("data-print").contains("lg-board-report").contains("90 ngày").contains("id=\"report-trademark\"").contains("id=\"report-trend\"");
        String one = read(w.lead(), BOARD + "/report?project=" + w.alpha().id() + "&lang=en");
        assertThat(one).contains("Manager report").contains("id=\"board-accounts\"").doesNotContain(">Beta<");
        assertThat(m.children()).isNotEmpty();
    }

    @Test
    void aBoardWithNothingCountedSaysSoAndOneWithoutAnAccountSaysWhatToDo() throws Exception {
        var w = world();
        var gamma = projectStore.createProject(w.client(), "Gamma", "GAMMA", null);

        String first = read(w.owner(), BOARD + "?project=all&lang=vi");
        assertThat(first).contains("id=\"board-partial\"").contains("Đang đếm lần đầu").contains("Chưa đếm lần nào.");
        refresher.drain();
        assertThat(read(w.owner(), BOARD + "?project=all&lang=vi")).doesNotContain("id=\"board-partial\"").contains("id=\"board-stuck\"");

        assertThat(read(w.owner(), BOARD + "?project=" + gamma.id() + "&lang=vi")).contains("id=\"board-empty\"").contains("Chưa có tài khoản bán nào")
                .contains("/console/workspace/accounts");
    }

    /**
     * FLAT-1: the parts of a board that are about the review (the sets that wait for one, how long they wait, the sets sent, approved and sent back, and the
     * chart of them) show only while a project the person sees asks for a review; the rest of the board stays as it was.
     */
    @Test
    void theReviewPartsOfABoardShowOnlyWhileAProjectThePersonSeesAsksForAReview() throws Exception {
        var w = world();
        refresher.drain();
        List<String> review = List.of("data-figure=\"waiting\"", "data-figure=\"wait-median\"", "data-figure=\"wait-oldest\"", "data-figure=\"sent\"",
                "data-figure=\"approved\"", "data-figure=\"sent-back\"", "data-figure=\"status-in_review\"", "data-figure=\"status-approved\"",
                "id=\"board-chart-review\"");
        List<String> kept = List.of("data-figure=\"blocked\"", "data-figure=\"new-risk\"", "data-figure=\"status-draft\"", "data-figure=\"export-sets\"",
                "id=\"board-chart-export\"");

        String asked = read(w.owner(), BOARD + "?project=all&lang=vi");
        assertThat(asked).contains(review).contains(kept);

        for (var project : List.of(w.alpha(), w.beta())) {
            projectStore.putSetting(w.client(), project.id(), ProjectSettings.REVIEW_REQUIRED_DEFINITION, "false", null);
        }
        String flat = read(w.owner(), BOARD + "?project=all&lang=vi");
        assertThat(review).allSatisfy(part -> assertThat(flat).as(part).doesNotContain(part));
        assertThat(flat).contains(kept);
        assertThat(read(w.lead(), BOARD + "?project=" + w.alpha().id() + "&lang=en")).doesNotContain("id=\"board-chart-review\"")
                .doesNotContain("data-figure=\"waiting\"");

        // one project the person sees asks again: its review parts are back
        projectStore.putSetting(w.client(), w.alpha().id(), ProjectSettings.REVIEW_REQUIRED_DEFINITION, "true", null);
        assertThat(read(w.owner(), BOARD + "?project=all&lang=vi")).contains("data-figure=\"waiting\"").contains("id=\"board-chart-review\"");
    }

    @Test
    void aBoardMakesNoMoreStatementsThanTheBudgetAndItsPageStaysSmall() throws Exception {
        Marked m = worked();
        var w = m.w();
        refresher.reconcile();

        for (String path : List.of(BOARD + "?project=all&days=30", BOARD + "?project=" + w.alpha().id(), BOARD + "/report?project=all")) {
            nextRequest();
            QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(userOf(w.owner())))).andReturn());
            assertThat(counted.result().getResponse().getStatus()).as(path).isEqualTo(200);
            assertThat(counted.count()).as("%s: %d statements%n%s", path, counted.count(), String.join("\n", counted.statements())).isLessThanOrEqualTo(15);
            assertThat(counted.result().getResponse().getContentAsByteArray().length).as(path).isLessThan(150 * 1024);
        }
    }

    @Test
    void theMenuOfTheBoardsIsOfAnOwnerAndALeadOnEveryPage() throws Exception {
        var w = world();

        assertThat(read(w.owner(), "/console/workspace?lang=en")).contains("href=\"/console/workspace/dashboard\"");
        assertThat(read(w.lead(), "/console/workspace?lang=vi")).contains("Bảng điều hành");
        assertThat(read(w.reviewer(), "/console/workspace?lang=vi")).doesNotContain("/console/workspace/dashboard");
    }
}
