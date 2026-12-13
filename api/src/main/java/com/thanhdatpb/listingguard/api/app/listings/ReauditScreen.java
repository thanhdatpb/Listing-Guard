package com.thanhdatpb.listingguard.api.app.listings;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ReauditView.Form;
import com.thanhdatpb.listingguard.api.app.listings.ReauditView.Notice;
import com.thanhdatpb.listingguard.api.app.listings.ReauditView.Option;
import com.thanhdatpb.listingguard.api.app.listings.ReauditView.Result;
import com.thanhdatpb.listingguard.api.app.listings.ReauditView.Risk;
import com.thanhdatpb.listingguard.api.app.listings.ReauditView.Run;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.bulk.BulkProperties;
import com.thanhdatpb.listingguard.api.console.bulk.ConsoleBulkController;
import com.thanhdatpb.listingguard.api.console.editor.EditorMarketplace;
import com.thanhdatpb.listingguard.api.console.reaudit.ReauditResult;
import com.thanhdatpb.listingguard.api.console.reaudit.ReauditService;
import com.thanhdatpb.listingguard.api.console.reaudit.ReauditStore;
import com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException;
import com.thanhdatpb.listingguard.api.plan.QuotaExceededException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.input.BuiltinAdapterCatalog;
import com.thanhdatpb.listingguard.input.ConfiguredCsvAdapter;
import com.thanhdatpb.listingguard.input.ListingInputAdapter;
import com.thanhdatpb.listingguard.input.StandardListingAdapter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Rà định kỳ" of the app (ADR-035): the same one-step run of the Console, which reads the file of the listings on sale with the input adapter that
 * recognizes its header, checks every row with {@link ReauditService} and says which risks are new since the last run of the scope. The file is read once and
 * not stored. A request the run cannot use comes back as {@code problem} with nothing checked, charged or stored.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION)
public class ReauditScreen {

    static final int MAX_ACCOUNT_CHARS = 80;
    private static final int RECENT = 10;
    private static final int LABELS = 30;

    private final ReauditService service;
    private final ReauditStore store;
    private final BulkProperties limits;
    private final ObjectMapper mapper;
    private final ConsoleMessages messages;

    public ReauditScreen(ReauditService service, ReauditStore store, BulkProperties limits, ObjectMapper mapper, ConsoleMessages messages) {
        this.service = service;
        this.store = store;
        this.limits = limits;
        this.mapper = mapper;
        this.messages = messages;
    }

    private static final class Refusal extends RuntimeException {
        Refusal(String message) {
            super(message);
        }
    }

    public Form form(Viewer viewer, String marketplaceCode, String account) {
        allow(viewer);
        EditorMarketplace marketplace = marketplace(marketplaceCode);
        var notice = service.notice(viewer.clientId()).map(found -> new Notice(found.catalogVersion(), found.stale().stream()
                .map(item -> new ReauditView.Stale(item.marketplace(), item.account(), ConsoleDates.dateTime(messages, item.startedAt()), item.catalogVersion()))
                .toList(), found.more())).orElse(null);
        return new Form(java.util.Arrays.stream(EditorMarketplace.values()).map(item -> new Option(item.code(), item.label())).toList(), marketplace.code(),
                clean(account), store.accountLabels(viewer.clientId(), LABELS), store.recent(viewer.clientId(), RECENT).stream().map(run -> new ReauditView.RunLine(
                        ConsoleDates.dateTime(messages, run.startedAt()), EditorMarketplace.parse(run.marketplace()).map(EditorMarketplace::label).orElse(run.marketplace()),
                        run.account(), run.catalogVersion(), run.rowsTotal(), run.findings(), run.findingsNew())).toList(),
                notice, limits.maxRows(), limits.maxBytes().toBytes());
    }

    public Run run(Viewer viewer, String marketplaceCode, String accountLabel, String filename, long size, byte[] bytes) {
        allow(viewer);
        EditorMarketplace marketplace = marketplace(marketplaceCode);
        String account = clean(accountLabel);
        try {
            if (account.codePointCount(0, account.length()) > MAX_ACCOUNT_CHARS) {
                throw new Refusal(messages.get("reaudit.error.account.long", MAX_ACCOUNT_CHARS));
            }
            checkFile(filename, size, bytes);
            String text = decode(bytes);
            ConfiguredCsvAdapter adapter = ConsoleBulkController.adapterFor(text).orElseThrow(() -> new Refusal(messages.get("reaudit.error.noadapter", adapterIds())));
            if (!adapter.marketplace().equals(marketplace.code())) {
                throw new Refusal(messages.get("bulk.error.adapter.marketplace", adapter.id(), adapter.marketplace(), marketplace.label()));
            }
            ReauditResult result = service.run(viewer.clientId(), viewer.accountId(), marketplace, adapter.id(), account, read(adapter, marketplace, bytes));
            return new Run(null, view(result, marketplace));
        } catch (Refusal e) {
            return new Run(e.getMessage(), null);
        } catch (PlanNotAllowedException e) {
            return new Run(messages.get("bulk.error.plan", e.plan(), service.packName(e.pack())), null);
        } catch (QuotaExceededException e) {
            return new Run(messages.get("bulk.error.quota", service.quota(e)), null);
        }
    }

    private Result view(ReauditResult result, EditorMarketplace marketplace) {
        var changes = result.changes() == null ? null : new ReauditView.Changes(listings(result.changes().edited()), listings(result.changes().added()),
                listings(result.changes().dropped()), result.changes().unchanged(), result.changes().unreadable());
        return new Result(result.runId().toString(), marketplace.label(), result.account(), result.adapter(), ConsoleDates.dateTime(messages, result.startedAt()),
                result.catalogVersion(), result.watchlistRevision(), result.previousAt() == null ? null : ConsoleDates.dateTime(messages, result.previousAt()),
                result.previousCatalogVersion(), result.catalogVersionMissing(), result.rowsTotal(), result.rowsChecked(), risks(result.newRisks()),
                risks(result.knownRisks()), risks(result.weakMatches()), changes, result.skipped().stream()
                .map(item -> new ReauditView.Skipped(item.line(), item.sku(), item.reason())).toList(), result.notes(), result.disclaimer(), result.csvHref());
    }

    private static List<ReauditView.Listing> listings(List<com.thanhdatpb.listingguard.api.console.reaudit.ReauditComparison.Listing> items) {
        return items.stream().map(item -> new ReauditView.Listing(item.sku(), item.position())).toList();
    }

    private static List<Risk> risks(List<ReauditResult.Risk> items) {
        return items.stream().map(risk -> new Risk(risk.line(), risk.sku(), risk.pack(), risk.ruleId(), risk.source(), risk.field(), risk.mark(), risk.level(),
                risk.levelLabel(), risk.message(), risk.suggestion(), risk.isNew())).toList();
    }

    private void checkFile(String name, long size, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new Refusal(messages.get("bulk.error.nofile"));
        }
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (!(lower.endsWith(".csv") || lower.endsWith(".tsv") || lower.endsWith(".txt"))) {
            throw new Refusal(messages.get("bulk.error.extension"));
        }
        if (size > limits.maxBytes().toBytes()) {
            throw new Refusal(messages.get("bulk.error.toolarge", messages.get("bulk.error.what.file"), bytesText(limits.maxBytes().toBytes())));
        }
    }

    private String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new Refusal(messages.get("bulk.error.notutf8"));
        }
    }

    private List<ReauditService.Input> read(ConfiguredCsvAdapter adapter, EditorMarketplace marketplace, byte[] bytes) {
        List<ReauditService.Input> inputs = new ArrayList<>();
        try (ListingInputAdapter.ListingReader reader = adapter.open(new ByteArrayInputStream(bytes),
                new ListingInputAdapter.Limits(limits.maxBytes().toBytes(), limits.maxRows()))) {
            ListingInputAdapter.ListingRecord record;
            while ((record = reader.next()) != null) {
                int line = (int) record.line();
                if (!record.errors().isEmpty()) {
                    inputs.add(ReauditService.Input.unreadable(line, record.id(), messages.get("bulk.row.problem", fieldErrors(record.errors()))));
                    continue;
                }
                JsonNode tree = mapper.valueToTree(record.listing());
                ObjectNode listing = StandardListingAdapter.toStandardInput(marketplace.code(), (ObjectNode) tree);
                inputs.add(ReauditService.Input.of(line, record.id(), listing));
            }
        } catch (IOException | RuntimeException e) {
            throw new Refusal(adapterFailure(e));
        }
        if (inputs.isEmpty()) {
            throw new Refusal(messages.get("bulk.error.headeronly"));
        }
        return inputs;
    }

    private String fieldErrors(List<ListingInputAdapter.FieldError> errors) {
        List<String> texts = new ArrayList<>();
        for (ListingInputAdapter.FieldError error : errors) {
            texts.add(switch (error.code()) {
                case "invalid-number" -> messages.get("bulk.field.invalidnumber", error.field());
                case "missing-column" -> messages.get("bulk.field.missingcolumn", error.field());
                default -> messages.get("bulk.field.other", error.field(), error.code());
            });
        }
        return String.join("; ", texts);
    }

    private String adapterFailure(Exception e) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (message.contains("row limit")) {
            return messages.get("bulk.error.adapter.rows", limits.maxRows());
        }
        if (message.contains("byte limit")) {
            return messages.get("bulk.error.adapter.bytes", bytesText(limits.maxBytes().toBytes()));
        }
        return messages.get("bulk.error.adapter.csv");
    }

    private static String adapterIds() {
        return String.join(", ", BuiltinAdapterCatalog.adapters().stream().filter(adapter -> adapter instanceof ConfiguredCsvAdapter).map(ListingInputAdapter::id).toList());
    }

    /** The label the seller typed, with every run of blanks and control characters as one space and nothing at either end. */
    private static String clean(String label) {
        return label == null ? "" : label.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
    }

    private static String bytesText(long bytes) {
        if (bytes >= 1024 * 1024 && bytes % (1024 * 1024) == 0) {
            return (bytes / (1024 * 1024)) + " MB";
        }
        return Math.max(1, bytes / 1024) + " KB";
    }

    private static EditorMarketplace marketplace(String code) {
        return EditorMarketplace.parse(code).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown marketplace."));
    }

    private static void allow(Viewer viewer) {
        if (!(viewer.admin() || viewer.owner() || viewer.has(ProjectRole.SELLER) || viewer.has(ProjectRole.LEAD))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
