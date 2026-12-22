package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** The records of the projects (ADR-066, V63). */
public final class ProjectModels {

    private ProjectModels() {
    }

    /** What a person does inside one project. A person may have a different role in each project. */
    public enum ProjectRole {
        /** Writes listings and edits the ones they are responsible for; exports their own after approval. */
        SELLER,
        /** Reads every listing of the project and (with the review flow) comments; never edits a listing's content. */
        REVIEWER,
        /** Runs the project: members, brands, accounts, the responsible person, the export of every listing. */
        LEAD,
        /**
         * Checks design pictures before any listing exists ("Kiểm thiết kế", ADR-111) and sees only their own checks. Nothing else of the project is theirs:
         * {@link ProjectAccess} does not count this membership as seeing the project.
         */
        DESIGNER;

        public static Optional<ProjectRole> parse(String text) {
            if (text == null) {
                return Optional.empty();
            }
            try {
                return Optional.of(valueOf(text.strip().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
    }

    public record Project(UUID id, UUID clientId, String name, String code, String description, boolean enabled, Instant createdAt) {
    }

    public record Brand(UUID id, UUID clientId, UUID projectId, String name, String code, boolean enabled) {
    }

    /** A person of a project. {@code email} is read from the console account. */
    public record Member(UUID accountId, String email, ProjectRole role, Instant since, boolean enabled, ConsoleRole consoleRole) {
        public boolean canOwnListings() {
            return enabled && consoleRole != ConsoleRole.TRADEMARK_REVIEWER && (role == ProjectRole.SELLER || role == ProjectRole.LEAD);
        }
    }

    /** One move of every listing of a person to another (the OWNER's history). */
    public record Transfer(UUID id, UUID projectId, UUID from, UUID to, UUID movedBy, int listings, Instant at) {
    }

    /** A refusal of the projects; {@code code} is the tail of a {@code project.error.<code>} message of the console. */
    public static class ProjectException extends RuntimeException {

        private final String code;

        public ProjectException(String code) {
            super(code);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
