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

    @Test
    void consoleFooterNamesTheAccountBeforeTheClient() throws Exception {
        assertFooter(user("seller").email());
        jdbc.update("UPDATE account SET display_name = ? WHERE id = ?", "Nguyễn An", account("seller"));
        try {
            assertFooter("Nguyễn An");
        } finally {
            jdbc.update("UPDATE account SET display_name = NULL WHERE id = ?", account("seller"));
        }
    }

    private void assertFooter(String name) throws Exception {
        var result = mvc.perform(get("/console/workspace").with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andReturn();
        var footer = org.jsoup.Jsoup.parse(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .select(".app-account__who > span");
        assertThat(footer.eachText()).containsExactly(name, "appapicontract");
    }

    @Test
    void clientDisplayNameUsesTheSlugByDefaultAndFollowsTheAdminRename() throws Exception {
        var output = new java.io.ByteArrayOutputStream();
        var commands = new com.thanhdatpb.listingguard.api.client.AdminCommands(provisioning, new java.io.PrintStream(output));
        assertThat(jdbc.queryForObject("SELECT display_name FROM client WHERE name = 'legacy'", String.class)).isEqualTo("legacy");
        assertThat(jdbc.queryForObject("SELECT display_name FROM client WHERE id = ?", String.class, CLIENT))
                .isEqualTo("appapicontract");
        try {
            commands.execute(new org.springframework.boot.DefaultApplicationArguments("client", "display-name", "appapicontract", "Acme Studio"));
            assertThat(jdbc.queryForObject("SELECT id FROM client WHERE name = 'appapicontract'", java.util.UUID.class)).isEqualTo(CLIENT);
            mvc.perform(get("/app-api/nav").with(signedIn(user("seller"))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.nav.clientDisplayName").value("Acme Studio"));
            mvc.perform(get("/console/workspace").with(signedIn(user("seller"))))
                    .andExpect(status().isOk()).andExpect(result -> assertThat(result.getResponse().getContentAsString())
                            .contains(">Acme Studio</span>"));
        } finally {
            jdbc.update("UPDATE client SET display_name = name WHERE id = ?", CLIENT);
        }
    }

    @Test
    void consoleAndAppApiDenialsAreLoggedOnceWithTheRequestId() throws Exception {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                "com.thanhdatpb.listingguard.api.security.ConsoleDenialLogFilter");
        var events = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            mvc.perform(get("/console/projects").queryParam("private", "query-secret")
                            .header("X-Request-Id", "console-denial-test").with(signedIn(user("seller"))))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/app-api/missing-user@example.test").header("X-Request-Id", "app-denial-test")
                            .with(signedIn(user("seller")))).andExpect(status().isNotFound());
            assertThat(events.list).hasSize(2);
            assertThat(events.list.get(0).getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
            assertThat(events.list.get(0).getFormattedMessage())
                    .contains("console-denial-test", "GET", "/console/projects", account("seller").toString(), "MEMBER", "forbidden")
                    .doesNotContain("query-secret", user("seller").email());
            assertThat(events.list.get(1).getLevel()).isEqualTo(ch.qos.logback.classic.Level.INFO);
            assertThat(events.list.get(1).getFormattedMessage()).contains("app-denial-test", "/app-api", "not-found")
                    .doesNotContain("missing-user@example.test", user("seller").email());
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    @Test
    @org.junit.jupiter.api.condition.DisabledIfSystemProperty(named = "skip.web", matches = "true")
    void deepLinksForwardAndFilesHaveTheirOwnCachePolicy() throws Exception {
        mvc.perform(get("/app/listings")).andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));
        mvc.perform(get("/app/unknown/deep/path")).andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));
        mvc.perform(get("/app/unknown.js")).andExpect(status().isNotFound());
        mvc.perform(get("/app/import")).andExpect(redirectedUrl("/console/workspace/import"));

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
        mvc.perform(get("/app/_styleguide")).andExpect(redirectedUrl("/login?next=/app/_styleguide"));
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

    @Test
    void classicOffersTheParallelRoute() throws Exception {
        mvc.perform(get("/console/workspace").with(signedIn(user("seller")))).andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).contains("href=\"/app/listings\""));
    }

    @Test
    void rolesAndProjectAreResolvedOnTheServer() throws Exception {
        for (var entry : Map.of("seller", "LISTINGS", "lead", "REVIEW", "owner", "PROJECT_STATUS").entrySet()) {
            RequestContextHolder.resetRequestAttributes();
            var frame = QueryCounter.count(() -> mvc.perform(get("/app-api/nav").param("project", ALPHA.toString())
                            .with(signedIn(user(entry.getKey()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nav.groups[*].item.code", org.hamcrest.Matchers.hasItem(entry.getValue())))
                    .andExpect(jsonPath("$.nav.project").value(ALPHA.toString()))
                    .andExpect(jsonPath("$.nav.screens.IMPORT").value(false)).andReturn());
            assertThat(frame.count()).as(entry.getKey() + "\n" + frame.describe()).isBetween(1, 15);
            assertThat(frame.result().getResponse().getContentAsByteArray()).hasSizeLessThan(150_000);
        }
        mvc.perform(get("/app-api/nav")).andExpect(status().isUnauthorized());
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
                .containsExactlyInAnyOrder("/app-api/me", "/app-api/nav", "/app-api/messages", "/app-api/listings", "/app-api/listings/export",
                        "/app-api/listings/send", "/app-api/listings/assign", "/app-api/listings/{id}", "/app-api/listings/{id}/findings/{rowId}", "/app-api/listings/{id}/save", "/app-api/listings/{id}/check",
                "/app-api/listings/{id}/marketplace", "/app-api/listings/{id}/findings/{rowId}/acknowledge", "/app-api/listings/{id}/status", "/app-api/listings/{id}/owner",
                "/app-api/listings/{id}/columns", "/app-api/listings/{id}/operation", "/app-api/listings/{id}/customize", "/app-api/listings/{id}/children",
                "/app-api/listings/{id}/children/plan", "/app-api/listings/{id}/stop", "/app-api/listings/{id}/history", "/app-api/listings/{id}/restore", "/app-api/listings/new", "/app-api/listings/clone", "/app-api/listings/{id}/delete",
                "/app-api/listings/clone/preview", "/app-api/bulk-fix", "/app-api/bulk-fix/impact", "/app-api/bulk-fix/selection", "/app-api/bulk-fix/preview", "/app-api/bulk-fix/preview/{token}",
                "/app-api/bulk-fix/preview/{token}/cancel", "/app-api/bulk-fix/preview/{token}/select", "/app-api/bulk-fix/preview/{token}/apply",
                "/app-api/bulk-fix/runs", "/app-api/bulk-fix/runs/{id}", "/app-api/bulk-fix/runs/{id}/undo",
                "/app-api/listings/{id}/images", "/app-api/listings/{id}/images/{assetId}/file", "/app-api/listings/{id}/images/{assetId}/delete", "/app-api/trademark", "/app-api/trademark/export", "/app-api/trademark/report",
                        "/app-api/trademark/email", "/app-api/check/keywords", "/app-api/check/keywords/columns", "/app-api/check/keywords/{id}/sheet", "/app-api/check/keywords/{id}/report",
                        "/app-api/check/listings", "/app-api/check/listings/sample", "/app-api/check/listings/scan",
                        "/app-api/check/listings/mapping", "/app-api/check/listings/preview-fix", "/app-api/check/listings/apply-fix",
                        "/app-api/check/listings/fix-all-certain", "/app-api/check/listings/export",
                        "/app-api/check/listings/{id}/report", "/app-api/check/history", "/app-api/check/reaudit", "/app-api/check/reaudit/run", "/app-api/check/history/{pack}/{id}", "/app-api/false-positives", "/app-api/search", "/app-api/import",
                        "/app-api/import/files", "/app-api/import/files/{stage}", "/app-api/import/sheet", "/app-api/import/mapping",
                        "/app-api/import/preview", "/app-api/import/commit", "/app-api/import/template", "/app-api/export",
                        "/app-api/export/preview", "/app-api/export/file", "/app-api/export/paste", "/app-api/export/sets/preview",
                        "/app-api/export/sets/file", "/app-api/export/sets/paste", "/app-api/export/changes",
                        "/app-api/export/changes/{member}", "/app-api/export/posted", "/app-api/export/templates/{id}/file",
                        "/app-api/review", "/app-api/review/approve", "/app-api/review/{id}", "/app-api/review/{id}/panel", "/app-api/review/{id}/withdraw", "/app-api/review/{id}/resend", "/app-api/review/{id}/approve",
                        "/app-api/review/{id}/changes", "/app-api/review/{id}/comments", "/app-api/review/{id}/comments/{comment}",
                        "/app-api/review/{id}/sentences", "/app-api/review/notices", "/app-api/review/notices/read",
                        "/app-api/review/notices/preference", "/app-api/overview", "/app-api/overview/report", "/app-api/overview/report/verdicts", "/app-api/overview/report.csv",
                        "/app-api/settings/projects", "/app-api/settings/projects/{id}", "/app-api/settings/members", "/app-api/settings/brands", "/app-api/settings/nice-classes", "/app-api/settings/sku-patterns", "/app-api/settings/rules", "/app-api/settings/accounts", "/app-api/settings/requirements", "/app-api/settings/templates/{id}/file", "/app-api/settings/audit", "/app-api/settings/watchlist", "/app-api/settings/watchlist/export.csv", "/app-api/settings/keys",
                        "/app-api/settings/{page}/{action}");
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
