package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexStore;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Choice;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Done;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Field;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Form;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Tab;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Table;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore.Placed;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * "Quản trị · Mọi người" (ADR-126): every account of the client in one table, with its projects, its role in each and the listings it is in charge of, and a form
 * that puts a person in a project. The page of the members of one project stays where the rest is done; adding goes through the same
 * {@link ProjectService#putMember}, with its rules and its line in the log.
 *
 * <p>"Đang khóa" is a membership that was paused: an account as a whole cannot be locked. An OWNER and an ADMIN see every project without being in one, so they are
 * never counted as people without a project.
 */
@Service
@AppNavEnabled
@ProjectsEnabled
public class AdminPeople {

    static final String PAGE = "/app/admin/people";
    /** The filter "Chưa có project" in the address, and the filter "Đang khóa". */
    static final String WITHOUT = "none";
    static final String LOCKED = "locked";
    /** The lines of the table on one page; the lines of a person are never on two. */
    static final int PAGE_LINES = 100;
    /** Up to so many people are offered in a list; a larger company types the e-mail. */
    static final int MAX_CHOICES = 200;

    /** One person of the client: the account (the first of its rows), its memberships, and the lines of the table about it. */
    private record Person(Placed account, List<Placed> places, List<List<Cell>> lines) {

        boolean without() {
            return places.isEmpty() && !everywhere(account);
        }

        boolean locked() {
            return places.stream().anyMatch(place -> !place.enabled());
        }
    }

    private final ScreenAccess screens;
    private final ProjectAccess rules;
    private final ProjectService projects;
    private final ProjectStore store;
    private final ListingIndexStore listings;
    private final SettingsScreen settings;
    private final ConsoleMessages messages;
    private final AdminMenu menu;

    AdminPeople(ScreenAccess screens, ProjectAccess rules, ProjectService projects, ProjectStore store, ListingIndexStore listings, SettingsScreen settings,
                ConsoleMessages messages, AdminMenu menu) {
        this.screens = screens;
        this.rules = rules;
        this.projects = projects;
        this.store = store;
        this.listings = listings;
        this.settings = settings;
        this.messages = messages;
        this.menu = menu;
    }

    /** Whether a form of this page is one of the forms of this class. */
    public static boolean handles(String page) {
        return "people".equals(page);
    }

    // ------------------------------------------------------------------ the page

    /**
     * @param show   {@code none} for the people without a project, {@code locked} for the ones with a paused membership, else everybody
     * @param person the account the form starts with, as the link beside a person without a project says it; one that is not of the client is left out
     */
    public Optional<Page> page(Viewer viewer, String show, String person, int pageNumber) {
        if (!screens.open(viewer, ScreenId.PEOPLE)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        List<Project> visible = rules.visibleProjects(actor);
        Map<UUID, Map<UUID, Long>> inCharge = listings.inCharge(viewer.clientId(), visible.stream().map(Project::id).toList());
        Map<UUID, List<Placed>> byAccount = store.people(viewer.clientId()).stream().collect(Collectors.groupingBy(Placed::accountId, LinkedHashMap::new,
                Collectors.toList()));
        List<Person> people = byAccount.values().stream().map(rows -> person(rows, visible, inCharge.getOrDefault(rows.get(0).accountId(), Map.of()))).toList();
        String shown = WITHOUT.equals(show) || LOCKED.equals(show) ? show : "";
        List<Person> without = people.stream().filter(Person::without).toList();
        List<Person> locked = people.stream().filter(Person::locked).toList();
        List<Tab> filters = List.of(filter("all", "", shown, people.size()), filter(WITHOUT, WITHOUT, shown, without.size()),
                filter(LOCKED, LOCKED, shown, locked.size()));
        return Optional.of(new Page(messages.get("admin.nav.people"), messages.get("admin.people.intro"), menu.tabs(viewer, ScreenId.PEOPLE), null, List.of(), filters,
                List.of(add(actor, people, visible, person, shown),
                        table(WITHOUT.equals(shown) ? without : LOCKED.equals(shown) ? locked : people, shown, pageNumber))));
    }

    private Tab filter(String name, String value, String shown, int count) {
        return new Tab(messages.get("admin.people.filter." + name, count), address(value), value.equals(shown));
    }

    private static String address(String show) {
        return show.isEmpty() ? PAGE : PAGE + "?show=" + show;
    }

    // ------------------------------------------------------------------ the table

    /** The accounts that see every project of the client without being in it. */
    private static boolean everywhere(Placed account) {
        return account.consoleRole() == ConsoleRole.OWNER || account.consoleRole() == ConsoleRole.ADMIN;
    }

    private Person person(List<Placed> rows, List<Project> visible, Map<UUID, Long> inCharge) {
        Placed account = rows.get(0);
        Map<UUID, Placed> places = new LinkedHashMap<>();
        // an OWNER runs every project: being put in one, or paused there, changes nothing for them
        if (account.consoleRole() != ConsoleRole.OWNER) {
            rows.stream().filter(row -> row.projectId() != null).forEach(row -> places.put(row.projectId(), row));
        }
        List<List<Cell>> lines = new ArrayList<>();
        if (places.isEmpty()) {
            if (everywhere(account)) {
                long all = inCharge.values().stream().mapToLong(Long::longValue).sum();
                lines.add(line(account, Cell.text(messages.get("admin.people.every")), role(account, null), "open", all, "all"));
                return new Person(account, List.of(), lines);
            }
            lines.add(line(account, Cell.link(messages.get("admin.people.put"), address(WITHOUT) + "&person=" + account.accountId()), "", WITHOUT, 0, null));
        }
        for (Project project : visible) {
            Placed place = places.get(project.id());
            long count = inCharge.getOrDefault(project.id(), 0L);
            if (place == null && count == 0) {
                continue;
            }
            // listings stay with a person who was taken out of the project until somebody moves them
            String state = place != null ? place.enabled() ? "open" : LOCKED : everywhere(account) ? "open" : "left";
            lines.add(line(account, Cell.link(project.enabled() ? project.name() : project.name() + " (" + messages.get("project.off") + ")",
                    "/app/projects/members?project=" + project.id()), role(account, place), state, count, project.id().toString()));
        }
        return new Person(account, List.copyOf(places.values()), lines);
    }

    private List<Cell> line(Placed account, Cell project, String role, String state, long count, String projectOfList) {
        return List.of(Cell.text(name(account)), Cell.text(messages.get("app.role." + account.consoleRole().name().toLowerCase(Locale.ROOT))), project,
                Cell.text(role.isEmpty() ? "—" : role), Cell.chip("open".equals(state) ? "neutral" : "warning", messages.get("admin.people.state." + state)),
                count == 0 ? Cell.number("0") : Cell.number(String.valueOf(count),
                        "/app/listings?tab=ALL&project=" + projectOfList + "&owner=" + account.accountId() + "&issue=all&account="));
    }

    /** What a person does in a project: an OWNER is a lead of every one, and an account that investigates trademarks does that and not the work of its role there. */
    private String role(Placed account, Placed place) {
        if (account.consoleRole() == ConsoleRole.OWNER) {
            return settings.roleLabel(ProjectRole.LEAD);
        }
        if (place == null) {
            return "";
        }
        return account.consoleRole() == ConsoleRole.TRADEMARK_REVIEWER ? messages.get("app.role.trademark_reviewer") : settings.roleLabel(place.role());
    }

    private static String name(Placed account) {
        return account.displayName() == null || account.displayName().isBlank() ? account.email() : account.displayName().strip() + " · " + account.email();
    }

    private Block table(List<Person> people, String shown, int pageNumber) {
        List<List<List<Cell>>> pages = new ArrayList<>(List.of(new ArrayList<>()));
        for (Person person : people) {
            if (!pages.getLast().isEmpty() && pages.getLast().size() + person.lines().size() > PAGE_LINES) {
                pages.add(new ArrayList<>());
            }
            pages.getLast().addAll(person.lines());
        }
        int current = Math.min(Math.max(0, pageNumber), pages.size() - 1);
        String title = messages.get("admin.group.people");
        Table table = new Table("people", title, List.of(new Column(messages.get("admin.people.column.person"), false),
                new Column(messages.get("admin.people.column.general"), false), new Column(messages.get("admin.people.column.project"), false),
                new Column(messages.get("admin.people.column.role"), false), new Column(messages.get("admin.people.column.state"), false),
                new Column(messages.get("admin.people.column.listings"), true)), pages.get(current),
                shown.isEmpty() ? null : messages.get("admin.people.empty." + shown));
        String base = address(shown) + (shown.isEmpty() ? "?" : "&") + "page=";
        List<Tab> pager = new ArrayList<>();
        if (current > 0) {
            pager.add(new Tab(messages.get("workspace.page.prev"), base + (current - 1), false));
        }
        if (current < pages.size() - 1) {
            pager.add(new Tab(messages.get("workspace.page.next"), base + (current + 1), false));
        }
        return Block.of("people", title, null).tables(List.of(table)).links(pager);
    }

    // ------------------------------------------------------------------ adding a person

    private Block add(Actor actor, List<Person> people, List<Project> visible, String asked, String shown) {
        Block block = Block.of("add", messages.get("admin.people.add"), null);
        // the page of the members changes the people of a project that is switched off too; nobody new is sent into one from here
        List<Project> open = visible.stream().filter(Project::enabled).filter(project -> rules.can(actor, Operation.MANAGE_MEMBERS, project.id(), null)).toList();
        if (open.isEmpty()) {
            return block.note(messages.get("admin.people.add.noproject")).links(List.of(new Tab(messages.get("admin.nav.projects"), "/app/projects", false)));
        }
        // an OWNER runs every project already; whoever has none comes first
        List<Person> offered = people.stream().filter(person -> person.account().consoleRole() != ConsoleRole.OWNER)
                .sorted(Comparator.comparing(person -> !person.without())).toList();
        if (offered.isEmpty()) {
            return block.note(messages.get("admin.people.add.nobody"));
        }
        String chosen = offered.stream().map(Person::account).filter(account -> account.accountId().toString().equals(asked)).map(Placed::email).findFirst().orElse("");
        List<Choice> places = new ArrayList<>();
        if (open.size() > 1) {
            places.add(new Choice("", messages.get("admin.people.add.project.none")));
        }
        open.forEach(project -> places.add(new Choice(project.id().toString(), project.name())));
        boolean designers = people.stream().flatMap(person -> person.places().stream()).anyMatch(place -> place.role() == ProjectRole.DESIGNER);
        return block.forms(List.of(new Form("person-add", "people/add", null, messages.get("project.members.add.submit"), null, List.of(
                Field.hidden("show", shown), offered.size() > MAX_CHOICES ? Field.text("email", messages.get("project.members.email"), chosen, null, 254, true)
                        : required("email", messages.get("admin.people.add.person"), chosen, null, choices(offered)),
                required("project", messages.get("admin.people.add.project"), places.get(0).value(), messages.get("admin.people.add.project.hint"), places),
                required("role", messages.get("project.members.role"), ProjectRole.SELLER.name(), null, settings.roleChoices(designers))))));
    }

    private List<Choice> choices(List<Person> offered) {
        List<Choice> choices = new ArrayList<>(List.of(new Choice("", messages.get("admin.people.add.person.none"))));
        offered.forEach(person -> choices.add(new Choice(person.account().email(),
                person.without() ? messages.get("admin.people.add.person.without", name(person.account())) : name(person.account()))));
        return choices;
    }

    private static Field required(String name, String label, String value, String hint, List<Choice> options) {
        return new Field(name, "select", label, value, hint, 0, true, options);
    }

    /** Puts a person in a project, or gives somebody who is in it another role: {@link ProjectService#putMember} decides and writes, as for the page of the members. */
    public Done act(Viewer viewer, String action, Map<String, String> values) {
        if (!screens.open(viewer, ScreenId.PEOPLE)) {
            return new Done("forbidden", null, null, null);
        }
        if (!"add".equals(action)) {
            return new Done("missing", null, null, null);
        }
        if (values.getOrDefault("email", "").isBlank()) {
            return Done.refused(messages.get("admin.people.error.person"));
        }
        if (values.getOrDefault("project", "").isBlank()) {
            return Done.refused(messages.get("admin.people.error.project"));
        }
        try {
            Actor actor = viewer.actor();
            UUID project = SettingsScreen.requiredId(values, "project");
            Member member = projects.putMember(actor, project, values.get("email"), SettingsScreen.role(values));
            String name = projects.project(actor, project).map(Project::name).orElse("");
            String show = values.getOrDefault("show", "");
            return Done.ok(messages.get(member.enabled() ? "admin.people.added" : "admin.people.added.locked", member.email(), settings.roleLabel(member.role()), name),
                    address(WITHOUT.equals(show) || LOCKED.equals(show) ? show : ""));
        } catch (ProjectException e) {
            return settings.refusal(e);
        }
    }
}
