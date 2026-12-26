package com.thanhdatpb.listingguard.api.app.trademark;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/**
 * The view model of the Trademark screen (ADR-086): the alerts of ADR-077 grouped by mark, in the tabs of the third version. Java works out which alert is
 * "Cần sửa ngay", the order, the title of each group and what the reader may do; the screen only draws it.
 */
public final class TrademarkView {

    private TrademarkView() {
    }

    /** {@code dataDate} is the date of the catalog served to this client, already written in the reader's language; null when there is none. */
    @Schema(name = "TrademarkHeader")
    public record Header(String subline, @Schema(nullable = true) String dataDate, long liveListings, boolean emailDigest) {
    }

    @Schema(name = "TrademarkTab")
    public record Tab(String code, String label, int count) {
    }

    @Schema(name = "TrademarkOption")
    public record Option(String code, String label) {
    }

    /** One finding of a mark in one listing. {@code asked} is a request of "Báo nhầm" that waits for a lead. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "TrademarkRow")
    public record Row(UUID alertId, UUID listingId, String sku, String title, String place, boolean image, Coded status, boolean live, String hint,
                      @Schema(nullable = true) String owner, @Schema(nullable = true) UUID ownerId, UUID rootId, String href,
                      boolean asked, boolean canReport, @Schema(nullable = true) String closedNote) {
    }

    /** What the main button of a group does: the preview of the bulk fix of ADR-073 for the rows of this mark. */
    @Schema(name = "TrademarkFix")
    public record Fix(String label, String href, String impact, int rows) {
    }

    /** {@code uspto} is what is known at the USPTO of the mark's filing (ADR-113): only for a mark with a serial number, while people may check it again. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "TrademarkMark")
    public record Mark(String id, UUID projectId, String projectName, String label, String kind, String title, @Schema(nullable = true) String detail,
                       @Schema(nullable = true) String usptoUrl, int rows, int listings, boolean live, List<Row> list, int moreRows,
                       @Schema(nullable = true) Fix fix, List<UUID> alertIds, boolean canReport, List<Option> assignees,
                       @Schema(nullable = true) UsptoCheckView.Check uspto) {

        public Mark {
            list = List.copyOf(list);
            alertIds = List.copyOf(alertIds);
            assignees = List.copyOf(assignees);
        }
    }

    /** {@code code} is {@code NONE} when the screen has something to show, else why it has not: {@code NO_CATALOG} or {@code TAB}. {@code action} (code = address) is only for an administrator of the client: the page that tells why there is no catalog. */
    @Schema(name = "TrademarkEmpty")
    public record Empty(String code, String title, String detail, @Schema(nullable = true) Coded action) {
    }

    /** What the screen may do for this reader. {@code lead} adds the person responsible and the way to give the listing to somebody else. */
    @Schema(name = "TrademarkCan")
    public record Can(boolean lead, boolean toggleEmail) {
    }

    @Schema(name = "TrademarkLinks")
    public record Links(String sheet, String assign, String report, String email) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "TrademarkData")
    public record Data(String project, String tab, Header header, boolean catalogReady, List<Tab> tabs, List<Mark> marks, int moreMarks, Empty empty, Can can, Links links) {

        public Data {
            tabs = List.copyOf(tabs);
            marks = List.copyOf(marks);
        }
    }

    /** What a "Báo nhầm" did: the requests written, and the alerts whose request was refused (already asked, closed or not the reader's). */
    @Schema(name = "TrademarkReportResult")
    public record ReportResult(int asked, int refused) {
    }
}
