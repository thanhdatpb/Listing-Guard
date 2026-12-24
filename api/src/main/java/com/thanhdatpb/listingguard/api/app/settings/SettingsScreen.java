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
import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.project.ManagedScope;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.Scope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * "Cài đặt · Dự án": the projects, the people of a project and its brands (ADR-066), the pages of the Console that an OWNER, an ADMIN and a lead run. Who may open
 * each page and who may do each thing is the rule of the Console's own ({@link ScreenAccess}, {@link ProjectService}); this class only writes what is shown and calls
 * the same service for what is done. A page that the person may not open is empty; a project they may not see is a 404 and a thing they may not do is a 403.
 */
@Service
@AppNavEnabled
@ProjectsEnabled
public class SettingsScreen {

    private static final String PROJECTS = "/app/projects";

    private final ScreenAccess screens;
    private final ProjectAccess rules;
    private final ProjectService projects;
    private final ProjectStore store;
    private final WorkspaceAccounts accounts;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final Environment environment;
    private final ObjectProvider<ReviewTransitions> review;
    private final ObjectProvider<DashboardReader> boards;
    private final ObjectProvider<SkuPatterns> skuPatterns;
    private final AdminMenu menu;

    SettingsScreen(ScreenAccess screens, ProjectAccess rules, ProjectService projects, ProjectStore store, WorkspaceAccounts accounts, ConsoleAccountRoles roles,
                   ConsoleMessages messages, Environment environment, ObjectProvider<ReviewTransitions> review, ObjectProvider<DashboardReader> boards,
                   ObjectProvider<SkuPatterns> skuPatterns, AdminMenu menu) {
        this.screens = screens;
        this.rules = rules;
        this.projects = projects;
        this.store = store;
        this.accounts = accounts;
        this.roles = roles;
        this.messages = messages;
        this.environment = environment;
        this.review = review;
        this.boards = boards;
        this.skuPatterns = skuPatterns;
        this.menu = menu;
    }

    // ------------------------------------------------------------------ the pages

    /** The projects of the client and the form that makes one. Empty: this person may not open the page. */
    public Optional<Page> projects(Viewer viewer) {
        if (!screens.open(viewer, ScreenId.PROJECTS)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Map<UUID, ProjectStore.Summary> summaries = store.summaries(actor.clientId());
        List<List<Cell>> rows = new ArrayList<>();
        for (Project project : rules.visibleProjects(actor)) {
            ProjectStore.Summary summary = summaries.getOrDefault(project.id(), new ProjectStore.Summary(0, 0, 0));
            rows.add(List.of(Cell.link(project.name(), PROJECTS + "?id=" + project.id()), Cell.text(project.code()), status(project.enabled()),
                    Cell.number(String.valueOf(summary.accounts())), Cell.number(String.valueOf(summary.brands()), PROJECTS + "/brands?project=" + project.id()),
                    Cell.number(String.valueOf(summary.members()), PROJECTS + "/members?project=" + project.id())));
        }
        BoardViews.Table table = new BoardViews.Table("projects", messages.get("project.table.caption"),
                List.of(new Column(messages.get("project.name"), false), new Column(messages.get("project.code"), false), new Column(messages.get("project.status"), false),
                        new Column(messages.get("project.accounts"), true), new Column(messages.get("project.brands"), true), new Column(messages.get("project.members"), true)),
                rows, messages.get("project.empty.text"));
        Form create = new Form("project-create", "projects/create", messages.get("project.create"), messages.get("project.create.submit"), null,
                List.of(Field.text("name", messages.get("project.name"), "", null, ProjectStore.NAME_MAX, true),
                        Field.text("code", messages.get("project.code"), "", messages.get("project.code.hint"), ProjectStore.CODE_MAX, false),
                        Field.text("description", messages.get("project.description"), "", null, ProjectStore.DESCRIPTION_MAX, false)));
        return Optional.of(new Page(messages.get("project.heading"), messages.get("project.intro"), tabs(viewer, ScreenId.PROJECTS), null, List.of(), List.of(),
                List.of(Block.of("projects", messages.get("project.heading"), null).tables(List.of(table)),
                        Block.of("create", messages.get("project.create"), null).forms(List.of(create)))));
    }

    /** One project: its record, switching it off and its settings. Empty: the page is closed to this person or the project is not theirs to see. */
    public Optional<Page> project(Viewer viewer, UUID id) {
        if (!screens.open(viewer, ScreenId.PROJECTS)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Optional<Project> found = projects.project(actor, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Project project = found.get();
        Map<String, String> values = projects.settings(actor, id);
        List<Field> fields = new ArrayList<>();
        fields.add(Field.hidden("id", id.toString()));
        for (ProjectSettings.Definition definition : shownSettings()) {
            String label = messages.get("project.setting." + definition.key());
            String hint = messages.get("project.setting." + definition.key() + ".hint");
            String value = values.getOrDefault(definition.key(), definition.defaultValue());
            switch (definition.type()) {
                case ENUM -> fields.add(Field.select(definition.key(), label, value, hint, definition.allowed().stream()
                        .map(option -> new Choice(option, messages.get("project.setting." + definition.key() + "." + option))).toList()));
                case BOOLEAN -> fields.add(Field.checkbox(definition.key(), label, "true".equals(value), hint));
                default -> fields.add(Field.text(definition.key(), label, value, hint, 500, false));
            }
        }
        ProjectStore.Summary summary = store.summaries(actor.clientId()).getOrDefault(id, new ProjectStore.Summary(0, 0, 0));
        Form edit = new Form("project-edit", "projects/update", messages.get("project.record"), messages.get("project.save"), null,
                List.of(Field.hidden("id", id.toString()), Field.text("name", messages.get("project.name"), project.name(), null, ProjectStore.NAME_MAX, true),
                        Field.text("code", messages.get("project.code"), project.code(), messages.get("project.code.hint"), ProjectStore.CODE_MAX, true),
                        Field.text("description", messages.get("project.description"), project.description() == null ? "" : project.description(), null,
                                ProjectStore.DESCRIPTION_MAX, false),
                        Field.checkbox("enabled", messages.get("project.enabled"), project.enabled(), messages.get("project.enabled.hint"))));
        Form settings = new Form("project-settings", "projects/settings", messages.get("project.settings"), messages.get("project.settings.save"), null, fields);
        List<Tab> links = new ArrayList<>(List.of(new Tab(messages.get("nav.project.members"), PROJECTS + "/members?project=" + id, false),
                new Tab(messages.get("nav.project.brands"), PROJECTS + "/brands?project=" + id, false)));
        if (skuPatterns.getIfAvailable() != null) {
            links.add(new Tab(messages.get("sku.pattern.title"), PROJECTS + "/sku-patterns?project=" + id, false));
        }
        if (environment.getProperty("listing-guard.trademark.noise-reduction.enabled", Boolean.class, false)) {
            links.add(new Tab(messages.get("niceclass.title"), PROJECTS + "/nice-classes?project=" + id, false));
        }
        return Optional.of(new Page(project.name(), messages.get("project.detail.intro"), tabs(viewer, ScreenId.PROJECTS), id.toString(), List.of(), links,
                List.of(Block.of("record", messages.get("project.record"), null).figures(List.of(
                                Figure.of("status", messages.get("project.status"), messages.get(project.enabled() ? "project.on" : "project.off")),
                                Figure.of("accounts", messages.get("project.accounts"), String.valueOf(summary.accounts())),
                                Figure.of("brands", messages.get("project.brands"), String.valueOf(summary.brands())),
                                Figure.of("members", messages.get("project.members"), String.valueOf(summary.members())))).forms(List.of(edit)),
                        Block.of("settings", messages.get("project.settings"), messages.get("project.settings.intro")).forms(List.of(settings)))));
    }

    /** The people of one project, adding a person and moving the listings of one to another with a preview first. Empty: the page is closed to this person. */
    public Optional<Page> members(Viewer viewer, String project, String from, String to) {
        if (!screens.open(viewer, ScreenId.PROJECT_MEMBERS)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Optional<Scope> scope = scopeOf(actor, project, Operation.MANAGE_MEMBERS);
        if (scope.isEmpty()) {
            return Optional.empty();
        }
        UUID id = scope.get().selected();
        List<Member> members = projects.members(actor, id);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<Choice> explained = roleChoices(members.stream().anyMatch(member -> member.role() == ProjectRole.DESIGNER));
        // beside a person who has a role already the names are enough
        List<Choice> roleChoices = explained.stream().map(choice -> new Choice(choice.value(), choice.label())).toList();
        List<Item> items = new ArrayList<>();
        for (Member member : members) {
            List<Form> forms = new ArrayList<>();
            boolean investigator = member.consoleRole() == com.thanhdatpb.listingguard.api.console.ConsoleRole.TRADEMARK_REVIEWER;
            if (!investigator) {
                forms.add(new Form("role-" + member.accountId(), "members/role", messages.get("project.members.role"), messages.get("project.members.change"), null,
                    List.of(Field.hidden("project", id.toString()), Field.hidden("account", member.accountId().toString()),
                            Field.select("role", messages.get("project.members.role"), member.role().name(), null, roleChoices))));
            }
            if (!member.accountId().equals(actor.accountId())) {
                String toggle = member.enabled() ? "disable" : "enable";
                forms.add(new Form(toggle + "-" + member.accountId(), "members/" + toggle, null, messages.get("project.members." + toggle), null,
                        List.of(Field.hidden("project", id.toString()), Field.hidden("account", member.accountId().toString()))));
                forms.add(new Form("remove-" + member.accountId(), "members/remove", null, messages.get("project.members.remove"), member.email(),
                        List.of(Field.hidden("project", id.toString()), Field.hidden("account", member.accountId().toString()))));
            }
            items.add(new Item("member-" + member.accountId(), member.email(),
                    (investigator ? messages.get("app.role.trademark_reviewer") : roleLabel(member.role())) + (member.enabled() ? "" : " · " + messages.get("project.members.disabled")) + " · " + messages.get("project.members.since") + " " + messages.dateTime(member.since()), forms));
        }
        Form add = new Form("member-add", "members/add", messages.get("project.members.add"), messages.get("project.members.add.submit"), null,
                List.of(Field.hidden("project", id.toString()),
                        Field.text("email", messages.get("project.members.email"), "", messages.get("project.members.add.hint"), 254, true),
                        Field.select("role", messages.get("project.members.role"), ProjectRole.SELLER.name(), null, explained)));
        List<Choice> givers = members.stream().map(m -> new Choice(m.accountId().toString(), m.email())).toList();
        List<Choice> receivers = members.stream().filter(Member::canOwnListings).map(m -> new Choice(m.accountId().toString(), m.email())).toList();
        List<Form> transfer = new ArrayList<>();
        transfer.add(new Form("transfer-preview", "members/preview", messages.get("project.transfer"), messages.get("project.transfer.preview"), null,
                List.of(Field.hidden("project", id.toString()),
                        Field.select("from", messages.get("project.transfer.from"), from == null ? "" : from, null, givers),
                        Field.select("to", messages.get("project.transfer.to"), to == null ? "" : to, null, receivers))));
        String note = null;
        UUID fromId = uuid(from);
        UUID toId = uuid(to);
        if (fromId != null && toId != null) {
            try {
                ProjectService.TransferPreview preview = projects.previewTransfer(actor, id, fromId, toId);
                note = messages.get("project.transfer.preview.text", preview.listings(), emails.getOrDefault(fromId, ""), emails.getOrDefault(toId, ""));
                if (preview.listings() > 0) {
                    transfer.add(new Form("transfer-apply", "members/transfer", null, messages.get("project.transfer.apply"), note,
                            List.of(Field.hidden("project", id.toString()), Field.hidden("from", fromId.toString()), Field.hidden("to", toId.toString()))));
                }
            } catch (ProjectException e) {
                note = messages.get("project.error." + e.code());
            }
        }
        List<List<Cell>> history = projects.transfers(actor, id).stream().map(t -> List.of(Cell.text(messages.dateTime(t.at())),
                Cell.text(t.from() == null ? "" : emails.getOrDefault(t.from(), "")), Cell.text(t.to() == null ? "" : emails.getOrDefault(t.to(), "")),
                Cell.text(t.movedBy() == null ? "" : emails.getOrDefault(t.movedBy(), "")), Cell.number(String.valueOf(t.listings())))).toList();
        BoardViews.Table table = new BoardViews.Table("transfer-history", messages.get("project.transfer.history"),
                List.of(new Column(messages.get("project.transfer.when"), false), new Column(messages.get("project.transfer.from"), false),
                        new Column(messages.get("project.transfer.to"), false), new Column(messages.get("project.transfer.by"), false),
                        new Column(messages.get("project.transfer.count"), true)), history, messages.get("project.transfer.history.empty"));
        String projectName = scope.get().selectedProject().map(Project::name).orElse("");
        return Optional.of(new Page(messages.get("project.members.heading"), messages.get("project.members.intro", projectName),
                tabs(viewer, ScreenId.PROJECT_MEMBERS), id.toString(), picker(scope.get()), List.of(),
                List.of(Block.of("members", messages.get("project.members.caption"), members.isEmpty() ? messages.get("project.members.empty.text") : null).items(items),
                        Block.of("add", messages.get("project.members.add"), null).forms(List.of(add)),
                        Block.of("transfer", messages.get("project.transfer"), messages.get("project.transfer.intro") + (note == null ? "" : " " + note))
                                .forms(transfer).tables(List.of(table)))));
    }

    /** The brands of one project and the accounts that still have none. Empty: the page is closed to this person. */
    public Optional<Page> brands(Viewer viewer, String project) {
        if (!screens.open(viewer, ScreenId.PROJECT_BRANDS)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Optional<Scope> scope = scopeOf(actor, project, Operation.MANAGE_BRANDS);
        if (scope.isEmpty()) {
            return Optional.empty();
        }
        UUID id = scope.get().selected();
        List<SellerAccount> inProject = accounts.list(actor.clientId(), List.of(id));
        List<Brand> brands = projects.brands(actor, id);
        List<Choice> choices = brands.stream().filter(Brand::enabled).map(b -> new Choice(b.id().toString(), b.name() + " (" + b.code() + ")")).toList();
        List<Item> loose = projects.accountsWithoutBrand(actor, id).stream().map(account -> new Item("loose-" + account.id(), account.name(), account.brand(),
                List.of(new Form("assign-" + account.id(), "brands/assign", messages.get("project.brands.assign"), messages.get("project.brands.assign"), null,
                        List.of(Field.hidden("project", id.toString()), Field.hidden("account", account.id().toString()),
                                Field.select("brand", messages.get("project.brands.name"), "", null, choices)))))).toList();
        List<Item> items = new ArrayList<>();
        for (Brand brand : brands) {
            String attached = String.join(", ", inProject.stream().filter(a -> brand.id().equals(a.brandId())).map(SellerAccount::name).toList());
            items.add(new Item("brand-" + brand.id(), brand.name() + " (" + brand.code() + ")",
                    messages.get(brand.enabled() ? "project.on" : "project.off") + " · " + messages.get("project.brands.accounts") + ": " + (attached.isEmpty() ? "—" : attached),
                    List.of(new Form("brand-edit-" + brand.id(), "brands/update", messages.get("project.brands.edit"), messages.get("project.save"), null,
                            List.of(Field.hidden("project", id.toString()), Field.hidden("brand", brand.id().toString()),
                                    Field.text("name", messages.get("project.brands.name"), brand.name(), null, ProjectStore.NAME_MAX, true),
                                    Field.text("code", messages.get("project.brands.code"), brand.code(), messages.get("project.brands.code.hint"), ProjectStore.CODE_MAX, true),
                                    Field.checkbox("enabled", messages.get("project.brands.enabled"), brand.enabled(), null))))));
        }
        Form create = new Form("brand-create", "brands/create", messages.get("project.brands.create"), messages.get("project.brands.create.submit"), null,
                List.of(Field.hidden("project", id.toString()), Field.text("name", messages.get("project.brands.name"), "", null, ProjectStore.NAME_MAX, true),
                        Field.text("code", messages.get("project.brands.code"), "", messages.get("project.brands.code.hint"), ProjectStore.CODE_MAX, false)));
        List<Block> blocks = new ArrayList<>();
        if (!loose.isEmpty()) {
            blocks.add(Block.of("loose", messages.get("project.brands.loose.title", loose.size()), messages.get("project.brands.loose.text")).items(loose));
        }
        blocks.add(Block.of("brands", messages.get("project.brands.caption"), brands.isEmpty() ? messages.get("project.brands.empty.text") : null).items(items));
        blocks.add(Block.of("create", messages.get("project.brands.create"), null).forms(List.of(create)));
        String projectName = scope.get().selectedProject().map(Project::name).orElse("");
        return Optional.of(new Page(messages.get("project.brands.heading"), messages.get("project.brands.intro", projectName), tabs(viewer, ScreenId.PROJECT_BRANDS),
                id.toString(), picker(scope.get()), List.of(), blocks));
    }

    // ------------------------------------------------------------------ the actions

    /**
     * Does what a form of a page asks. The answer says what happened; a thing the person may not do is {@code forbidden} and a project they may not see is
     * {@code missing}, and the caller turns those into 403 and 404.
     */
    public Done act(Viewer viewer, String page, String action, Map<String, String> values) {
        Actor actor = viewer.actor();
        try {
            return switch (page + "/" + action) {
                case "projects/create" -> {
                    requireCreator(actor);
                    Project created = projects.createProject(actor, text(values, "name"), text(values, "code"), text(values, "description"));
                    yield Done.ok(messages.get("project.created"), PROJECTS + "?id=" + created.id());
                }
                case "projects/update" -> {
                    requireCreator(actor);
                    projects.updateProject(actor, requiredId(values, "id"), text(values, "name"), text(values, "code"), text(values, "description"), bool(values, "enabled"));
                    yield Done.ok(messages.get("project.saved"), null);
                }
                case "projects/settings" -> {
                    requireCreator(actor);
                    UUID id = requiredId(values, "id");
                    for (ProjectSettings.Definition definition : shownSettings()) {
                        if (values.containsKey(definition.key())) {
                            projects.putSetting(actor, id, definition.key(), values.get(definition.key()));
                        }
                    }
                    yield Done.ok(messages.get("project.settings.saved"), null);
                }
                case "members/add" -> {
                    UUID id = managed(actor, values, Operation.MANAGE_MEMBERS);
                    projects.putMember(actor, id, text(values, "email"), role(values));
                    yield Done.ok(messages.get("project.members.added"), null);
                }
                case "members/role" -> {
                    UUID id = managed(actor, values, Operation.MANAGE_MEMBERS);
                    String email = roles.emails(actor.clientId()).get(requiredId(values, "account"));
                    if (email == null) {
                        throw new ProjectException("not-found");
                    }
                    projects.putMember(actor, id, email, role(values));
                    yield Done.ok(messages.get("project.members.changed"), null);
                }
                case "members/enable", "members/disable" -> {
                    UUID id = managed(actor, values, Operation.MANAGE_MEMBERS);
                    projects.setMemberEnabled(actor, id, requiredId(values, "account"), "enable".equals(action));
                    yield Done.ok(messages.get("project.members.changed"), null);
                }
                case "members/remove" -> {
                    UUID id = managed(actor, values, Operation.MANAGE_MEMBERS);
                    projects.removeMember(actor, id, requiredId(values, "account"));
                    yield Done.ok(messages.get("project.members.removed"), null);
                }
                // step one of a move: the page of the project then says how many listings would move, and offers the move
                case "members/preview" -> {
                    UUID id = managed(actor, values, Operation.MANAGE_MEMBERS);
                    yield Done.ok(null, PROJECTS + "/members?project=" + id + "&from=" + requiredId(values, "from") + "&to=" + requiredId(values, "to"));
                }
                case "members/transfer" -> {
                    UUID id = managed(actor, values, Operation.MANAGE_MEMBERS);
                    int moved = projects.transfer(actor, id, requiredId(values, "from"), requiredId(values, "to"));
                    yield Done.ok(messages.get("project.transfer.done", moved), PROJECTS + "/members?project=" + id);
                }
                case "brands/create" -> {
                    UUID id = managed(actor, values, Operation.MANAGE_BRANDS);
                    projects.createBrand(actor, id, text(values, "name"), text(values, "code"));
                    yield Done.ok(messages.get("project.brands.created"), null);
                }
                case "brands/update" -> {
                    managed(actor, values, Operation.MANAGE_BRANDS);
                    projects.updateBrand(actor, requiredId(values, "brand"), text(values, "name"), text(values, "code"), bool(values, "enabled"));
                    yield Done.ok(messages.get("project.brands.saved"), null);
                }
                case "brands/assign" -> {
                    UUID id = managed(actor, values, Operation.MANAGE_BRANDS);
                    projects.assignAccount(actor, requiredId(values, "account"), id, requiredId(values, "brand"));
                    yield Done.ok(messages.get("project.brands.assigned"), null);
                }
                default -> new Done("missing", null, null, null);
            };
        } catch (ProjectException e) {
            return refusal(e);
        }
    }

    /** What a refusal of the projects says to the person: 404 for what they may not see, 403 for what they may not do, else the sentence of its code. */
    Done refusal(ProjectException refused) {
        return switch (refused.code()) {
            case "not-found" -> new Done("missing", null, null, null);
            case "forbidden" -> new Done("forbidden", null, null, null);
            default -> Done.refused(messages.get("project.error." + refused.code()));
        };
    }

    // ------------------------------------------------------------------ small parts

    private static void requireCreator(Actor actor) {
        if (!ProjectService.mayCreate(actor)) {
            throw new ProjectException("forbidden");
        }
    }

    /** The project of a form, if the person may manage it in this way: a thing is not done for a person who only sees the project. */
    private UUID managed(Actor actor, Map<String, String> values, Operation operation) {
        return ManagedScope.of(rules, actor, values.get("project"), operation).orElseThrow(() -> new ProjectException("forbidden")).selected();
    }

    /** The scope of a page that works on one project, or empty when the person manages none or may not see the one they asked for. */
    private Optional<Scope> scopeOf(Actor actor, String project, Operation operation) {
        try {
            return ManagedScope.of(rules, actor, project, operation);
        } catch (ProjectException e) {
            return Optional.empty();
        }
    }

    private List<Choice> picker(Scope scope) {
        return scope.projects().size() < 2 ? List.of() : scope.projects().stream()
                .map(project -> new Choice(project.id().toString(), project.enabled() ? project.name() : project.name() + " (" + messages.get("project.off") + ")")).toList();
    }

    /** The pages of the settings this person may open: the menu "Quản trị" of an OWNER and an ADMIN (ADR-126), a plain list for a lead. */
    List<Tab> tabs(Viewer viewer, ScreenId current) {
        if (ScreenAccess.administers(viewer)) {
            return menu.tabs(viewer, current);
        }
        List<Tab> tabs = new ArrayList<>();
        addTab(tabs, viewer, ScreenId.PROJECTS, PROJECTS, current);
        addTab(tabs, viewer, ScreenId.PROJECT_MEMBERS, PROJECTS + "/members", current);
        addTab(tabs, viewer, ScreenId.PROJECT_BRANDS, PROJECTS + "/brands", current);
        addTab(tabs, viewer, ScreenId.ACCOUNTS, PROJECTS + "/accounts", current);
        addTab(tabs, viewer, ScreenId.RULE_PROFILE, PROJECTS + "/rules", current);
        addTab(tabs, viewer, ScreenId.QUALITY, AdminQuality.PAGE, current);
        addTab(tabs, viewer, ScreenId.ERROR_HINTS, PROJECTS + "/hints", current);
        addTab(tabs, viewer, ScreenId.WATCHLIST, PROJECTS + "/watchlist", current);
        addTab(tabs, viewer, ScreenId.AUDIT, PROJECTS + "/audit", current);
        addTab(tabs, viewer, ScreenId.API_KEYS, PROJECTS + "/keys", current);
        return tabs;
    }

    private void addTab(List<Tab> tabs, Viewer viewer, ScreenId screen, String href, ScreenId current) {
        if (screens.open(viewer, screen)) {
            tabs.add(new Tab(messages.get(screen.labelKey()), href, screen == current));
        }
    }

    /** The settings a project shows: the ones that exist only where the review and the boards do come in the places they had on the Console's page. */
    private List<ProjectSettings.Definition> shownSettings() {
        List<ProjectSettings.Definition> shown = new ArrayList<>();
        if (review.getIfAvailable() != null) {
            shown.add(ProjectSettings.REVIEW_REQUIRED_DEFINITION);
        }
        shown.addAll(ProjectSettings.all());
        if (boards.getIfAvailable() != null) {
            shown.add(ProjectSettings.DASHBOARD_PEOPLE_DEFINITION);
        }
        return shown;
    }

    private Cell status(boolean enabled) {
        return Cell.chip(enabled ? "success" : "warning", messages.get(enabled ? "project.on" : "project.off"));
    }

    String roleLabel(ProjectRole role) {
        return messages.get("project.role." + role.name().toLowerCase(Locale.ROOT));
    }

    /**
     * The roles a person can be given in a project, each with one line that says what it means. DESIGNER (ADR-111) is offered only while "Kiểm thiết kế" is on, or
     * where somebody has it already: off, the role would give nothing at all.
     */
    List<Choice> roleChoices(boolean designers) {
        return Stream.of(ProjectRole.values()).filter(role -> role != ProjectRole.DESIGNER || designers || screens.designCheck())
                .map(role -> new Choice(role.name(), roleLabel(role), messages.get("project.role." + role.name().toLowerCase(Locale.ROOT) + ".hint"))).toList();
    }

    static ProjectRole role(Map<String, String> values) {
        return ProjectRole.parse(values.get("role")).orElseThrow(() -> new ProjectException("not-found"));
    }

    private static String text(Map<String, String> values, String key) {
        String value = values.get(key);
        return value == null ? "" : value;
    }

    private static boolean bool(Map<String, String> values, String key) {
        return "true".equals(values.get(key)) || "on".equals(values.get(key));
    }

    static UUID requiredId(Map<String, String> values, String key) {
        UUID id = uuid(values.get(key));
        if (id == null) {
            throw new ProjectException("not-found");
        }
        return id;
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
