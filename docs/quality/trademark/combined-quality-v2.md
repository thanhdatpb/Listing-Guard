# TM-QA02 · Đối chứng chất lượng v2

Nền `d3835f2bc8d640ac354cf335f47adca68d5cdd51` gồm PR #382–386. CI nền hoàn tất thành công. Track scanner dùng nhãn đã chốt. Track incremental dùng full scanner PostgreSQL trên A/B làm oracle về thay đổi evidence. Scanner có thể bỏ sót risk so với nhãn dù incremental đạt 100% so với oracle. Các bộ TM-QA01, TM-OPT01A, TM-OPT01B và TM-HF01 giữ nguyên. [CI nền](https://github.com/thanhdatpb/Listing-Guard/actions/runs/52521188351) · [Thiết kế v1](benchmark-design.md)

## Tái lập scanner

| Golden 850 | 11b | 12n |
| --- | ---: | ---: |
| Precision (HIGH hoặc MEDIUM) | 339/455 (74,51%) | 340/456 (74,56%) |
| Recall (HIGH hoặc MEDIUM) | 339/549 (61,75%) | 340/549 (61,93%) |
| F1 | 0,6753 | 0,6766 |
| HIGH precision | 183/397 (46,10%) | 184/398 (46,23%) |
| HIGH recall | 183/339 (53,98%) | 184/339 (54,28%) |
| HIGH → Ổn | 119 | 118 |
| HIGH → Nên xem | 37 | 37 |
| Tỷ lệ false positive | 116/301 (38,54%) | 116/301 (38,54%) |

11b tái lập 1.441 lượt quan sát. 12n giữ 1.468/1.468 HIGH finding và 136/136 must-catch đã lên HIGH ở 11b. Case đổi duy nhất là `TM-0150` trên golden, từ Ổn thành Cần sửa ngay nhờ exact bốn token. 95% Wilson của HIGH recall 12n xấp xỉ 49–60% trên fixture. Giá trị này còn chịu phụ thuộc do nhóm mark trùng và độ phủ catalog tổng hợp. [Tái lập TM-OPT01A](research/scanner-research.md) · [Nhãn và xung đột](dataset-audit.md) · [Giải thích case TM-0150](long-phrase-matching.md)

## Tái lập incremental lịch sử

TM-OPT02A XML tái lập 26/26 listing theo finding/risk (28/28 khi tính delta mở rộng), 28/28 finding, 19/19 HIGH, 30/30 evidence, 2/2 metadata và 26/26 risk. Tier 1 sparse chọn 100/1.000. TM-HF01 tái lập 14/14 listing theo finding/risk (16/16 khi tính delta mở rộng), 15/15 finding, 6/6 HIGH, 17/17 evidence, 2/2 metadata và 14/14 risk, với 16/18 candidate. Giữ full fallback khi thiếu bằng chứng nguồn hoặc ruleset. Hai lượt dùng fixture khác nhau. [XML lịch sử](incremental-correctness.md) · [HF lịch sử](hf-incremental-quality.md)

## Thành phần và giới hạn của v2

Bộ v2 có 34 dòng cố định, 12 dòng sinh với seed 240612 và một đối chứng Amazon. 43 dòng Etsy gồm các nhóm exact, fuzzy, metadata, design, OCR và controls. Bốn dòng Amazon kiểm brand, bullet, search terms và một đối chứng. Hai cặp nguồn chạy lại cùng cohort, vì vậy 47 dòng trên mỗi cặp không cộng dồn giữa nguồn hoặc giữa ruleset. OCR chưa hoàn tất là một record incomplete riêng. Test xác nhận tiếp tục dùng OCR restoration cho dòng đã đọc. Không dùng phát hiện vắng khỏi projection để kết luận về hiệu lực pháp lý. Cặp XML ↔ HF và legacy thiếu projection giữ quy tắc chặn hiện có.

Test fixture so full scanner A/B với lượt quét candidate trên B, giữ separate delta finding, HIGH, evidence, metadata và risk. Với 12n còn chạy full fallback trên cùng roster. Replay trạng thái hoàn tất giữ report và số preview. Histories chính thức, activation, audit job, project alert và email được kiểm tra không phát sinh. Dòng bất kỳ có delta canonical mà mất candidate làm test thất bại. [Fixture và ca kiểm thử](../../../api/src/test/java/com/thanhdatpb/listingguard/api/workspace/audit/CombinedQualityFixture.java) · [Manifest](../../../eval/trademark/quality/v2/manifest.json) · [Kết quả JSON](../../../eval/trademark/quality/v2/observed.json)

## Ma trận v2 theo từng cặp nguồn

Mỗi dòng gồm 47 listing thuộc hai marketplace tách biệt. Candidate recall và precision dùng định nghĩa affected mở rộng của V125. Các tỷ lệ ghi số tìm lại chia số theo full A/B.

| Nguồn và ruleset | Candidate | Candidate recall | Finding | HIGH | Evidence | Metadata | Risk | Candidate precision |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| XML · 11b | 42/47 | 21/21 | 20/20 | 8/8 | 21/21 | 1/1 | 19/19 | 21/42 |
| XML · 12n | 42/47 | 39/39 | 38/38 | 22/22 | 41/41 | 3/3 | 35/35 | 39/42 |
| HF · 11b | 42/47 | 21/21 | 20/20 | 8/8 | 21/21 | 1/1 | 19/19 | 21/42 |
| HF · 12n | 42/47 | 39/39 | 38/38 | 22/22 | 41/41 | 3/3 | 35/35 | 39/42 |

Mỗi dòng có 1 listing OCR chưa hoàn tất và 2/47 dòng chọn do fallback OCR, gồm OCR restoration và ảnh chưa đọc. Không quan sát miss candidate, miss HIGH hoặc event trùng khi replay. Giảm lượt quét B tiềm năng là 5/47 (10,64%) trong cohort nhiều delta. 12n bỏ cờ thử nghiệm chọn đủ 47/47 với `UNREVIEWED_SCANNER_FULL_SCOPE` và giữ các delta quan sát được. Với 11b, cohort Amazon có 0 affected và recall trả N/A. 12n ghi 3/3 candidate đúng trên Amazon khi các cụm bốn token được thêm.

Cận dưới Wilson 95% cho candidate recall là khoảng 84,5% ở 21/21, 91,0% ở 39/39 và 96,3% ở 100/100 của Tier 1. Những cohort này dùng lại mark, trường và catalog fixture. Số mẫu hiệu dụng độc lập chưa được xác định và chưa đủ cơ sở dùng các khoảng trên để kết luận recall production ≥99,5%. [Kết quả theo marketplace và từng case](../../../eval/trademark/quality/v2/observed.json)

## Chạy lại bằng dữ liệu tổng hợp

```bash
./mvnw -B -Pweb-system-node -pl api -am -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=CombinedQuality11bIntegrationTest,CombinedQuality12nIntegrationTest,ShadowCandidatesTest' test
./mvnw -B -Pweb-system-node -pl api -am -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=CombinedQuality12nIntegrationTest,LongPhrasePostgresIntegrationTest' \
  -Dtm.qa02.performance=true test
python3 -B scripts/trademark-qa02.py \
  --historical api/target/tm-qa02-11b.json --candidate api/target/tm-qa02-12n.json \
  --scanner target/tm-qa02-scanner-comparison.json --out target/tm-qa02-observed.json
```

Tạo `target/tm-qa02-scanner-comparison.json` bằng `scripts/trademark-opt01b.py` từ JSON 11b trên nền, JSON 11b sau thay đổi và JSON 12n. Xem lệnh tạo input scanner tại TM-OPT01B. Ghi ra `target/` để các báo cáo lịch sử không bị ghi đè. Maven thường chạy 47 listing, còn Tier 1 và phép đo SQL chỉ bật theo yêu cầu. [Lệnh scanner và nguồn dữ liệu](long-phrase-matching.md) · [Chứng nhận 12n](ruleset-certification.md) · [Quyết định phát hành](release-readiness.md)
