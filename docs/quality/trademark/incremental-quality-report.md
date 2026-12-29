# TM-QA01 · Incremental shadow và an toàn

Đo với Postgres 16 trên catalog A/B dựng và ruleset `trademark-risk-2026-11b`. Assets bật riêng trong test để scanner đọc OCR đã lưu. Không có ảnh được gửi sang OCR provider. Cohort gồm 41 listing khác nhau chia bốn kịch bản với 16 serial dựng phân bố theo cặp. Cohort hiệu năng không được cộng vào mẫu recall.

| Kịch bản | Đã xử lý | Candidate | Affected tìm lại / tổng | Finding tìm lại / tổng | HIGH tìm lại / tổng | Giảm lượt B dự kiến |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Catalog deltas | 27 | 23 | 16/17 | 18/19 | 11/11 | 14,8% |
| Common word fanout | 10 | 9 | 9/9 | 9/9 | 8/8 | 10,0% |
| Không affected | 3 | 0 | N/A | N/A | N/A | 100,0% |
| Prefix không tương thích | 0 | 0 | N/A | N/A | N/A | N/A |
| Tổng chất lượng | 40 | 32 | 25/26 | 27/28 | 19/19 | 20,0% |

Candidate precision là 25/32 (78,1%). Candidate recall 96,2% có khoảng Wilson 95% xấp xỉ 81,1–99,3%. Finding recall 96,4%, HIGH recall 100% với khoảng Wilson 83,2–100%. Một listing và một finding đã bị bỏ sót, không có HIGH miss quan sát được ở Track B. Những số này cùng một số ít cặp catalog, nên không chứng minh tỷ lệ độc lập ở production. Chỉ kịch bản prefix bị BLOCKED (1/4) với `COVERAGE_MISMATCH`. Có một listing OCR lỗi, được đưa vào candidate nhưng tính incomplete. Full re-audit vẫn là fallback cho các kịch bản, kể cả khi chỉ số trống hoặc chưa đạt ngưỡng.

## Reproduction TMQA-P1-01

| Thuộc tính | Giá trị quan sát |
| --- | --- |
| Case | `catalog-deltas/substitution`, phiên bản dữ liệu v1 |
| Field và token | `title`, `lunex` từ title fixture |
| Generation | Không có record Luvex trong A; B thêm serial dựng `90000007` tên Luvex |
| Đối chiếu mong đợi của Track B | Full B ghi `catalog_fuzzy` MEDIUM; A không ghi finding tương ứng |
| Kết quả candidate | `selected=false`, `reference_findings=1`, `matched_findings=0` |
| Nguyên nhân | `ShadowCandidates` so token, compact substring và trigram nội bộ. `lunex` và `luvex` không có trigram nội bộ chung. Default scan dùng pg_trgm có biên từ rồi xác minh OSA, nên chấp nhận cặp này. |

Chạy theo lệnh tại [thiết kế](benchmark-design.md), sau đó lọc `shadow.scenarios[].cases[]` theo `id == "substitution"`. JSON trả cả `referenceB` và `normalizedTitle`. Đây là candidate discovery gap trên fixture. Giữ nguyên thuật toán, dùng full fallback và đối chiếu đề xuất trong [backlog](optimization-backlog.md).

Đối chứng mới ghi nhận OCR `Duskwren` HIGH và hai finding HIGH khi có hai ảnh. `phonetic` không tạo delta trong full B, nên không chứng minh candidate phonetic coverage. Status và class có event thật nhưng không đổi finding identity trong hai ca đã chọn. Removal được đo bằng finding delta khi record vắng khỏi projection và không dùng để suy diễn legal status. Catalog source HF và legacy giữ ngoài phép đối chiếu V122.

## An toàn

Harness kiểm report replay giữ nguyên, roster chỉ thuộc tenant/account đã chọn dù tài khoản khác có cùng từ khóa, và đếm audit chính thức, job chính thức, project alert trước/sau shadow. Không thấy các bảng đó tăng. Có 27 alert preview ở hai cohort có finding và không phát sinh thêm khi replay. Bộ test strict hiện có kiểm stale catalog/ruleset, nội dung/ảnh đổi, catalog thiếu, admin override, cross-tenant và Etsy `markPosted` bằng DB thử nghiệm. Không thực hiện publication thật và không sửa strict default LEGACY. Facts về rollback, kịch bản blocked, interruption/checkpoint và serving mismatch được kiểm trong các regression gốc ngoài cohort đo.

**NO-GO** cho thay full re-audit bằng incremental. **GO** cho nghiên cứu shadow mở rộng trong môi trường cô lập, có corpus được duyệt và luôn giữ full reference. [Kết quả scanner độc lập](scanner-quality-report.md) [Tài nguyên](performance-report.md) [Ma trận rule](matching-rule-coverage.md)
