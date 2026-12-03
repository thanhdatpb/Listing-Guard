package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.app.Coded;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What the middle and the right column of the workbench show of one listing (ADR-081 §2.2, §2.5; ADR-080: a record any frontend can print). It holds the
 * listing's own text, so it is answered only to somebody who sees the listing and is never logged.
 */
public record WorkbenchView(Header listing, List<Block> columns, AuditPanelView audit, Can can) {

    public record Header(UUID id, String sku, String title, long version, Coded status, Coded marketplace, UUID accountId, String accountName,
                         boolean inFamily) {
    }

    /** One column of the listing's template, in the editor's order. {@code target} is the standard field, null for a column of the seller's own. */
    public record Block(String key, String header, String target, String kind, String value, boolean readOnly, boolean multiline) {
        /** Without the value. */
        @Override
        public String toString() {
            return "Block[key=" + key + "]";
        }
    }

    /** What the viewer may do; a frontend shows or hides, the server decides again at each action. */
    public record Can(boolean edit) {
    }

    /**
     * The stored result of the last audit. {@code state} is {@code none} for a listing never audited; {@code stale} says the listing changed since, so the
     * findings speak of an older text. A listing that was never audited is never shown as clean.
     */
    public record AuditPanelView(Coded state, boolean stale, boolean trademarkRan, Instant auditedAt, List<FindingView> findings) {
    }

    /** A finding as stored, the heaviest first. */
    public record FindingView(long id, String pack, String ruleId, Coded level, String source, String field, String mark, String message,
                              String suggestion, boolean isNew) {
    }
}
