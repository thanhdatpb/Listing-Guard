package com.thanhdatpb.listingguard.api.app.web;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where an address of the old Console goes in the app (ADR-083, step 8). The Console is gone: a bookmark, a mail sent before or a link in a note still
 * lands on the page that does the same, and a page that has no screen of its own (the start page, the readiness pages, the workbench, the feedback pages,
 * the policy changes, the style guide, the pilot report) lands on the home of the app. First row that matches wins; the last row takes the rest. Pure text,
 * so that every row is tested with a path of its own.
 */
public final class LegacyRedirects {

    private static final String ID = "([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})";

    /** One row: a name, the pattern of the path (after {@code /console}) and the app path; {@code $1} is the id the pattern holds; {@code query} keeps the query string. */
    public record Row(String name, Pattern pattern, String target, boolean query) {
    }

    /** The row that matched and the address to send the browser to. */
    public record Moved(Row row, String location) {
    }

    private static final List<Row> ROWS = List.of(
            row("home", "/?", "/app", false),
            row("set-export", "/workspace/families/export/?", "/app/export/sets", false),
            row("set-new", "/workspace/(families/new|new)/?", "/app/listings/new", false),
            row("set-history", "/workspace/families/" + ID + "/history(/.*)?", "/app/listings/$1/history", false),
            row("set-customize", "/workspace/families/" + ID + "/customize/?", "/app/listings/$1/customize", false),
            row("set-add-children", "/workspace/families/" + ID + "/add-children/?", "/app/listings/$1/add-children", false),
            row("set-changes", "/workspace/families/" + ID + "/(changes|diff|export|done|download)(/.*)?", "/app/export/changes", false),
            row("set", "/workspace/families/" + ID + "(/.*)?", "/app/listings/$1", false),
            row("listing-new", "/workspace/listings/new/?", "/app/listings/new", false),
            row("listing-pictures", "/workspace/listings/" + ID + "/(assets|picture)(/.*)?", "/app/listings/$1/images", false),
            row("listing-history", "/workspace/listings/" + ID + "/history(/.*)?", "/app/listings/$1/history", false),
            row("listing", "/workspace/listings/" + ID + "(/.*)?", "/app/listings/$1", false),
            row("import", "/workspace/import(/.*)?", "/app/import", false),
            row("changes", "/workspace/changes(/.*)?", "/app/export/changes", false),
            row("export", "/workspace/export(/.*)?", "/app/export", false),
            row("review-set", "/workspace/review/" + ID + "/?", "/app/review/$1", false),
            row("review", "/(workspace/review|review-queue)(/.*)?", "/app/review", false),
            row("bulk-fix-runs", "/workspace/queue/bulk/runs(/.*)?", "/app/listings/bulk-fix/runs", false),
            row("bulk-fix", "/workspace/queue/bulk(/.*)?", "/app/listings/bulk-fix", false),
            row("queue", "/workspace/queue(/.*)?", "/app/listings?tab=ATTENTION", false),
            row("overview-report", "/(workspace/dashboard/report|report)(/.*)?", "/app/overview/report", false),
            row("overview", "/(workspace/dashboard(/.*)?|stats(\\.csv)?)", "/app/overview", false),
            row("audit", "/workspace/audit(/.*)?", "/app/projects/audit", false),
            row("accounts", "/workspace/accounts(/.*)?", "/app/projects/accounts", false),
            row("requirements", "/workspace/templates/" + ID + "/requirements(/.*)?", "/app/projects/requirements", false),
            row("search", "/workspace/search(/.*)?", "/app/listings", false),
            row("list", "/workspace/?", "/app/listings", true),
            row("project-members", "/(projects/" + ID + "/members|project-members)(/.*)?", "/app/projects/members", false),
            row("project-brands", "/project-brands(/.*)?", "/app/projects/brands", false),
            row("project-nice-classes", "/projects/" + ID + "/nice-classes(/.*)?", "/app/projects/nice-classes", false),
            row("project-sku-patterns", "/projects/" + ID + "/sku-patterns(/.*)?", "/app/projects/sku-patterns", false),
            row("project-rules", "/rule-profile(/.*)?", "/app/projects/rules", false),
            row("projects", "/projects(/.*)?", "/app/projects", true),
            row("watchlist", "/watchlist(/.*)?", "/app/projects/watchlist", false),
            row("keys", "/api-keys(/.*)?", "/app/projects/keys", false),
            row("check-keywords", "/phrase-screening(/.*)?", "/app/check/keywords", false),
            row("check-history", "/history(/.*)?", "/app/check/history", false),
            row("check-reaudit", "/reaudit(/.*)?", "/app/check/reaudit", false),
            row("check", "/(check|bulk|explain)(/.*)?", "/app/check", false),
            row("rest", "(/.*)?", "/app", false));

    /** The files the sign-in pages still read from {@code /console}: they are served, not moved. */
    private static final Pattern STATIC = Pattern.compile("/(css|js|vendor)/.*|/[^/]+\\.(css|js|map|svg|png|ico|woff2?)");

    private LegacyRedirects() {
    }

    private static Row row(String name, String pattern, String target, boolean query) {
        return new Row(name, Pattern.compile(pattern), target, query);
    }

    public static List<Row> rows() {
        return ROWS;
    }

    /** The row for a path under {@code /console} (the path as asked, without the context path) and where it sends the browser; empty for a path that is not the Console's. */
    public static Optional<Moved> of(String path, String queryString) {
        if (path == null || !(path.equals("/console") || path.startsWith("/console/"))) {
            return Optional.empty();
        }
        String rest = path.substring("/console".length());
        if (STATIC.matcher(rest).matches()) {
            return Optional.empty();
        }
        for (Row row : ROWS) {
            Matcher matcher = row.pattern().matcher(rest);
            if (matcher.matches()) {
                String location = row.target();
                if (location.contains("$1")) {
                    location = location.replace("$1", matcher.group(1).toLowerCase(java.util.Locale.ROOT));
                }
                if (row.query() && queryString != null && !queryString.isBlank()) {
                    location += (location.contains("?") ? "&" : "?") + queryString;
                }
                return Optional.of(new Moved(row, location));
            }
        }
        return Optional.empty();
    }
}
