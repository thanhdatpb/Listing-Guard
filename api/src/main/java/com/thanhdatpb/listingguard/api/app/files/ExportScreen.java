package com.thanhdatpb.listingguard.api.app.files;

import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleMode;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewConsole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExportLog;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * The export of a seller account as view models (ADR-059): the filter, what would be exported, then the file or the text. The gate, the files
 * and the marking are {@link WorkspaceExports}; this class holds what was in the Console's export controller. An empty answer means the account
 * is not one the person may see.
 */
@Service
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class ExportScreen {

    /** The file to download. */
    public record File(String name, String contentType, byte[] bytes) {
    }

    private static final int LOG_ROWS = 10;

    private final WorkspaceAccess access;
    private final WorkspaceExports exports;
    private final WorkspaceExportLog exportLog;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final ConsoleMode consoleMode;
    private final ObjectProvider<ReviewConsole> review;
    private final Environment environment;

    ExportScreen(WorkspaceAccess access, WorkspaceExports exports, WorkspaceExportLog exportLog, ConsoleAccountRoles roles,
                 ConsoleMessages messages, ConsoleMode consoleMode, ObjectProvider<ReviewConsole> review,
                 Environment environment) {
        this.access = access;
        this.exports = exports;
        this.exportLog = exportLog;
        this.roles = roles;
        this.messages = messages;
        this.consoleMode = consoleMode;
        this.review = review;
        this.environment = environment;
    }

    /** The flag of the screen: with it off the page is the one of the console, and so is the answer here. */
    public boolean enabled() {
        return AppWebRoutes.EXPORT.enabled(environment);
    }

    public Optional<ExportViews.Form> form(Actor actor, UUID accountId, String status) {
        SellerAccount selected = null;
        if (accountId != null) {
            selected = access.account(actor, accountId).orElse(null);
            if (selected == null) {
                return Optional.empty();
            }
        }
        ReviewConsole reviews = review.getIfAvailable();
        // ADR-068: a link from a listing names its status; anything else is the default of the account
        UUID reviewed = selected == null ? null : selected.id();
        String chosen = WorkspaceTypes.parse(ListingStatus.class, status).map(Enum::name).orElseGet(() ->
                reviewed != null && reviews != null && reviews.required(actor, reviewed)
                        ? ListingStatus.APPROVED.name() : ListingStatus.READY_TO_EXPORT.name());
        var accounts = access.accounts(actor).stream().filter(a -> a.marketplace() == Marketplace.AMAZON && a.enabled())
                .map(a -> option(a.id().toString(), a.name() + " (" + messages.get("workspace.format." + lower(a.exportFormat())) + ")"))
                .toList();
        var statuses = (reviews == null ? ListingStatus.classic() : reviews.statusChoices(actor)).stream()
                .map(s -> option(s.name(), messages.get("workspace.status." + lower(s)))).toList();
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<ExportViews.Option> owners = new ArrayList<>();
        owners.add(option("", messages.get("workspace.filter.owner.any")));
        owners.add(option("none", messages.get("workspace.owner.none")));
        emails.forEach((id, email) -> owners.add(option(id.toString(), email)));
        return Optional.of(new ExportViews.Form(accounts, selected == null ? null : selected.id().toString(), statuses, chosen, owners,
                exports.maxListings(), consoleMode.workspace(), selected == null ? List.of() : log(actor, selected, emails)));
    }

    private List<ExportViews.LogRow> log(Actor actor, SellerAccount account, Map<UUID, String> emails) {
        return exportLog.recent(actor.clientId(), account.id(), LOG_ROWS).stream()
                .map(e -> new ExportViews.LogRow(ConsoleDates.dateTime(messages, e.exportedAt()),
                        messages.get("workspace.export.format." + lower(e.format())),
                        (e.templateVersion() == null ? "" : "v" + e.templateVersion() + " ") + kindLabel(e.templateKind()), e.listings(),
                        e.blocked(), e.exportedBy() == null ? "" : emails.getOrDefault(e.exportedBy(), "")))
                .toList();
    }

    public Optional<ExportViews.Plan> plan(Actor actor, ExportViews.Choice choice) {
        return request(actor, choice, medium(choice), null).map(request -> view(request, exports.preview(actor, request)));
    }

    private ExportViews.Plan view(WorkspaceExports.Request request, WorkspaceExports.Preview preview) {
        List<ExportViews.Group> groups = new ArrayList<>();
        List<ExportViews.Warning> warnings = new ArrayList<>();
        List<ExportViews.Option> versions = new ArrayList<>();
        for (WorkspaceExports.Group group : preview.groups()) {
            String version = "v" + group.template().version();
            versions.add(option(group.template().id().toString(),
                    version + " (" + messages.get("workspace.export.group.listings", group.listings()) + ")"));
            var validation = group.validation();
            String values = messages.get("workspace.export.values." + validation.state().toLowerCase(Locale.ROOT));
            if (validation.listRules() > 0 || validation.unresolved() > 0 || validation.extensionRules() > 0) {
                values += " " + messages.get("workspace.export.values.rules", validation.listRules(), validation.unresolved(),
                        validation.extensionRules());
            }
            groups.add(new ExportViews.Group(version + " " + kindLabel(group.template().kind()), group.template().sourceFormat(),
                    group.listings(), group.held(), group.untrademarked(), values));
            validation.warnings().forEach(w -> warnings.add(new ExportViews.Warning(version, w.header(), w.listings(),
                    String.join(", ", w.values()))));
        }
        if (versions.size() > 1) {
            versions.add(0, option("", messages.get("workspace.export.version.all")));
        } else {
            versions.clear();
        }
        var held = preview.held().stream().map(h -> new ExportViews.Held(h.id(), h.sku(), h.title(),
                messages.get("workspace.status." + lower(h.status())), messages.get("workspace.export.held." + h.why()),
                h.blocks().stream().map(b -> messages.get("workspace.block." + lower(b))).toList())).toList();
        List<String> notices = new ArrayList<>();
        if (!preview.auditActive()) {
            notices.add(messages.get("workspace.status.audit.off"));
        }
        if (!preview.gateActive()) {
            notices.add(messages.get("workspace.status.gate.off"));
        }
        List<String> mediumNotes = new ArrayList<>();
        if (preview.excelProblem() != null) {
            mediumNotes.add(messages.get("workspace.export.excel.nofile"));
        }
        if (preview.mediumFellBack()) {
            mediumNotes.add(messages.get("workspace.export.fellback",
                    messages.get("workspace.format." + lower(preview.account().exportFormat()))));
        }
        var media = List.of(
                new ExportViews.Option(WorkspaceExports.Medium.EXCEL.name(), messages.get("workspace.export.medium.excel"),
                        "nofile".equals(preview.excelProblem())),
                option(WorkspaceExports.Medium.TXT.name(), messages.get("workspace.export.medium.txt")),
                option(WorkspaceExports.Medium.CLIPBOARD.name(), messages.get("workspace.export.medium.clipboard")));
        var encodings = Arrays.stream(TextEncoding.values())
                .map(e -> option(e.code(), messages.get("workspace.export.encoding." + lower(e)))).toList();
        var kinds = List.of(option(WorkspaceExports.Kind.BULK.name(), kindLabel(TemplateKind.AMAZON_BULK)),
                option(WorkspaceExports.Kind.CUSTOM.name(), kindLabel(TemplateKind.AMAZON_CUSTOM)));
        return new ExportViews.Plan(request.accountId(), preview.exportable(), preview.canExport(), notices,
                preview.problems().stream().map(p -> messages.get("workspace.export.problem." + p)).toList(), counts(preview, request),
                groups, warnings, held, request.kind().name(), kinds, preview.medium().name(), media, mediumNotes, versions,
                request.templateId() == null ? "" : request.templateId().toString(), preview.encoding().code(), encodings,
                preview.withHeader(), preview.checkValues(), preview.escapeFormulas());
    }

    private List<ExportViews.Count> counts(WorkspaceExports.Preview preview, WorkspaceExports.Request request) {
        List<ExportViews.Count> counts = new ArrayList<>();
        counts.add(count("workspace.export.n.going", preview.exportable()));
        counts.add(count("workspace.export.n.held", preview.held().size()));
        counts.add(count("workspace.export.n.untrademarked", preview.untrademarked()));
        counts.add(count("workspace.export.n.uncatalogued", preview.uncatalogued()));
        counts.add(count("workspace.export.n.opened", preview.opened()));
        counts.add(count("workspace.export.n.orphans", preview.orphanChildren()));
        counts.add(count("workspace.export.n.version", preview.otherVersion()));
        counts.add(count("workspace.export.n.outside", preview.outside()));
        if (request.kind() == WorkspaceExports.Kind.CUSTOM) {
            counts.add(count("workspace.export.n.nocustom", preview.missingCustom()));
        }
        counts.add(count("workspace.export.n.warnings", preview.warnings()));
        if (preview.medium() == WorkspaceExports.Medium.TXT) {
            counts.add(count("workspace.export.n.replaced", preview.replacedCells()));
        }
        return counts;
    }

    private ExportViews.Count count(String key, int value) {
        return new ExportViews.Count(messages.get(key), value);
    }

    /** Makes the file and marks the listings. The medium must be a file: a text to paste would be lost in a download. */
    public Optional<File> file(Actor actor, ExportViews.Choice choice) {
        WorkspaceExports.Medium medium = medium(choice);
        if (medium != WorkspaceExports.Medium.EXCEL && medium != WorkspaceExports.Medium.TXT) {
            throw new WorkspaceException("params.invalid");
        }
        return request(actor, choice, medium, confirm(choice)).map(request -> {
            WorkspaceExports.Result result = exports.export(actor, request);
            return new File(result.downloadName(), result.contentType(), result.bytes());
        });
    }

    /** Makes the text to paste and marks the listings. */
    public Optional<ExportViews.Paste> paste(Actor actor, ExportViews.Choice choice) {
        return request(actor, choice, WorkspaceExports.Medium.CLIPBOARD, confirm(choice)).map(request -> {
            WorkspaceExports.Result result = exports.export(actor, request);
            List<String> notes = new ArrayList<>();
            notes.add(messages.get("workspace.export.n.going") + ": " + result.exported());
            notes.add(messages.get("workspace.export.n.held") + ": " + result.held());
            notes.add(messages.get("workspace.export.n.untrademarked") + ": " + result.untrademarked());
            notes.add(messages.get("workspace.export.n.uncatalogued") + ": " + result.uncatalogued());
            if (request.kind() == WorkspaceExports.Kind.BULK) {
                notes.add(messages.get("workspace.export.paste.marked"));
            }
            if (request.escapeFormulas()) {
                notes.add(messages.get("workspace.export.paste.escaped"));
            }
            notes.add(messages.get("workspace.export.paste.hint"));
            return new ExportViews.Paste(result.clipboard(), notes);
        });
    }

    /** The words of a refusal of an export. */
    public String refusal(String code) {
        if (code.startsWith("export.sheet.")) {
            try {
                var reason = SheetRejected.Reason.valueOf(code.substring("export.sheet.".length()).toUpperCase(Locale.ROOT));
                return messages.get("workspace.sheet." + lower(reason));
            } catch (IllegalArgumentException unknown) {
                return messages.get("workspace.error.export.blocked");
            }
        }
        return messages.get("workspace.error." + code);
    }

    private static Integer confirm(ExportViews.Choice choice) {
        // a missing count never matches: the export stops and the confirmation is shown again
        return choice.confirm() == null ? -1 : choice.confirm();
    }

    private static WorkspaceExports.Medium medium(ExportViews.Choice choice) {
        return WorkspaceTypes.parse(WorkspaceExports.Medium.class, choice.medium()).orElse(null);
    }

    private Optional<WorkspaceExports.Request> request(Actor actor, ExportViews.Choice choice, WorkspaceExports.Medium medium,
                                                       Integer confirm) {
        List<UUID> ids = new ArrayList<>(choice.listings() == null ? List.of()
                : choice.listings().stream().filter(Objects::nonNull).distinct().toList());
        UUID accountId = choice.account();
        if (accountId == null && !ids.isEmpty()) {
            // a selection of the list: its account is the account of its listings, and a selection of several is refused
            List<UUID> accountsOf = access.listings(actor, ids).values().stream().map(Listing::accountId).distinct().toList();
            if (accountsOf.size() > 1) {
                throw new WorkspaceException("export.accounts");
            }
            accountId = accountsOf.isEmpty() ? null : accountsOf.get(0);
        }
        if (accountId == null || access.account(actor, accountId).isEmpty()) {
            return Optional.empty();
        }
        if (ids.isEmpty()) {
            ListingStatus wanted = WorkspaceTypes.parse(ListingStatus.class,
                    choice.status() == null ? ListingStatus.READY_TO_EXPORT.name() : choice.status()).orElse(null);
            String owner = choice.owner() == null ? "" : choice.owner();
            ids.addAll(exports.idsOf(actor, accountId, new ListingFilter(null, null, wanted, uuid(owner), "none".equals(owner),
                    choice.query() == null ? "" : choice.query())));
        }
        var kind = "CUSTOM".equalsIgnoreCase(choice.kind()) ? WorkspaceExports.Kind.CUSTOM : WorkspaceExports.Kind.BULK;
        // cells that start with = + - @ get a single quote in the text for a spreadsheet, on by default in the workspace console (ADR-064 §5)
        boolean escape = choice.escape() == null ? consoleMode.workspace() : choice.escape();
        return Optional.of(new WorkspaceExports.Request(accountId, kind, medium, TextEncoding.parse(choice.encoding()).orElse(null),
                choice.templateId(), ids, Boolean.TRUE.equals(choice.checkValues()), Boolean.TRUE.equals(choice.withHeader()), confirm,
                escape));
    }

    private static UUID uuid(String text) {
        try {
            return text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String kindLabel(TemplateKind kind) {
        return messages.get("workspace.kind." + lower(kind));
    }

    private static ExportViews.Option option(String code, String label) {
        return new ExportViews.Option(code, label, false);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
