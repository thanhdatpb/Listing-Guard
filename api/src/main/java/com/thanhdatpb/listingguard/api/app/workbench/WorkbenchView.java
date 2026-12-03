package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.GroupView;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What the Workbench prints for one listing (ADR-081 §2, ADR-080 §1.1): the top bar, the inputs with the places to mark in them, and what the person may do. The left
 * column is a {@link SidebarView}, the right column an {@link AuditPanelView}. Records only, so a JSON output can come later.
 */
public final class WorkbenchView {

    private WorkbenchView() {
    }

    /** What the person may do with this listing. */
    public record Can(boolean edit, boolean check, boolean readPictures, boolean giveVerdict) {
    }

    /**
     * The top bar and the identity of the open listing. {@code version} is the version the inputs were read at, sent back with a save and a check;
     * {@code listQuery} is the query of the list the person came from ({@code ?account=…&nav=1} or empty), kept on every link.
     */
    public record Top(UUID id, String sku, String title, String account, String marketplace, Coded status, Coded auditState, long version, String backHref,
                      String listQuery) {
    }

    /** One input: its id, and the marks the server proved right for the text in it, as {@code [[start,end,tone],…]} (numbers and a fixed word only). */
    public record Marks(String inputId, String json) {
    }

    /** The middle column. {@code groups} are the inputs of the listing's standard fields; {@code marks} are by input id. */
    public record Editor(Listing listing, List<GroupView> groups, boolean limitsKnown, Map<String, String> marks, int markedFindings) {
    }
}
