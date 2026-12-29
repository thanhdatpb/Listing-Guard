# Đối chứng incremental trademark trong shadow

PR 06 dùng projection theo serial của PR 05 và scanner, normalization, watchlist, class context cùng `ListingAuditor.evaluate` hiện có. Toàn bộ scope đóng băng được đánh giá dưới A và B. Candidate được quét lại dưới B để đối chiếu. V124 lưu kết quả và alert preview riêng. `AuditTriggers.checkDrift` và hàng đợi hiện có vẫn chịu trách nhiệm full re-audit và kiểm định strict. [Preview catalog](catalog-change-preview.md) [Thiết kế incremental](../../architecture/incremental-monitoring-design.md) [ListingAuditor](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/ListingAuditor.java)

## Chạy thí nghiệm

Chạy bằng dữ liệu tổng hợp hoặc tập thử nghiệm cô lập được phép và schema đã áp V125. Role PostgreSQL của thí nghiệm cần quyền đọc dữ liệu fixture, quyền ghi ba bảng shadow và sử dụng sequence của run ID. Runner từ chối role có quyền ghi bảng nghiệp vụ. Profile tắt web, Flyway, background worker và email. Truyền DB URL và credential cô lập từ môi trường. Giữ cấu hình audit của fixture. Nếu dùng rule profile, tạo sẵn profile hợp lệ bằng quy trình fixture trước khi chạy bằng role shadow.

```bash
java -jar api/target/listing-guard-api.jar \
  --spring.profiles.active=prod,catalog-shadow \
  --listing-guard.workspace.enabled=true --listing-guard.workspace.audit.enabled=true \
  --isolated-preview --comparison="$COMPARISON_ID" --tenant="$TENANT_ID" \
  --account="$ACCOUNT_ID" --experiment=fixture-v1 --max-batches=10
```

Thêm `--status` để đọc tổng hợp. Dùng lại cùng comparison, tenant, account và experiment để tiếp tục. Profile xác minh generation của scanner trong tiến trình cô lập và ghi nhận khi snapshot local lệch activation DB. `ISOLATED_SCANNER_ONLY` chưa xác minh scanner API production. Khi activation head đổi do rollback hoặc activate, lượt dang dở trở thành `STALE`. Kết quả đã hoàn tất là lịch sử của experiment. XML và [HF đã duyệt](hf-snapshot-comparison.md) dùng hợp đồng nguồn riêng. Legacy thiếu projection, cặp chéo nguồn và comparison thiếu coverage bị chặn.

## Coverage và full fallback

| Đường scanner | Candidate và fixture | Giới hạn |
| --- | --- | --- |
| `catalog_exact`, `catalog_phrase` | Dùng input của normalizer marketplace, token scanner và dạng bỏ khoảng trắng, với mark cũ/mới. Fixture exact, phrase, joined/split và removal. | Ngữ cảnh và biến thể vẫn cần full reference. |
| `catalog_fuzzy` | Dùng OSA và cận trên theo độ dài cho ruleset đã đối chứng. Fixture PostgreSQL có typo chỉ qua shortlist nhờ trigram biên từ. | Giữ full scope khi ruleset, scorer hoặc số event vượt phạm vi đã chứng minh. Vượt ngân sách so sánh chọn đầy đủ listing đó. |
| `famous_name` và alias | Full reference chạy danh sách famous của ruleset nếu có. | Khi cấu hình chưa được đối chứng, chọn toàn scope để giữ độ phủ cho alias, sound-alike và tín hiệu toàn catalog. |
| `geo_sport_combination`, `color_name_contains_mark`, `pure_color_description` và common words | Full reference vẫn dùng các rule ngữ cảnh và số đếm từ của từng catalog. | Hiệu ứng có thể lan sang listing không chứa mark đổi. |
| Watchlist, profile, product relevance và Nice | Giữ context project chính thức trong scanner. Hint không loại theo class, thiếu product context hay từ thông dụng. | Đổi context làm checkpoint stale. |
| Printed text và OCR | Dùng `design_text` và OCR đã lưu. OCR có chữ giữ full path vì scanner có thể khôi phục dấu cách nhờ catalog. Ảnh chưa đọc hoặc đọc lỗi được tính incomplete. | Không khởi động OCR mới. |
| Customization và phân tích production | Đối chứng bằng đường deterministic `evaluate` cho listing chuẩn. | Dòng có Amazon Custom được đưa vào candidate nhưng tính incomplete. Các bước chỉ có trong `audit` chính thức nằm ngoài scope đối chứng. |

Danh sách rule ở [RuleIds](../../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/config/RuleIds.java). Mọi đường chưa chứng minh độ phủ đều giữ full audit. `REMOVED_FROM_SNAPSHOT` không xác nhận tình trạng pháp lý. Shadow preview không đóng alert hiện có. Strict giữ audit evidence cũ và vẫn coi listing stale nếu generation thay đổi.

## Bền vững, tenant và tài nguyên

Slot PR 04 và khóa catalog điều phối runner với sync, diff và worker tham gia. Backup và job ngoài coordinator vẫn cần cửa sổ vận hành riêng. Roster gồm tối đa 5.000 listing chưa xóa hoặc ngừng bán của đúng tenant/account. Lô tối đa 20 listing dùng keyset theo UUID trên index của roster và commit cursor, kết quả cùng alert preview trong một giao dịch repeatable-read có timeout 90 giây. Invocation kiểm tra ngân sách ba phút giữa các lô. Ba lỗi dừng các lần tiếp tục trên cùng experiment.

Run giữ fingerprint nội dung, OCR, template, context và activation head. Tiếp tục với đúng khóa hoặc tạo experiment mới để thay scope. Drift làm kết quả dở dang stale. Alert preview gắn event với serial/mark đã quan sát. Run giữ tenant, project và account. Roster giữ seller được giao cùng ref audit tại lúc đóng băng. Khóa run/listing/event chặn preview trùng khi replay. Không lưu text listing, OCR, buyer hoặc raw findings. Schema chỉ tạo bảng và index khóa mới, có thể rollback binary bằng cách ngừng profile và giữ các bảng lịch sử.

[Migration V124](../../../api/src/main/resources/db/migration/V124__trademark_shadow_audit.sql) [Metric V125 và so sánh trước/sau](../../quality/trademark/incremental-correctness.md) [Slot PR 04](auto-sync-recovery.md) [Ngân sách VPS](../../architecture/vps-resource-budget.md)

## Định nghĩa số đo

Candidate recall là listing thực sự thay đổi theo full A/B đã được chọn chia số listing thay đổi. Finding recall so phần delta trước/sau tìm lại trong lượt candidate với delta full. Báo cáo đếm riêng thay đổi bất ngờ chỉ có trong lượt candidate. Critical recall chỉ tính HIGH mới hoặc đổi ở B. V125 đo thêm delta evidence, metadata và risk cùng thời gian từng pha. Mẫu số rỗng trả về null và dòng chưa đủ dữ liệu làm GO thất bại. Scan reduction là tỷ lệ lượt B có thể tiết kiệm nếu chỉ quét candidate. Chi phí thật của shadow gồm A, B và lượt B cho candidate. Peak RSS của các tiến trình, spill và tải VPS cần đo riêng.

Mục tiêu đề xuất là candidate recall ≥99,5%, zero missed critical HIGH, zero duplicate preview, zero cross-tenant leak, zero thay đổi audit hoặc strict gate và giảm ≥70% lượt B trên workload phù hợp. GO cho phép thử fixture. NO-GO cho production hoặc carry-forward evidence đến khi xác minh nguồn, serving, holdout và tài nguyên VPS.

## Kết quả lịch sử PR 06 trên fixture

Fixture gồm 26 listing trong một account Etsy và hai listing đối chứng ngoài scope. Trong lượt PostgreSQL 16.16 tại Codex Cloud, full A/B thấy 4 listing thay đổi. Candidate chọn 4/26 và tìm lại cả 4 listing, 4/4 finding và 2/2 finding HIGH. Dự kiến giảm 22/26 lượt quét B (84,6%). Journal có 4 alert preview; mở lại cùng experiment giữ nguyên tổng. Không có audit, job audit hoặc project alert chính thức mới. Hai lượt cho cùng tổng hợp mất 1.540–3.235 ms từ lúc tạo tới checkpoint hoàn tất, gồm thời gian giữa hai lần gọi. Chỉ số này không dùng để định cỡ VPS.

Fixture chạy qua normalize, scanner và import thật với dữ liệu dựng. Sound-alike không chung token hoặc trigram, alias nổi tiếng, hiệu ứng common-word ở quy mô catalog thật và đối chứng Amazon Custom cần thêm holdout có nhãn trước khi cân nhắc nâng cấp. Query count, peak RSS, queue lag và thời gian replay trên tải đại diện vẫn chưa đo. Giữ full re-audit cho mọi project.

## Đối chứng ruleset 12n

Trong môi trường fixture, đặt `--listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12n.yaml`. Thêm `--certified-long-exact` để thử thu hẹp candidate với đúng hash được chứng nhận và scorer tắt. Dùng experiment riêng cho lượt full fallback bỏ cờ. Khi tiếp tục run chưa hoàn tất, giữ nguyên cờ. Nếu đã đổi cờ và thấy `STALE`, tạo experiment mới sau khi đối chiếu context. So kết quả đầy đủ A/B, các lý do fallback và cả evidence, metadata, risk trước khi đánh giá. [Phạm vi chứng nhận](../../quality/trademark/ruleset-certification.md)
