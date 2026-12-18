package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Choice;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Done;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Field;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Form;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Tab;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.bulk.DelimitedText;
import com.thanhdatpb.listingguard.api.console.watchlist.WatchlistTable;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryView;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.WatchlistView;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueRescan;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * The trademark watchlist (ADR-031) as a page of "Cài đặt": the client's own list or one of a project (ADR-066), with its filter, its pages, the form that adds or
 * changes an entry, the import in two steps (a preview that stores nothing, then the same text again with the revision it was read at) and the export. Every account
 * reads; the client's list is changed by an ADMIN or an OWNER and a project's list by its lead, an OWNER or an ADMIN. Every change goes through
 * {@link WatchlistService#replace} with the revision the form was built from, so a form built before someone else's change is refused instead of undoing it.
 */
@Service
@AppNavEnabled
@ProjectsEnabled
public class SettingsWatchlist {

    private static final String PAGE = "/app/projects/watchlist";
    /** The rows of the table on one page: the list holds up to 500 marks and a page of the app stays under the size of a screen. */
    static final int PAGE_SIZE = 100;
    /** The largest text a preview echoes back to be applied: the body limit bounds it already. */
    static final int MAX_IMPORT_CHARS = 200_000;
    private static final Pattern ENTRY_PATH = Pattern.compile("entries\\[(\\d+)]");
    private static final Pattern CONSOLE_ACTOR = Pattern.compile("console:([0-9a-f-]{36})");
    /** The scope of the client's own list in the address and in a form. */
    private static final String CLIENT = "client";

    private final ScreenAccess screens;
    private final WorkspaceAccess access;
    private final WatchlistService watchlists;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final SettingsScreen settings;
    private final ObjectProvider<QueueRescan> rescan;
    private final SettingsImpact impact;

    SettingsWatchlist(ScreenAccess screens, WorkspaceAccess access, WatchlistService watchlists, ConsoleAccountRoles roles, ConsoleMessages messages, SettingsScreen settings,
                      ObjectProvider<QueueRescan> rescan, SettingsImpact impact) {
        this.screens = screens;
        this.access = access;
        this.watchlists = watchlists;
        this.roles = roles;
        this.messages = messages;
        this.settings = settings;
        this.rescan = rescan;
        this.impact = impact;
    }

    /** Whether a form of this page is one of the forms of this class. */
    public static boolean handles(String page) {
        return "watchlist".equals(page);
    }

    /** A file to download: its name and its bytes. */
    public record Csv(String name, byte[] bytes) {
    }

    /** What the filter row asked for: a word, a Nice class and on or off. */
    private record Filters(String q, Integer niceClass, String status) {

        boolean active() {
            return !q.isEmpty() || niceClass != null || !status.isEmpty();
        }

        boolean accepts(EntryView entry) {
            return (q.isEmpty() || mentions(entry, q)) && (niceClass == null || entry.niceClasses().contains(niceClass))
                    && (status.isEmpty() || status.equals("on") == entry.enabled());
        }

        private static boolean mentions(EntryView entry, String word) {
            String needle = word.toLowerCase(Locale.ROOT);
            return entry.mark().toLowerCase(Locale.ROOT).contains(needle) || String.join("; ", entry.aliases()).toLowerCase(Locale.ROOT).contains(needle)
                    || entry.note() != null && entry.note().toLowerCase(Locale.ROOT).contains(needle);
        }
    }

    // ------------------------------------------------------------------ the page

    /** The list of the client, or of the project asked for. Empty: the page is off for the person, or the project is not theirs to see. */
    public Optional<Page> page(Viewer viewer, String project, String edit, String q, String niceClass, String status, int pageNumber) {
        if (!screens.open(viewer, ScreenId.WATCHLIST)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        UUID scope;
        try {
            scope = scope(actor, project);
        } catch (ProjectException e) {
            return Optional.empty();
        }
        boolean mayEdit = mayEdit(actor, scope);
        WatchlistView view;
        try {
            view = read(actor, scope);
        } catch (PlanNotAllowedException e) {
            return Optional.of(page(viewer, scope, "", List.of(Block.of("plan", messages.get("watchlist.heading"), messages.get("watchlist.plan", e.plan())))));
        }
        String where = scope == null ? CLIENT : scope.toString();
        String minimum = watchlists.settings().minimumRisk().name();
        // the label sits inside a sentence, so it is written in lower case ("high risk", "rủi ro cao")
        String label = messages.get("bulk.level." + minimum.toLowerCase(Locale.ROOT)).toLowerCase(viewer.locale());
        // one line under the heading; how a match counts is said at the form that adds one, or at the list for a reader
        String intro = messages.get(mayEdit ? "watchlist.intro" : "watchlist.readonly");
        String banner = messages.get("watchlist.banner", label);

        List<Block> blocks = new ArrayList<>();
        if (mayEdit) {
            EntryView editing = null;
            if (edit != null && !edit.isBlank()) {
                UUID id = uuid(edit);
                editing = id == null ? null : view.entries().stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
                if (editing == null) {
                    return Optional.empty();
                }
            }
            blocks.add(entryBlock(view, where, editing, banner));
            blocks.add(Block.of("import", messages.get("watchlist.import.heading"), messages.get("watchlist.import.intro")).forms(List.of(new Form("watchlist-import",
                    "watchlist/preview", null, messages.get("watchlist.import.submit"), null, List.of(Field.hidden("project", where),
                            Field.textfile("data", messages.get("watchlist.import.paste"), "", messages.get("watchlist.import.paste.hint") + " " + messages.get("watchlist.import.file.hint"),
                                    MAX_IMPORT_CHARS, true))))));
        }
        Block list = listBlock(actor, view, where, mayEdit, new Filters(q == null ? "" : q.strip(), integer(niceClass),
                "on".equals(status) || "off".equals(status) ? status : ""), pageNumber);
        blocks.add(mayEdit ? list : list.note(list.note() + " " + banner));
        return Optional.of(page(viewer, scope, intro, blocks));
    }

    private Page page(Viewer viewer, UUID scope, String intro, List<Block> blocks) {
        List<Choice> places = new ArrayList<>();
        places.add(new Choice(CLIENT, messages.get("project.watchlist.client")));
        for (Project project : access.projects().visibleProjects(viewer.actor())) {
            places.add(new Choice(project.id().toString(), project.name()));
        }
        return new Page(messages.get("watchlist.heading"), intro, settings.tabs(viewer, ScreenId.WATCHLIST), scope == null ? CLIENT : scope.toString(),
                places.size() > 1 ? places : List.of(), List.of(), blocks);
    }

    private Block entryBlock(WatchlistView view, String where, EntryView editing, String banner) {
        var limits = view.limits();
        List<Field> fields = new ArrayList<>();
        fields.add(Field.hidden("project", where));
        fields.add(Field.hidden("revision", String.valueOf(view.revision())));
        fields.add(Field.hidden("id", editing == null ? "" : editing.id().toString()));
        fields.add(Field.text("mark", messages.get("watchlist.form.mark"), editing == null ? "" : editing.mark(), messages.get("watchlist.form.mark.hint"),
                limits.maxTextChars(), true));
        fields.add(Field.text("aliases", messages.get("watchlist.form.aliases") + " " + messages.get("watchlist.optional"), editing == null ? "" : String.join("; ", editing.aliases()),
                messages.get("watchlist.form.aliases.hint", limits.maxAliases()), 0, false));
        fields.add(Field.text("classes", messages.get("watchlist.form.classes") + " " + messages.get("watchlist.optional"),
                editing == null ? "" : editing.niceClasses().stream().map(String::valueOf).collect(Collectors.joining(", ")), messages.get("watchlist.form.classes.hint"), 0, false));
        fields.add(Field.text("serialNumber", messages.get("watchlist.form.serial") + " " + messages.get("watchlist.optional"),
                editing == null || editing.serialNumber() == null ? "" : editing.serialNumber(), messages.get("watchlist.form.serial.hint"), 8, false));
        fields.add(Field.text("note", messages.get("watchlist.form.note") + " " + messages.get("watchlist.optional"), editing == null || editing.note() == null ? "" : editing.note(),
                messages.get("watchlist.form.note.hint"), limits.maxNoteChars(), false));
        List<Form> forms = new ArrayList<>();
        forms.add(new Form("watchlist-save", "watchlist/save", editing == null ? messages.get("watchlist.form.add.heading") : messages.get("watchlist.form.edit.heading"),
                messages.get(editing == null ? "watchlist.form.add.submit" : "watchlist.form.save.submit"), null, fields,
                editing == null && !CLIENT.equals(where) && impact.available() ? "watchlist/impact" : null,
                editing == null && !CLIENT.equals(where) && impact.available() ? messages.get("impact.watch.button") : null));
        Block block = Block.of("entry", editing == null ? messages.get("watchlist.form.add.heading") : messages.get("watchlist.form.edit.heading"), banner);
        if (editing != null) {
            List<Field> keys = List.of(Field.hidden("project", where), Field.hidden("revision", String.valueOf(view.revision())), Field.hidden("id", editing.id().toString()));
            forms.add(new Form("watchlist-toggle", "watchlist/toggle", null, messages.get(editing.enabled() ? "watchlist.status.disabled" : "watchlist.status.enabled"),
                    null, keys));
            forms.add(new Form("watchlist-delete", "watchlist/delete", null, messages.get("watchlist.delete"), messages.get("watchlist.delete.aria", editing.mark()), keys));
            block = block.links(List.of(new Tab(messages.get("watchlist.form.cancel"), PAGE + "?project=" + where, false)));
        }
        return block.forms(forms);
    }

    private Block listBlock(Actor actor, WatchlistView view, String where, boolean mayEdit, Filters filters, int pageNumber) {
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<EntryView> matching = view.entries().stream().filter(filters::accepts).toList();
        int pages = Math.max(1, (matching.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int current = Math.min(Math.max(0, pageNumber), pages - 1);
        List<EntryView> shown = matching.subList(current * PAGE_SIZE, Math.min(matching.size(), (current + 1) * PAGE_SIZE));
        long enabled = view.entries().stream().filter(EntryView::enabled).count();
        String base = PAGE + "?project=" + where;
        String query = (filters.q().isEmpty() ? "" : "&q=" + encode(filters.q())) + (filters.niceClass() == null ? "" : "&class=" + filters.niceClass())
                + (filters.status().isEmpty() ? "" : "&status=" + filters.status());

        List<List<Cell>> rows = new ArrayList<>();
        for (EntryView entry : shown) {
            rows.add(List.of(mayEdit ? Cell.link(entry.mark(), base + "&edit=" + entry.id()) : Cell.text(entry.mark()), Cell.text(String.join("; ", entry.aliases())),
                    Cell.text(entry.niceClasses().stream().map(String::valueOf).collect(Collectors.joining(", "))), Cell.text(Objects.toString(entry.serialNumber(), "")),
                    Cell.text(Objects.toString(entry.note(), "")),
                    Cell.chip(entry.enabled() ? "success" : "neutral", messages.get(entry.enabled() ? "watchlist.status.enabled" : "watchlist.status.disabled")),
                    Cell.text(messages.get("watchlist.added", actor(entry.addedBy(), emails), time(entry.addedAt())) + " "
                            + messages.get("watchlist.updated", actor(entry.updatedBy(), emails), time(entry.updatedAt())))));
        }
        String empty = view.entries().isEmpty() ? messages.get("watchlist.none") + " " + messages.get("watchlist.none.text")
                : messages.get("watchlist.nomatch") + ". " + messages.get("watchlist.nomatch.text");
        String note = messages.get("watchlist.count", view.entries().size(), enabled, view.limits().maxEntries())
                + (filters.active() ? " " + messages.get("watchlist.count.shown", matching.size(), view.entries().size()) : "");

        List<Choice> classes = new ArrayList<>(List.of(new Choice("", messages.get("watchlist.filter.class.any"))));
        view.entries().stream().flatMap(entry -> entry.niceClasses().stream()).collect(Collectors.toCollection(TreeSet::new))
                .forEach(c -> classes.add(new Choice(String.valueOf(c), messages.get("watchlist.filter.class.option", c))));
        List<Choice> states = List.of(new Choice("", messages.get("watchlist.filter.status.any")), new Choice("on", messages.get("watchlist.filter.status.on")),
                new Choice("off", messages.get("watchlist.filter.status.off")));
        Form filter = new Form("watchlist-filter", "watchlist/filter", null, messages.get("history.filter"), null, List.of(Field.hidden("project", where),
                Field.text("q", messages.get("watchlist.search.aria"), filters.q(), null, 100, false),
                Field.select("class", messages.get("watchlist.filter.class"), filters.niceClass() == null ? "" : String.valueOf(filters.niceClass()), null, classes),
                Field.select("status", messages.get("watchlist.filter.status"), filters.status(), null, states)));

        List<Tab> links = new ArrayList<>();
        if (current > 0) {
            links.add(new Tab(messages.get("workspace.page.prev"), base + query + (current == 1 ? "" : "&page=" + (current - 1)), false));
        }
        if (current < pages - 1) {
            links.add(new Tab(messages.get("workspace.page.next"), base + query + "&page=" + (current + 1), false));
        }
        links.add(new Tab(messages.get("watchlist.export"), "/app-api/settings/watchlist/export.csv" + (CLIENT.equals(where) ? "" : "?project=" + where), false));
        return Block.of("entries", messages.get("watchlist.table.caption"), note).forms(view.entries().isEmpty() ? List.of() : List.of(filter))
                .tables(List.of(new BoardViews.Table("watchlist-entries", messages.get("watchlist.table.caption"),
                        List.of(new Column(messages.get("watchlist.col.mark"), false), new Column(messages.get("watchlist.col.aliases"), false),
                                new Column(messages.get("watchlist.col.classes"), false), new Column(messages.get("watchlist.col.serial"), false),
                                new Column(messages.get("watchlist.col.note"), false), new Column(messages.get("watchlist.col.status"), false),
                                new Column(messages.get("watchlist.history"), false)), rows, empty)))
                .links(links);
    }

    /** The list as CSV, UTF-8 with a byte order mark so a spreadsheet reads Vietnamese letters. Empty: the page is off for the person or the project is not theirs. */
    public Optional<Csv> export(Viewer viewer, String project) {
        if (!screens.open(viewer, ScreenId.WATCHLIST)) {
            return Optional.empty();
        }
        try {
            UUID scope = scope(viewer.actor(), project);
            return Optional.of(new Csv("trademark-watchlist.csv", WatchlistTable.csv(read(viewer.actor(), scope).entries()).getBytes(StandardCharsets.UTF_8)));
        } catch (ProjectException | PlanNotAllowedException e) {
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ the actions

    /** Does what a form of this page asks, with the answer of {@link SettingsScreen#act}. */
    public Done act(Viewer viewer, String action, Map<String, String> values) {
        if (!screens.open(viewer, ScreenId.WATCHLIST)) {
            return missing();
        }
        Actor actor = viewer.actor();
        UUID scope;
        try {
            scope = scope(actor, values.get("project"));
        } catch (ProjectException e) {
            return missing();
        }
        if ("filter".equals(action)) {
            String where = scope == null ? CLIENT : scope.toString();
            return Done.ok(null, PAGE + "?project=" + where + (text(values, "q").isBlank() ? "" : "&q=" + encode(text(values, "q").strip()))
                    + (integer(text(values, "class")) == null ? "" : "&class=" + integer(text(values, "class")))
                    + (text(values, "status").isBlank() ? "" : "&status=" + encode(text(values, "status"))));
        }
        if (!mayEdit(actor, scope)) {
            return new Done("forbidden", null, null, null);
        }
        try {
            return switch (action) {
                case "save" -> save(actor, scope, values);
                case "toggle" -> toggle(actor, scope, values);
                case "delete" -> delete(actor, scope, values);
                case "preview" -> preview(actor, scope, text(values, "data"));
                case "impact" -> scope == null ? missing() : impact.watchlist(viewer, scope.toString(), text(values, "account"), text(values, "mark"), text(values, "aliases"));
                case "import" -> importRows(actor, scope, values);
                default -> missing();
            };
        } catch (PlanNotAllowedException e) {
            return Done.refused(messages.get("watchlist.plan", e.plan()));
        }
    }

    private Done save(Actor actor, UUID scope, Map<String, String> values) {
        String id = text(values, "id");
        String mark = text(values, "mark");
        List<Integer> classList = WatchlistTable.classes(text(values, "classes"));
        if (classList == null) {
            return Done.refused(messages.get("watchlist.error.classes-format", text(values, "classes")));
        }
        WatchlistView current = read(actor, scope);
        List<EntryInput> entries = new ArrayList<>(current.entries().stream().map(WatchlistTable::input).toList());
        boolean adding = id.isBlank();
        if (adding) {
            entries.add(new EntryInput(mark, WatchlistTable.aliases(text(values, "aliases")), classList, text(values, "serialNumber"), text(values, "note"), true));
        } else {
            int index = indexOf(current, uuid(id));
            if (index < 0) {
                return missing();
            }
            EntryInput kept = entries.get(index);
            entries.set(index, new EntryInput(mark, WatchlistTable.aliases(text(values, "aliases")), classList, text(values, "serialNumber"), text(values, "note"),
                    kept.enabled(), kept.safeContexts(), kept.matchType(), null));
        }
        return apply(actor, scope, entries, revision(values), adding ? "watchlist.notice.added" : "watchlist.notice.saved", mark.strip(), adding ? null : next(scope));
    }

    private Done toggle(Actor actor, UUID scope, Map<String, String> values) {
        WatchlistView current = read(actor, scope);
        int index = indexOf(current, uuid(text(values, "id")));
        if (index < 0) {
            return missing();
        }
        List<EntryInput> entries = new ArrayList<>(current.entries().stream().map(WatchlistTable::input).toList());
        EntryInput entry = entries.get(index);
        boolean enable = !Boolean.TRUE.equals(entry.enabled());
        entries.set(index, new EntryInput(entry.mark(), entry.aliases(), entry.niceClasses(), entry.serialNumber(), entry.note(), enable, entry.safeContexts(),
                entry.matchType(), null));
        return apply(actor, scope, entries, revision(values), enable ? "watchlist.notice.enabled" : "watchlist.notice.disabled", entry.mark(), next(scope));
    }

    private Done delete(Actor actor, UUID scope, Map<String, String> values) {
        WatchlistView current = read(actor, scope);
        int index = indexOf(current, uuid(text(values, "id")));
        if (index < 0) {
            return missing();
        }
        List<EntryInput> entries = new ArrayList<>(current.entries().stream().map(WatchlistTable::input).toList());
        EntryInput removed = entries.remove(index);
        return apply(actor, scope, entries, revision(values), "watchlist.notice.deleted", removed.mark(), next(scope));
    }

    /** Reads the pasted cells and shows what each row would do; nothing is stored. */
    private Done preview(Actor actor, UUID scope, String text) {
        if (text.isBlank()) {
            return Done.refused(messages.get("watchlist.import.error.empty"));
        }
        if (text.indexOf('�') >= 0) {
            return Done.refused(messages.get("watchlist.import.error.encoding"));
        }
        if (text.length() > MAX_IMPORT_CHARS) {
            return Done.refused(messages.get("watchlist.import.error.toolarge", MAX_IMPORT_CHARS));
        }
        return showPreview(actor, scope, text, DelimitedText.detectDelimiter(text));
    }

    /** Applies the text a preview showed, if the list is still at the revision of the preview. */
    private Done importRows(Actor actor, UUID scope, Map<String, String> values) {
        String data = text(values, "data");
        char delimiter = switch (text(values, "delimiter")) {
            case "comma" -> ',';
            case "semicolon" -> ';';
            default -> '\t';
        };
        WatchlistView current = read(actor, scope);
        WatchlistTable.Merge merge;
        try {
            merge = WatchlistTable.merge(current.entries(), WatchlistTable.read(data, delimiter), watchlists::normalizedForm);
        } catch (DelimitedText.FormatException e) {
            return Done.refused(messages.get("watchlist.import.error.quote", e.line));
        }
        if (merge.rows().isEmpty() || merge.rows().stream().anyMatch(row -> row.outcome() == WatchlistTable.Outcome.REFUSED)) {
            return showPreview(actor, scope, data, delimiter);
        }
        long changed = merge.rows().stream().filter(row -> row.outcome() != WatchlistTable.Outcome.UNCHANGED).count();
        try {
            replace(actor, scope, merge.entries(), revision(values));
        } catch (WatchlistService.InvalidWatchlistException e) {
            return showPreview(actor, scope, data, delimiter);
        } catch (WatchlistService.RevisionMismatchException e) {
            return Done.refused(messages.get("watchlist.error.stale"));
        }
        return Done.ok(messages.get("watchlist.notice.imported", merge.rows().size(), changed), next(scope));
    }

    private Done showPreview(Actor actor, UUID scope, String text, char delimiter) {
        WatchlistView current = read(actor, scope);
        WatchlistTable.Merge merge;
        try {
            merge = WatchlistTable.merge(current.entries(), WatchlistTable.read(text, delimiter), watchlists::normalizedForm);
        } catch (DelimitedText.FormatException e) {
            return Done.refused(messages.get("watchlist.import.error.quote", e.line));
        }
        List<EntryInput> cleaned = WatchlistService.clean(merge.entries());
        List<WatchlistService.Problem> problems = watchlists.validate(cleaned);
        List<String> general = new ArrayList<>();
        List<List<Cell>> rows = new ArrayList<>();
        boolean refused = false;
        for (WatchlistTable.MergedRow merged : merge.rows()) {
            List<String> rowProblems = new ArrayList<>();
            if (merged.outcome() == WatchlistTable.Outcome.REFUSED) {
                rowProblems.add(messages.get("watchlist.error." + merged.row().errorCode(), merged.row().errorValue()));
            }
            for (WatchlistService.Problem problem : problems) {
                if (merged.index() >= 0 && entryIndex(problem.field()) == merged.index()) {
                    rowProblems.add(describe(problem, cleaned));
                }
            }
            String outcome = rowProblems.isEmpty() ? merged.outcome().name().toLowerCase(Locale.ROOT) : "refused";
            refused |= !rowProblems.isEmpty();
            rows.add(List.of(Cell.number(String.valueOf(merged.row().line())), Cell.text(merged.row().entry() == null ? "" : merged.row().entry().mark()),
                    Cell.chip(outcome.equals("refused") ? "danger" : "info", messages.get("watchlist.preview.outcome." + outcome)), Cell.text(String.join(" ", rowProblems))));
        }
        for (WatchlistService.Problem problem : problems) {
            int index = entryIndex(problem.field());
            if (index < 0 || merge.rows().stream().noneMatch(row -> row.index() == index)) {
                general.add(describe(problem, cleaned));
                refused = true;
            }
        }
        boolean canApply = !refused && !rows.isEmpty();
        String where = scope == null ? CLIENT : scope.toString();
        Block block = Block.of("preview", messages.get("watchlist.preview.heading"), messages.get("watchlist.preview.intro")
                + (general.isEmpty() ? "" : " " + String.join(" ", general)) + (canApply ? "" : " " + messages.get("watchlist.preview.cannot")))
                .tables(List.of(new BoardViews.Table("watchlist-preview", messages.get("watchlist.preview.heading"),
                        List.of(new Column(messages.get("watchlist.preview.col.line"), true), new Column(messages.get("watchlist.preview.col.mark"), false),
                                new Column(messages.get("watchlist.preview.col.outcome"), false), new Column(messages.get("watchlist.preview.col.problems"), false)), rows, null)));
        if (canApply) {
            block = block.forms(List.of(new Form("watchlist-apply", "watchlist/import", null, messages.get("watchlist.preview.apply"), null, List.of(
                    Field.hidden("project", where), Field.hidden("revision", String.valueOf(current.revision())), Field.hidden("data", text),
                    Field.hidden("delimiter", delimiter == '\t' ? "tab" : delimiter == ',' ? "comma" : "semicolon")))));
        }
        return Done.shown(List.of(block));
    }

    private Done apply(Actor actor, UUID scope, List<EntryInput> entries, Long revision, String noticeKey, String mark, String next) {
        try {
            replace(actor, scope, entries, revision);
        } catch (WatchlistService.InvalidWatchlistException e) {
            List<EntryInput> cleaned = WatchlistService.clean(entries);
            return Done.refused(messages.get("watchlist.errors.heading") + " " + e.problems().stream().map(p -> describe(p, cleaned)).collect(Collectors.joining(" ")));
        } catch (WatchlistService.RevisionMismatchException e) {
            return Done.refused(messages.get("watchlist.error.stale"));
        }
        return Done.ok(messages.get(noticeKey, mark), next);
    }

    // ------------------------------------------------------------------ small parts

    private WatchlistView read(Actor actor, UUID scope) {
        return scope == null ? watchlists.read(actor.clientId()) : watchlists.readProject(actor.clientId(), scope);
    }

    private void replace(Actor actor, UUID scope, List<EntryInput> entries, Long revision) {
        String by = "console:" + actor.accountId();
        if (scope == null) {
            watchlists.replace(actor.clientId(), entries, by, revision);
        } else {
            watchlists.replaceProject(actor.clientId(), scope, entries, by, revision);
        }
        // a saved change is audited at once, with the work queue
        rescan.ifAvailable(QueueRescan::request);
    }

    /** The scope of a request: blank or "client" for the client's own list, else a project the person may see. */
    private UUID scope(Actor actor, String text) {
        if (text == null || text.isBlank() || CLIENT.equalsIgnoreCase(text.strip())) {
            return null;
        }
        UUID id = uuid(text);
        if (id == null || !access.projects().canView(actor, id)) {
            throw new ProjectException("not-found");
        }
        return id;
    }

    /** The client's list is an ADMIN's (and an OWNER's); a project's is its lead's, an OWNER's or an ADMIN's. */
    private boolean mayEdit(Actor actor, UUID scope) {
        return scope == null ? actor.role() == ConsoleRole.ADMIN || actor.role() == ConsoleRole.OWNER
                : access.projects().can(actor, Operation.MANAGE_WATCHLIST, scope, null);
    }

    private static String next(UUID scope) {
        return PAGE + "?project=" + (scope == null ? CLIENT : scope.toString());
    }

    private static Done missing() {
        return new Done("missing", null, null, null);
    }

    private static Long revision(Map<String, String> values) {
        try {
            return Long.parseLong(text(values, "revision").strip());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private static int indexOf(WatchlistView view, UUID id) {
        for (int i = 0; id != null && i < view.entries().size(); i++) {
            if (view.entries().get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /** {@code console:<account id>} as the account's email, {@code api-key:<key id>} as the key. */
    private String actor(String actor, Map<UUID, String> emails) {
        Matcher console = CONSOLE_ACTOR.matcher(actor);
        if (console.matches()) {
            String email = emails.get(UUID.fromString(console.group(1)));
            return email != null ? email : messages.get("watchlist.actor.removed");
        }
        if (actor.startsWith("api-key:")) {
            return messages.get("watchlist.actor.key", actor.substring("api-key:".length()));
        }
        return actor;
    }

    private String time(java.time.Instant instant) {
        return instant == null ? "" : messages.dateTime(instant);
    }

    /** A problem of the service in the page's language, with the mark of the entry it is about. */
    private String describe(WatchlistService.Problem problem, List<EntryInput> entries) {
        List<Object> args = new ArrayList<>(problem.args());
        if (problem.code().equals("duplicate") && args.size() == 2) {
            int other = entryIndex((String) args.get(1));
            if (other >= 0 && other < entries.size() && entries.get(other) != null) {
                args.set(1, entries.get(other).mark());
            }
        }
        String text = messages.get("watchlist.error." + problem.code(), args.toArray());
        int index = entryIndex(problem.field());
        if (index >= 0 && index < entries.size() && entries.get(index) != null && !entries.get(index).mark().isEmpty()) {
            return messages.get("watchlist.error.about", entries.get(index).mark(), text);
        }
        return text;
    }

    private static int entryIndex(String path) {
        Matcher matcher = ENTRY_PATH.matcher(path == null ? "" : path);
        return matcher.lookingAt() ? Integer.parseInt(matcher.group(1)) : -1;
    }

    private static String text(Map<String, String> values, String key) {
        String value = values.get(key);
        return value == null ? "" : value;
    }

    private static String encode(String text) {
        return java.net.URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static Integer integer(String text) {
        try {
            return text == null || text.isBlank() ? null : Integer.valueOf(text.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
