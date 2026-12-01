# ADR-076 — Console prints times in a configured zone

- Trạng thái: Proposed
- Liên quan: sửa phần UTC của [ADR-042](ADR-042-console-manage-pages.md) §3 ("in UTC where the column says UTC"). ADR-028 (hai ngôn ngữ),
  ADR-063 (tên file xuất), ADR-074 (bảng điều hành đếm ngày theo `listing-guard.workspace.dashboards.zone`).
- Phạm vi: chỉ phần **hiển thị** giờ của console và giờ trong tên file xuất. Không migration (V72 vẫn trống), không đổi `/api/v1`, SDK, MCP,
  ruleset, `analysisVersion`. Không đổi cách cắt ngày của báo cáo, thống kê, quota, job hay truy vấn.
- Số: **076** trống trên `origin/main` (`e56bd591`) ngày 2026-12-01.

## Bối cảnh

Lỗi 1 trong danh sách lỗi UX của PREVIEW-2: mọi giờ trên console theo UTC, chậm 7 tiếng so với giờ Việt Nam, và phần lớn không ghi "(UTC)".
Các chỗ bị: "Rà lần cuối", cột "Cập nhật" ở Kho, "gửi lúc", "Hoàn tác được đến", giờ của góp ý, và tên file xuất. Ví dụ
`demo-amazon-bulk-v1-20261201-081823.xlsm` được xuất lúc 15:18 giờ Việt Nam.

Nguyên nhân: `ConsoleDates.dateTime` dùng `withZone(ZoneOffset.UTC)` theo ADR-042. Một số template tự format bằng `#temporals`, có chỗ ghi
cứng `'UTC'`. Có chỗ in thẳng `toString()` của `Instant`/`OffsetDateTime` (hàng chờ duyệt, hồ sơ đã xác minh). `WorkspaceExports` đặt tên
file theo giờ UTC.

## Quyết định

1. Thêm thuộc tính **`listing-guard.console.time-zone`** (`LISTING_GUARD_CONSOLE_TIME_ZONE`), **mặc định `UTC`**, để các bản đang chạy
   không đổi hành vi. `deploy/env.demo-local.example` và `deploy/env.prod.example` đặt `Asia/Ho_Chi_Minh`. Hai file `docker-compose*.yml`
   liệt kê biến này.
2. Giá trị phải là một time zone id (`ZoneId.of`). `ConsoleStartupSafetyCheck` kiểm khi khởi động và báo
   "listing-guard.console.time-zone … must be a time zone id such as UTC or Asia/Ho_Chi_Minh". Không đoán, không âm thầm dùng UTC.
3. **Dữ liệu vẫn lưu là `Instant` UTC.** Chỉ phần chữ thay đổi.
4. Mọi giờ console in ra đều đi qua `ConsoleDates`:
   - Java gọi `ConsoleDates.dateTime/date/dayMonth(messages, instant)`.
   - Template gọi `@consoleMessages.dateTime/date/dayMonth(...)`, nhận cả `Instant` lẫn `OffsetDateTime`.
   - Múi giờ lấy từ bean `consoleMessages`, nên mỗi context Spring dùng đúng cấu hình của nó và không có biến static.
5. **Mỗi giờ tự ghi múi giờ ngay sau nó**: `01/12/2026 15:18 (UTC+7)`, hay `(UTC)` khi chạy UTC.
   - Nhãn tính từ offset của múi giờ cấu hình tại đúng thời điểm in (`UTC+7`, `UTC+5:30`, `UTC-3`), nên vùng có giờ mùa hè vẫn đúng.
   - Chữ nằm trong bundle: `format.datetime.zoned`, `time.zone.utc`, `time.zone.offset`, ở cả `messages.properties` và
     `messages_vi.properties`.
   - Ghi trên từng giá trị thay vì trên tiêu đề cột: không chỗ nào có giờ mà thiếu múi giờ, kể cả câu, e-mail duyệt và trang không có
     tiêu đề.
   - Vì giá trị đã ghi múi giờ, các tiêu đề và câu trước đây ghi "(UTC)" cho một giờ sự kiện bỏ chữ đó, để không ghi hai lần:
     `keys.col.created`, `keys.col.lastused`, `watchlist.added`, `watchlist.updated`, `reaudit.recent.when`, `review.created`,
     `report.overview.generated.at`, `manager.generated`, `dash.updated`, `dash.report.generated`, `dash.accuracy.col.when`.
6. Ngày của một giờ sự kiện ("rà lần cuối ngày …") là ngày theo múi giờ cấu hình.
7. Giờ trong **tên file xuất** (`yyyyMMdd-HHmmss`) theo múi giờ cấu hình. Tên file không thêm offset: định dạng tên giữ nguyên.

### Giữ UTC, và ghi rõ "(UTC)"

Một khoảng gồm nhiều **ngày UTC trọn vẹn** vẫn theo UTC. Nếu đổi sang giờ địa phương, người đọc sẽ hiểu sai khoảng dữ liệu được đếm:

- Kỳ báo cáo và thống kê: `report.overview.days` nay ghi "N ngày, UTC" bên cạnh ngày bắt đầu và kết thúc.
- Ghi chú `report.note.days` của form.
- Tuần của biểu đồ trang chủ: `home.week`, `home.chart.note`.
- `manager.period`, `pilot.day`, `pilot.timezone`.
- Tuần của thống kê cụm từ (`phrase.stats.week`) và giới hạn cụm từ trong ngày (`phrase.error.phrase-daily-limit`).
- Số lượt LLM "hôm nay (UTC)": `home.card.llm.note`.
- Ngày đặt lại quota tháng: `editor.cost.remaining`, `editor.rules.quota`, `bulk.cost.remaining`, `bulk.reason.quota`, và
  `dashboard.reset` nay ghi "(UTC)". Template dùng `@consoleMessages.utcDate`.
- Nhãn ngày `dd/MM` của biểu đồ tuần (`ConsoleHomeService`, `RoleHomeService`) và các truy vấn theo ngày (`ConsoleHistoryController`,
  `ConsoleReviewQueueController`, `PilotMetrics`, `PhraseConsoleMetrics`, `RoleHomeService`, `ConsoleReportController`).

Bảng điều hành (ADR-074) đếm ngày theo `listing-guard.workspace.dashboards.zone` (mặc định `Asia/Ho_Chi_Minh`). PR này không đổi phần đó.
Giờ "Cập nhật lúc" và "Lập lúc" của bảng nay ghi múi giờ console của chính nó.

Ngoài phạm vi, vẫn UTC: tên thư mục và file của các job dòng lệnh (`HealthReportJob`, `TsdrStatusJob`, `BacktestRunner`,
`PolicyMonitorJob`, `workspace export` của lệnh admin). Đó là file cho máy và người vận hành, mang hậu tố `Z`, không phải trang console.

## Hệ quả

- Bản Việt Nam đặt một biến và thấy giờ Việt Nam ở mọi trang, e-mail duyệt và tên file. Các bản khác không đổi giờ. Chỉ khác là giờ in
  ra nay kèm "(UTC)".
- Các golden của console classic (ADR-064) thay đổi ở đúng những dòng có giờ.
- Nếu thêm một chỗ in giờ mới mà không qua `ConsoleDates`, chỗ đó sẽ thiếu múi giờ. Test `ConsoleDatesTest` và
  `ConsoleLocalTimeIntegrationTest` giữ hành vi ở hai cấu hình UTC và Asia/Ho_Chi_Minh.

## Test

- `ConsoleDatesTest`:
  - UTC mặc định và Asia/Ho_Chi_Minh, ở cả hai ngôn ngữ;
  - ngày gần nửa đêm;
  - offset nửa giờ (`UTC+5:30`) và offset âm (`UTC-3`);
  - `Instant` và `OffsetDateTime` từ template.
- `ConsoleLocalTimeIntegrationTest` (MockMvc, `time-zone=Asia/Ho_Chi_Minh`):
  - cột "Cập nhật" của Kho in `01/12/2026 15:18 (UTC+7)` cho `08:18:23Z`, và giá trị lưu không đổi;
  - tên file xuất mang giờ Việt Nam.
- `ConsoleStartupSafetyCheckTest`: mặc định là `UTC`; giá trị sai (rỗng, `Asia/Hanoi`, `VN`, `GMT+25`…) làm khởi động dừng lại.
