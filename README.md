<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/design/logo/lockup-horizontal-reverse.svg">
    <img src="docs/design/logo/lockup-horizontal.svg" alt="Listing Guard" height="40">
  </picture>
</h1>

[![CI](https://github.com/thanhdatpb/Listing-Guard/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/thanhdatpb/Listing-Guard/actions/workflows/ci.yml)

**Listing Guard là sản phẩm độc lập, kiểm listing trước khi đăng, dành cho seller POD và e-commerce Việt Nam bán trên Amazon và Etsy.**
Đây là phần mềm độc quyền, mỗi khách hàng có một bản cài riêng chạy trên máy chủ của khách ([giấy phép](#giấy-phép)).

## Giá trị chính

- **Kiểm nhanh:** dán một bảng listing từ Google Sheet hoặc CSV, nhận kết quả theo từng dòng và từng trường trong vài giây;
  luật xác định (độ dài, từ cấm, thiếu trường, định dạng), mỗi phát hiện nói rõ nguồn và bằng chứng.
- **Trademark theo nhãn đã cấp:** so từng cụm trong tiêu đề, tag và mô tả với danh mục nhãn hiệu USPTO do bên vận hành nạp;
  kết quả có giải thích, kèm danh sách nhãn riêng của khách (tên đội, slogan). Đây là cảnh báo tham khảo, không phải kết luận pháp lý.
- **Kho listing:** lưu listing theo project, brand và tài khoản bán; phân công người phụ trách, duyệt, cảnh báo và lịch sử sửa.
- **Xuất sạch:** xuất file theo template của từng tài khoản Amazon hoặc Etsy, có cổng "Sẵn sàng xuất" chặn listing còn lỗi; không đăng
  gì lên sàn.
- **Google Sheets:** dán bảng từ Google Sheet (hoặc tải `.xlsx`/`.xlsm`/CSV/TSV) để kiểm và chép kết quả về Sheet.

Ngoài phạm vi: tự sửa listing, đăng bài hay ghi lên sàn, tối ưu SEO và từ khoá, tư vấn giá.

## Kiến trúc tóm tắt

![Kiến trúc hệ thống: client và tích hợp gọi Listing Guard API, dùng ruleset có phiên bản, danh mục nhãn hiệu, PostgreSQL và các job vận hành.](docs/images/architecture-overview.svg)

Java 21, Spring Boot 4, Maven nhiều module, PostgreSQL 16 + pgvector, Flyway. Giao diện: Console (Thymeleaf + htmx) và `/app`
(React/TypeScript), cả hai nằm trong một JAR. Tách bạch: luật xác định (`rule-engine`), quét trademark (`trademark-scanner`),
bằng chứng chính sách (`rag-analyzer`), kho listing (`workspace-sheets`, `api`). Dịch vụ AI (OCR, embedding) là tuỳ chọn, tắt mặc định.
Processing Report được tải thủ công từ Seller Central và nạp tại `/app/export/feed-report`; thông báo khớp listing theo tài khoản và SKU, không tự đổi trạng thái ([luồng](docs/images/processing-report-flow.svg), [hướng dẫn](docs/processing-report.md)).
Mỗi khách một bản cài riêng (một client, dữ liệu của khách nằm trên máy của khách), có thể mở rộng nhiều khách trên một bản cài sau này
([ADR-091](docs/adr/ADR-091-proprietary-license-and-per-customer-deployment.md)). Chi tiết: [hướng dẫn dự án](docs/overview.md),
[tham chiếu sản phẩm](docs/product-reference.md).

## Chạy thử trên máy local

Cần Java 21 và Docker. API khởi động không cần model hay khoá bên ngoài.

```bash
docker compose up --build -d
docker compose run --rm admin client create demo-client
docker compose run --rm admin key create demo-client --label="first key"   # khoá hiện một lần
./mvnw -B verify                                                           # build và test (cần Docker)
```

Dữ liệu mẫu và bản demo: [docs/demo.md](docs/demo.md). Triển khai thật: [VPS (Ubuntu + Cloudflare)](docs/deploy-vps.md) và
[gói triển khai HappyC](docs/deploy-happyc.md). Trademark cần một catalog do bên vận hành nạp
([hướng dẫn](docs/trademark-catalog.md)); không có catalog thì kiểm trademark trả `503 trademark-not-configured`.

## Giấy phép

Phần mềm độc quyền, © 2026 Thanh Dat Tran. Mọi quyền được bảo lưu: không sao chép, sửa, phân phối hay host cho bên thứ ba nếu
không có văn bản cho phép của tác giả. Việc sử dụng theo thoả thuận riêng bằng văn bản; liên hệ tác giả để xin phép.
Các bản phát hành trước đây theo MIT vẫn giữ MIT cho các bản đó. Xem [LICENSE](LICENSE), [thông báo bên thứ ba](THIRD-PARTY-NOTICES.md)
và [quy ước đóng góp nội bộ](CONTRIBUTING.md).

## Roadmap

- Decide a generic and short word policy for a real catalog: on the Hugging Face catalog all 20 sample listings came back `HIGH` ([measurement](docs/deploy-readiness.md#the-catalog-measured-on-the-real-hugging-face-build)), then run `backtest` on a labelled file.
- Run the smoke test on the Oracle A1 (ARM64 hardware) and measure a trademark check there.
- Verify the USPTO conversion and run the trademark evaluation on real data ([ADR-009](docs/adr/ADR-009-trademark-risk-scanner.md)).
- Verify the TSDR status check against the real TSDR once a key exists, and decide how its dead-mark report feeds the next catalog sync ([ADR-009](docs/adr/ADR-009-trademark-risk-scanner.md#tsdr-status-check-job-tsdr-status)).
- Review official image thresholds and build bounded image decoding and upload staging ([ADR-008](docs/adr/ADR-008-image-compliance-checker.md)).
- Evaluate retrieval, then implement the optional policy analyzer and real LLM adapter ([ADR-011](docs/adr/ADR-011-policy-grounded-analyzer.md)).
- Continue contract compatibility and Java SDK evolution ([ADR-022](docs/adr/ADR-022-api-contract-and-compatibility.md), [ADR-023](docs/adr/ADR-023-java-client-sdk.md)).
- Review variation sources and real workshop print profiles ([ADR-015](docs/adr/ADR-015-variation-checks.md), [ADR-016](docs/adr/ADR-016-personalization-screening.md)).
- Verify listing workspace templates against real Amazon templates (.xlsm/.txt); editor, cloning and export by account template.
- Let `WorkspaceExports.preview` take the listings, audits and gate that the family export plan already read, so the export dialog costs fewer than its 17 statements ([ADR-070](docs/adr/ADR-070-family-sku-patterns-added-variations-and-export.md)).

See the [detailed status and project guide](docs/overview.md) for implemented behavior and remaining work.


## Tài liệu

- [Detailed project guide](docs/overview.md)
- [Rulesets and sourcing](docs/rulesets.md)
- [Trademark catalog and USPTO data](docs/trademark-catalog.md)
- [Policy corpus and retrieval](docs/policy-corpus.md)
- [Policy change monitor](docs/policy-monitor.md)
- [Input schema](docs/input-schema.md)
- [Listing health report and batch check](docs/batch-check.md)
- [Listing workspace](docs/workspace.md)
- [MCP server](docs/mcp.md)
- [Integration guide](docs/integration-guide.md)
- [Deployment](docs/deployment.md)
- [Oracle A1 deployment](docs/deploy-oracle.md)
- [VPS deployment (Ubuntu 24.04 amd64, Vietnamese)](docs/deploy-vps.md)
- [Deploy readiness](docs/deploy-readiness.md)
- [Vận hành catalog nhãn hiệu](docs/operations/trademark-catalog/catalog-operations.md)
- [Architecture decisions](docs/adr/)
- [Tham chiếu sản phẩm (English)](docs/product-reference.md)
- [Input format adapters](docs/adapters.md)
- [Official agent skill](docs/agent-skill.md)
- [VPS cho HappyC](docs/deploy-happyc.md)
- [Third-party notices](THIRD-PARTY-NOTICES.md)
- [Release notes](docs/releases/v0.11.0.md)

Ads local bulksheets for Sponsored Products, Brands and Display (screen "Quảng cáo", each off by default): project leads and sellers plan, check and export campaigns for manual upload, then attach the downloaded errors. No Ads API or performance import; the Brands and Display layouts are unverified. See [ads bulk files](docs/ads.md), [ADR-097](docs/adr/ADR-097-sponsored-products-bulksheets.md), [ADR-100](docs/adr/ADR-100-ads-screen-roles-suggested-bids.md) and [ADR-102](docs/adr/ADR-102-sponsored-brands-and-display.md).
