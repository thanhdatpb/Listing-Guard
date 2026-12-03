package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceListingController.GateView;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews.StateView;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The right column of the Workbench (ADR-081 §2.4): the findings of the listing (the panel of ADR-068), the gate, the Nice classes the trademark scan lowered by and
 * where they came from, the text read from the pictures with its findings, and the internal duplicates. Records only.
 *
 * @param panel         the findings; null when the audit is off or the listing was never audited
 * @param draft         true when the findings are those of text that is not saved (the live check): the panel says so and no verdict can be given
 * @param state         the audit state, null with the audit off
 * @param gate          why the listing may not go to "ready to export"
 * @param nice          the Nice classes of the scan and their source; null when none lowered a finding (ADR-082 §1.2)
 * @param ocr           the text read from the pictures; never null
 * @param duplicates    the tab "Trùng nội bộ": the state of that feature
 * @param fieldFindings the findings under each input, by the id of the input
 * @param fixes         the suggestions that can be put into an input, by the number of the finding in the panel ({@code Item#number})
 * @param verdicts      the reader's own verdicts on the stored findings, by the key of their address; empty for a draft
 * @param reader        the account of the reader, the one that may give a verdict
 */
public record AuditPanelView(FindingsPanel panel, boolean draft, StateView state, GateView gate, Nice nice, Ocr ocr, Coded duplicates,
                             Map<String, List<FindingsPanel.Entry>> fieldFindings, Map<Integer, Fix> fixes,
                             Map<String, FindingFeedbackService.Mine> verdicts, UUID reader, Map<String, Report> reports) {

    /**
     * "False positive" on one stored finding (ADR-081 §2.8). {@code state} is none (no open alert speaks of it: a report is only the reader's verdict), open (an
     * alert does: a report needs a reason and asks a lead), waiting (asked, not answered) or dismissed (confirmed). {@code reported}: the reader already called it
     * a false positive. {@code asked}: the reason of the request that waits. {@code decides}: whether the reader may answer it (a lead of the project or the
     * owner, never the one who asked).
     */
    public record Report(FeedbackTarget target, boolean reported, Coded state, UUID alertId, String asked, boolean decides) {
    }

    /** The Nice classes a trademark finding was lowered by, as the scan used them. {@code source} is PRODUCT_TYPE or PROJECT_DEFAULT. */
    public record Nice(List<Integer> classes, Coded source) {
    }

    /** A suggestion that fills an input: {@code inputId} and the whole new text of that input. It saves nothing. */
    public record Fix(String inputId, String value, boolean remove) {
    }

    /** The reading of the pictures: {@code state} is OFF (no sidecar), NOT_READY, READY or UNAVAILABLE (no picture store); {@code can} is whether the person may start one. */
    public record Ocr(Coded state, boolean can, List<Picture> pictures, List<Hit> findings) {
    }

    /** One picture. {@code status} is null when it was never read; {@code lines} is what was read, in the order of the picture. */
    public record Picture(UUID id, Coded kind, int position, Coded status, List<String> lines, String href) {
    }

    /** A finding of the text on a picture: a hint, never in the gate or the alerts. */
    public record Hit(Coded level, String severity, String mark, String message, Coded source) {
    }
}
