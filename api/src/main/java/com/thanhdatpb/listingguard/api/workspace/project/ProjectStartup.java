package com.thanhdatpb.listingguard.api.workspace.project;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Moves every client that has seller accounts and no project into its first project when the application starts with the projects on (ADR-066). */
@Component
@Profile("!catalog-shadow")
@ProjectsEnabled
public class ProjectStartup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ProjectStartup.class);

    private final ProjectMigration migration;

    public ProjectStartup(ProjectMigration migration) {
        this.migration = migration;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int moved = migration.migrateAll();
            if (moved > 0) {
                log.info("Projects: {} clients moved into their first project", moved);
            }
        } catch (RuntimeException e) {
            // the first page of a client does the same work lazily; a failure here must not stop the application
            log.warn("The start-up move into projects failed ({}); each client is moved when it first opens a page", e.getClass().getSimpleName());
        }
    }
}
