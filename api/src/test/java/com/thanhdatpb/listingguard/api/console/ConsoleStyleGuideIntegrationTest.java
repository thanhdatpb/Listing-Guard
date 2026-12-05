package com.thanhdatpb.listingguard.api.console;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The style guide of the component library (ADR-065), {@code /console/_components}, with the flag on: an ADMIN reads every part of the library in both languages, a MEMBER is refused,
 * and nobody who is not signed in reaches it. The page is rendered by the real templates, so this is also the test that every part of the library renders: each section is there, the
 * ids on the page are unique (a part that repeats an id breaks the labels of a screen reader), no sentence is left unwritten, nothing is styled inline, and each part keeps the
 * attributes it promises (aria-sort on a sorted header, role="alert" on an error toast, aria-current on the open tab and the current step, and so on).
 */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.style-guide.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleStyleGuideIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository accounts;
    @MockitoBean
    JavaMailSender mailSender;

    private ConsoleUser person(ConsoleRole role) {
        Client client = provisioning.createClient("sg" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser user = new ConsoleUser("guide-" + UUID.randomUUID() + "@example.test", client.getId());
        accounts.saveAndFlush(new ConsoleAccount(user.email(), client.getId(), role));
        return user;
    }

    private String page(ConsoleUser user, String language) throws Exception {
        return mvc.perform(get("/console/_components").with(signedIn(user)).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, language)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void anAdminReadsEveryPartInBothLanguages() throws Exception {
        ConsoleUser admin = person(ConsoleRole.ADMIN);
        String english = page(admin, "en");
        String vietnamese = page(admin, "vi");

        assertThat(english).contains("<html lang=\"en\"").contains("<h1>Component library</h1>");
        assertThat(vietnamese).contains("<html lang=\"vi\"").contains("<h1>Thư viện component</h1>");
        for (String html : List.of(english, vietnamese)) {
            for (String section : ConsoleStyleGuideController.sections()) {
                assertThat(html).as(section).contains("id=\"" + section + "\"");
            }
            assertThat(html).doesNotContain("console-theme").doesNotContain("theme.js");
            assertThat(html).doesNotContain("style=\"").doesNotContain("th:text=").doesNotContain("th:href=").doesNotContain("[[#").doesNotContain("??");
        }
        assertThat(english).contains("Status").doesNotContain("Trạng thái");
        assertThat(vietnamese).contains("Trạng thái");
    }

    @Test
    void theIdsOfThePageAreUniqueSoEveryLabelPointsAtOneThing() throws Exception {
        String html = page(person(ConsoleRole.ADMIN), "en");
        Matcher ids = Pattern.compile("\\sid=\"([^\"]+)\"").matcher(html);
        Set<String> seen = new HashSet<>();
        List<String> repeated = new ArrayList<>();
        while (ids.find()) {
            if (!seen.add(ids.group(1))) {
                repeated.add(ids.group(1));
            }
        }
        assertThat(repeated).as("ids that appear more than once").isEmpty();
        // everything that is named by aria-labelledby or aria-describedby exists
        Matcher refs = Pattern.compile("aria-(?:labelledby|describedby)=\"([^\"]+)\"").matcher(html);
        while (refs.find()) {
            for (String id : refs.group(1).split("\\s+")) {
                assertThat(seen).as("aria reference " + id).contains(id);
            }
        }
    }

    @Test
    void eachPartKeepsTheAttributesItPromises() throws Exception {
        String html = page(person(ConsoleRole.ADMIN), "en");
        String withoutShell = ConsoleTestSupport.withoutShell(html);

        // page header: one h1, the breadcrumb ends on the page
        assertThat(withoutShell.split("<h1", -1)).hasSize(2);
        assertThat(withoutShell).contains("<nav class=\"lg-breadcrumb\" aria-label=\"You are here\"").contains("aria-current=\"page\">Component library</span>");
        // status chips: a word, whatever the kind
        assertThat(withoutShell).contains("lg-pill lg-pill--clean\">Clean<").contains("lg-pill lg-pill--warn\">Warning<").contains("lg-pill lg-pill--error\">Error<")
                .contains("lg-pill lg-pill--info\">In review<");
        // tabs: the open one is the current page; the stepper marks the current step and says what the others are
        assertThat(withoutShell).contains("aria-current=\"page\"><span>All</span>").contains("aria-current=\"step\"").contains("done</span>").contains("not started</span>");
        // the filter bar keeps its state in the address and swaps the results block only
        assertThat(withoutShell).contains("id=\"sg-filters\"").contains("hx-push-url=\"true\"").contains("hx-select=\"#sg-results\"").contains("hx-target=\"#sg-results\"")
                .contains("role=\"search\"");
        // the table: a caption for a screen reader, a header that sorts, the selection
        assertThat(withoutShell).contains("<caption class=\"lg-sr-only\">Sample listings</caption>").contains("aria-sort=\"ascending\"").contains("aria-sort=\"none\"")
                .contains("data-select-all").contains("data-select-row").contains("aria-label=\"SG-0001\"");
        // the bulk bar: the sentences for the script are in data attributes, and the option to select every row of the filter is on
        assertThat(withoutShell).contains("data-selection-bar").contains("data-filter-allowed=\"true\"").contains("data-i18n-count=\"{n} rows selected\"")
                .contains("Select all 1284 rows that match the filter").contains("name=\"selection\" value=\"filter\" disabled");
        // the pager and the skeleton
        assertThat(withoutShell).contains("rel=\"next\"").contains("Page 1 of 26").contains("aria-busy=\"true\"").contains("Loading the list");
        // dialog and drawer: the native element, named by its heading, closed by a button that has a name
        assertThat(withoutShell).contains("<dialog class=\"lg-dialog\" id=\"sg-dialog\" aria-labelledby=\"sg-dialog-title\"")
                .contains("<dialog class=\"lg-dialog lg-dialog--drawer\" id=\"sg-drawer\"").contains("data-dialog-open=\"sg-dialog\"").contains("data-dialog-close")
                .contains("aria-label=\"Close\"");
        // toasts: an error is announced at once, the rest through the region
        assertThat(withoutShell).contains("lg-banner--error\" role=\"alert\"").contains("id=\"toast-region\" role=\"status\"").contains("data-toast-dismiss");
        // the difference by column, escaped text, and a thread of comments
        assertThat(withoutShell).contains("<del>Synthetic mug for coffee lovers</del>").contains("<ins>Synthetic amber mug for tea and coffee</ins>")
                .contains("data-changed=\"true\"").contains("data-changed=\"false\"").contains("<time datetime=\"2026-11-20T09:30:00Z\">20 Nov 2026, 09:30</time>");
        // the charts: a figure named by its caption, drawn with the shapes, the numbers in a table
        assertThat(withoutShell).contains("<figure class=\"lg-figure\" id=\"sg-line\">").contains("<polyline class=\"lg-chart__line\"").contains("lg-chart__line lg-chart__line--b")
                .contains("id=\"sg-line-table\"").contains("id=\"sg-columns-table\"").contains("lg-chart__bar lg-chart__bar--b").contains("aria-labelledby=\"sg-line-title\"");
        // scripts: ES modules from the versioned folder, none of them inline
        assertThat(withoutShell).doesNotContain("<script>");
        assertThat(html).contains("<script type=\"module\" src=\"/console/js/dialog.js?v=").contains("/console/js/selection.js?v=").contains("/console/vendor/htmx.min.js?v=");
    }

    @Test
    void aMemberIsRefusedAndAVisitorIsSentToSignIn() throws Exception {
        mvc.perform(get("/console/_components").with(signedIn(person(ConsoleRole.MEMBER)))).andExpect(status().isForbidden());
        mvc.perform(get("/console/_components")).andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/login"));
    }

    @Test
    void theSampleFormsPostNothingAndComeBackToThePage() throws Exception {
        ConsoleUser admin = person(ConsoleRole.ADMIN);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/console/_components").with(signedIn(admin))
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/console/_components"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/console/_components").with(signedIn(person(ConsoleRole.MEMBER)))
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isForbidden());
    }
}
