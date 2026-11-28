package com.thanhdatpb.listingguard.api.workspace.project;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The switch of the projects (ADR-066). Off by default: the workspace then reads and writes exactly what it did before the projects, and the
 * console has no project picker, no project pages and no brand field.
 *
 * @param enabled whether projects, brands and project roles are on; needs {@code listing-guard.workspace.enabled}
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.projects")
public record ProjectProperties(@DefaultValue("false") boolean enabled) {
}
