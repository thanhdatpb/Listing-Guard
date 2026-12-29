# Điều kiện phát hành trademark sau TM-QA02

| Phạm vi | Quyết định | Điều kiện và cách quay lại |
| --- | --- | --- |
| 11b lịch sử | GO giữ hiện trạng | 1.441 kết quả scanner khớp baseline, gồm 850 golden. Xác minh fingerprint của cấu hình trước mỗi thử nghiệm. |
| 12n đánh giá offline | GO | Dùng YAML đúng hash và fixture cố định. Dừng experiment nếu drift, chạy lại với ID mới. |
| 12n kích hoạt mặc định | NO-GO | Cần holdout theo quy trình reviewer, quyết định nâng ruleset riêng và xác minh runtime. Giữ cấu hình ruleset đã được phê duyệt. |
| XML comparison | CONDITIONAL GO cô lập | Chỉ cặp có coverage và projection tương thích. Dừng khi comparison báo bị chặn. |
| HF comparison | CONDITIONAL GO cô lập | Chỉ cặp đã duyệt cùng namespace và lineage. Bằng chứng bên thứ ba cần xác minh riêng. |
| XML incremental shadow | CONDITIONAL GO cô lập | Dùng full A/B và kiểm các dòng incomplete. Quay về full scope nếu có miss hoặc evidence thiếu. |
| HF incremental shadow | CONDITIONAL GO cô lập | Giới hạn trong cặp HF cùng lineage, với đầy đủ điều kiện nguồn và fallback. |
| 12n thu hẹp candidate | CONDITIONAL GO thử nghiệm cô lập | Dùng đúng fingerprint, scorer tắt, cờ opt-in và comparison đã hoàn tất. Bỏ cờ, dùng experiment mới để chạy full scope. |
| Kích hoạt catalog production | NO-GO | PR 02B, ODP/TSDR, completeness và serving verification còn cần bằng chứng thực tế. Không đổi catalog đang phục vụ. |
| Incremental monitoring production | NO-GO | Cần holdout đủ đa dạng, điều kiện runtime, rollback và chấp thuận maintainer. Giữ full re-audit. |
| Carry-forward strict evidence | NO-GO | Audit từ generation hoặc ruleset cũ giữ nguyên lịch sử và phải kiểm tra lại trước khi publication đủ điều kiện. |
| Live AI advisory | NO-GO | Cần đánh giá live được phê duyệt, kiểm provenance và quyền xử lý dữ liệu. AI không cấp eligibility. |
| Pilot production có kiểm soát | NO-GO | Cần PR 02B, kiểm thử phục hồi và phê duyệt pilot riêng. |

## Quy trình đối chứng và quay lại

1. Tạo môi trường fixture cô lập theo runbook. Với CLI, chọn ruleset test qua `LISTING_GUARD_TRADEMARK_RULESET` hoặc cấu hình `listing-guard.trademark.ruleset` đã được source xác nhận. Dùng giá trị đã ghi trong test 11b hoặc 12n nếu chạy Maven. So artifact với hash và normalization trong manifest.
2. Kiểm tra version, source namespace, coverage và serving observation từ comparison và báo cáo shadow. Chỉ tiếp tục khi cặp hợp lệ. `ISOLATED_SCANNER_ONLY` mô tả phạm vi xác minh tại tiến trình thử nghiệm.
3. Đọc trạng thái với `--status` và xem `reason`, `fallback`, `incomplete` và từng delta. Tiếp tục checkpoint với đúng comparison, tenant, account, experiment và cờ. Nếu stale, giữ journal cũ và tạo run mới sau khi kiểm tra lại input và activation.
4. Đối chiếu cùng bộ input ở chế độ full A/B có và không có cờ 12n. Với sai lệch, bỏ cờ và mở experiment mới. Khi đánh giá một binary tối ưu lookup, dùng lại binary đã biết tốt trong môi trường cô lập. Tái xác minh audit chính thức theo version, nội dung và evidence trước mọi thử nghiệm publication.

[Runbook shadow](../../operations/trademark-catalog/shadow-reaudit.md) · [Quy trình khôi phục sync](../../operations/trademark-catalog/auto-sync-recovery.md) · [Catalog comparison](../../operations/trademark-catalog/catalog-change-preview.md)

## Chuẩn bị holdout reviewer

Trạng thái BLOCKED vì chưa có tập độc lập đã được cấp quyền và reviewer được xác nhận. Dùng quy trình hai reviewer và adjudication trong giao thức TM-OPT01A. Template intake trong v2 giữ case ID giả danh, nội dung tối thiểu đã được duyệt, vị trí finding, evidence thiết kế/OCR và tình trạng đọc ảnh, cùng generation, serial, trạng thái và Nice class. Reviewer ghi Cần sửa ngay, Nên xem hoặc Ổn cho risk, ghi trạng thái completeness riêng, giải thích uncertainty và nguồn adjudication. Chốt annotation và checksum trước khi chạy prediction. Tách nhóm trùng mark/listing family giữa development và holdout. Không gửi listing thật ra dịch vụ ngoài hoặc commit nhãn riêng tư. [Giao thức holdout](research/holdout-protocol.md) · [Biểu mẫu v2](../../../eval/trademark/quality/v2/reviewer-template.json)
