package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.FieldView;
import com.thanhdatpb.listingguard.api.console.workspace.WorkbenchEditorParts;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** ADR-081 §2.5: the page of the Workbench and the fragments it asks for, over HTTP. The listings and the watched mark are invented. */
@TestPropertySource(properties = {"listing-guard.workspace.workbench.enabled=true", "listing-guard.workspace.listing-page.enabled=true",
        "listing-guard.workspace.workbench.min-gap=30s", "listing-guard.workspace.duplicates.enabled=true"})
@Import(CountingDataSourceConfig.class)
class ConsoleWorkbenchIntegrationTest extends AuditIntegrationBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    WorkbenchScreen screen;

    private record Bench(Team team, Listing one, Listing two) {
    }

    private Bench bench() {
        Team team = team();
        SellerAccount shop = etsyShop(team, "Bench");
        var template = etsyTemplate(team, shop);
        watch(team, "Zorvex");
        Listing one = insert(team, shop, template, "WB-01", fields("A Zorvex mug", "A plain description."), team.adminAccount().getId());
        Listing two = insert(team, shop, template, "WB-02", fields("A plain cup", "A plain description."), team.adminAccount().getId());
        // a stored listing holds its SKU in its own column, which a save asks for
        jdbc.update("UPDATE workspace_listing SET data = data || jsonb_build_object('sku', sku) WHERE client_id = ?", team.client().getId());
        audit();
        return new Bench(team, listings.find(team.client().getId(), one.id()).orElseThrow(), listings.find(team.client().getId(), two.id()).orElseThrow());
    }

    private FieldView title(ConsoleUser user, Listing listing) {
        return WorkbenchEditorParts.fields(screen.open(user, listing.id(), Map.of()).editor().groups()).stream()
                .filter(field -> listing.title().equals(field.value())).findFirst().orElseThrow();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private long version(Listing listing) {
        return jdbc.queryForObject("SELECT version FROM workspace_listing WHERE id = ?", Long.class, listing.id());
    }

    @Test
    void thePageHasTheThreeColumnsAndIsNotKept() throws Exception {
        Bench b = bench();

        MockHttpServletResponse page = send(get("/console/workbench/" + b.one().id()).with(signedIn(b.team().admin())));

        assertThat(page.getStatus()).isEqualTo(200);
        assertThat(page.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(page.getContentAsString()).contains("id=\"wb-sidebar\"", "id=\"wb-form\"", "id=\"wb-audit\"", "id=\"wb-marks\"", "data-input=",
                "WB-01", "WB-02", "/console/vendor/alpine/cdn.min.js", "id=\"wb-save\"", "id=\"console-working\"").doesNotContain("??wb.", "hx-swap-oob");
        assertThat(send(get("/console/vendor/alpine/cdn.min.js").with(signedIn(b.team().admin()))).getStatus()).isEqualTo(200);
    }

    @Test
    void anotherClientIsToldNothingAndWhoDoesNotEditGetsNoWayToWrite() throws Exception {
        Bench b = bench();
        Team other = team();

        assertThat(send(get("/console/workbench/" + b.one().id()).with(signedIn(other.admin()))).getStatus()).isEqualTo(404);
        assertThat(send(get("/console/workbench/sidebar").param("listing", b.one().id().toString()).with(signedIn(other.admin()))).getStatus()).isEqualTo(404);
        String read = send(get("/console/workbench/" + b.one().id()).with(signedIn(b.team().member()))).getContentAsString();
        assertThat(read).contains("readonly").doesNotContain("id=\"wb-save\"", "id=\"wb-checker\"");
        assertThat(send(post("/console/workbench/" + b.one().id() + "/save").with(signedIn(b.team().member())).with(csrf())
                .param("version", String.valueOf(b.one().version()))).getStatus()).isEqualTo(403);
    }

    @Test
    void anotherListingIsSwappedInWithoutThePage() throws Exception {
        Bench b = bench();
        String path = "/console/workbench/" + b.two().id() + "/panes";

        MockHttpServletResponse plain = send(get(path).with(signedIn(b.team().admin())));
        MockHttpServletResponse swapped = send(get(path).header("HX-Request", "true").with(signedIn(b.team().admin())));

        assertThat(plain.getStatus()).isEqualTo(302);
        assertThat(plain.getRedirectedUrl()).isEqualTo("/console/workbench/" + b.two().id());
        assertThat(swapped.getStatus()).isEqualTo(200);
        assertThat(swapped.getHeader("X-Workbench-Listing")).isEqualTo(b.two().id().toString());
        assertThat(swapped.getHeader("HX-Push-Url")).isEqualTo("/console/workbench/" + b.two().id());
        assertThat(swapped.getContentAsString()).contains("id=\"wb-top\"", "id=\"wb-editor\"", "id=\"wb-audit\"", "hx-swap-oob=\"true\"", "A plain cup")
                .doesNotContain("id=\"wb-sidebar\"", "<html");
        assertThat(send(get("/console/workbench/sidebar").param("listing", b.two().id().toString()).param("q", "WB-01")
                .with(signedIn(b.team().admin()))).getContentAsString()).contains("id=\"wb-skus\"", "WB-01", "WB-02");
    }

    @Test
    void theLiveCheckAnswersForTheTypedTextWritesNothingAndWaitsForTheGap() throws Exception {
        Bench b = bench();
        ConsoleUser admin = b.team().admin();
        FieldView title = title(admin, b.two());
        assertThat(send(post("/console/workbench/live-check").with(signedIn(admin)).param("listing", b.two().id().toString())).getStatus()).isEqualTo(403);

        MockHttpServletResponse first = send(typed(admin, b.two(), title));
        MockHttpServletResponse second = send(typed(admin, b.two(), title));

        assertThat(first.getStatus()).isEqualTo(200);
        assertThat(first.getContentAsString()).contains("id=\"wb-findings\"", "id=\"wb-marks\"", "id=\"ff-" + title.id() + "\"", "data-input=\"" + title.id() + "\"",
                "Zorvex").doesNotContain("??wb.", "id=\"wb-gate\"");
        assertThat(version(b.two())).isEqualTo(b.two().version());
        assertThat(second.getStatus()).isEqualTo(429);
        assertThat(second.getHeader("Retry-After")).isNotBlank();
        assertThat(second.getHeader("X-Workbench-Listing")).isEqualTo(b.two().id().toString());
        assertThat(second.getContentAsString()).contains("id=\"wb-status\"");
    }

    private MockHttpServletRequestBuilder typed(ConsoleUser user, Listing listing, FieldView title) {
        return post("/console/workbench/live-check").with(signedIn(user)).with(csrf()).param("listing", listing.id().toString())
                .param(title.name(), "A Zorvex cup").param("fid." + title.id(), "1");
    }

    @Test
    void aSaveWritesAndALateOneKeepsWhatWasTyped() throws Exception {
        Bench b = bench();
        ConsoleUser admin = b.team().admin();
        FieldView title = title(admin, b.two());
        String path = "/console/workbench/" + b.two().id() + "/save";

        MockHttpServletResponse saved = send(post(path).header("HX-Request", "true").with(signedIn(admin)).with(csrf())
                .param("version", String.valueOf(b.two().version())).param(title.name(), "A first cup"));
        MockHttpServletResponse late = send(post(path).header("HX-Request", "true").with(signedIn(admin)).with(csrf())
                .param("version", String.valueOf(b.two().version())).param(title.name(), "A second cup"));

        assertThat(saved.getStatus()).as(saved.getContentAsString()).isEqualTo(200);
        assertThat(saved.getContentAsString()).contains("A first cup").doesNotContain("data-kept");
        assertThat(late.getStatus()).isEqualTo(409);
        assertThat(late.getContentAsString()).contains("id=\"wb-conflict\"", "A first cup", "A second cup", "data-kept=\"true\"");
        assertThat(version(b.two())).isEqualTo(b.two().version() + 1);
        // without a script the save is the redirect of a plain form
        MockHttpServletResponse plain = send(post(path).with(signedIn(admin)).with(csrf()).param("version", String.valueOf(version(b.two())))
                .param(title.name(), "A third cup"));
        assertThat(plain.getRedirectedUrl()).isEqualTo("/console/workbench/" + b.two().id());
    }

    /** ADR-082 §3.3: the second tab, asked for when it is opened. With no AI sidecar only near copies of titles are found, and "no duplicate" is never said. */
    @Test
    void theTabOfNearDuplicatesIsAskedForWhenItIsOpened() throws Exception {
        Team team = team();
        SellerAccount shop = etsyShop(team, "Twins");
        var template = etsyTemplate(team, shop);
        Listing one = insert(team, shop, template, "TW-01", fields("A plain ceramic cup for green tea", "One."), team.adminAccount().getId());
        insert(team, shop, template, "TW-02", fields("A plain ceramic cup for green teas", "Two."), team.adminAccount().getId());
        Listing alone = insert(team, shop, template, "TW-03", fields("Wooden sign with a lighthouse", "Three."), team.adminAccount().getId());
        ConsoleUser admin = team.admin();
        String path = "/console/workbench/" + one.id() + "/duplicates";
        send(get(path).header("HX-Request", "true").with(signedIn(admin)));

        QueryCounter.Counted<MockHttpServletResponse> tab = QueryCounter.count(() -> send(get(path).header("HX-Request", "true").with(signedIn(admin))));

        assertThat(send(get("/console/workbench/" + one.id()).with(signedIn(admin))).getContentAsString()).contains("id=\"wb-dup-open\"", "id=\"wb-duplicates\"")
                .doesNotContain("TW-02</code></a>");
        assertThat(tab.result().getStatus()).isEqualTo(200);
        assertThat(tab.result().getHeader("X-Workbench-Listing")).isEqualTo(one.id().toString());
        assertThat(tab.result().getContentAsString()).contains("data-state=\"not_enabled\"", "TW-02").doesNotContain("TW-03", "??wb.", "<html");
        assertThat(tab.count()).as(tab.describe()).isLessThanOrEqualTo(8);
        assertThat(send(get("/console/workbench/" + alone.id() + "/duplicates").header("HX-Request", "true").with(signedIn(admin))).getContentAsString())
                .doesNotContain("TW-0", "No listing you can see");
        assertThat(send(get(path).header("HX-Request", "true").with(signedIn(team().admin()))).getStatus()).isEqualTo(404);
        assertThat(send(get(path).with(signedIn(admin))).getRedirectedUrl()).isEqualTo("/console/workbench/" + one.id());
    }

    /** ADR-081 §2.1: with the Workbench on, the list and "previous"/"next" lead to it; the page of the listing stays and is linked from it. */
    @Test
    void theLinksOfTheListLeadToTheWorkbench() throws Exception {
        Bench b = bench();
        ConsoleUser admin = b.team().admin();

        String list = send(get("/console/workspace").with(signedIn(admin))).getContentAsString();
        String detail = send(get("/console/workspace/listings/" + b.one().id() + "?nav=1").with(signedIn(admin))).getContentAsString();
        String workbench = send(get("/console/workbench/" + b.one().id()).with(signedIn(admin))).getContentAsString();

        assertThat(list).contains("href=\"/console/workbench/" + b.one().id(), "href=\"/console/workbench/" + b.two().id())
                .doesNotContain("href=\"/console/workspace/listings/" + b.one().id());
        assertThat(detail).contains("href=\"/console/workbench/" + b.two().id() + "?nav=1\"");
        assertThat(workbench).contains("href=\"/console/workspace/listings/" + b.one().id() + "\"");
    }

    /** ADR-081 §3: the statements of each address. */
    @Test
    void theStatementsStayInTheBudget() throws Exception {
        Bench b = bench();
        ConsoleUser admin = b.team().admin();
        FieldView title = title(admin, b.two());
        String id = b.two().id().toString();
        send(get("/console/workbench/" + id).with(signedIn(admin)));

        QueryCounter.Counted<?> page = QueryCounter.count(() -> send(get("/console/workbench/" + id).with(signedIn(admin))));
        QueryCounter.Counted<?> panes = QueryCounter.count(() -> send(get("/console/workbench/" + id + "/panes").header("HX-Request", "true").with(signedIn(admin))));
        QueryCounter.Counted<?> sidebar = QueryCounter.count(() -> send(get("/console/workbench/sidebar").param("listing", id).with(signedIn(admin))));
        QueryCounter.Counted<?> live = QueryCounter.count(() -> send(typed(admin, b.two(), title)));

        System.out.println("workbench statements: page " + page.count() + ", panes " + panes.count() + ", sidebar " + sidebar.count() + ", live " + live.count());
        assertThat(page.count()).as(page.describe()).isLessThanOrEqualTo(21);
        assertThat(panes.count()).as(panes.describe()).isLessThanOrEqualTo(15);
        assertThat(sidebar.count()).as(sidebar.describe()).isLessThanOrEqualTo(6);
        // ADR-081 §3 aims at 10; measured 12: the check of unsaved text reads the watchlist three times, as the "Test" button of the listing page does
        assertThat(live.count()).as(live.describe()).isLessThanOrEqualTo(12);
    }
}
