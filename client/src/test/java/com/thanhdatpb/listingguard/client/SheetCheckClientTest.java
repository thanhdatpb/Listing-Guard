package com.thanhdatpb.listingguard.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.client.ApiStub.Reply;
import com.thanhdatpb.listingguard.client.model.QuotaExceededException;
import com.thanhdatpb.listingguard.client.model.SheetCheckRequest;
import com.thanhdatpb.listingguard.client.model.SheetCheckResult;
import com.thanhdatpb.listingguard.client.model.SheetRowLevel;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The sheet-check calls of the SDK (ADR-089) against a stub: the POST, the answer, the quota problem. */
class SheetCheckClientTest {

    private static final String RESULT = """
            {"marketplace": "ETSY", "scope": "content", "rulesetVersion": "etsy-2026-12",
             "trademarkRulesetVersion": "trademark-risk-2026-11b",
             "catalogVersion": "synthetic-2026-11-0123456789ab", "trademarkCheckedAt": "2026-11-11",
             "disclaimer": "Kết quả chỉ là cảnh báo tham khảo, không phải kết luận pháp lý.",
             "checkedAt": "2026-12-07T09:15:30.123456Z",
             "rows": [
               {"index": 1, "line": 2, "sku": "HC-003", "level": "ERROR",
                "summary": "1 phát hiện. Tiêu đề dài 159 ký tự, tối đa 140 ký tự.",
                "findings": [{"ruleId": "title_length", "level": "error", "field": "title", "column": "Title",
                  "text": "Bộ ly sứ trắng handmade dùng cho quán cà phê, nhà hàng, văn phòng, quà tặng tân gia, quà tặng sinh nhật, quà tặng cuối năm cho đồng nghiệp và bạn bè thân thiết",
                  "message": "Tiêu đề dài 159 ký tự, tối đa 140 ký tự.", "suggestion": "Rút ngắn tiêu đề."}]},
               {"index": 2, "line": 3, "sku": "HC-007", "level": "OK_CONTENT",
                "summary": "Không có phát hiện.", "findings": []}
             ],
             "skippedFields": ["price", "quantity", "who_made", "when_made", "category"],
             "notes": ["Bảng không có cột: price, quantity, who_made, when_made, category — chưa kiểm các trường này."],
             "mapping": [{"header": "SKU", "target": "sku"}, {"header": "Title", "target": "title"},
               {"header": "Description", "target": "description"}, {"header": "Tags", "target": "tags"}],
             "someFutureMember": 1}
            """;

    private static final String QUOTA = """
            {"type": "urn:listing-guard:problem:quota-exceeded", "title": "Too Many Requests", "status": 429,
             "detail": "The month's quota is used up.", "code": "quota-exceeded",
             "quota": 20, "used": 20, "resetAt": "2027-01-01T00:00:00Z"}
            """;

    @Test
    void postSendsTheTableAndReadsTheRows() throws Exception {
        try (ApiStub stub = new ApiStub().replying(Reply.json(200, RESULT))) {
            SheetCheckRequest request = SheetCheckRequest.of("ETSY",
                    List.of("SKU", "Title", "Description", "Tags"),
                    List.of(
                            List.of("HC-003", "Bộ ly sứ trắng handmade dùng cho quán cà phê, nhà hàng, văn phòng, quà tặng tân gia, quà tặng sinh nhật, quà tặng cuối năm cho đồng nghiệp và bạn bè thân thiết",
                                    "Bộ bốn ly sứ trắng, đóng hộp giấy.", "ly sứ,bộ ly,quà tân gia"),
                            List.of("HC-007", "Bình hoa gốm men rạn", "Bình hoa gốm thủ công, men rạn tự nhiên.",
                                    "bình hoa,gốm men rạn,decor")));

            SheetCheckResult result = stub.client().sheetChecks(request);

            ApiStub.Recorded recorded = stub.only();
            assertThat(recorded.method()).isEqualTo("POST");
            assertThat(recorded.target()).isEqualTo("/api/v1/sheet-checks");
            assertThat(recorded.body()).contains("\"marketplace\":\"ETSY\"").contains("\"scope\":\"content\"");
            assertThat(result.marketplace()).isEqualTo("ETSY");
            assertThat(result.rulesetVersion()).isEqualTo("etsy-2026-12");
            assertThat(result.trademarkCheckedAt()).isEqualTo(LocalDate.of(2026, 11, 11));
            assertThat(result.rows()).hasSize(2);
            assertThat(result.rows().get(0).level()).isEqualTo(SheetRowLevel.ERROR);
            assertThat(result.rows().get(0).findings()).singleElement().satisfies(finding -> {
                assertThat(finding.ruleId()).isEqualTo("title_length");
                assertThat(finding.column()).isEqualTo("Title");
                assertThat(finding.text()).startsWith("Bộ ly sứ trắng handmade");
            });
            assertThat(result.rows().get(1).level()).isEqualTo(SheetRowLevel.OK_CONTENT);
            assertThat(result.skippedFields()).contains("price", "category");
            assertThat(result.mapping()).hasSize(4);
        }
    }

    @Test
    void quotaExceededIsNotRetried() {
        try (ApiStub stub = new ApiStub().replying(Reply.problem(429, QUOTA))) {
            SheetCheckRequest request = SheetCheckRequest.of("ETSY",
                    List.of("Title"), List.of(List.of("Handmade Mug")));

            assertThatThrownBy(() -> stub.client().sheetChecks(request))
                    .isInstanceOf(QuotaExceededException.class);
            assertThat(stub.requests()).hasSize(1);
        }
    }

    @Test
    void theRequestNeverShowsItsRows() {
        SheetCheckRequest request = SheetCheckRequest.of("ETSY",
                List.of("Title"), List.of(List.of("Handmade Mug")));
        assertThat(request.toString()).doesNotContain("Handmade Mug");
    }
}
