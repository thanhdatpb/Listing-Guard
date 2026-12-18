package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/** {@code /app-api/overview}: the same board and the same readers as the console's page (ADR-074), within the budgets of a screen. */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true",
        "listing-guard.console.mode=workspace"})
class AppOverviewIntegrationTest extends DashboardBase {

    @Autowired
    private ObjectMapper json;

    private MockHttpServletResponse call(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode board(ConsoleAccount who, String path) throws Exception {
        MockHttpServletResponse response = call(who, path);
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    @Test
    void onlyAnOwnerAndALeadReadABoardAndALeadOnlyTheProjectsTheyLead() throws Exception {
        var w = world();
        for (ConsoleAccount other : List.of(w.seller(), w.reviewer(), w.outsider(), w.team().adminAccount())) {
            assertThat(call(other, "/app-api/overview").getStatus()).as(other.getEmail()).isEqualTo(404);
        }
        assertThat(call(w.lead(), "/app-api/overview?project=" + w.beta().id()).getStatus()).isEqualTo(404);
        assertThat(call(w.lead(), "/app-api/overview?project=not-an-id").getStatus()).isEqualTo(404);
        JsonNode own = board(w.lead(), "/app-api/overview?project=all");
        assertThat(own.toString()).contains(w.alpha().id().toString()).doesNotContain(w.beta().id().toString());
        assertThat(board(w.owner(), "/app-api/overview?project=all").toString()).contains(w.alpha().id().toString(), w.beta().id().toString());
    }

    @Test
    void theBoardCarriesItsNumbersAndTheAddressesOfTheAppWhereTheScreenExists() throws Exception {
        Marked m = worked();
        var w = m.w();
        refresher.reconcile();
        nextRequest();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/overview?project=all&days=7&lang=en").with(signedIn(userOf(w.owner()))))
                .andReturn().getResponse());
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
        MockHttpServletResponse response = counted.result();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getContentAsByteArray().length).isLessThan(150_000);
        assertThat(body).doesNotContain("??").doesNotContain("/console/workspace/dashboard").doesNotContain("/console/workspace/review?")
                .doesNotContain("/console/workspace/changes?").doesNotContain("/console/workspace?").doesNotContain("/console/workspace/queue?");
        JsonNode data = json.readTree(body).path("data");
        assertThat(data.path("title").asText()).isEqualTo("Portfolio dashboard");
        assertThat(data.path("days").asInt()).isEqualTo(7);
        assertThat(data.path("periods").size()).isEqualTo(3);
        assertThat(data.path("board").path("cards").size()).isEqualTo(2);
        assertThat(data.path("board").path("charts").get(0).path("series").get(0).path("values").size()).isEqualTo(12);
        assertThat(body).contains("/app/overview?project=" + w.alpha().id() + "&days=7");

        // one project: the tables by brand, account and seller
        JsonNode one = board(w.lead(), "/app-api/overview?project=" + w.alpha().id());
        assertThat(one.path("board").path("portfolio").asBoolean()).isFalse();
        assertThat(one.path("board").path("breakdown").size()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void theReportCarriesTheHealthNumbersAndTheVerdictsOfThePeriodWithinTheBudgets() throws Exception {
        var w = world();
        nextRequest();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/overview/report?lang=en").with(signedIn(userOf(w.lead())))).andReturn().getResponse());
        // the API's own summary runs fifteen statements by itself (a week of each pack, the top lists, the verdicts and the re-audits) and the sign-in two more
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(17);
        MockHttpServletResponse response = counted.result();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsByteArray().length).isLessThan(150_000);
        JsonNode data = json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertThat(data.path("error").isNull()).isTrue();
        assertThat(java.time.LocalDate.parse(data.path("from").asText())).isNotNull();
        assertThat(data.path("marketplaces").get(0).path("label").asText()).isEqualTo("All");
        List<String> ids = new java.util.ArrayList<>();
        data.path("sections").forEach(section -> ids.add(section.path("id").asText()));
        assertThat(ids).contains("figures", "packs", "by-week", "listing-rules", "trademark-risk", "feedback", "reaudit", "versions");
        assertThat(data.path("sections").get(0).path("figures").size()).isEqualTo(6);
        assertThat(data.path("csv").asText()).startsWith("/app-api/overview/report.csv?from=" + data.path("from").asText());

        nextRequest();
        var verdicts = QueryCounter.count(() -> mvc.perform(get("/app-api/overview/report/verdicts?lang=en").with(signedIn(userOf(w.lead())))).andReturn().getResponse());
        assertThat(verdicts.count()).as(verdicts.describe()).isLessThanOrEqualTo(15);
        JsonNode second = json.readTree(verdicts.result().getContentAsString(StandardCharsets.UTF_8)).path("data");
        List<String> more = new java.util.ArrayList<>();
        second.path("sections").forEach(section -> more.add(section.path("id").asText()));
        assertThat(more).contains("stats-totals", "stats-rules", "stats-reviewers");
        assertThat(second.path("from").asText()).isEqualTo(data.path("from").asText());
    }

    @Test
    void verdictReportWorksForLeadAndOwnerInVietnamese() throws Exception {
        var w = world();
        for (ConsoleAccount reader : List.of(w.lead(), w.owner())) {
            nextRequest();
            assertThat(call(reader, "/app-api/overview/report/verdicts?lang=vi").getStatus())
                    .as(reader.getEmail()).isEqualTo(200);
        }
    }

    @Test
    void aPeriodThatCannotBeUsedIsAnErrorOfTheAnswerAndTheCsvOfItAReasonAsText() throws Exception {
        var w = world();
        JsonNode refused = board(w.lead(), "/app-api/overview/report?lang=en&from=2026-11-08&to=2026-11-02");
        assertThat(refused.path("error").asText()).isEqualTo("from must not be after to.");
        assertThat(refused.path("sections").size()).isZero();
        assertThat(refused.path("from").asText()).isEqualTo("2026-11-08");
        MockHttpServletResponse csv = call(w.lead(), "/app-api/overview/report.csv?lang=en&from=2026-11-08&to=2026-11-02");
        assertThat(csv.getStatus()).isEqualTo(400);
        assertThat(csv.getContentType()).startsWith("text/plain");
        MockHttpServletResponse file = call(w.lead(), "/app-api/overview/report.csv?lang=en&from=2026-11-02&to=2026-11-08");
        assertThat(file.getStatus()).isEqualTo(200);
        assertThat(file.getContentType()).startsWith("text/csv");
        assertThat(file.getHeader("Content-Disposition")).contains("listing-guard-feedback-2026-11-02-2026-11-08.csv");
        assertThat(file.getContentAsString(StandardCharsets.UTF_8)).startsWith(String.valueOf((char) 0xFEFF));
    }
}
