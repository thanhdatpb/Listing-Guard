package com.thanhdatpb.listingguard.api.app.listings;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** JSON view models of "Kiểm nhanh · Rà định kỳ" (ADR-035): the form with the recent runs and the result of a run. Every text is ready to print. */
public final class ReauditView {

    private ReauditView() {
    }

    @Schema(name = "ReauditOption")
    public record Option(String code, String label) {
    }

    @Schema(name = "ReauditRunLine")
    public record RunLine(String when, String marketplace, String account, String catalog, int rows, int findings, int fresh) {
    }

    @Schema(name = "ReauditStale")
    public record Stale(String marketplace, String account, String when, String catalog) {
    }

    /** The catalog changed since a scope was last audited; {@code more} is how many scopes are left out of {@code stale}. */
    @Schema(name = "ReauditNotice")
    public record Notice(String catalogVersion, List<Stale> stale, int more) {
        public Notice {
            stale = List.copyOf(stale);
        }
    }

    @Schema(name = "ReauditForm")
    public record Form(List<Option> marketplaces, String marketplace, String account, List<String> labels, List<RunLine> recent, Notice notice,
                       int maxRows, long maxBytes) {
        public Form {
            marketplaces = List.copyOf(marketplaces);
            labels = List.copyOf(labels);
            recent = List.copyOf(recent);
        }
    }

    @Schema(name = "ReauditRisk")
    public record Risk(int line, String sku, String pack, String ruleId, String source, String field, String mark, String level, String levelLabel,
                       String message, String suggestion, boolean fresh) {
    }

    @Schema(name = "ReauditListing")
    public record Listing(String sku, int position) {
    }

    @Schema(name = "ReauditChanges")
    public record Changes(List<Listing> edited, List<Listing> added, List<Listing> dropped, int unchanged, int unreadable) {
        public Changes {
            edited = List.copyOf(edited);
            added = List.copyOf(added);
            dropped = List.copyOf(dropped);
        }
    }

    @Schema(name = "ReauditSkipped")
    public record Skipped(int line, String sku, String reason) {
    }

    @Schema(name = "ReauditResult")
    public record Result(String runId, String marketplace, String account, String adapter, String when, String catalogVersion, Long watchlistRevision,
                         String previousWhen, String previousCatalogVersion, boolean catalogVersionMissing, int rowsTotal, int rowsChecked,
                         List<Risk> newRisks, List<Risk> knownRisks, List<Risk> weakMatches, Changes changes, List<Skipped> skipped, List<String> notes,
                         String disclaimer, String csvHref) {
        public Result {
            newRisks = List.copyOf(newRisks);
            knownRisks = List.copyOf(knownRisks);
            weakMatches = List.copyOf(weakMatches);
            skipped = List.copyOf(skipped);
            notes = List.copyOf(notes);
        }
    }

    /** The answer of a run: {@code result} when it was done, else {@code problem}, the reason in the language of the viewer; nothing was checked, charged or stored. */
    @Schema(name = "ReauditRun")
    public record Run(String problem, Result result) {
    }
}
