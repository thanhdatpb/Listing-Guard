package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.CheckHistoryView.Filters;
import com.thanhdatpb.listingguard.api.app.listings.CheckHistoryView.Finding;
import com.thanhdatpb.listingguard.api.app.listings.CheckHistoryView.Page;
import com.thanhdatpb.listingguard.api.app.listings.CheckHistoryView.Result;
import com.thanhdatpb.listingguard.api.app.listings.CheckHistoryView.Row;
import com.thanhdatpb.listingguard.api.check.CheckResult;
import com.thanhdatpb.listingguard.api.check.CheckService;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.TrademarkSentences;
import com.thanhdatpb.listingguard.api.history.CheckHistoryService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.variation.VariationCheckResult;
import com.thanhdatpb.listingguard.api.variation.VariationCheckService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Kiểm nhanh · Lịch sử": the stored checks of the client (ADR-033) and the findings of one, for the people who check (admin, owner, seller, lead). What the
 * Console history page decides (periods counted back from today in UTC, the filters, 25 rows a page) is decided here the same way; the answer is JSON.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION)
public class CheckHistoryScreen {

    private static final List<String> PERIODS = List.of("all", "7", "30", "90");

    private final CheckHistoryService history;
    private final CheckService checks;
    private final TrademarkCheckService trademarks;
    private final VariationCheckService variations;
    private final ConsoleMessages messages;
    private final Clock clock;
    private final TrademarkSentences sentences;

    public CheckHistoryScreen(CheckHistoryService history, CheckService checks, TrademarkCheckService trademarks, VariationCheckService variations,
                              ConsoleMessages messages, Clock clock, TrademarkSentences sentences) {
        this.sentences = sentences;
        this.history = history;
        this.checks = checks;
        this.trademarks = trademarks;
        this.variations = variations;
        this.messages = messages;
        this.clock = clock;
    }

    public Page page(Viewer viewer, String period, String status, String marketplace, String checker, String sku, int page) {
        allow(viewer);
        String shown = period != null && PERIODS.contains(period.strip()) ? period.strip() : "all";
        LocalDate start = "all".equals(shown) ? null : LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(Long.parseLong(shown));
        String state = status == null ? "" : status.strip().toUpperCase(Locale.ROOT);
        String market = marketplace == null ? "" : marketplace.strip();
        String who = checker == null ? "" : checker.strip();
        String part = sku == null ? "" : sku.strip();
        CheckHistoryService.Page found = history.page(viewer.clientId(), new CheckHistoryService.Query(start, null, state, market, who, part, page));
        List<String> checkers = new ArrayList<>(history.checkers(viewer.clientId()));
        if (!who.isEmpty() && !checkers.contains(who)) {
            checkers.add(who);
        }
        List<Row> rows = found.rows().stream().map(row -> new Row(row.pack(), row.checkId().toString(),
                ConsoleDates.dateTime(messages, row.checkedAt()), row.checker(), row.marketplace(), row.sku() == null ? "" : row.sku(), row.status(),
                row.rowCount(), row.errors(), row.trademarks(), row.feedbackGiven(), row.feedbackTotal())).toList();
        boolean active = !"all".equals(shown) || !state.isEmpty() || !market.isEmpty() || !who.isEmpty() || !part.isEmpty();
        return new Page(rows, found.total(), found.page(), found.pages(), found.first(), found.last(), checkers,
                new Filters(shown, state, market, who, part, active));
    }

    public Result open(Viewer viewer, String pack, UUID id) {
        allow(viewer);
        List<Finding> findings = new ArrayList<>();
        String marketplace;
        String status;
        if ("listing-rules".equals(pack)) {
            CheckResult result = checks.get(viewer.clientId(), id);
            marketplace = result.marketplace();
            status = result.status().name();
            for (var f : result.findings()) {
                findings.add(new Finding(f.ruleId(), f.severity().name().toLowerCase(Locale.ROOT), f.field(), f.message(), f.suggestion(), f.value(), null, null));
            }
        } else if ("trademark-risk".equals(pack)) {
            TrademarkCheckResult result = trademarks.get(viewer.clientId(), id);
            marketplace = result.marketplace();
            status = result.completeness().name();
            for (var f : result.findings()) {
                String message = sentences.fresh(viewer.locale(), f.mark(), TrademarkSentences.codes(f.riskAdjustments()), f.risk()).orElse(f.message());
                findings.add(new Finding(f.ruleId(), f.risk().name().toLowerCase(Locale.ROOT), f.field(), message, f.suggestion(), f.snippet(), f.mark(),
                        f.source().name()));
            }
        } else if ("variation-checks".equals(pack)) {
            VariationCheckResult result = variations.get(viewer.clientId(), id);
            marketplace = result.marketplace();
            status = result.completeness().name();
            for (var f : result.findings()) {
                findings.add(new Finding(f.ruleId(), f.severity().name().toLowerCase(Locale.ROOT), f.field(), f.message(), f.suggestion(), f.value(), null, null));
            }
        } else {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return new Result(pack, id.toString(), marketplace, status, findings);
    }

    private static void allow(Viewer viewer) {
        if (!(viewer.admin() || viewer.owner() || viewer.has(ProjectRole.SELLER) || viewer.has(ProjectRole.LEAD))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
