package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties.EditScope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Member;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Grant;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The one place that decides who may do what in which project (ADR-066 §3): {@code canView}, {@code canEdit}, {@code canReview}, {@code canExport},
 * {@code canManageProject} and the other operations of {@link Operation}, by person, project and listing. Every other class asks here, and this
 * class asks {@link ProjectPermissions} for the cell of the matrix; it adds only what a cell cannot know: that a project switched off is read-only,
 * who is responsible for the listing, and the project's {@code export.permission}.
 *
 * <p>What a person may see is read from the database at each request ({@link Grants}, kept for the rest of that request and never longer), so a
 * change of role or membership takes effect on the next page. A project the person may not see is reported as missing: the callers answer 404, never
 * 403, so a project's existence is not revealed.
 */
@Component
@ProjectsEnabled
public class ProjectAccess {

    /** What a person holds in the client's projects, read once for a request. */
    public static final class Grants {

        private final Map<UUID, Project> projects;
        private final Map<UUID, ProjectRole> memberships;
        /** The projects in which the person is a DESIGNER (ADR-111): kept apart, so that such a membership never makes a project seen. */
        private final Set<UUID> designs;
        private final Map<UUID, Map<String, String>> settings;
        private final Map<UUID, String> brandCodes;
        private int unread;
        private final Map<UUID, UUID> accountProjects = new HashMap<>();
        private boolean accountsLoaded;

        Grants(Map<UUID, Project> projects, Map<UUID, ProjectRole> memberships, Set<UUID> designs, Map<UUID, Map<String, String>> settings,
               Map<UUID, String> brandCodes) {
            this.projects = projects;
            this.memberships = memberships;
            this.designs = designs;
            this.settings = settings;
            this.brandCodes = brandCodes;
        }
    }

    /** A project in which a person may use "Kiểm thiết kế" (ADR-111): {@code grant} is YES for every check of it, OWN for their own. */
    public record DesignScope(Project project, Grant grant) {
    }

    /**
     * The projects a page works on: the ones the person may see, the one they chose (null for all of them) and the list for the picker.
     *
     * @param offersAll whether the picker has the entry "all visible projects"
     */
    public record Scope(List<Project> projects, UUID selected, boolean offersAll) {

        public Set<UUID> visible() {
            Set<UUID> ids = new LinkedHashSet<>();
            projects.forEach(project -> ids.add(project.id()));
            return ids;
        }

        /** The projects a list reads: the chosen one, else every project the person may see. */
        public Set<UUID> effective() {
            return selected == null ? visible() : Set.of(selected);
        }

        public Optional<Project> selectedProject() {
            return projects.stream().filter(project -> project.id().equals(selected)).findFirst();
        }
    }

    private static final String REQUEST_KEY = ProjectAccess.class.getName() + ".grants:";

    private final ProjectStore store;
    private final ProjectMigration migration;
    private final WorkspaceProperties properties;
    private final com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository people;

    public ProjectAccess(ProjectStore store, ProjectMigration migration, WorkspaceProperties properties,
                         com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository people) {
        this.store = store;
        this.migration = migration;
        this.properties = properties;
        this.people = people;
    }

    /**
     * Who runs each project (ADR-066): every OWNER and ADMIN of the client for every project, and the leads of a project for that project. These are
     * the people the alert e-mail tells about all the listings of a project (a seller is told of their own).
     */
    public Map<UUID, Set<UUID>> runners(UUID clientId, List<com.thanhdatpb.listingguard.api.console.ConsoleAccount> persons) {
        Map<UUID, Set<UUID>> runners = new LinkedHashMap<>();
        List<UUID> all = persons.stream().filter(p -> p.getRole() == ConsoleRole.OWNER || p.getRole() == ConsoleRole.ADMIN)
                .map(com.thanhdatpb.listingguard.api.console.ConsoleAccount::getId).toList();
        // the leads of every project in one statement, whatever the number of projects (ADR-077 §7)
        Map<UUID, Set<UUID>> leads = store.leadsByProject(clientId);
        for (Project project : store.projects(clientId)) {
            Set<UUID> ids = new LinkedHashSet<>(all);
            ids.addAll(leads.getOrDefault(project.id(), Set.of()));
            runners.put(project.id(), ids);
        }
        return runners;
    }

    /**
     * Whether a person of the client may be the responsible person of listings in the project: an OWNER, or one who is a SELLER or a LEAD of it.
     * A REVIEWER, an ADMIN who is not in the project and a person of another client cannot.
     */
    public boolean mayBeResponsible(UUID clientId, UUID projectId, UUID personId) {
        if (projectId == null || personId == null) {
            return false;
        }
        return people.findById(personId).filter(person -> person.getClientId().equals(clientId)).map(person -> {
            if (person.getRole() == ConsoleRole.OWNER) {
                return true;
            }
            if (person.getRole() == ConsoleRole.TRADEMARK_REVIEWER) {
                return false;
            }
            ProjectRole role = store.memberships(clientId, personId).get(projectId);
            return role == ProjectRole.SELLER || role == ProjectRole.LEAD;
        }).orElse(false);
    }

    // ------------------------------------------------------------------ grants

    public Grants grants(Actor actor) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        String key = REQUEST_KEY + actor.accountId();
        if (request != null && request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof Grants kept) {
            return kept;
        }
        // one statement: the projects, what this person holds in each and the setting that decides who exports
        List<ProjectStore.GrantRow> found = store.grantRows(actor.clientId(), actor.accountId());
        if (found.isEmpty() && actor.role() != ConsoleRole.TRADEMARK_REVIEWER) {
            // the first page of a client after the projects were turned on (ADR-066 §2): it gets its first project, and its accounts move into it
            migration.ensure(actor.clientId());
            found = store.grantRows(actor.clientId(), actor.accountId());
        }
        Map<UUID, Project> projects = new LinkedHashMap<>();
        Map<UUID, ProjectRole> memberships = new HashMap<>();
        Set<UUID> designs = new LinkedHashSet<>();
        Map<UUID, Map<String, String>> settings = new HashMap<>();
        Map<UUID, String> brandCodes = new HashMap<>();
        for (ProjectStore.GrantRow row : found) {
            projects.put(row.project().id(), row.project());
            if (row.role() == ProjectRole.DESIGNER) {
                // ADR-111: the design check is all a designer has of the project; the project is not seen through it
                if (actor.role() == ConsoleRole.MEMBER) {
                    designs.add(row.project().id());
                }
            } else if (row.role() != null && (actor.role() != ConsoleRole.TRADEMARK_REVIEWER
                    || row.role() == ProjectRole.REVIEWER && row.project().enabled())) {
                memberships.put(row.project().id(), row.role());
            }
            settings.put(row.project().id(), row.settings());
            brandCodes.putAll(row.brandCodes());
        }
        Grants grants = new Grants(projects, memberships, designs, settings, brandCodes);
        grants.unread = actor.role() == ConsoleRole.TRADEMARK_REVIEWER || found.isEmpty() ? 0 : found.get(0).unread();
        if (request != null) {
            request.setAttribute(key, grants, RequestAttributes.SCOPE_REQUEST);
        }
        return grants;
    }

    /** Discards this person's request snapshot before permission is checked again. */
    public void discardCachedGrants(Actor actor) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            request.removeAttribute(REQUEST_KEY + actor.accountId(), RequestAttributes.SCOPE_REQUEST);
        }
    }

    /** The projects the person may see: every one for an OWNER or an ADMIN, the ones they are in for a MEMBER. */
    public List<Project> visibleProjects(Actor actor) {
        Grants grants = grants(actor);
        return grants.projects.values().stream().filter(project -> sees(actor, grants, project.id())).toList();
    }

    private static boolean sees(Actor actor, Grants grants, UUID projectId) {
        return grants.projects.containsKey(projectId)
                && (actor.role() == ConsoleRole.OWNER || actor.role() == ConsoleRole.ADMIN || grants.memberships.containsKey(projectId));
    }

    /**
     * Whether a person who has just signed in is asked where to start (UX-7): a MEMBER of two projects or more who never chose one. An OWNER or an
     * ADMIN sees every project and starts on all of them.
     */
    public boolean choosesFirst(Actor actor) {
        return actor.role() == ConsoleRole.MEMBER && visibleProjects(actor).size() > 1
                && !store.hasChoice(actor.clientId(), actor.accountId());
    }

    /** The person's role in the project: an OWNER is a lead everywhere; otherwise the membership, or empty. */
    public Optional<ProjectRole> roleIn(Actor actor, UUID projectId) {
        if (actor.role() == ConsoleRole.OWNER) {
            return grants(actor).projects.containsKey(projectId) ? Optional.of(ProjectRole.LEAD) : Optional.empty();
        }
        return Optional.ofNullable(grants(actor).memberships.get(projectId));
    }

    // ------------------------------------------------------------------ the decision

    private static String exportPermission(Grants grants, UUID projectId) {
        return grants.settings.getOrDefault(projectId, Map.of()).get(ProjectSettings.EXPORT_PERMISSION);
    }

    /** The settings of a project as they are stored (a setting that was never set is absent), read with the grants of the request. Empty for a project that is not there. */
    public Map<String, String> storedSettings(Actor actor, UUID projectId) {
        return projectId == null ? Map.of() : Map.copyOf(grants(actor).settings.getOrDefault(projectId, Map.of()));
    }

    /** How many things the review told the person that they did not read yet; read with the grants of the request. */
    public int unreadNotices(Actor actor) {
        return grants(actor).unread;
    }

    /** The code of a brand of the client, read with the grants of the request; empty for none or a blank code. */
    public Optional<String> brandCode(Actor actor, UUID brandId) {
        return Optional.ofNullable(brandId == null ? null : grants(actor).brandCodes.get(brandId)).filter(code -> !code.isBlank());
    }

    /**
     * Whether the person may do {@code operation} in the project; for an operation granted only on one's own listings, {@code responsible} is the
     * person responsible for the listing (null: nobody, which an {@code OWN} cell never grants). A project that does not exist or that the person
     * may not see allows nothing. A project that is switched off allows no change of listings.
     */
    public boolean can(Actor actor, Operation operation, UUID projectId, UUID responsible) {
        if (projectId == null) {
            return false;
        }
        Grants grants = grants(actor);
        if (!sees(actor, grants, projectId)) {
            return false;
        }
        Grant grant = ProjectPermissions.grant(actor.role(), grants.memberships.get(projectId), operation,
                operation == Operation.EXPORT ? exportPermission(grants, projectId) : null);
        if (grant == Grant.NO) {
            return false;
        }
        if (isWrite(operation) && !grants.projects.get(projectId).enabled()) {
            return false;
        }
        if (grant == Grant.OWN) {
            return (operation == Operation.EDIT && properties.memberEditScope() == EditScope.ALL)
                    || (responsible != null && responsible.equals(actor.accountId()));
        }
        return true;
    }

    private static boolean isWrite(Operation operation) {
        return switch (operation) {
            case EDIT, IMPORT, EXPORT, OPEN_GATE, CHANGE_OWNER, REVIEW, INVESTIGATE_TRADEMARK -> true;
            default -> false;
        };
    }

    public boolean canView(Actor actor, UUID projectId) {
        return can(actor, Operation.VIEW, projectId, null);
    }

    public boolean canEdit(Actor actor, UUID projectId, UUID responsible) {
        return can(actor, Operation.EDIT, projectId, responsible);
    }

    public boolean canReview(Actor actor, UUID projectId) {
        return can(actor, Operation.REVIEW, projectId, null);
    }

    public boolean canExport(Actor actor, UUID projectId, UUID responsible) {
        return can(actor, Operation.EXPORT, projectId, responsible);
    }

    public boolean canManageProject(Actor actor, UUID projectId) {
        return can(actor, Operation.MANAGE_PROJECT, projectId, null);
    }

    /** The same decision for the project of a seller account (null project, an account that does not exist: no). */
    public boolean canForAccount(Actor actor, Operation operation, UUID accountId, UUID responsible) {
        return can(actor, operation, projectOfAccount(actor, accountId), responsible);
    }

    /** The project a seller account is in, null when it has none or is not the client's. */
    public UUID projectOfAccount(Actor actor, UUID accountId) {
        Grants grants = grants(actor);
        if (!grants.accountProjects.containsKey(accountId) && !grants.accountsLoaded) {
            // every account of the client in one statement, once for the request, unless a lookup already told where this account is
            grants.accountProjects.putAll(store.accountProjects(actor.clientId()));
            grants.accountsLoaded = true;
        }
        return grants.accountProjects.get(accountId);
    }

    /** Keeps where an account is for the rest of the request, when a page has just read it with the listing (no statement is needed to ask again). */
    public void remember(Actor actor, UUID accountId, UUID projectId) {
        grants(actor).accountProjects.put(accountId, projectId);
    }

    // ------------------------------------------------------------------ the design check (ADR-111)

    /**
     * Whether the person may use "Kiểm thiết kế" in the project and whose checks they see there: YES every check (an OWNER, an ADMIN, a LEAD), OWN their own
     * (a DESIGNER), NO otherwise, and NO for a project of another client or one that does not exist. The cell is {@link ProjectPermissions#designChecks}.
     */
    public Grant designChecks(Actor actor, UUID projectId) {
        if (projectId == null) {
            return Grant.NO;
        }
        Grants grants = grants(actor);
        if (!grants.projects.containsKey(projectId)) {
            return Grant.NO;
        }
        ProjectRole member = grants.designs.contains(projectId) ? ProjectRole.DESIGNER : grants.memberships.get(projectId);
        return ProjectPermissions.designChecks(actor.role(), member);
    }

    /** The projects in which the person may use the design check, in the order of the projects, with what they see in each. */
    public List<DesignScope> designScopes(Actor actor) {
        return grants(actor).projects.values().stream().map(project -> new DesignScope(project, designChecks(actor, project.id())))
                .filter(scope -> scope.grant() != Grant.NO).toList();
    }

    /**
     * Whether designs may be given to the person in the project (ADR-124): they are a SELLER of it now. What was given to somebody who is no longer one is not theirs
     * to see any more. The cell is {@link ProjectPermissions#receivesDesigns}.
     */
    public boolean receivesDesigns(Actor actor, UUID projectId) {
        Grants grants = grants(actor);
        return projectId != null && grants.projects.containsKey(projectId)
                && ProjectPermissions.receivesDesigns(actor.role(), grants.memberships.get(projectId));
    }

    /** The projects in which designs may be given to the person, in the order of the projects. */
    public List<Project> receivingProjects(Actor actor) {
        return grants(actor).projects.values().stream().filter(project -> receivesDesigns(actor, project.id())).toList();
    }

    /** The people of the project a design may be given to, by e-mail: its sellers who are switched on. The caller has asked whether the person may give one there. */
    public List<Member> sellers(UUID clientId, UUID projectId) {
        return store.members(clientId, projectId).stream()
                .filter(member -> member.enabled() && ProjectPermissions.receivesDesigns(member.consoleRole(), member.role())).toList();
    }

    /** The projects in which the person is a DESIGNER (ADR-111). */
    public List<Project> designerProjects(Actor actor) {
        Grants grants = grants(actor);
        return grants.projects.values().stream().filter(project -> grants.designs.contains(project.id())).toList();
    }

    /**
     * Whether the person is a designer and nothing else (ADR-111): a MEMBER who is a DESIGNER in at least one project and sees no project. Such a person may
     * use only the design check; {@code DesignerAccess} keeps every other address from them.
     */
    public boolean designerOnly(Actor actor) {
        return actor.role() == ConsoleRole.MEMBER && !grants(actor).designs.isEmpty() && visibleProjects(actor).isEmpty();
    }

    /** Whether the person may do {@code operation} in at least one project (a menu entry shows only then). */
    public boolean canAnywhere(Actor actor, Operation operation) {
        return visibleProjects(actor).stream().anyMatch(project -> can(actor, operation, project.id(), actor.accountId()));
    }

    // ------------------------------------------------------------------ the picker

    /**
     * What a page works on. {@code requested} is the {@code project} parameter of the address: a project id, {@code all}, or null/blank for "as
     * the person left it last time" (the choice is kept per person). A project the person may not see is {@link ProjectModels.ProjectException}
     * {@code not-found}, which the controllers answer as 404.
     */
    public Scope scope(Actor actor, String requested) {
        List<Project> visible = visibleProjects(actor);
        boolean offersAll = visible.size() > 1 && (actor.role() == ConsoleRole.OWNER || actor.role() == ConsoleRole.ADMIN
                || actor.role() == ConsoleRole.TRADEMARK_REVIEWER);
        Optional<UUID> remembered = store.chosen(actor.clientId(), actor.accountId());
        UUID selected = remembered.filter(id -> visible.stream().anyMatch(p -> p.id().equals(id))).orElse(null);
        String text = requested == null ? "" : requested.strip();
        if (!text.isEmpty()) {
            if ("all".equalsIgnoreCase(text)) {
                selected = null;
            } else {
                UUID id;
                try {
                    id = UUID.fromString(text);
                } catch (IllegalArgumentException e) {
                    throw new ProjectModels.ProjectException("not-found");
                }
                if (visible.stream().noneMatch(p -> p.id().equals(id))) {
                    throw new ProjectModels.ProjectException("not-found");
                }
                selected = id;
            }
            if (!java.util.Objects.equals(selected, remembered.orElse(null))) {
                store.choose(actor.clientId(), actor.accountId(), selected);
            }
        }
        if (visible.size() == 1 && !offersAll) {
            selected = visible.get(0).id();
        }
        return new Scope(visible, selected, offersAll);
    }
}
