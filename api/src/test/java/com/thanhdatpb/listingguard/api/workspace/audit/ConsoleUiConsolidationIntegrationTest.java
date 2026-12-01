package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The consolidation of the workspace console (ADR-075): the menu and the first page of each role, the quick search within what a person may see, and the HTML page a
 * browser reads where the API answers a problem. Everything is synthetic.
 */
@org.springframework.test.context.TestPropertySource(properties = {"listing-guard.console.mode=workspace", "listing-guard.workspace.rule-profiles.enabled=true"})
class ConsoleUiConsolidationIntegrationTest extends DashboardBase {

    private static final String QUEUE = "/console/workspace/queue";
    private static final String REVIEW = "/console/workspace/review";
    private static final String SEARCH = "/console/workspace/search";

    private MvcResult ask(ConsoleAccount who, MockHttpServletRequestBuilder request) throws Exception {
        nextRequest();
        return mvc.perform(request.with(signedIn(userOf(who)))).andReturn();
    }

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String htmlOf(ConsoleAccount who, String path) throws Exception {
        MvcResult result = ask(who, get(path));
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return body(result);
    }

    /** The addresses of the short list of the menu, without their queries: the links before the folded part. */
    private static List<String> mainMenu(String html) {
        int from = html.indexOf("<nav class=\"app-nav app-nav--workspace\"");
        assertThat(from).as("the workspace menu").isGreaterThanOrEqualTo(0);
        int to = html.indexOf("<details class=\"app-nav__more\"", from);
        assertThat(to).as("the folded part").isGreaterThan(from);
        List<String> links = new ArrayList<>();
        Matcher link = Pattern.compile("<a class=\"app-nav__link\" href=\"([^\"?]+)").matcher(html.substring(from, to));
        while (link.find()) {
            links.add(link.group(1));
        }
        return links;
    }

    private static boolean nestedLinks(String html) {
        return Pattern.compile("<a [^>]*>(?:(?!</a>).)*<a ", Pattern.DOTALL).matcher(html).find();
    }

    @Test
    void theShortListOfTheMenuIsTheOneOfTheRole() throws Exception {
        var w = world();
        amazonShop(w, "Amazon Alpha");

        String seller = htmlOf(w.seller(), "/console/workspace?lang=vi");
        String reviewer = htmlOf(w.reviewer(), "/console/workspace?lang=vi");
        String lead = htmlOf(w.lead(), "/console/workspace?lang=vi");
        String owner = htmlOf(w.owner(), "/console/workspace?lang=vi");

        assertThat(mainMenu(seller)).containsExactly(QUEUE, "/console/workspace", "/console/workspace/changes");
        assertThat(mainMenu(reviewer)).containsExactly(REVIEW, "/console/workspace");
        assertThat(mainMenu(lead)).containsSubsequence(BOARD, QUEUE, REVIEW, "/console/workspace", "/console/workspace/changes").doesNotContain("/console/projects");
        assertThat(mainMenu(owner)).containsSubsequence(BOARD, QUEUE, REVIEW, "/console/workspace").contains("/console/projects");
        for (String html : List.of(seller, reviewer, lead, owner)) {
            assertThat(nestedLinks(html)).as("no link inside a link").isFalse();
            assertThat(html).contains("id=\"console-palette\"").doesNotContain("??");
            assertThat(Pattern.compile("<a class=\"app-nav__link\"[^>]*aria-current=\"page\"").matcher(html).results().count()).as("one marked entry").isEqualTo(1);
        }
        assertThat(seller).contains("data-queue-badge=\"" + QUEUE + "/badge\"").contains(">Kho<").contains(">Thêm<");
        assertThat(reviewer).contains("data-queue-badge=\"" + REVIEW + "/badge\"");
        assertThat(htmlOf(w.seller(), "/console/workspace?lang=en")).contains(">More<");
        assertThat(htmlOf(w.lead(), "/console/workspace?project=" + w.alpha().id())).as("a chosen project stays in the short list")
                .contains("href=\"" + QUEUE + "?project=" + w.alpha().id() + "\"");
    }

    @Test
    void theConsoleOpensOnThePageOfTheRoleUntilThePersonChoosesTheHomePage() throws Exception {
        var w = world();
        amazonShop(w, "Amazon Alpha");

        assertThat(ask(w.owner(), get("/console/")).getResponse().getRedirectedUrl()).isEqualTo(BOARD);
        assertThat(ask(w.lead(), get("/console/")).getResponse().getRedirectedUrl()).isEqualTo(BOARD);
        assertThat(ask(w.reviewer(), get("/console/")).getResponse().getRedirectedUrl()).isEqualTo(REVIEW);
        assertThat(ask(w.seller(), get("/console/")).getResponse().getRedirectedUrl()).isEqualTo(QUEUE);
        assertThat(ask(w.lead(), get("/console/?view=home")).getResponse().getStatus()).as("the home page asked for by name").isEqualTo(200);

        for (ConsoleAccount who : List.of(w.owner(), w.lead(), w.reviewer(), w.seller())) {
            nextRequest();
            queue.chooseStartPage(actorOf(who), "HOME");
            assertThat(ask(who, get("/console/")).getResponse().getStatus()).as(who.getEmail()).isEqualTo(200);
        }
    }

    @Test
    void theReviewEntryCountsWhatWaitsForTheReaderOnly() throws Exception {
        var w = world();
        amazonShop(w, "Amazon Alpha");

        assertThat(body(ask(w.reviewer(), get(REVIEW + "/badge"))).strip()).isEqualTo("0");
        assertThat(body(ask(w.seller(), get(REVIEW + "/badge"))).strip()).isEqualTo("0");
    }

    @Test
    void theQuickSearchFindsOnlyWhatThePersonMaySee() throws Exception {
        var w = world();
        etsyListing(w, w.owner(), w.alphaShop(), "FIND-ALPHA-1", "Synthetic quokka mug", "Synthetic text", "mug");
        etsyListing(w, w.owner(), w.betaShop(), "FIND-BETA-1", "Synthetic quokka plate", "Synthetic text", "plate");

        assertThat(htmlOf(w.seller(), SEARCH + "?q=FIND-")).contains("FIND-ALPHA-1").doesNotContain("FIND-BETA-1").doesNotContain("<html");
        assertThat(htmlOf(w.seller(), SEARCH + "?q=quokka")).as("by title").contains("FIND-ALPHA-1").doesNotContain("FIND-BETA-1");
        assertThat(htmlOf(w.owner(), SEARCH + "?q=FIND-")).contains("FIND-ALPHA-1").contains("FIND-BETA-1");
        assertThat(htmlOf(w.owner(), SEARCH + "?q=FIND-&project=" + w.beta().id())).contains("FIND-BETA-1").doesNotContain("FIND-ALPHA-1");
        assertThat(htmlOf(w.outsider(), SEARCH + "?q=FIND-")).doesNotContain("FIND-");
        assertThat(htmlOf(w.seller(), SEARCH + "?q=F")).as("one letter searches nothing").doesNotContain("FIND-");
        assertThat(ask(w.seller(), get(SEARCH).param("q", "%%")).getResponse().getContentAsString()).as("a percent sign is a letter, not a wildcard").doesNotContain("FIND-");
        assertThat(ask(w.seller(), get(SEARCH + "?q=FIND-&project=" + w.beta().id())).getResponse().getStatus()).isEqualTo(404);

        var other = world();
        assertThat(htmlOf(other.owner(), SEARCH + "?q=FIND-")).as("another client").doesNotContain("FIND-");
    }

    @Test
    void aBrowserReadsAnErrorPageWhereAProgramReadsAProblem() throws Exception {
        var w = world();
        String missing = "/console/workspace/listings/" + UUID.randomUUID();

        MvcResult browser = ask(w.seller(), get(missing + "?lang=vi").header("Accept", "text/html,application/xhtml+xml"));
        assertThat(browser.getResponse().getStatus()).isEqualTo(404);
        assertThat(browser.getResponse().getContentType()).startsWith("text/html");
        assertThat(body(browser)).contains("<title>").contains("lang=\"vi\"").contains("<main id=\"main\"").contains("<h1").contains("Thử lại").doesNotContain("??")
                .doesNotContain("Exception");

        for (MockHttpServletRequestBuilder program : List.of(get(missing), get(missing).header("Accept", "text/html").header("HX-Request", "true"))) {
            MvcResult answer = ask(w.seller(), program);
            assertThat(answer.getResponse().getStatus()).isEqualTo(404);
            assertThat(answer.getResponse().getContentType()).startsWith("application/problem+json");
        }
    }
}
