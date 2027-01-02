package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.request.RequestContextHolder;

@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class, CountingDataSourceConfig.class})
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.ads.sp.enabled=true",
        "listing-guard.app.web.export-openapi=true",
        "listing-guard.app.import.enabled=false",
        "listing-guard.workspace.listing-review.enabled=true",
        "listing-guard.workspace.alerts.mode=project",
        "listing-guard.phrase-screening.enabled=true",
        "listing-guard.app.trademark.enabled=true",
        "listing-guard.app.quick-check.enabled=true"
})
class AppWebIntegrationTest extends AppApiTestBase {

    @Autowired
    ClientProvisioning provisioning;

    private void assertFooter(String name) throws Exception {
        var result = mvc.perform(get("/console/workspace").with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andReturn();
        var footer = org.jsoup.Jsoup.parse(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .select(".app-account__who > span");
        assertThat(footer.eachText()).containsExactly(name, "appapicontract");
    }

    @Test
    @org.junit.jupiter.api.condition.DisabledIfSystemProperty(named = "skip.web", matches = "true")
    void deepLinksForwardAndFilesHaveTheirOwnCachePolicy() throws Exception {
        mvc.perform(get("/app/listings")).andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));
        mvc.perform(get("/app/unknown/deep/path")).andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));
        mvc.perform(get("/app/unknown.js")).andExpect(status().isNotFound());
        mvc.perform(get("/app/import")).andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));

        var index = mvc.perform(get("/app/index.html")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache"))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("script-src 'self'"),
                        org.hamcrest.Matchers.containsString("style-src 'self'"),
                        org.hamcrest.Matchers.containsString("frame-ancestors 'none'"))))
                .andReturn().getResponse().getContentAsString();
        var hashes = Pattern.compile("src=\"(/app/assets/[^\"]+\\.js)\"").matcher(index);
        assertThat(hashes.find()).isTrue();
        mvc.perform(get(hashes.group(1))).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("javascript")))
                .andExpect(header().string("Cache-Control",
                org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("max-age=31536000"),
                        org.hamcrest.Matchers.containsString("immutable"))));
    }

    @Test
    void styleGuideRequiresAdminAndDoesNotAddANavEntry() throws Exception {
        mvc.perform(get("/app/_styleguide")).andExpect(redirectedUrl("/?next=%2Fapp%2F_styleguide"));
        mvc.perform(get("/app/_styleguide").with(signedIn(user("seller")))).andExpect(status().isForbidden());
        mvc.perform(get("/app/_styleguide").with(signedIn(user("admin"))))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));
        mvc.perform(get("/app-api/nav").with(signedIn(user("admin"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nav.screens.STYLE_GUIDE").value(true))
                .andExpect(jsonPath("$.nav.groups[*].tabs[*].href",
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("/app/_styleguide"))));
        mvc.perform(get("/app-api/nav").with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nav.screens.STYLE_GUIDE").value(false));
    }

    /** ADR-111: the design check is off by default; off, the menu has no entry and every path of it, page or API, is a 404. */
    @Test
    void theDesignCheckIsOffByDefault() throws Exception {
        for (String who : new String[] {"owner", "admin", "lead"}) {
            RequestContextHolder.resetRequestAttributes();
            mvc.perform(get("/app-api/nav").with(signedIn(user(who)))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.nav.screens.DESIGN_ONLY").value(false))
                    .andExpect(jsonPath("$.nav.groups[*].tabs[*].href", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("/app/design-check"))))
                    .andExpect(jsonPath("$.nav.groups[*].item.href", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("/app/design-check"))));
            RequestContextHolder.resetRequestAttributes();
            mvc.perform(get("/app-api/design-checks").with(signedIn(user(who)))).andExpect(status().isNotFound());
            RequestContextHolder.resetRequestAttributes();
            mvc.perform(get("/app/design-check").with(signedIn(user(who)))).andExpect(status().isNotFound());
        }
    }

    /** ADR-121: the preview of a listing is off by default; off, its API and its frame are a 404 and the shell is told so. */
    @Test
    void theListingPreviewIsOffByDefault() throws Exception {
        mvc.perform(get("/app-api/nav").with(signedIn(user("admin")))).andExpect(status().isOk()).andExpect(jsonPath("$.nav.screens.PREVIEW_STUDIO").value(false));
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app-api/listings/" + java.util.UUID.randomUUID() + "/preview").with(signedIn(user("admin")))).andExpect(status().isNotFound());
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app/preview-frame").with(signedIn(user("admin")))).andExpect(status().isNotFound());
    }

    @Test
    void rolesAndProjectAreResolvedOnTheServer() throws Exception {
        for (var entry : Map.of("seller", "LISTINGS", "lead", "REVIEW", "owner", "PROJECT_STATUS").entrySet()) {
            RequestContextHolder.resetRequestAttributes();
            var frame = QueryCounter.count(() -> mvc.perform(get("/app-api/nav").param("project", ALPHA.toString())
                            .with(signedIn(user(entry.getKey()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nav.groups[*].item.code", org.hamcrest.Matchers.hasItem(entry.getValue())))
                    .andExpect(jsonPath("$.nav.project").value(ALPHA.toString())).andReturn());
            assertThat(frame.count()).as(entry.getKey() + "\n" + frame.describe()).isBetween(1, 15);
            assertThat(frame.result().getResponse().getContentAsByteArray()).hasSizeLessThan(150_000);
        }
        mvc.perform(get("/app-api/nav")).andExpect(status().isUnauthorized());
    }

    /**
     * The row has one link an entry, so a page that is reached from inside an entry (the import and the export from the list, the brands from the settings) has to be
     * named with it: without that the shell answered "not found" for pages the server serves.
     */
    @Test
    void aPageWithoutALinkInTheRowBelongsToAnEntry() throws Exception {
        assertThat(under("lead", "LISTINGS")).containsExactly("/app/export");
        assertThat(under("lead", "SETTINGS")).containsExactly("/app/projects");
        assertThat(under("lead", "PROJECT_STATUS")).isEmpty();
        // the import and the settings of an owner have links of their own in the administration
        assertThat(under("owner", "PROJECT_STATUS")).contains("/app/listings", "/app/export").doesNotContain("/app/import", "/app/projects");
        // a seller has an entry of their own for the export and may not import: no address stands in two entries, and none is named that is closed
        assertThat(under("seller", "LISTINGS")).isEmpty();
        assertThat(under("reviewer", "LISTINGS")).isEmpty();
        assertThat(under("admin", "ADMIN")).contains("/app/listings", "/app/export").doesNotContain("/app/import", "/app/projects");
    }

    /** ADR-126: an owner and an admin have one entry with every page of the administration, under the words of its groups; nobody else has it, and no right moves. */
    @Test
    void anOwnerAndAnAdminHaveTheAdministrationInOneEntryOfTheRow() throws Exception {
        for (String who : new String[] {"owner", "admin", "adminlead"}) {
            var entry = entry(who, "ADMIN");
            assertThat(entry).as(who).isNotNull();
            assertThat(entry.path("item").path("label").asText()).isEqualTo("Administration");
            java.util.List<String> pages = new java.util.ArrayList<>();
            entry.path("tabs").forEach(tab -> pages.add(tab.path("href").asText()));
            assertThat(pages).as(who).startsWith("/app/admin").contains("/app/admin/people", "/app/projects/members", "/app/projects", "/app/projects/brands",
                    "/app/projects/accounts", "/app/projects/watchlist", "/app/admin/trademark-data", "/app/projects/keys").doesNotHaveDuplicates()
                    .allMatch(page -> page.startsWith("/app/")).noneMatch(page -> page.contains("?"));
            // the settings of an admin stand here and not a second time in an entry of their own
            assertThat(entry(who, "SETTINGS")).as(who).isNull();
            for (String page : pages) {
                RequestContextHolder.resetRequestAttributes();
                mvc.perform(get(page).with(signedIn(user(who)))).andExpect(status().isOk());
            }
        }
        for (String who : new String[] {"lead", "seller", "reviewer", "outsider"}) {
            assertThat(entry(who, "ADMIN")).as(who).isNull();
        }
        RequestContextHolder.resetRequestAttributes();
        assertThat(body(mvc.perform(get("/app-api/nav").with(signedIn(user("admin")))).andReturn()).path("nav").path("home").asText())
                .as("an admin with no work of their own in a project starts with what waits").isEqualTo("/app/admin");
    }

    private com.fasterxml.jackson.databind.JsonNode entry(String who, String code) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        for (var group : body(mvc.perform(get("/app-api/nav").with(signedIn(user(who)))).andExpect(status().isOk()).andReturn()).path("nav").path("groups")) {
            if (group.path("item").path("code").asText().equals(code)) {
                return group;
            }
        }
        return null;
    }

    private java.util.List<String> under(String who, String entry) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        var groups = body(mvc.perform(get("/app-api/nav").param("project", "all").with(signedIn(user(who)))).andExpect(status().isOk()).andReturn()).path("nav").path("groups");
        for (var group : groups) {
            if (group.path("item").path("code").asText().equals(entry)) {
                java.util.List<String> found = new java.util.ArrayList<>();
                group.path("under").forEach(address -> found.add(address.asText()));
                return found;
            }
        }
        throw new AssertionError(who + " has no entry " + entry + ": " + groups);
    }

    @Test
    void writesRequireTheMaskedTokenInTheHeader() throws Exception {
        var session = new MockHttpSession();
        var nav = mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andReturn();
        String token = body(nav).path("csrfToken").asText();
        assertThat(token).isNotBlank();
        mvc.perform(post("/app-api/nav").session(session).with(signedIn(user("seller")))).andExpect(status().isForbidden());
        mvc.perform(post("/app-api/nav").session(session).with(signedIn(user("seller"))).param("_csrf", token)).andExpect(status().isForbidden());
        mvc.perform(post("/app-api/nav").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void messagesRevalidateAndVaryByLocale() throws Exception {
        var vi = mvc.perform(get("/app-api/messages").param("ns", "app").param("lang", "vi").with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages['app.web.personal']").value("Menu cá nhân"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache"))).andReturn();
        String etag = vi.getResponse().getHeader("ETag");
        assertThat(etag).matches("\"[a-f0-9]{64}\"");
        mvc.perform(get("/app-api/messages?ns=app&lang=vi").header("If-None-Match", etag).with(signedIn(user("seller"))))
                .andExpect(status().isNotModified());
        mvc.perform(get("/app-api/messages?ns=app&lang=en").header("If-None-Match", etag).with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages['app.web.personal']").value("Personal menu"));
        mvc.perform(get("/app-api/messages?ns=console").with(signedIn(user("seller")))).andExpect(status().isBadRequest());
    }

    @Test
    void internalContractMatchesCommittedSchema() throws Exception {
        String key = provisioning.createKey("appapicontract", "app-schema").secret();
        var response = mvc.perform(get("/v3/api-docs/app-api").header("X-API-Key", key))
                .andExpect(status().isOk()).andReturn();
        var spec = body(response);
        assertThat(spec.path("paths").propertyStream().map(Map.Entry::getKey))
                .containsExactlyInAnyOrder("/app-api/me", "/app-api/tracking-import", "/app-api/tracking-import/listings/{id}", "/app-api/tracking-import/files",
                        "/app-api/tracking-import/files/{stage}", "/app-api/tracking-import/sheet", "/app-api/tracking-import/values",
                        "/app-api/tracking-import/preview", "/app-api/tracking-import/commit",
                        "/app-api/nav", "/app-api/messages", "/app-api/listings", "/app-api/listings/export",
                        "/app-api/listings/send", "/app-api/listings/assign", "/app-api/listings/recheck", "/app-api/listings/remove/preview", "/app-api/listings/remove/file", "/app-api/listings/{id}", "/app-api/listings/{id}/findings/{rowId}", "/app-api/listings/{id}/save", "/app-api/listings/{id}/check",
                "/app-api/listings/{id}/marketplace", "/app-api/listings/{id}/findings/{rowId}/acknowledge", "/app-api/listings/{id}/status", "/app-api/listings/{id}/owner",
                "/app-api/listings/{id}/columns", "/app-api/listings/{id}/operation", "/app-api/listings/{id}/causes", "/app-api/listings/{id}/causes/keep", "/app-api/listings/{id}/customize", "/app-api/listings/{id}/children",
                "/app-api/listings/{id}/children/plan", "/app-api/listings/{id}/stop", "/app-api/listings/{id}/history", "/app-api/listings/{id}/restore", "/app-api/listings/new", "/app-api/listings/clone", "/app-api/listings/{id}/delete",
                "/app-api/listings/clone/preview", "/app-api/bulk-fix", "/app-api/bulk-fix/impact", "/app-api/bulk-fix/selection", "/app-api/bulk-fix/preview", "/app-api/bulk-fix/preview/{token}",
                "/app-api/bulk-fix/preview/{token}/cancel", "/app-api/bulk-fix/preview/{token}/select", "/app-api/bulk-fix/preview/{token}/apply",
                "/app-api/bulk-fix/runs", "/app-api/bulk-fix/runs/{id}", "/app-api/bulk-fix/runs/{id}/undo",
                "/app-api/listings/{id}/preview", "/app-api/listings/{id}/images", "/app-api/listings/{id}/images/{assetId}/file", "/app-api/listings/{id}/images/{assetId}/delete", "/app-api/listings/{id}/images/{assetId}/ai-person", "/app-api/listings/{id}/images/{assetId}/read", "/app-api/listings/{id}/design", "/app-api/listings/{id}/design/no-text", "/app-api/listings/{id}/design/confirm", "/app-api/listings/{id}/design/revoke", "/app-api/trademark", "/app-api/trademark/export", "/app-api/trademark/report",
                        "/app-api/trademark/email", "/app-api/check/keywords", "/app-api/check/keywords/columns", "/app-api/check/keywords/{id}/sheet", "/app-api/check/keywords/{id}/report", "/app-api/check/keywords/{id}/phrase/{row}", "/app-api/check/keywords/history",
                        "/app-api/check/listings", "/app-api/check/listings/sample", "/app-api/check/listings/scan",
                        "/app-api/check/listings/mapping", "/app-api/check/listings/rewrite", "/app-api/check/listings/preview-fix", "/app-api/check/listings/apply-fix",
                        "/app-api/check/listings/fix-all-certain", "/app-api/check/listings/export",
                        "/app-api/check/listings/{id}/report", "/app-api/check/history", "/app-api/check/reaudit", "/app-api/check/reaudit/run", "/app-api/check/history/{pack}/{id}", "/app-api/false-positives", "/app-api/search", "/app-api/import",
                        "/app-api/import/files", "/app-api/import/files/{stage}", "/app-api/import/sheet", "/app-api/import/mapping",
                        "/app-api/import/preview", "/app-api/import/commit", "/app-api/import/template", "/app-api/export",
                        "/app-api/export/preview", "/app-api/export/file", "/app-api/export/paste", "/app-api/export/sets/preview",
                        "/app-api/export/sets/file", "/app-api/export/sets/paste", "/app-api/export/changes",
                        "/app-api/export/changes/{member}", "/app-api/export/posted", "/app-api/export/templates/{id}/file",
                        "/app-api/export/files", "/app-api/feed-reports/exports", "/app-api/settings/hints",
                        "/app-api/feed-reports", "/app-api/feed-reports/{id}", "/app-api/feed-reports/listings/{listingId}", "/app-api/feed-reports/history",
                        "/app-api/review", "/app-api/review/approve", "/app-api/review/{id}", "/app-api/review/{id}/panel", "/app-api/review/{id}/withdraw", "/app-api/review/{id}/resend", "/app-api/review/{id}/approve",
                        "/app-api/review/{id}/changes", "/app-api/review/{id}/comments", "/app-api/review/{id}/comments/{comment}",
                        "/app-api/review/{id}/sentences", "/app-api/review/notices", "/app-api/review/notices/read",
                        "/app-api/review/notices/preference", "/app-api/overview", "/app-api/overview/report", "/app-api/overview/report/verdicts", "/app-api/overview/report.csv",
                        "/app-api/settings/admin", "/app-api/settings/quality", "/app-api/settings/people", "/app-api/settings/trademark-data",
                        "/app-api/settings/projects", "/app-api/settings/projects/{id}", "/app-api/settings/members", "/app-api/settings/brands", "/app-api/settings/nice-classes", "/app-api/settings/sku-patterns", "/app-api/settings/rules", "/app-api/settings/accounts", "/app-api/settings/requirements", "/app-api/settings/templates/{id}/file", "/app-api/settings/audit", "/app-api/settings/watchlist", "/app-api/settings/watchlist/export.csv", "/app-api/settings/keys",
                        "/app-api/settings/{page}/{action}",
                        "/app-api/ads/accounts", "/app-api/ads/accounts/{account}/setup", "/app-api/ads/accounts/{account}/preview",
                        "/app-api/ads/accounts/{account}/suggested-bids", "/app-api/ads/accounts/{account}/suggested-bids/fill",
                        "/app-api/ads/accounts/{account}/skus", "/app-api/ads/accounts/{account}/batches/{batch}/copy",
                        "/app-api/ads/accounts/{account}/batches/{batch}/assignee",
                        "/app-api/ads/accounts/{account}/policy", "/app-api/ads/accounts/{account}/names",
                        "/app-api/ads/accounts/{account}/templates", "/app-api/ads/accounts/{account}/batches",
                        "/app-api/ads/accounts/{account}/batches/{batch}", "/app-api/ads/accounts/{account}/batches/{batch}/validate",
                        "/app-api/ads/accounts/{account}/batches/{batch}/export", "/app-api/ads/accounts/{account}/batches/{batch}/results",
                        "/app-api/ads/accounts/{account}/batches/{batch}/results/{result}",
                        "/app-api/listings/{id}/takedowns", "/app-api/listings/{id}/takedowns/{takedownId}/undo",
                        "/app-api/design-checks/{id}/takedowns", "/app-api/design-checks/{id}/takedowns/{takedownId}/undo",
                        "/app-api/design-checks", "/app-api/design-checks/{id}", "/app-api/design-checks/{id}/file", "/app-api/design-checks/{id}/small",
                        "/app-api/design-checks/{id}/check", "/app-api/design-checks/given", "/app-api/design-checks/{id}/versions",
                        "/app-api/design-checks/{id}/reasons", "/app-api/design-checks/{id}/confirm", "/app-api/design-checks/{id}/give",
                        "/app-api/design-checks/{id}/take-back", "/app-api/design-checks/{id}/return",
                        "/app-api/design-checks/{id}/read", "/app-api/design-checks/{id}/listings", "/app-api/design-checks/{id}/attach",
                        "/app-api/design-checks/{id}/objects/{code}", "/app-api/design-checks/{id}/look", "/app-api/design-checks/{id}/evidence",
                        "/app-api/listings/{id}/images/{assetId}/objects/{code}", "/app-api/listings/{id}/images/{assetId}/look",
                        "/app-api/trademark/uspto-check", "/app-api/listings/{id}/findings/{rowId}/uspto-check", "/app-api/design-checks/{id}/uspto-check",
                        "/app-api/listings/{id}/copilot/{rowId}");
        // the pretty printer ends its lines as the system does; the committed file is compared with "\n"
        String generated = (json.writerWithDefaultPrettyPrinter().writeValueAsString(spec) + "\n").replace("\r\n", "\n");
        Path checkedIn = Path.of("..", "web", "src", "api", "app-api.json");
        if (Boolean.getBoolean("app.openapi.update")) {
            Files.writeString(checkedIn, generated);
        }
        assertThat(Files.readString(checkedIn).replace("\r\n", "\n"))
                .as("Run with -Dapp.openapi.update=true, then npm run gen:api in web").isEqualTo(generated);
        var publicSpec = mvc.perform(get("/v3/api-docs").header("X-API-Key", key)).andExpect(status().isOk()).andReturn();
        assertThat(body(publicSpec).path("paths").propertyStream().map(Map.Entry::getKey)).noneMatch(path -> path.startsWith("/app-api"));
    }
}
