# TM-OPT01A · Quy trình holdout kín

**Trạng thái BLOCKED.** Cần phê duyệt tập listing đại diện, hai reviewer độc lập, một adjudicator và quyền đọc một phiên bản catalog có provenance. Public frozen của repository chỉ dùng làm benchmark hồi quy. Quy trình này chưa có roster hay kết quả thực tế.

## 1. Chọn mẫu và bằng chứng

- Người quản lý dữ liệu phê duyệt nguồn, quyền truy cập và mục đích sử dụng trước khi lấy mẫu. Xác định đơn vị là listing snapshot. Khóa phạm vi marketplace, quốc gia, ngôn ngữ, loại sản phẩm, thời gian và các bề mặt phát hành.
- Tách holdout theo họ mark, seller, thiết kế và near duplicate với dev/regression. Lấy mẫu xác suất nếu muốn ước lượng mức chung. Báo các strata làm giàu riêng với xác suất chọn. Lưu số listing tự nhiên lẫn số HIGH được lấy thêm, thể hiện bất định theo cụm và tránh cộng roster chồng lấp.
- Lấy title, bullet, description, brand/shop, tags/search terms, marketplace/category/product type, Nice class có nguồn, personalization và Amazon Custom khi áp dụng. Với ảnh, giữ asset ID hoặc hash, vai trò asset, mọi thiết kế và phiên bản chữ in cung cấp riêng. Ghi OCR provenance, version, trạng thái, coverage, timestamp và mối liên hệ với từng asset. Giữ phần OCR thiếu theo nguyên trạng để đo abstention và incomplete.
- Chọn một catalog runtime pin theo ID/version, source commit hoặc digest, thời điểm snapshot, normalization, phạm vi status, Nice, quyền đọc và license/terms. Lưu rõ nguồn record, normalized key, owner, goods/services, class, jurisdiction, status, ngày snapshot và lý do liên kết mark/variant. Khi quyền đọc hoặc evidence thiếu, đánh dấu unknown và không xác nhận coverage.
- Chỉ giữ dữ liệu trong môi trường được phê duyệt. Dùng ID giả danh, phân quyền roster/review/prediction, log quyền đọc và thời hạn giữ. Loại thông tin cá nhân, buyer, credential, bản gốc và ảnh khỏi PR và báo cáo xuất. Artifact xuất chỉ có số tổng hợp hoặc ID được phép dùng theo phê duyệt. [Quy trình catalog chỉ đọc](../../../matching/real-catalog-operator-runbook.md)

## 2. Rubric và adjudication

Mỗi reviewer điền annotation độc lập và chưa xem prediction, explanation hoặc quyết định reviewer kia.

| Trường | Hướng dẫn |
| --- | --- |
| Identity và vị trí | Listing snapshot ID, field hoặc asset, span, chữ hiển thị và chữ OCR riêng, bề mặt nào thiếu. |
| Mark và liên kết | Display/normalized mark, record ID và phiên bản catalog khi có, exact, variant, phonetic hoặc liên kết khác có bằng chứng độc lập. Đánh dấu khóa vắng, status bị loại hoặc alias chưa xác minh. |
| Context | Bằng chứng ordinary/descriptive, brand-like, hàng hóa/dịch vụ, fame, địa lý/thể thao, nội dung chữ in và khác biệt marketplace. Ghi nguồn và sự thiếu hụt cho từng cue. |
| Expected risk | **Cần sửa ngay** khi chứng cứ sàng lọc cụ thể đủ để chặn và yêu cầu xử lý, **Nên xem** khi cần reviewer hoặc cần evidence bổ sung, **Ổn** cho trường hợp đủ bằng chứng theo rubric mà không cần cảnh báo. Rubric mô tả triage, tình trạng pháp lý cần thẩm định riêng. |
| Completeness và uncertainty | Tách risk khỏi availability của field/catalog và OCR. Ghi uncertainty, lý do, cần lookup hoặc cần review. Nếu không thể chốt mức risk, dùng adjudication/abstention endpoint của đánh giá, không gán risk thứ tư. |

Ghi cả hai bản annotation độc lập, rubric version và nguồn bằng chứng. Adjudicator độc lập phân xử mọi bất đồng về mức, mark, vị trí, status hoặc completeness. Nếu chứng cứ còn thiếu, giữ bất đồng và lý do exclusion hoặc abstention trong manifest. Báo raw agreement, bảng bất đồng các mức, tỷ lệ unresolved và số case được adjudicate. Không chỉnh nhãn theo forecast hoặc output scanner sau freeze.

## 3. Freeze và chạy

1. Tạo manifest cho roster và quyết định cuối cùng, gồm version dataset và rubric, schema, sample frame, inclusion/exclusion, các trường bắt buộc, catalog ID, SHA-256 cho mỗi nguồn và asset list, nhóm gần trùng, registry adjudication, thời điểm freeze, quyền truy cập và người phê duyệt.
2. Người giữ holdout đóng băng nhãn và khóa quyền sửa trước khi mở prediction. Ghi lịch sử version append-only. Phiên bản mới cần freeze mới và ghi lý do khách quan.
3. Chạy một lần với scanner/ruleset/catalog đã pin và mã nghiệm thu đã chốt. Báo metric theo marketplace, product, input, nguồn record, exact/variant, printed/OCR, common words và famous names. Báo HIGH preservation, HIGH → Ổn, FP/FN, abstention và incomplete riêng. Kiểm tra pairing trên cùng listing nếu có A/B.
4. Dùng khoảng tin cậy phù hợp với thiết kế mẫu và cụm, cùng mẫu số từng strata. Chốt trước mức sai số và cỡ mẫu cần thiết với reviewer. Chuyển bất đồng mới về dev hoặc holdout version tiếp theo.
5. Chỉ cho phép quyết định rollout sau khi reviewer ký evidence, gate strict pass và có runbook giám sát/rollback được duyệt. [Phép đo hiện tại](scanner-research.md)
