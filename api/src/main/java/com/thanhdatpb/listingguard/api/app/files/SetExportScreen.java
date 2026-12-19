package com.thanhdatpb.listingguard.api.app.files;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleMode;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewConsole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyDiffs;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Sets in "Xuất file" (ADR-069): the sets that changed since their export, what changed in one, and the export of chosen sets. The rows, the
 * gate and the files are {@link FamilyExports}; this class holds what was in the Console's two controllers. An empty answer means a set or an
 * account the person may not see.
 */
@Service
@VariationsEnabled
public class SetExportScreen {

    private static final int PAGE_SIZE = 25;
    /** How many rows of the sets a preview lists; the file has all of them (a JSON answer stays under 150 KB). */
    private static final int SET_ROWS = 300;

    private final ExportScreen export;
    private final WorkspaceAccess access;
    private final FamilyExports familyExports;
    private final FamilyChanges changes;
    private final FamilyDiffs diffs;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final ConsoleMode consoleMode;
    private final ObjectProvider<ReviewConsole> review;

    SetExportScreen(ExportScreen export, WorkspaceAccess access, FamilyExports familyExports, FamilyChanges changes, FamilyDiffs diffs,
                    ConsoleAccountRoles roles, ConsoleMessages messages, ConsoleMode consoleMode, ObjectProvider<ReviewConsole> review) {
        this.export = export;
        this.access = access;
        this.familyExports = familyExports;
        this.changes = changes;
        this.diffs = diffs;
        this.roles = roles;
        this.messages = messages;
        this.consoleMode = consoleMode;
        this.review = review;
    }

    // ------------------------------------------------------------------ the export of sets

    public Optional<ExportViews.SetPlan> plan(Actor actor, ExportViews.SetChoice choice) {
        List<UUID> ids = members(choice);
        return found(() -> {
            FamilyExports.Options options = options(choice);
            if (WorkspaceTypes.parse(FamilyExports.Scope.class, choice.scope()).isEmpty()) {
                // the first look: what is not exported yet when there is something, else the whole set
                FamilyExports.Options changed = options.with(FamilyExports.Scope.CHANGED);
                FamilyExports.Plan plan = familyExports.plan(actor, ids, changed);
                if (plan.counts().get(FamilyExports.Scope.CHANGED) > 0) {
                    return view(actor, plan, changed);
                }
                options = options.with(FamilyExports.Scope.WHOLE);
            }
            return view(actor, familyExports.plan(actor, ids, options), options);
        });
    }

    /** Makes the file of the sets and marks the rows. The medium must be a file: a text to paste would be lost in a download. */
    public Optional<ExportScreen.File> file(Actor actor, ExportViews.SetChoice choice) {
        FamilyExports.Options options = options(choice);
        if (options.medium() != WorkspaceExports.Medium.EXCEL && options.medium() != WorkspaceExports.Medium.TXT) {
            throw new WorkspaceException("params.invalid");
        }
        List<UUID> ids = members(choice);
        return found(() -> {
            WorkspaceExports.Result result = familyExports.export(actor, ids, options, confirm(choice));
            return new ExportScreen.File(result.downloadName(), result.contentType(), result.bytes());
        });
    }

    /** Makes the text to paste of the sets and marks the rows. */
    public Optional<ExportViews.Paste> paste(Actor actor, ExportViews.SetChoice choice) {
        FamilyExports.Options options = options(choice);
        FamilyExports.Options clipboard = new FamilyExports.Options(options.scope(), options.withParent(), options.withStopped(),
                options.updateValue(), options.deleteValue(), options.kind(), WorkspaceExports.Medium.CLIPBOARD, options.encoding(),
                options.withHeader(), options.escapeFormulas(), options.checkValues(), options.templateId(), options.changedCellsOnly());
        List<UUID> ids = members(choice);
        return found(() -> export.pasted(familyExports.export(actor, ids, clipboard, confirm(choice)), clipboard.kind(),
                clipboard.escapeFormulas()));
    }

    private static <T> Optional<T> found(Supplier<T> work) {
        try {
            return Optional.of(work.get());
        } catch (WorkspaceException e) {
            // a set or an account the person does not see is not there, like any page of it
            if (e.code().endsWith(".unknown")) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private static List<UUID> members(ExportViews.SetChoice choice) {
        List<UUID> ids = choice.members() == null ? List.of() : choice.members().stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            throw new WorkspaceException("params.invalid");
        }
        return ids;
    }

    private static int confirm(ExportViews.SetChoice choice) {
        // a missing count never matches: the export stops and the confirmation is shown again
        return choice.confirm() == null ? -1 : choice.confirm();
    }

    private FamilyExports.Options options(ExportViews.SetChoice choice) {
        return new FamilyExports.Options(WorkspaceTypes.parse(FamilyExports.Scope.class, choice.scope()).orElse(null),
                choice.withParent() == null || choice.withParent(), Boolean.TRUE.equals(choice.withStopped()), choice.updateValue(),
                choice.deleteValue(), "CUSTOM".equalsIgnoreCase(choice.kind()) ? WorkspaceExports.Kind.CUSTOM : WorkspaceExports.Kind.BULK,
                WorkspaceTypes.parse(WorkspaceExports.Medium.class, choice.medium()).orElse(null),
                TextEncoding.parse(choice.encoding()).orElse(null), Boolean.TRUE.equals(choice.withHeader()),
                // cells that start with = + - @ get a single quote, on by default in the workspace console (ADR-064 §5)
                choice.escape() == null ? consoleMode.workspace() : choice.escape(), Boolean.TRUE.equals(choice.checkValues()), null,
                Boolean.TRUE.equals(choice.changedCellsOnly()));
    }

    private ExportViews.SetPlan view(Actor actor, FamilyExports.Plan plan, FamilyExports.Options options) {
        WorkspaceExports.Preview preview = plan.preview();
        var scopes = List.of(FamilyExports.Scope.values()).stream().map(scope -> new ExportViews.ScopeChoice(scope.name(),
                messages.get("workspace.fexport.scope." + lower(scope)), plan.counts().getOrDefault(scope, 0))).toList();
        Map<String, List<ExportViews.SetRow>> bySet = new LinkedHashMap<>();
        plan.rows().stream().limit(SET_ROWS).forEach(row -> bySet.computeIfAbsent(row.familyKey(), key -> new ArrayList<>())
                .add(new ExportViews.SetRow(row.id(), row.sku(), row.title(), messages.get("workspace.fexport.why." + lower(row.why())),
                        row.parent())));
        var sets = plan.families().stream().filter(family -> bySet.containsKey(family.parentSku()))
                .map(family -> new ExportViews.SetRows(family.rootId(), family.parentSku(), bySet.get(family.parentSku()))).toList();
        var members = plan.families().stream().map(family -> family.rootId()).toList();
        boolean mayTry = familyExports.mayExport(actor, plan.account().id(), null) || preview != null && preview.exportable() > 0;
        List<ExportViews.Count> counts = new ArrayList<>();
        List<ExportViews.SetHeld> held = List.of();
        if (preview != null) {
            counts.add(export.count("workspace.export.n.going", preview.exportable()));
            counts.add(export.count("workspace.export.n.held", preview.held().size()));
            counts.add(export.count("workspace.export.n.untrademarked", preview.untrademarked()));
            counts.add(export.count("workspace.export.n.uncatalogued", preview.uncatalogued()));
            counts.add(export.count("workspace.export.n.opened", preview.opened()));
            if (options.kind() == WorkspaceExports.Kind.CUSTOM) {
                counts.add(export.count("workspace.export.n.nocustom", preview.missingCustom()));
            }
            held = preview.held().stream().limit(ExportScreen.HELD_ROWS).map(h -> new ExportViews.SetHeld(h.id(), plan.rootOf().get(h.id()),
                    h.sku(), h.title(), messages.get("workspace.export.held." + h.why()),
                    h.blocks().stream().map(b -> messages.get("workspace.block." + lower(b))).toList())).toList();
        }
        List<String> notices = new ArrayList<>(preview == null ? List.of() : export.notices(preview));
        notices.addAll(cellNotes(plan.cells()));
        return new ExportViews.SetPlan(members, plan.account().name(), preview == null ? 0 : preview.exportable(),
                plan.canExport() && mayTry, notices,
                export.problems(preview == null ? plan.problems() : preview.problems()), counts, options.scope().name(), scopes,
                options.withParent(), options.withStopped(), options.updateValue(), options.deleteValue(), plan.operationColumn(), sets,
                plan.rows().size(), held, preview == null ? 0 : preview.held().size(), options.kind().name(), export.kinds(),
                preview == null ? null : preview.medium().name(), preview == null ? List.of() : export.media(preview),
                preview == null ? List.of() : export.mediumNotes(preview), preview == null ? null : preview.encoding().code(),
                export.encodings(), options.withHeader(), options.checkValues(), options.escapeFormulas(), consoleMode.workspace(), plan.partialValue(),
                plan.cells() != null);
    }

    /** What "only the changed cells" writes, and that it was never tried with a real upload (ADR-101). */
    private List<String> cellNotes(FamilyExports.Cells cells) {
        if (cells == null) {
            return List.of();
        }
        List<String> notes = new ArrayList<>();
        notes.add(messages.get("workspace.fexport.cells.changed", cells.onlyChanged()));
        if (cells.fresh() > 0) {
            notes.add(messages.get("workspace.fexport.cells.new", cells.fresh()));
        }
        if (!cells.noVersion().isEmpty()) {
            notes.add(messages.get("workspace.fexport.cells.noversion", cells.noVersion().size(),
                    String.join(", ", cells.noVersion().stream().limit(10).toList()) + (cells.noVersion().size() > 10 ? ", ..." : "")));
        }
        if (cells.cleared() > 0) {
            notes.add(messages.get("workspace.fexport.cells.cleared", cells.cleared()));
        }
        notes.add(messages.get("workspace.fexport.cells.unverified"));
        return notes;
    }

    // ------------------------------------------------------------------ the changes that are not exported

    /** The sets with children added, edited or stopped since their last export. {@code owner} is "me", an account id or blank. */
    public Optional<ExportViews.Changes> changes(Actor actor, String project, UUID accountId, String owner, int page) {
        Set<UUID> projects = access.scope(actor, project).map(ProjectAccess.Scope::effective).orElse(null);
        List<SellerAccount> visible = access.accounts(actor).stream()
                .filter(a -> projects == null || projects.contains(a.projectId())).toList();
        if (accountId != null && visible.stream().noneMatch(a -> a.id().equals(accountId))) {
            return Optional.empty();
        }
        String who = owner == null ? "" : owner;
        int number = Math.max(1, page);
        var found = changes.pending(actor.clientId(), projects, accountId, "me".equals(who) ? actor.accountId() : uuid(who), number, PAGE_SIZE);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        Map<UUID, SellerAccount> byId = new LinkedHashMap<>();
        visible.forEach(a -> byId.put(a.id(), a));
        // ADR-072: how many rows of each set are approved and how many wait, in one statement for the page
        ReviewConsole reviews = review.getIfAvailable();
        Map<String, ReviewModels.UnitCounts> counted = reviews == null ? Map.of()
                : reviews.counts(actor, found.items().stream().map(FamilyChanges.Pending::accountId).toList(),
                        found.items().stream().map(FamilyChanges.Pending::key).toList());
        List<ExportViews.ChangeRow> rows = new ArrayList<>();
        for (FamilyChanges.Pending p : found.items()) {
            SellerAccount account = byId.get(p.accountId());
            if (account == null || p.rootId() == null) {
                continue;
            }
            var units = counted.get(p.accountId() + "|" + p.key());
            rows.add(new ExportViews.ChangeRow(p.rootId(), p.accountId(), account.name(), p.key(), p.title(),
                    account.marketplace() == Marketplace.AMAZON, p.single(), p.children(), p.added(), p.changed(), p.stopped(),
                    messages.get(p.status() == null ? "workspace.changes.status.none" : "workspace.status." + lower(p.status())),
                    p.lastExportedAt() == null ? "" : ConsoleDates.dateTime(messages, p.lastExportedAt()),
                    p.ownerId() == null ? "" : emails.getOrDefault(p.ownerId(), ""),
                    units == null ? null : messages.get("lrv.changes.counts", units.approved(), units.unapproved()),
                    units != null && p.status() != null && ReviewConsole.changesPending(p.status(), units.unapproved())));
        }
        List<ExportViews.Option> owners = new ArrayList<>();
        owners.add(option("", messages.get("workspace.filter.owner.any")));
        owners.add(option("me", messages.get("app.export.owner.me")));
        emails.forEach((id, email) -> owners.add(option(id.toString(), email)));
        var accounts = visible.stream().map(a -> option(a.id().toString(), a.name())).toList();
        return Optional.of(new ExportViews.Changes(accounts, accountId == null ? "" : accountId.toString(), owners, who, rows, number,
                found.pages(), found.total()));
    }

    /** What each row of one set changed since its export. */
    public Optional<ExportViews.Diff> diff(Actor actor, UUID memberId) {
        List<FamilyDiffs.RowDiff> found;
        try {
            found = diffs.diff(actor, memberId);
        } catch (WorkspaceException e) {
            return Optional.empty();
        }
        return Optional.of(new ExportViews.Diff(found.stream().map(row -> new ExportViews.DiffRow(row.id(), row.sku(), row.parent(),
                messages.get("workspace.changes.kind." + row.kind()),
                row.changes().stream().map(c -> new ExportViews.DiffField(c.header(), c.before(), c.after())).toList())).toList()));
    }

    private static ExportViews.Option option(String code, String label) {
        return new ExportViews.Option(code, label, false);
    }

    private static UUID uuid(String text) {
        try {
            return text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
