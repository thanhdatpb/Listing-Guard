package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceDataCommandsAccess;
import java.util.List;

/** The table list of the purge, for the schema test of the projects (another package). */
final class WorkspaceDataCommandsTables {

    private WorkspaceDataCommandsTables() {
    }

    static List<String> tables() {
        return WorkspaceDataCommandsAccess.tables();
    }
}
