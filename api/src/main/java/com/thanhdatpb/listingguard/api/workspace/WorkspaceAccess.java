package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties.EditScope;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Who may do what in the workspace (ADR-059). Every MEMBER of a client reads the whole workspace of the client and changes only the
 * listings they are responsible for (with {@code member-edit-scope=all}: every listing); an ADMIN does everything, and only an ADMIN
 * manages accounts and templates, changes the responsible person and deletes. The role is read from the database at each request
 * ({@link ConsoleAccountRoles}), never from the session, so a change of role takes effect at once. An account that no longer belongs to the
 * client of its session has no access at all.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class WorkspaceAccess {

    /** The signed-in console account in the capacity it acts in. */
    public record Actor(UUID accountId, UUID clientId, String email, boolean admin, ConsoleRole role) {

        /** An actor of before the projects (ADR-066): an ADMIN or a MEMBER. */
        public Actor(UUID accountId, UUID clientId, String email, boolean admin) {
            this(accountId, clientId, email, admin, admin ? ConsoleRole.ADMIN : ConsoleRole.MEMBER);
        }
    }

    private final ConsoleAccountRoles roles;
    private final WorkspaceProperties properties;
    private final ObjectProvider<ProjectAccess> projects;
    private final WorkspaceAccounts accounts;
    private final WorkspaceListings listings;

    /** The rules without the lookups and without projects: what a unit test of the rules builds. */
    public WorkspaceAccess(ConsoleAccountRoles roles, WorkspaceProperties properties) {
        this(roles, properties, null, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspaceAccess(ConsoleAccountRoles roles, WorkspaceProperties properties, ObjectProvider<ProjectAccess> projects,
                           WorkspaceAccounts accounts, WorkspaceListings listings) {
        this.roles = roles;
        this.properties = properties;
        this.projects = projects;
        this.accounts = accounts;
        this.listings = listings;
    }

    /** The project rules (ADR-066), or null while the projects are off: then every method below answers as it did before them, from the same statements. */
    public ProjectAccess projects() {
        return projects == null ? null : projects.getIfAvailable();
    }

    public Optional<Actor> actor(ConsoleUser user) {
        return roles.account(user).map(WorkspaceAccess::actorOf);
    }

    /** Looks up the account and drops its cached project grants after a long-running action. */
    public Optional<Actor> refreshActor(ConsoleUser user) {
        return roles.refresh(user).map(WorkspaceAccess::actorOf).map(actor -> {
            ProjectAccess projectAccess = projects();
            if (projectAccess != null) {
                projectAccess.discardCachedGrants(actor);
            }
            return actor;
        });
    }

    private static Actor actorOf(ConsoleAccount account) {
        return new Actor(account.getId(), account.getClientId(), account.getEmail(), account.getRole() == ConsoleRole.ADMIN, account.getRole());
    }

    /** Whether the actor may change a listing whose responsible person is {@code owner} (null: nobody). */
    public boolean canEdit(Actor actor, UUID owner) {
        if (actor.role() == ConsoleRole.TRADEMARK_REVIEWER) {
            return false;
        }
        if (actor.admin() || properties.memberEditScope() == EditScope.ALL) {
            return true;
        }
        return owner != null && owner.equals(actor.accountId());
    }

    /** Accounts, templates, the responsible person and deletion are ADMIN's. */
    public boolean canManage(Actor actor) {
        return actor.admin();
    }

    // ------------------------------------------------------------------ with the projects (ADR-066)

    /**
     * Whether the actor may do {@code operation} on a listing (or an account's data) of a seller account whose responsible person is {@code owner}.
     * With the projects on, ProjectAccess decides, by the project of the account; with them off the answer is the one of before: everybody
     * of the client reads, the responsible person (or any MEMBER with {@code member-edit-scope=all}) changes, an ADMIN does everything.
     */
    public boolean can(Actor actor, Operation operation, UUID accountId, UUID owner) {
        ProjectAccess rules = projects();
        if (rules != null) {
            return rules.canForAccount(actor, operation, accountId, owner);
        }
        if (actor.role() == ConsoleRole.TRADEMARK_REVIEWER) {
            return false;
        }
        return switch (operation) {
            case VIEW -> true;
            case EDIT, IMPORT, EXPORT -> canEdit(actor, owner);
            case REVIEW -> false;
            default -> actor.admin();
        };
    }

    /** {@link #canEdit(Actor, UUID)} for a listing of this account. */
    public boolean canEdit(Actor actor, UUID accountId, UUID owner) {
        return can(actor, Operation.EDIT, accountId, owner);
    }

    /** {@link #canManage(Actor)} for this account: its templates, its audit, its brand. */
    public boolean canManage(Actor actor, UUID accountId) {
        return can(actor, Operation.MANAGE_ACCOUNTS, accountId, null);
    }

    /** The responsible person of a listing of this account, deleting it, and moving a person's listings. */
    public boolean canChangeOwner(Actor actor, UUID accountId) {
        return can(actor, Operation.CHANGE_OWNER, accountId, null);
    }

    /** Opening a blocked "ready to export" with a reason. */
    public boolean canOpenGate(Actor actor, UUID accountId) {
        return can(actor, Operation.OPEN_GATE, accountId, null);
    }

    /** Whether the actor may see this seller account: always while the projects are off, else when its project is one the actor sees. */
    public boolean sees(Actor actor, SellerAccount account) {
        ProjectAccess rules = projects();
        return rules == null ? actor.role() != ConsoleRole.TRADEMARK_REVIEWER : rules.canView(actor, account.projectId());
    }

    /** The seller account, unless the actor may not see its project (then it is not there: a 404). */
    public Optional<SellerAccount> account(Actor actor, UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        Optional<SellerAccount> found = accounts.find(actor.clientId(), id);
        ProjectAccess rules = projects();
        if (rules != null) {
            // what the next permission check of a listing of this shop would read again
            found.ifPresent(account -> rules.remember(actor, account.id(), account.projectId()));
        }
        return found.filter(account -> sees(actor, account));
    }

    /** The seller accounts the actor may see, in the order of the list. */
    public List<SellerAccount> accounts(Actor actor) {
        ProjectAccess rules = projects();
        if (rules == null) {
            return actor.role() == ConsoleRole.TRADEMARK_REVIEWER ? List.of() : accounts.list(actor.clientId());
        }
        return accounts.list(actor.clientId(), rules.visibleProjects(actor).stream().map(project -> project.id()).toList());
    }

    /** The listing, unless the actor may not see its project. */
    public Optional<Listing> listing(Actor actor, UUID id) {
        ProjectAccess rules = projects();
        if (rules == null) {
            return actor.role() == ConsoleRole.TRADEMARK_REVIEWER ? Optional.empty() : listings.find(actor.clientId(), id);
        }
        // one statement for the listing and the project of its account (ADR-065: the page is held to a budget)
        return listings.findInProject(actor.clientId(), id).filter(found -> {
            rules.remember(actor, found.listing().accountId(), found.projectId());
            return rules.can(actor, Operation.VIEW, found.projectId(), null);
        }).map(WorkspaceListings.InProject::listing);
    }

    /** The listings of these ids that the actor may see; the others are simply not in the map. */
    public Map<UUID, Listing> listings(Actor actor, Collection<UUID> ids) {
        Map<UUID, Listing> found = listings.findMany(actor.clientId(), ids);
        ProjectAccess rules = projects();
        if (rules == null) {
            return actor.role() == ConsoleRole.TRADEMARK_REVIEWER ? Map.of() : found;
        }
        Map<UUID, Listing> visible = new LinkedHashMap<>();
        found.forEach((id, listing) -> {
            if (rules.canForAccount(actor, Operation.VIEW, listing.accountId(), null)) {
                visible.put(id, listing);
            }
        });
        return visible;
    }

    /** What a page works on (the picker), empty while the projects are off. A project the actor may not see is a 404. */
    public Optional<ProjectAccess.Scope> scope(Actor actor, String requested) {
        ProjectAccess rules = projects();
        if (rules == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(rules.scope(actor, requested));
        } catch (com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException e) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        }
    }

    /** Whether a person may be given the responsibility for listings of this account (ADR-066); always true while the projects are off. */
    public boolean mayBeResponsible(Actor actor, UUID accountId, UUID personId) {
        ProjectAccess rules = projects();
        return rules == null || rules.mayBeResponsible(actor.clientId(), rules.projectOfAccount(actor, accountId), personId);
    }

    /** Whether the actor manages accounts in at least one project (the page "Accounts and templates" offers its forms only then). */
    public boolean canManageSomewhere(Actor actor) {
        ProjectAccess rules = projects();
        return rules == null ? actor.admin() : rules.canAnywhere(actor, Operation.MANAGE_ACCOUNTS);
    }
}
