package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;

/**
 * The matrix of who may do what in a project (ADR-066 §3), as a pure function so a table test can state every cell. {@link ProjectAccess} is the
 * only caller; it adds what the matrix cannot know (the project is off, who is responsible for the listing, the project's export setting).
 *
 * <p>The rows are the standing of a person in one project: the client role (OWNER is a lead of every project; ADMIN is the system's
 * administrator and is not, by that, a reviewer or an editor of any listing; MEMBER has only the projects they were given) and the project role.
 * The cells are {@link Grant}: {@code OWN} means only listings the person is responsible for.
 */
public final class ProjectPermissions {

    /** What a person does in a project. */
    public enum Operation {
        /** Opens the project's listings, accounts and lists. */
        VIEW,
        /** Changes a listing's content, status and history (the editor, a restore, the status buttons). */
        EDIT,
        /** Writes listings from a file or creates new ones (import, new listing, clone). */
        IMPORT,
        /** Comments on a listing as a reviewer; never changes its content. The review flow itself is a later change. */
        REVIEW,
        /** Investigates trademark evidence and can request corrections, without business approval. */
        INVESTIGATE_TRADEMARK,
        /** Makes the file or the copy of a listing for the marketplace. */
        EXPORT,
        /** Opens a blocked "ready to export" with a reason. */
        OPEN_GATE,
        /** The project's own record, its settings, switching it off; creating a project. */
        MANAGE_PROJECT,
        /** Adds, changes and removes the people of a project; moves a person's listings to another. */
        MANAGE_MEMBERS,
        /** The brands of the project and the brand of each account. */
        MANAGE_BRANDS,
        /** The seller accounts of the project and their templates; the audit of an account. */
        MANAGE_ACCOUNTS,
        /** The responsible person of a listing, deleting a listing. */
        CHANGE_OWNER,
        /** The project's own trademark watchlist. */
        MANAGE_WATCHLIST,
        /** The project's rule profile: the level of each rule, the allowlist of marks, copying a profile (ADR-067). */
        MANAGE_RULE_PROFILE,
        /** Changes or removes the sentences the reviewers of the project keep for their comments (ADR-072); a reviewer adds them with {@code REVIEW}. */
        MANAGE_REVIEW,
        /** Says that a listing or a design was taken down by a marketplace, or takes that back (ADR-119): a lead, also in a project switched off. */
        RECORD_TAKEDOWN
    }

    public enum Grant {
        NO, OWN, YES;

        Grant or(Grant other) {
            return other.ordinal() > ordinal() ? other : this;
        }
    }

    private ProjectPermissions() {
    }

    /**
     * @param role   the person's client role
     * @param member the person's role in this project, null when they are not in it
     * @param exportPermission the project's {@code export.permission} ({@link ProjectSettings#EXPORT_PERMISSION}), null for its default
     */
    public static Grant grant(ConsoleRole role, ProjectRole member, Operation operation, String exportPermission) {
        if (role == ConsoleRole.OWNER) {
            return Grant.YES;
        }
        if (role == ConsoleRole.TRADEMARK_REVIEWER) {
            return member == ProjectRole.REVIEWER && (operation == Operation.VIEW || operation == Operation.INVESTIGATE_TRADEMARK)
                    ? Grant.YES : Grant.NO;
        }
        Grant grant = member == null ? Grant.NO : ofMember(member, operation, exportPermission);
        if (role == ConsoleRole.ADMIN) {
            grant = grant.or(ofAdmin(operation));
        }
        return grant;
    }

    private static Grant ofAdmin(Operation operation) {
        return switch (operation) {
            case VIEW, MANAGE_PROJECT, MANAGE_MEMBERS, MANAGE_BRANDS, MANAGE_ACCOUNTS, MANAGE_WATCHLIST -> Grant.YES;
            default -> Grant.NO;
        };
    }

    private static Grant ofMember(ProjectRole member, Operation operation, String exportPermission) {
        return switch (member) {
            case LEAD -> operation == Operation.MANAGE_PROJECT ? Grant.NO : Grant.YES;
            case SELLER -> switch (operation) {
                case VIEW, IMPORT -> Grant.YES;
                case EDIT -> Grant.OWN;
                case EXPORT -> switch (exportPermission == null ? ProjectSettings.OWNER_AFTER_APPROVAL : exportPermission) {
                    case ProjectSettings.ANY_SELLER -> Grant.YES;
                    case ProjectSettings.LEAD_ONLY -> Grant.NO;
                    default -> Grant.OWN;
                };
                default -> Grant.NO;
            };
            case REVIEWER -> operation == Operation.VIEW || operation == Operation.REVIEW ? Grant.YES : Grant.NO;
            // ADR-111: a designer has only the design check, which is not an operation on the project's listings
            case DESIGNER -> Grant.NO;
        };
    }

    /**
     * Who may use "Kiểm thiết kế" (ADR-111) in a project, and whose checks they see: {@code YES} every check of the project (an OWNER, an ADMIN, a LEAD),
     * {@code OWN} only the checks they uploaded (a DESIGNER), {@code NO} the screen is not theirs (a SELLER, a REVIEWER, a TRADEMARK_REVIEWER, a member who
     * is not in the project).
     *
     * @param role   the person's client role
     * @param member the person's role in this project, null when they are not in it
     */
    public static Grant designChecks(ConsoleRole role, ProjectRole member) {
        if (role == ConsoleRole.OWNER || role == ConsoleRole.ADMIN) {
            return Grant.YES;
        }
        if (role != ConsoleRole.MEMBER || member == null) {
            return Grant.NO;
        }
        return switch (member) {
            case LEAD -> Grant.YES;
            case DESIGNER -> Grant.OWN;
            case SELLER, REVIEWER -> Grant.NO;
        };
    }

    /**
     * Whether a design may be given to the person in a project (ADR-124): a SELLER of it, and nobody else. It opens the designs that were given to that person and
     * no other one, so it is no cell of {@link #designChecks}.
     *
     * @param role   the person's client role
     * @param member the person's role in this project, null when they are not in it
     */
    public static boolean receivesDesigns(ConsoleRole role, ProjectRole member) {
        return role != ConsoleRole.TRADEMARK_REVIEWER && member == ProjectRole.SELLER;
    }
}
