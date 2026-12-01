package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import java.util.Locale;

/** The words of the workspace pages, in the language of the request (ADR-028): each is a key of both message bundles. */
final class WorkspaceLabels {

    private final ConsoleMessages messages;

    WorkspaceLabels(ConsoleMessages messages) {
        this.messages = messages;
    }

    String status(ListingStatus status) {
        return messages.get("workspace.status." + lower(status));
    }

    /**
     * "Last changed: who · when" of a listing or a set (FLAT-1), from the newest entry of its history; the person by their address (an account keeps no other
     * name), or only the time for a change no person made. Null when no history is kept.
     */
    String lastChange(java.util.Optional<com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.LastChange> last, java.util.Map<java.util.UUID, String> emails) {
        if (last.isEmpty()) {
            return null;
        }
        String when = com.thanhdatpb.listingguard.api.console.ConsoleDates.dateTime(messages, last.get().changedAt());
        String who = last.get().changedBy() == null ? null : emails.get(last.get().changedBy());
        return who == null ? messages.get("workspace.last.change.time", when) : messages.get("workspace.last.change", who, when);
    }

    String role(ListingRole role) {
        return messages.get("workspace.role." + lower(role));
    }

    String marketplace(Marketplace marketplace) {
        return messages.get("workspace.marketplace." + lower(marketplace));
    }

    String kind(TemplateKind kind) {
        return messages.get("workspace.kind." + lower(kind));
    }

    /** A problem of one row of an import. */
    String issue(String code) {
        return messages.get("workspace.issue." + code);
    }

    /** A refusal of the workspace: {@code WorkspaceException#code}. */
    String error(String code) {
        return messages.get("workspace.error." + code);
    }

    /** Why a file was not read: the reason of a {@link SheetRejected}. */
    String sheetProblem(SheetRejected.Reason reason) {
        return messages.get("workspace.sheet." + lower(reason));
    }

    /** Where a column's starting target came from: remembered, guessed, none. */
    String origin(String origin) {
        return messages.get("workspace.origin." + origin);
    }

    String action(String action) {
        return messages.get("workspace.template.action." + action.toLowerCase(Locale.ROOT));
    }

    String target(String key) {
        return key == null || key.isEmpty() ? messages.get("workspace.target.skip") : messages.get("workspace.target." + key);
    }

    /** The word for an export format: XLSM or TXT. */
    String format(String code) {
        return messages.get("workspace.format." + code.toLowerCase(Locale.ROOT));
    }

    String separator(String key) {
        return messages.get("workspace.separator." + key);
    }

    /** Why a listing is held back from "ready to export" (ADR-062): ERROR, HIGH, UNCHECKED, INCOMPLETE. */
    String block(ListingStatusService.Block block) {
        return messages.get("workspace.block." + lower(block));
    }

    /** What became of a listing in a change of status. */
    String result(ListingStatusService.Result result) {
        return messages.get("workspace.result." + lower(result));
    }

    /** A problem of one listing of a clone: {@code sku.taken}, {@code sku.empty}... */
    String cloneProblem(String code) {
        return messages.get("workspace.clone.problem." + code);
    }

    String cloneNotice(String code, int count) {
        return messages.get("workspace.clone.notice." + code, count);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
