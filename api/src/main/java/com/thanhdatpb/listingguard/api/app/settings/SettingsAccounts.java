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
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Item;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Tab;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Row;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Snapshot;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Status;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * The seller accounts with their templates and the requirements of an Amazon template (ADR-059, ADR-071): the last pages of "Cài đặt" that still led to the Console.
 * Every account of the client reads; who changes is the rule of {@link WorkspaceAccess} and {@link ProjectAccess}. A thing the person may not open is empty (404) and a
 * thing they may not do is 403; a mistake in a form is a normal answer that says why.
 */
@Service
@AppNavEnabled
@ProjectsEnabled
public class SettingsAccounts {

    private static final String PROJECTS = "/app/projects";
    /** The rows of the table of columns on one page. */
    static final int PAGE_SIZE = 50;
    private static final int HISTORY = 20;
    private static final List<String> FILTERS = List.of("REQUIRED", "CONDITIONAL", "RECOMMENDED", "OPTIONAL", "UNCLEAR");

    /** A file to download: its name and its bytes. */
    public record File(String name, byte[] bytes) {
    }

    private final ScreenAccess screens;
    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final TemplateService templateService;
    private final ProjectService projects;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final SettingsScreen settings;
    private final ObjectProvider<TemplateRequirementService> requirements;

    SettingsAccounts(ScreenAccess screens, WorkspaceAccess access, WorkspaceAccounts accounts, WorkspaceTemplates templates, WorkspaceListings listings,
                     TemplateService templateService, ProjectService projects, ConsoleAccountRoles roles, ConsoleMessages messages, SettingsScreen settings,
                     ObjectProvider<TemplateRequirementService> requirements) {
        this.screens = screens;
        this.access = access;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
        this.templateService = templateService;
        this.projects = projects;
        this.roles = roles;
        this.messages = messages;
        this.settings = settings;
        this.requirements = requirements;
    }

    /** Whether a form of this page is one of the pages of this class. */
    public static boolean handles(String page) {
        return "accounts".equals(page) || "requirements".equals(page);
    }

    // ------------------------------------------------------------------ the accounts

    /** The accounts of the client the person sees, with their templates, and the form that adds one. */
    public Optional<Page> accounts(Viewer viewer) {
        if (!screens.open(viewer, ScreenId.ACCOUNTS)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        boolean admin = access.canManageSomewhere(actor);
        boolean requirementsOn = requirements.getIfAvailable() != null;
        List<Choice> places = new ArrayList<>();
        List<Choice> brands = new ArrayList<>();
        brands.add(new Choice("", messages.get("project.brand.none")));
        access.scope(actor, null).ifPresent(found -> {
            for (Project project : found.projects()) {
                if (project.enabled() && access.projects().can(actor, Operation.MANAGE_ACCOUNTS, project.id(), null)) {
                    places.add(new Choice(project.id().toString(), project.name()));
                    // an Amazon account needs one brand of its project: the list is the brands of every project the person manages, each with its project
                    projects.brands(actor, project.id()).stream().filter(b -> b.enabled())
                            .forEach(b -> brands.add(new Choice(b.id().toString(), project.name() + " · " + b.name() + " (" + b.code() + ")")));
                }
            }
        });
        List<Choice> formats = List.of(new Choice("XLSM", format("XLSM")), new Choice("TXT", format("TXT")));
        List<Block> blocks = new ArrayList<>();
        if (admin && !places.isEmpty()) {
            blocks.add(Block.of("create", messages.get("workspace.accounts.create"), null).forms(List.of(new Form("account-create", "accounts/create", null,
                    messages.get("workspace.accounts.create.submit"), null, List.of(
                            Field.text("name", messages.get("workspace.accounts.name"), "", messages.get("workspace.accounts.name.hint"), 120, true),
                            Field.select("marketplace", messages.get("workspace.accounts.marketplace"), "AMAZON", null,
                                    List.of(new Choice("AMAZON", marketplace(Marketplace.AMAZON)), new Choice("ETSY", marketplace(Marketplace.ETSY)))),
                            Field.select("project", messages.get("project.field"), places.get(0).value(), null, places),
                            Field.select("brandId", messages.get("project.brand.label"), "", messages.get("project.brand.hint"), brands),
                            Field.select("exportFormat", messages.get("workspace.accounts.format"), "XLSM", messages.get("workspace.accounts.format.hint"), formats))))));
        }
        List<SellerAccount> visible = access.accounts(actor);
        for (SellerAccount account : visible) {
            blocks.add(accountBlock(actor, account, admin, requirementsOn, places, formats));
        }
        if (visible.isEmpty()) {
            blocks.add(Block.of("empty", messages.get("workspace.accounts.empty.title"), messages.get("workspace.accounts.empty.text")));
        }
        return Optional.of(new Page(messages.get("workspace.accounts.heading"), messages.get("workspace.accounts.intro"), settings.tabs(viewer, ScreenId.ACCOUNTS), null,
                List.of(), List.of(), blocks));
    }

    /** The download handler independently checks current policy under the account and project locks. */
    private boolean showOriginalDownload(Actor actor, UUID projectId) {
        String policy = access.projects().storedSettings(actor, projectId).get(ProjectSettings.TRADEMARK_VERIFICATION);
        return policy == null || ProjectSettings.TrademarkVerification.LEGACY.name().equals(policy);
    }

    private Block accountBlock(Actor actor, SellerAccount account, boolean admin, boolean requirementsOn, List<Choice> places, List<Choice> formats) {
        boolean manage = access.canManage(actor, account.id());
        boolean etsy = account.marketplace() == Marketplace.ETSY;
        String project = account.projectId() == null ? null : access.projects().visibleProjects(actor).stream().filter(p -> p.id().equals(account.projectId()))
                .map(Project::name).findFirst().orElse(null);
        List<Figure> figures = new ArrayList<>(List.of(Figure.of("listings", messages.get("workspace.accounts.listings"),
                String.valueOf(listings.count(actor.clientId(), account.id())))));
        if (project != null) {
            figures.add(Figure.of("project", messages.get("project.field"), project));
        }
        figures.add(Figure.of("brand", messages.get("project.brand.label"), account.brand() == null || account.brand().isBlank() ? "—" : account.brand()));
        figures.add(Figure.of("format", messages.get("workspace.accounts.format"), format(account.exportFormat().name())));
        List<Template> all = templates.list(actor.clientId(), account.id());
        Map<TemplateKind, Integer> newest = new LinkedHashMap<>();
        for (Template t : all) {
            newest.merge(t.kind(), t.version(), Math::max);
        }
        List<List<Cell>> rows = new ArrayList<>();
        boolean canDownload = admin && manage && all.stream().anyMatch(Template::hasFile)
                && showOriginalDownload(actor, account.projectId());
        for (Template t : all) {
            Cell download = canDownload && t.hasFile()
                    ? Cell.link(messages.get("workspace.tpl.download"), "/app-api/settings/templates/" + t.id() + "/file") : Cell.text("");
            Cell reqs = requirementsOn && t.kind() == TemplateKind.AMAZON_BULK && TemplateRequirementService.applies(t)
                    ? Cell.link(messages.get("tplreq.tab.requirements"), PROJECTS + "/requirements?template=" + t.id()) : Cell.text("");
            rows.add(List.of(Cell.text(messages.get("workspace.kind." + t.kind().name().toLowerCase(Locale.ROOT))),
                    t.version() == newest.get(t.kind()) ? Cell.chip("success", "v" + t.version() + " · " + messages.get("workspace.tpl.current")) : Cell.text("v" + t.version()),
                    Cell.text(t.sourceFormat() == null ? "" : t.sourceFormat()),
                    Cell.text((t.sourceFileName() == null ? "" : t.sourceFileName()) + (t.fileSha256() == null ? "" : " " + t.fileSha256().substring(0, 12))),
                    Cell.number(String.valueOf(t.columns().size())), Cell.text(messages.dateTime(t.createdAt())), download, reqs));
        }
        BoardViews.Table table = new BoardViews.Table("templates-" + account.id(), messages.get("workspace.accounts.templates"),
                List.of(new Column(messages.get("workspace.tpl.kind"), false), new Column(messages.get("workspace.tpl.version"), false),
                        new Column(messages.get("workspace.tpl.format"), false), new Column(messages.get("workspace.tpl.file"), false),
                        new Column(messages.get("workspace.tpl.columns"), true), new Column(messages.get("workspace.tpl.created"), false),
                        new Column(messages.get("workspace.tpl.download"), false), new Column(messages.get("tplreq.tab.requirements"), false)),
                rows, etsy ? messages.get("workspace.accounts.etsy.note") : messages.get("workspace.accounts.templates.empty"));
        String title = account.name() + " · " + marketplace(account.marketplace()) + (account.enabled() ? "" : " · " + messages.get("workspace.accounts.disabled"));
        Block block = Block.of("account-" + account.id(), title, etsy && !all.isEmpty() ? messages.get("workspace.accounts.etsy.note") : null)
                .figures(figures).tables(List.of(table));
        if (admin && manage && !etsy) {
            block = block.links(List.of(new Tab(messages.get("workspace.accounts.template.upload"), "/app/import?mode=template&account=" + account.id(), false)));
        }
        if (admin && manage) {
            List<Field> fields = new ArrayList<>();
            fields.add(Field.hidden("id", account.id().toString()));
            fields.add(Field.text("name", messages.get("workspace.accounts.name"), account.name(), null, 120, true));
            if (!places.isEmpty()) {
                fields.add(Field.select("project", messages.get("project.field"), account.projectId() == null ? places.get(0).value() : account.projectId().toString(), null,
                        places));
            }
            fields.add(Field.text("brandName", messages.get("project.brand.label"), account.brand() == null ? "" : account.brand(), messages.get("project.brand.move"), 120,
                    false));
            fields.add(Field.select("exportFormat", messages.get("workspace.accounts.format"), account.exportFormat().name(), null, formats));
            fields.add(Field.checkbox("enabled", messages.get("workspace.accounts.enabled"), account.enabled(), null));
            block = block.forms(List.of(new Form("account-edit-" + account.id(), "accounts/update", messages.get("workspace.accounts.edit"),
                    messages.get("workspace.accounts.save"), null, fields)));
        }
        return block;
    }

    /** The original file of a template, byte for byte (an ADMIN's download: it may hold the seller's own data). */
    public File templateFile(Viewer viewer, UUID id) {
        Actor actor = viewer.actor();
        Template template = templates.find(actor.clientId(), id).orElseThrow(() -> new ProjectException("not-found"));
        if (!access.canManage(actor, template.accountId())) {
            throw new ProjectException(access.account(actor, template.accountId()).isPresent() ? "forbidden" : "not-found");
        }
        byte[] bytes = templates.downloadableOriginal(actor.clientId(), template).orElseThrow(() -> new ProjectException("not-found"));
        return new File("template-v" + template.version() + "." + ("XLSM".equals(template.sourceFormat()) ? "xlsm" : "xlsx"), bytes);
    }

    // ------------------------------------------------------------------ the requirements of a template

    /** One template's requirements: what was read, the marks, the columns with a filter and a page, and the history. Empty: off, or the template is not this person's. */
    public Optional<Page> requirements(Viewer viewer, UUID templateId, String level, int pageNumber, String column) {
        TemplateRequirementService service = requirements.getIfAvailable();
        if (service == null || templateId == null) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Template template = templates.find(actor.clientId(), templateId).filter(TemplateRequirementService::applies).orElse(null);
        SellerAccount account = template == null ? null : access.account(actor, template.accountId()).orElse(null);
        if (account == null) {
            return Optional.empty();
        }
        boolean manage = access.canManage(actor, account.id());
        Snapshot snapshot = service.fresh(actor.clientId(), templateId).orElse(null);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        String filter = level != null && FILTERS.contains(level.strip().toUpperCase(Locale.ROOT)) ? level.strip().toUpperCase(Locale.ROOT) : "";
        String status = snapshot == null ? "NEVER" : snapshot.coverage().status().name();
        int listingCount = service.listingCount(actor.clientId(), templateId);
        String base = PROJECTS + "/requirements?template=" + templateId;

        List<ColumnView> all = new ArrayList<>();
        for (TemplateColumn c : template.columns()) {
            all.add(view(template, c, snapshot == null ? null : snapshot.row(c.key()), emails));
        }
        List<Block> blocks = new ArrayList<>();

        // what was read of the file, and the buttons that read it again
        Block coverage = Block.of("coverage", messages.get("tplreq.coverage.heading"), null);
        boolean canRead = manage && template.hasFile();
        switch (status) {
            case "NEVER" -> coverage = Block.of("coverage", messages.get("tplreq.coverage.heading"), messages.get("tplreq.never.title") + " " + messages.get("tplreq.never.text"));
            case "FAILED" -> coverage = Block.of("coverage", messages.get("tplreq.coverage.heading"), messages.get("tplreq.failed"));
            case "NO_FILE" -> coverage = Block.of("coverage", messages.get("tplreq.coverage.heading"), messages.get("tplreq.nofile"));
            default -> {
                if (snapshot != null) {
                    coverage = coverageBlock(all, snapshot);
                }
            }
        }
        if (canRead) {
            List<Form> actions = List.of(new Form("req-refresh", "requirements/refresh", null,
                    "NEVER".equals(status) ? messages.get("tplreq.read") : messages.get("tplreq.refresh.open"),
                    "NEVER".equals(status) ? null : messages.get("tplreq.refresh.text", String.valueOf(listingCount)) + " " + messages.get("tplreq.refresh.keep"),
                    List.of(Field.hidden("template", templateId.toString()))));
            coverage = coverage.forms(actions);
            if (showOriginalDownload(actor, account.projectId())) {
                coverage = coverage.links(List.of(new Tab(messages.get("workspace.tpl.download"), "/app-api/settings/templates/" + templateId + "/file", false)));
            }
        }
        blocks.add(coverage);

        // the marks carried from the previous version, waiting for a person to say they are still right
        List<ColumnView> pending = all.stream().filter(ColumnView::needsConfirm).toList();
        if (!pending.isEmpty()) {
            int from = snapshot == null ? 0 : snapshot.rows().values().stream().filter(Row::needsConfirm).map(Row::carriedFrom).filter(java.util.Objects::nonNull)
                    .findFirst().orElse(0);
            Block block = Block.of("pending", messages.get("tplreq.pending.title", String.valueOf(pending.size())), messages.get("tplreq.pending.text", String.valueOf(from)))
                    .items(pending.stream().map(p -> new Item("pending-" + p.key(), p.header(), p.levelLabel() + (p.reason() == null || p.reason().isBlank() ? "" : " · " + p.reason()),
                            List.of())).toList());
            if (manage) {
                block = block.forms(List.of(new Form("req-confirm", "requirements/confirm", null, messages.get("tplreq.pending.confirm", String.valueOf(pending.size())), null,
                        List.of(Field.hidden("template", templateId.toString())))));
            }
            blocks.add(block);
        }

        // the form of one column
        ColumnView chosen = manage && column != null ? all.stream().filter(c -> c.key().equals(column)).findFirst().orElse(null) : null;
        if (chosen != null) {
            blocks.add(columnBlock(templateId, chosen, filter, listingCount));
        }

        // the columns, filtered and paged
        List<ColumnView> matching = all.stream().filter(r -> filter.isEmpty() || (filter.equals("UNCLEAR") ? r.levelCode().equals("NONE") : r.levelCode().equals(filter))).toList();
        int pages = Math.max(1, (matching.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int current = Math.min(Math.max(0, pageNumber), pages - 1);
        List<ColumnView> shown = matching.subList(current * PAGE_SIZE, Math.min(matching.size(), (current + 1) * PAGE_SIZE));
        List<Choice> filterChoices = List.of(new Choice("", messages.get("tplreq.filter.all")), new Choice("REQUIRED", level(Level.REQUIRED)),
                new Choice("CONDITIONAL", level(Level.CONDITIONAL)), new Choice("RECOMMENDED", level(Level.RECOMMENDED)), new Choice("OPTIONAL", level(Level.OPTIONAL)),
                new Choice("UNCLEAR", messages.get("tplreq.level.none")));
        List<List<Cell>> rows = new ArrayList<>();
        for (ColumnView c : shown) {
            String text = c.letters() + " " + c.header();
            Cell name = manage ? Cell.link(text, base + (filter.isEmpty() ? "" : "&level=" + filter) + (current == 0 ? "" : "&page=" + current) + "&column=" + encode(c.key()))
                    : Cell.text(text);
            rows.add(List.of(name, Cell.text(c.label()), Cell.chip(c.chip(), c.levelLabel() + (c.needsConfirm() ? " · " + messages.get("tplreq.needs.confirm") : "")),
                    Cell.text(c.sourceLabel() + (c.manual() && !c.by().isEmpty() ? " · " + c.by() : "")),
                    c.listSize() > 0 ? Cell.number(String.valueOf(c.listSize())) : Cell.number("—"),
                    Cell.text(c.parent() ? messages.get("tplreq.parent.yes") : "—")));
        }
        BoardViews.Table table = new BoardViews.Table("req-grid", messages.get("tplreq.table.caption"),
                List.of(new Column(messages.get("tplreq.col.column"), false), new Column(messages.get("tplreq.col.label"), false), new Column(messages.get("tplreq.col.level"), false),
                        new Column(messages.get("tplreq.col.source"), false), new Column(messages.get("tplreq.col.values"), true), new Column(messages.get("tplreq.col.parent"), false)),
                rows, messages.get("tplreq.empty.text"));
        List<Tab> pager = new ArrayList<>();
        String paged = base + (filter.isEmpty() ? "" : "&level=" + filter);
        if (current > 0) {
            pager.add(new Tab(messages.get("workspace.page.prev"), paged + (current == 1 ? "" : "&page=" + (current - 1)), false));
        }
        if (current < pages - 1) {
            pager.add(new Tab(messages.get("workspace.page.next"), paged + "&page=" + (current + 1), false));
        }
        blocks.add(Block.of("columns", messages.get("tplreq.table.heading"), messages.get("tplreq.shown", String.valueOf(shown.size()), String.valueOf(matching.size())))
                .forms(List.of(new Form("req-filter", "requirements/filter", null, messages.get("tplreq.filter.level"), null,
                        List.of(Field.hidden("template", templateId.toString()),
                                Field.select("level", messages.get("tplreq.filter.level"), filter, null, filterChoices)))))
                .tables(List.of(table)).links(pager));

        // the history
        List<List<Cell>> history = new ArrayList<>();
        if (snapshot != null) {
            for (RequirementModels.Event event : service.history(actor.clientId(), templateId, HISTORY)) {
                String change = event.from() != null || event.to() != null
                        ? messages.get("tplreq.history.change", event.from() == null ? "—" : level(event.from()), event.to() == null ? "—" : level(event.to())) : "";
                history.add(List.of(Cell.text(messages.dateTime(event.at())), Cell.text(event.by() == null ? "" : emails.getOrDefault(event.by(), "—")),
                        Cell.text(messages.get("tplreq.event." + event.kind().toLowerCase(Locale.ROOT)) + (event.columnKey() == null ? "" : " · " + event.columnKey())
                                + (change.isEmpty() ? "" : " · " + change)),
                        Cell.text(event.reason() == null ? "" : event.reason()), Cell.number(String.valueOf(event.version()))));
            }
        }
        blocks.add(Block.of("history", messages.get("tplreq.history.heading"), history.isEmpty() ? messages.get("tplreq.history.empty.text") : null)
                .tables(List.of(new BoardViews.Table("req-history", messages.get("tplreq.history.caption"),
                        List.of(new Column(messages.get("tplreq.history.col.when"), false), new Column(messages.get("tplreq.history.col.who"), false),
                                new Column(messages.get("tplreq.history.col.what"), false), new Column(messages.get("tplreq.history.col.reason"), false),
                                new Column(messages.get("tplreq.history.col.version"), true)), history, messages.get("tplreq.history.empty.text")))));

        String file = template.sourceFileName() == null ? messages.get("tplreq.nofilename") : template.sourceFileName();
        return Optional.of(new Page(messages.get("tplreq.heading"), messages.get("tplreq.subtitle", account.name(), file, String.valueOf(template.version())),
                settings.tabs(viewer, ScreenId.ACCOUNTS), null, List.of(), List.of(new Tab(messages.get("tplreq.tab.columns"), PROJECTS + "/accounts", false),
                new Tab(messages.get("tplreq.tab.requirements"), base, true)), blocks));
    }

    private Block coverageBlock(List<ColumnView> all, Snapshot snapshot) {
        RequirementModels.Coverage c = snapshot.coverage();
        int total = all.size();
        int fromFile = (int) snapshot.rows().values().stream().filter(r -> r.fileLevel() != null && r.fileLevel() != Level.UNKNOWN).count();
        int byHand = (int) all.stream().filter(ColumnView::manual).count();
        int unclear = (int) all.stream().filter(r -> r.levelCode().equals("NONE")).count();
        List<String> notes = new ArrayList<>();
        for (String code : c.unreadableLists()) {
            int colon = code.indexOf(':');
            notes.add(messages.get("tplreq.unreadable." + (colon < 0 ? code : code.substring(0, colon)).toLowerCase(Locale.ROOT), colon < 0 ? "" : code.substring(colon + 1)));
        }
        String state = c.status() != Status.READ ? "none" : unclear == 0 && notes.isEmpty() && total > 0 ? "complete" : "partial";
        List<Figure> figures = List.of(
                Figure.of("bar", messages.get("tplreq.state." + state), messages.get("tplreq.coverage.bar", String.valueOf(fromFile), String.valueOf(total), String.valueOf(unclear))),
                Figure.of("sheet", messages.get("tplreq.coverage.sheet"), c.definitionSheet() != null ? c.definitionSheet() : messages.get("tplreq.coverage.sheet.none")),
                Figure.of("manual", messages.get("tplreq.coverage.manual"), String.valueOf(byHand)),
                Figure.of("lists", messages.get("tplreq.coverage.lists"), String.valueOf(c.withList())),
                Figure.of("read", messages.get("tplreq.coverage.read"), c.readAt() == null ? "—" : messages.dateTime(c.readAt())));
        List<String> text = new ArrayList<>();
        if (state.equals("partial") && c.hasDefinition()) {
            text.add(messages.get("tplreq.partial"));
        }
        if (!c.hasDefinition()) {
            text.add(messages.get("tplreq.nodefinition.title") + " " + messages.get("tplreq.nodefinition.text"));
        }
        text.addAll(notes);
        if (!c.unmatchedNames().isEmpty()) {
            text.add(messages.get("tplreq.unmatched.summary", String.valueOf(c.unmatchedNames().size())) + ": " + String.join(", ", c.unmatchedNames()));
        }
        return Block.of("coverage", messages.get("tplreq.coverage.heading"), text.isEmpty() ? null : String.join(" ", text)).figures(figures);
    }

    private Block columnBlock(UUID templateId, ColumnView c, String filter, int listingCount) {
        List<Choice> levels = List.of(new Choice("REQUIRED", level(Level.REQUIRED)), new Choice("CONDITIONAL", level(Level.CONDITIONAL)),
                new Choice("RECOMMENDED", level(Level.RECOMMENDED)), new Choice("OPTIONAL", level(Level.OPTIONAL)));
        String current = levels.stream().anyMatch(l -> l.value().equals(c.levelCode())) ? c.levelCode() : "REQUIRED";
        String note = c.raw().isEmpty() ? null : messages.get("tplreq.drawer.file") + " " + c.raw();
        List<Form> forms = new ArrayList<>();
        forms.add(new Form("req-mark", "requirements/mark", messages.get("tplreq.drawer.title"), messages.get("tplreq.drawer.save"), null, List.of(
                Field.hidden("template", templateId.toString()), Field.hidden("column", c.key()), Field.hidden("filter", filter),
                Field.select("level", messages.get("tplreq.drawer.level"), current, null, levels),
                Field.checkbox("parent", messages.get("tplreq.drawer.parent"), c.parent(), messages.get("tplreq.drawer.parent.hint")),
                Field.text("reason", messages.get("tplreq.drawer.reason"), c.manual() && c.reason() != null ? c.reason() : "",
                        messages.get("tplreq.drawer.reason.hint", String.valueOf(listingCount)), TemplateRequirementService.REASON_MAX, true))));
        if (c.manual()) {
            forms.add(new Form("req-clear", "requirements/clear", null, messages.get("tplreq.drawer.clear"), messages.get("tplreq.drawer.clear") + ": " + c.header(), List.of(
                    Field.hidden("template", templateId.toString()), Field.hidden("column", c.key()), Field.hidden("filter", filter),
                    Field.text("reason", messages.get("tplreq.drawer.reason"), "", null, TemplateRequirementService.REASON_MAX, true))));
        }
        return Block.of("column", c.letters() + " " + c.header(), note).forms(forms);
    }

    /** One column of the template as the page says it. */
    private record ColumnView(String key, String letters, String header, String label, String levelCode, String levelLabel, String chip, String raw, String sourceLabel, int listSize,
                              boolean parent, boolean manual, boolean needsConfirm, String reason, String by) {
    }

    private ColumnView view(Template template, TemplateColumn column, Row row, Map<UUID, String> emails) {
        String label = "";
        if (template.fieldRow() >= 2 && template.headerRows().size() >= template.fieldRow() - 1) {
            List<String> above = template.headerRows().get(template.fieldRow() - 2);
            label = column.index() < above.size() && above.get(column.index()) != null ? above.get(column.index()).strip() : "";
        }
        Level level = row == null ? null : row.level();
        boolean known = level != null && level != Level.UNKNOWN;
        String chip = !known ? "warning" : level == Level.REQUIRED || level == Level.CONDITIONAL ? "info" : "neutral";
        String source = row == null || level == null && !row.manual() ? "NONE" : row.manual() ? "MANUAL" : "READ";
        List<String> values = row == null || row.validValues() == null ? List.of() : row.validValues();
        return new ColumnView(column.key(), WorkspaceTemplates.letters(column.index()), column.header() == null || column.header().isBlank() ? column.key() : column.header(),
                label, known ? level.name() : "NONE", known ? level(level) : messages.get("tplreq.level.none"), chip, row == null || row.rawText() == null ? "" : row.rawText(),
                messages.get("tplreq.source." + source.toLowerCase(Locale.ROOT)), values.size(), row != null && row.appliesToParent(), row != null && row.manual(),
                row != null && row.needsConfirm(), row == null ? null : row.reason(),
                row == null || !row.manual() || row.updatedBy() == null ? "" : emails.getOrDefault(row.updatedBy(), "—"));
    }

    private String level(Level level) {
        return messages.get("tplreq.level." + level.name().toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ the actions

    /** Does what a form of one of these pages asks, with the same answer as {@link SettingsScreen#act}. */
    public Done act(Viewer viewer, String page, String action, Map<String, String> values) {
        Actor actor = viewer.actor();
        try {
            return switch (page + "/" + action) {
                case "accounts/create" -> create(actor, values);
                case "accounts/update" -> update(actor, values);
                case "requirements/filter" -> {
                    UUID id = visibleTemplate(actor, values);
                    yield Done.ok(null, PROJECTS + "/requirements?template=" + id + (text(values, "level").isBlank() ? "" : "&level=" + encode(text(values, "level"))));
                }
                case "requirements/refresh" -> {
                    UUID id = visibleTemplate(actor, values);
                    yield Done.ok(outcome("tplreq.notice.refreshed", service().refresh(actor, id)), null);
                }
                case "requirements/mark" -> {
                    UUID id = visibleTemplate(actor, values);
                    Level chosen;
                    try {
                        chosen = Level.valueOf(text(values, "level").strip().toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        chosen = null;
                    }
                    Level finalLevel = chosen;
                    String column = text(values, "column");
                    String back = PROJECTS + "/requirements?template=" + id + (text(values, "filter").isBlank() ? "" : "&level=" + encode(text(values, "filter")));
                    yield Done.ok(outcome("tplreq.notice.marked", service().mark(actor, id, column, finalLevel, "true".equals(values.get("parent")), text(values, "reason")),
                            column, finalLevel == null ? "" : level(finalLevel)), back);
                }
                case "requirements/clear" -> {
                    UUID id = visibleTemplate(actor, values);
                    String column = text(values, "column");
                    String back = PROJECTS + "/requirements?template=" + id + (text(values, "filter").isBlank() ? "" : "&level=" + encode(text(values, "filter")));
                    yield Done.ok(outcome("tplreq.notice.cleared", service().clear(actor, id, column, text(values, "reason")), column), back);
                }
                case "requirements/confirm" -> {
                    UUID id = visibleTemplate(actor, values);
                    yield Done.ok(messages.get("tplreq.notice.confirmed", String.valueOf(service().confirm(actor, id, null))), null);
                }
                default -> new Done("missing", null, null, null);
            };
        } catch (ProjectException e) {
            return switch (e.code()) {
                case "not-found" -> new Done("missing", null, null, null);
                case "forbidden" -> new Done("forbidden", null, null, null);
                default -> Done.refused(messages.get("project.error." + e.code()));
            };
        } catch (WorkspaceException e) {
            return switch (e.code()) {
                case "template.unknown" -> new Done("missing", null, null, null);
                case "forbidden" -> new Done("forbidden", null, null, null);
                default -> Done.refused(messages.get("workspace.error." + e.code()));
            };
        }
    }

    private Done create(Actor actor, Map<String, String> values) {
        Marketplace m = WorkspaceTypes.parse(Marketplace.class, text(values, "marketplace")).orElseThrow(() -> new WorkspaceException("marketplace.unknown"));
        ExportFormat format = WorkspaceTypes.parse(ExportFormat.class, text(values, "exportFormat")).orElse(ExportFormat.XLSM);
        UUID projectId = uuid(values.get("project"));
        if (projectId == null || access.projects().visibleProjects(actor).stream().noneMatch(p -> p.id().equals(projectId))) {
            throw new ProjectException("not-found");
        }
        SellerAccount created = projects.createAccount(actor, m, text(values, "name"), format, projectId, uuid(values.get("brandId")));
        if (m == Marketplace.ETSY) {
            templateService.ensureEtsy(actor.clientId(), created.id());
        }
        return Done.ok(messages.get("workspace.accounts.created"), null);
    }

    private Done update(Actor actor, Map<String, String> values) {
        UUID id = uuid(values.get("id"));
        SellerAccount current = id == null ? null : access.account(actor, id).orElse(null);
        if (current == null) {
            throw new ProjectException("not-found");
        }
        if (!access.canManage(actor, id)) {
            throw new ProjectException("forbidden");
        }
        ExportFormat format = WorkspaceTypes.parse(ExportFormat.class, text(values, "exportFormat")).orElse(ExportFormat.XLSM);
        // the free-text brand follows the brand row (ADR-066): the form has a name to pick it by
        if (!accounts.update(actor.clientId(), id, text(values, "name"), current.brand() == null ? "" : current.brand(), format, "true".equals(values.get("enabled")))) {
            throw new ProjectException("not-found");
        }
        if (values.containsKey("project") || values.containsKey("brandName")) {
            projects.assignAccountByBrandName(actor, id, uuid(values.get("project")), values.get("brandName"));
        }
        return Done.ok(messages.get("workspace.accounts.saved"), null);
    }

    private UUID visibleTemplate(Actor actor, Map<String, String> values) {
        UUID id = uuid(values.get("template"));
        Template template = id == null ? null : templates.find(actor.clientId(), id).filter(TemplateRequirementService::applies).orElse(null);
        if (template == null || access.account(actor, template.accountId()).isEmpty()) {
            throw new ProjectException("not-found");
        }
        return id;
    }

    private TemplateRequirementService service() {
        TemplateRequirementService service = requirements.getIfAvailable();
        if (service == null) {
            throw new ProjectException("not-found");
        }
        return service;
    }

    private String outcome(String key, TemplateRequirementService.Outcome outcome, String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add(String.valueOf(outcome.listings()));
        return messages.get(key, all.toArray());
    }

    // ------------------------------------------------------------------ small parts

    private String marketplace(Marketplace marketplace) {
        return messages.get("workspace.marketplace." + marketplace.name().toLowerCase(Locale.ROOT));
    }

    private String format(String code) {
        return messages.get("workspace.format." + code.toLowerCase(Locale.ROOT));
    }

    private static String text(Map<String, String> values, String key) {
        String value = values.get(key);
        return value == null ? "" : value;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
