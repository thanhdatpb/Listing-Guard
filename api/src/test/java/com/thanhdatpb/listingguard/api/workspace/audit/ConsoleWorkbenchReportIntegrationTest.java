package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.app.workbench.AuditPanelView.Report;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchReports;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.request.RequestContextHolder;

/** ADR-081 §2.8 with ADR-077 §6: "False positive" on a stored finding of the Workbench, over HTTP, with the alerts by project. Everything is invented. */
@TestPropertySource(properties = {"listing-guard.workspace.workbench.enabled=true", "listing-guard.workspace.listing-page.enabled=true"})
@Import(CountingDataSourceConfig.class)
class ConsoleWorkbenchReportIntegrationTest extends ProjectAlertsBase {

    private static final String ROUTE = "/console/workbench/feedback/false-positive";
    private static final String REASON = "The word is part of our own name";

    @Autowired
    MockMvc mvc;
    @Autowired
    WorkbenchScreen screen;

    private record Bench(World w, Listing alerted) {
    }

    /** A listing on sale of project Alpha whose title carries a mark that has just been registered: one open alert. */
    private Bench bench() {
        World w = world();
        serveCatalog(java.util.List.of("Qualmark"), java.util.List.of());
        Listing alerted = inAlpha(w, "A-1", "Soft Zorvex hoodie for you", "LIVE");
        audit();
        catalogAndAudit("Qualmark", "Zorvex");
        assertThat(alertsOf(alerted)).hasSize(1);
        return new Bench(w, alerted);
    }

    private static ConsoleUser user(ConsoleAccount account) {
        return new ConsoleUser(account.getEmail(), account.getClientId());
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(request).andReturn().getResponse();
    }

    private static String body(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private String page(ConsoleAccount who, Listing listing) throws Exception {
        MockHttpServletResponse response = send(get("/console/workbench/" + listing.id()).with(signedIn(user(who))));
        assertThat(response.getStatus()).isEqualTo(200);
        return body(response);
    }

    /** The control of the trademark finding, as its reader has it. */
    private Report control(ConsoleAccount who, Listing listing) {
        RequestContextHolder.resetRequestAttributes();
        return screen.open(user(who), listing.id(), Map.of()).audit().reports().values().stream()
                .filter(report -> "trademark-risk".equals(report.target().pack())).findFirst().orElseThrow();
    }

    private MockHttpServletRequestBuilder report(ConsoleAccount who, Report control, String reason) {
        return report(who, control, reason, control.target().audit(), control.target().position());
    }

    private MockHttpServletRequestBuilder report(ConsoleAccount who, Report control, String reason, String audit, int position) {
        return post(ROUTE).with(signedIn(user(who))).with(csrf()).header("HX-Request", "true")
                .param("listing", control.target().checkId().toString()).param("pack", control.target().pack())
                .param("position", String.valueOf(position)).param("audit", audit).param("reason", reason);
    }

    private MockHttpServletRequestBuilder answer(ConsoleAccount who, Listing listing, UUID alert, String how) {
        return post(ROUTE + "/" + alert + "/" + how).with(signedIn(user(who))).with(csrf()).header("HX-Request", "true").param("listing", listing.id().toString());
    }

    private long count(String table, UUID client) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE client_id = ?", Long.class, client);
    }

    @Test
    void aReportOfAnAlertedFindingAsksTheLeadAndTheAlertStays() throws Exception {
        Bench b = bench();
        World w = b.w();
        Listing listing = b.alerted();
        Report open = control(w.sellerA(), listing);
        assertThat(open.state().code()).isEqualTo("open");
        assertThat(page(w.sellerA(), listing)).contains("id=\"wb-report-" + open.target().key(), "data-state=\"open\"", "required=\"required\"", ROUTE)
                .doesNotContain("??wb.", "/confirm");

        // an alert asks for a reason: nothing is written without one
        MockHttpServletResponse bare = send(report(w.sellerA(), open, "  "));
        assertThat(bare.getStatus()).isEqualTo(422);
        assertThat(bare.getHeader("X-Workbench-Listing")).isEqualTo(listing.id().toString());
        assertThat(send(report(w.sellerA(), open, "x".repeat(WorkbenchReports.MAX_REASON + 1))).getStatus()).isEqualTo(422);
        assertThat(count("workspace_finding_verdict", w.client())).isZero();
        assertThat(count("workspace_alert_dismissal", w.client())).isZero();

        MockHttpServletResponse sent = send(report(w.sellerA(), open, REASON));
        assertThat(sent.getStatus()).isEqualTo(200);
        assertThat(sent.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(body(sent)).contains("id=\"wb-status\"", "hx-swap-oob=\"true\"", "data-state=\"waiting\"", "Chờ xác nhận báo nhầm", REASON)
                .doesNotContain("/confirm", "<textarea", "??wb.");
        assertThat(jdbc.queryForObject("SELECT verdict FROM workspace_finding_verdict WHERE client_id = ?", String.class, w.client())).isEqualTo("FALSE_POSITIVE");
        assertThat(alertOf(listing)).as("it still shows while it waits").containsEntry("status", "NEW");
        assertThat(count("workspace_alert_dismissal", w.client())).isEqualTo(1);

        UUID alert = alertId(listing);
        assertThat(page(w.sellerA(), listing)).contains("data-state=\"waiting\"").doesNotContain("/confirm");
        assertThat(page(w.reviewerA(), listing)).contains("data-state=\"waiting\"").doesNotContain("/confirm");
        assertThat(page(w.leadA(), listing)).contains(ROUTE + "/" + alert + "/confirm", ROUTE + "/" + alert + "/reject", REASON);
        assertThat(page(w.owner(), listing)).contains(ROUTE + "/" + alert + "/confirm");
        assertThat(send(answer(w.sellerA(), listing, alert, "confirm")).getStatus()).as("who asked").isEqualTo(403);
        assertThat(send(answer(w.reviewerA(), listing, alert, "confirm")).getStatus()).as("no lead").isEqualTo(403);
        assertThat(send(answer(w.leadB(), listing, alert, "confirm")).getStatus()).as("another project").isEqualTo(404);
        assertThat(send(report(w.sellerB(), open, REASON)).getStatus()).as("another project").isEqualTo(404);
        assertThat(send(answer(w.leadA(), listing, UUID.randomUUID(), "confirm")).getStatus()).isEqualTo(404);
        assertThat(alertOf(listing)).containsEntry("status", "NEW");

        MockHttpServletResponse confirmed = send(answer(w.leadA(), listing, alert, "confirm"));
        assertThat(confirmed.getStatus()).isEqualTo(200);
        assertThat(body(confirmed)).contains("data-state=\"dismissed\"").doesNotContain("??wb.");
        assertThat(alertOf(listing)).containsEntry("status", "FALSE_POSITIVE").containsEntry("resolved_by", w.leadA().getId());
        assertThat(send(answer(w.leadA(), listing, alert, "confirm")).getStatus()).as("answered already").isEqualTo(409);
        assertThat(page(w.sellerA(), listing)).contains("data-state=\"dismissed\"").doesNotContain("name=\"reason\"");
    }

    @Test
    void whoAskedDoesNotAnswerAndARefusedRequestLeavesTheAlert() throws Exception {
        Bench b = bench();
        World w = b.w();
        Listing listing = b.alerted();
        assertThat(send(report(w.leadA(), control(w.leadA(), listing), REASON)).getStatus()).isEqualTo(200);
        UUID alert = alertId(listing);
        assertThat(page(w.leadA(), listing)).contains("data-state=\"waiting\"").doesNotContain("/confirm");
        assertThat(send(answer(w.leadA(), listing, alert, "confirm")).getStatus()).isEqualTo(403);

        MockHttpServletResponse refused = send(answer(w.owner(), listing, alert, "reject"));

        assertThat(refused.getStatus()).isEqualTo(200);
        assertThat(body(refused)).contains("data-state=\"open\"");
        assertThat(alertOf(listing)).containsEntry("status", "NEW");
        assertThat(jdbc.queryForObject("SELECT rejected_by FROM workspace_alert_dismissal WHERE client_id = ?", UUID.class, w.client())).isEqualTo(w.owner().getId());
    }

    @Test
    void withNoAlertAReportIsOnlyAVerdictAndNothingWaits() throws Exception {
        World w = world();
        serveCatalog(java.util.List.of("Qualmark"), java.util.List.of());
        Listing plainText = inAlpha(w, "A-LONG", "A very long plain title ".repeat(8).strip(), "DRAFT");
        audit();
        assertThat(alertsOf(plainText)).isEmpty();
        RequestContextHolder.resetRequestAttributes();
        Report none = screen.open(user(w.sellerA()), plainText.id(), Map.of()).audit().reports().values().iterator().next();
        assertThat(none.state().code()).isEqualTo("none");

        MockHttpServletResponse sent = send(report(w.sellerA(), none, ""));

        assertThat(sent.getStatus()).isEqualTo(200);
        assertThat(body(sent)).contains("data-state=\"none\"", "Bạn đã báo phát hiện này là nhầm.").doesNotContain("Chờ xác nhận");
        assertThat(count("workspace_finding_verdict", w.client())).isEqualTo(1);
        assertThat(count("workspace_alert_dismissal", w.client())).isZero();
        // without a script the answer is the page
        MockHttpServletResponse plain = send(post(ROUTE).with(signedIn(user(w.sellerA()))).with(csrf()).param("listing", plainText.id().toString())
                .param("pack", none.target().pack()).param("position", String.valueOf(none.target().position())).param("audit", none.target().audit()));
        assertThat(plain.getStatus()).isEqualTo(302);
        assertThat(plain.getRedirectedUrl()).isEqualTo("/console/workbench/" + plainText.id());
    }

    @Test
    void aReportOfTextThatChangedOrWithoutTheTokenWritesNothing() throws Exception {
        Bench b = bench();
        World w = b.w();
        Listing listing = b.alerted();
        Report shown = control(w.sellerA(), listing);
        String audit = shown.target().audit();
        int position = shown.target().position();
        assertThat(send(post(ROUTE).with(signedIn(user(w.sellerA()))).param("listing", listing.id().toString())).getStatus()).isEqualTo(403);
        assertThat(send(report(w.sellerA(), shown, REASON, "0".repeat(64), position)).getStatus()).isEqualTo(409);
        assertThat(send(report(w.sellerA(), shown, REASON, audit, 999)).getStatus()).isEqualTo(404);
        jdbc.update("UPDATE workspace_listing SET fields = jsonb_set(fields, '{title}', '\"Another title\"') WHERE id = ?", listing.id());

        assertThat(send(report(w.sellerA(), shown, REASON)).getStatus()).isEqualTo(409);

        assertThat(count("workspace_finding_verdict", w.client())).isZero();
        assertThat(count("workspace_alert_dismissal", w.client())).isZero();
        assertThat(page(w.sellerA(), listing)).doesNotContain("wb-report-");
    }

    /** ADR-081 §3. */
    @Test
    void theStatementsStayInTheBudget() throws Exception {
        Bench b = bench();
        World w = b.w();
        Listing listing = b.alerted();
        Report open = control(w.sellerA(), listing);
        page(w.sellerA(), listing);
        QueryCounter.Counted<?> reported = QueryCounter.count(() -> send(report(w.sellerA(), open, REASON)));
        page(w.leadA(), listing);
        UUID alert = alertId(listing);
        QueryCounter.Counted<?> page = QueryCounter.count(() -> send(get("/console/workbench/" + listing.id()).with(signedIn(user(w.leadA())))));
        QueryCounter.Counted<?> panes = QueryCounter.count(() -> send(get("/console/workbench/" + listing.id() + "/panes").header("HX-Request", "true")
                .with(signedIn(user(w.leadA())))));
        QueryCounter.Counted<?> answered = QueryCounter.count(() -> send(answer(w.leadA(), listing, alert, "reject")));

        System.out.println("workbench statements with alerts: report " + reported.count() + ", answer " + answered.count() + ", page " + page.count()
                + ", panes " + panes.count());
        System.out.println(reported.describe());
        assertThat(page.count()).as(page.describe()).isLessThanOrEqualTo(21);
        assertThat(panes.count()).as(panes.describe()).isLessThanOrEqualTo(15);
        // ADR-081 §3 aims at 10; measured 13 for a report that asks a lead: 3 of every request, 4 to read the listing and its findings, 2 of the alerts, the verdict
        // and the 3 of AlertActions.ask (lock, alert, request)
        assertThat(reported.count()).as(reported.describe()).isLessThanOrEqualTo(13);
    }
}
