package com.thanhdatpb.listingguard.api.docs;

/**
 * Example payloads shown in the OpenAPI document. A test posts {@link #ETSY_REQUEST} to the real endpoint and
 * checks that it answers with the findings of {@link #ETSY_RESULT}, so that example cannot drift from the real
 * behavior. The problem examples copy the messages the code produces; ids and timestamps are made up.
 */
public final class ApiExamples {

    private ApiExamples() {
    }

    public static final String ETSY_REQUEST = """
            {
              "marketplace": "ETSY",
              "listing": {
                "title": "Handmade Ceramic Mug",
                "description": "Hand-thrown stoneware mug, 350 ml.",
                "tags": ["mug", "Mug", "gift_idea"],
                "price": {"amount": 1999, "divisor": 100, "currency_code": "USD"},
                "taxonomy_path": ["Home & Living", "Kitchen & Dining", "Mugs"],
                "materials": ["stoneware"],
                "images": ["https://example.com/mug-1.jpg"],
                "quantity": 0
              }
            }
            """;

    public static final String ETSY_RESULT = """
            {
              "checkId": "5331208a-583a-4ff3-a990-99a7440ae59f",
              "status": "COMPLETED",
              "marketplace": "ETSY",
              "rulesetVersion": "etsy-2026-12",
              "analysisVersion": "etsy-2026-12",
              "contentHash": "4a4c5b26f7cd836c45d914b623e5aa16b8c5e58690b685485a85bec74ca8bd08",
              "cached": false,
              "createdAt": "2026-10-28T09:15:30.123456Z",
              "summary": {"errors": 4, "warnings": 1, "infos": 0},
              "findings": [
                {
                  "ruleId": "required_fields",
                  "source": "RULE",
                  "severity": "ERROR",
                  "field": "who_made",
                  "value": null,
                  "message": "Thiếu trường bắt buộc 'who_made'.",
                  "suggestion": "Bổ sung giá trị cho trường 'who_made' trước khi publish."
                },
                {
                  "ruleId": "required_fields",
                  "source": "RULE",
                  "severity": "ERROR",
                  "field": "when_made",
                  "value": null,
                  "message": "Thiếu trường bắt buộc 'when_made'.",
                  "suggestion": "Bổ sung giá trị cho trường 'when_made' trước khi publish."
                },
                {
                  "ruleId": "price_quantity_positive",
                  "source": "RULE",
                  "severity": "ERROR",
                  "field": "quantity",
                  "value": "0",
                  "message": "Số lượng là 0, phải lớn hơn 0.",
                  "suggestion": "Nhập số lượng lớn hơn 0."
                },
                {
                  "ruleId": "tag_characters",
                  "source": "RULE",
                  "severity": "ERROR",
                  "field": "tags[2]",
                  "value": "gift_idea",
                  "message": "Tag 'gift_idea' chứa ký tự không hợp lệ: '_'.",
                  "suggestion": "Xoá hoặc thay các ký tự không hợp lệ trong tag này."
                },
                {
                  "ruleId": "duplicate_tags",
                  "source": "RULE",
                  "severity": "WARNING",
                  "field": "tags[1]",
                  "value": "Mug",
                  "message": "Tag 'Mug' trùng với tag ở vị trí 1.",
                  "suggestion": "Xoá tag trùng hoặc thay bằng một tag khác để tận dụng đủ chỗ."
                }
              ]
            }
            """;

    public static final String AMAZON_REQUEST = """
            {
              "marketplace": "AMAZON",
              "listing": {
                "title": "Hardside Carry-On Luggage Luggage Spinner Luggage! 20 Inch",
                "brand": "Roadster",
                "bullet_points": [
                  "Lightweight polycarbonate shell",
                  "Four 360-degree spinner wheels",
                  "TSA-approved lock",
                  "Expandable main compartment",
                  "Interior packing straps",
                  "Contact us at www.roadster.example"
                ],
                "description": "A durable hardside suitcase for short trips.",
                "search_terms": "carry on suitcase cabin bag spinner",
                "product_type": "LUGGAGE",
                "price": {"amount": 89.99, "currency_code": "USD"},
                "quantity": 12,
                "images": ["https://example.com/luggage-1.jpg"]
              }
            }
            """;

    public static final String AMAZON_RESULT = """
            {
              "checkId": "0d7f2c1d-9a11-4a58-9c6e-7f0c2f3e6a52",
              "status": "COMPLETED",
              "marketplace": "AMAZON",
              "rulesetVersion": "amazon-2026-12c",
              "analysisVersion": "amazon-2026-12c",
              "contentHash": "9c1e5f0a62b7d34e8a1f0c5d7b2e4a6893d1c0f5e7a2b4d6c8e0f1a3b5d7c9e1",
              "cached": false,
              "createdAt": "2026-10-28T09:20:11.482913Z",
              "summary": {"errors": 0, "warnings": 4, "infos": 0},
              "findings": [
                {
                  "ruleId": "title_repeated_words",
                  "source": "RULE",
                  "severity": "WARNING",
                  "field": "title",
                  "value": "Luggage",
                  "message": "Từ 'Luggage' xuất hiện 3 lần trong tiêu đề, tối đa 2 lần.",
                  "suggestion": "Bỏ bớt 1 lần xuất hiện của từ 'Luggage' trong tiêu đề."
                },
                {
                  "ruleId": "title_forbidden_chars",
                  "source": "RULE",
                  "severity": "WARNING",
                  "field": "title",
                  "value": "!",
                  "message": "Tiêu đề chứa ký tự không được phép: '!'.",
                  "suggestion": "Xoá ký tự '!' khỏi tiêu đề (chỉ được giữ khi nó là một phần của tên brand)."
                },
                {
                  "ruleId": "bullet_count",
                  "source": "RULE",
                  "severity": "WARNING",
                  "field": "bullet_points",
                  "value": "6",
                  "message": "Listing có 6 bullet point, tối đa 5.",
                  "suggestion": "Bỏ bớt 1 bullet point, giữ lại các ý quan trọng nhất."
                },
                {
                  "ruleId": "prohibited_content",
                  "source": "RULE",
                  "severity": "WARNING",
                  "field": "bullet_points[5]",
                  "value": "www.roadster.example",
                  "message": "Phát hiện url trong bullet_points[5]: 'www.roadster.example'.",
                  "suggestion": "Xoá url khỏi nội dung listing; không đưa liên kết ngoài hay thông tin liên hệ vào tiêu đề, bullet point hoặc mô tả."
                }
              ]
            }
            """;

    public static final String ETSY_RESULT_CACHED = """
            {
              "checkId": "5331208a-583a-4ff3-a990-99a7440ae59f",
              "status": "COMPLETED",
              "marketplace": "ETSY",
              "rulesetVersion": "etsy-2026-12",
              "analysisVersion": "etsy-2026-12",
              "contentHash": "4a4c5b26f7cd836c45d914b623e5aa16b8c5e58690b685485a85bec74ca8bd08",
              "cached": true,
              "createdAt": "2026-10-28T09:15:30.123456Z",
              "summary": {"errors": 0, "warnings": 0, "infos": 0},
              "findings": []
            }
            """;

    public static final String PROBLEM_INVALID_REQUEST = """
            {
              "type": "urn:listing-guard:problem:invalid-request",
              "title": "Bad Request",
              "status": 400,
              "detail": "The request is not valid; see errors.",
              "instance": "/api/v1/checks",
              "code": "invalid-request",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11",
              "errors": [{"field": "listing", "message": "must not be null"}]
            }
            """;

    public static final String PROBLEM_UNKNOWN_MARKETPLACE = """
            {
              "type": "urn:listing-guard:problem:unknown-marketplace",
              "title": "Bad Request",
              "status": 400,
              "detail": "Unknown marketplace: NOPE. Supported: AMAZON, ETSY.",
              "instance": "/api/v1/checks",
              "code": "unknown-marketplace",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_NOT_YET_SUPPORTED = """
            {
              "type": "urn:listing-guard:problem:marketplace-not-yet-supported",
              "title": "Unprocessable Entity",
              "status": 422,
              "detail": "Marketplace WALMART is planned but not supported yet. Supported: AMAZON, ETSY.",
              "instance": "/api/v1/checks",
              "code": "marketplace-not-yet-supported",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_UNAUTHORIZED = """
            {
              "type": "urn:listing-guard:problem:unauthorized",
              "title": "Unauthorized",
              "status": 401,
              "detail": "The X-API-Key header is missing.",
              "instance": "/api/v1/checks",
              "code": "unauthorized",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_NOT_FOUND = """
            {
              "type": "urn:listing-guard:problem:check-not-found",
              "title": "Not Found",
              "status": 404,
              "detail": "No check with id 5331208a-583a-4ff3-a990-99a7440ae59f",
              "instance": "/api/v1/checks/5331208a-583a-4ff3-a990-99a7440ae59f",
              "code": "check-not-found",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_RATE_LIMITED = """
            {
              "type": "urn:listing-guard:problem:rate-limited",
              "title": "Too Many Requests",
              "status": 429,
              "detail": "Too many requests for this client. Retry after 2 second(s).",
              "instance": "/api/v1/checks",
              "code": "rate-limited",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    /** Synthetic names only: the marks of the test catalog and the invented place "Northvale". */
    public static final String TRADEMARK_REQUEST = """
            {
              "marketplace": "ETSY",
              "listing": {
                "title": "Zorvex Style Northvale Baseball Jersey",
                "description": "Soft cotton jersey.",
                "tags": ["jersey", "royal blue white pinstripe"],
                "price": {"amount": 2999, "divisor": 100, "currency_code": "USD"},
                "quantity": 5
              }
            }
            """;

    public static final String TRADEMARK_RESULT = """
            {
              "checkId": "0b9f4c1e-7d2a-4e58-9a63-2f1d8c5b7a40",
              "marketplace": "ETSY",
              "productType": null,
              "rulesetVersion": "trademark-risk-2026-11b",
              "catalogVersion": "synthetic-2026-11-0123456789ab",
              "catalogStatus": "SERVED",
              "analysisVersion": "9f2c0e7a4b1d5c3e8a6f0b2d4c6e8a0b1c3d5e7f9a1b3c5d7e9f0a2b4c6d8e0f",
              "cached": false,
              "completeness": "COMPLETE",
              "riskLevel": "HIGH",
              "failedRuleIds": [],
              "skippedRuleIds": [],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo, không phải kết luận pháp lý về việc một nội dung có vi phạm nhãn hiệu hay không.",
              "createdAt": "2026-10-30T09:15:30.123456Z",
              "expiresAt": "2026-11-29T09:15:30.123456Z",
              "watchlist": null,
              "findings": [
                {
                  "ruleId": "catalog_exact",
                  "source": "CATALOG",
                  "risk": "HIGH",
                  "field": "title",
                  "start": 0,
                  "end": 6,
                  "snippet": "Zorvex",
                  "mark": "ZORVEX",
                  "matchType": "EXACT",
                  "score": 1.0,
                  "insideColorPhrase": false,
                  "otherRuleIds": [],
                  "sourceIds": ["S-001", "S-002"],
                  "sourceLinks": [],
                  "riskAdjustments": [],
                  "watchlistEntry": null,
                  "message": "Từ 'Zorvex' ở title trùng với nhãn hiệu 'ZORVEX' trong danh mục tham chiếu.",
                  "suggestion": "Xem lại việc dùng 'ZORVEX' ở title. Đây chỉ là cảnh báo tham khảo, không phải kết luận pháp lý."
                },
                {
                  "ruleId": "geo_sport_combination",
                  "source": "CONTEXT",
                  "risk": "MEDIUM",
                  "field": "title",
                  "start": 13,
                  "end": 31,
                  "snippet": "Northvale Baseball",
                  "mark": null,
                  "matchType": "CONTEXT",
                  "score": null,
                  "insideColorPhrase": false,
                  "otherRuleIds": [],
                  "sourceIds": [],
                  "sourceLinks": [],
                  "riskAdjustments": [],
                  "watchlistEntry": null,
                  "message": "title có địa danh 'northvale' đi cùng từ thể thao 'baseball' (cách nhau 1 từ, ngưỡng 3 từ). Tổ hợp này có thể gợi đến một đội thể thao.",
                  "suggestion": "Xem lại cách mô tả sản phẩm ở title. Đây chỉ là cảnh báo tham khảo, không phải kết luận pháp lý."
                },
                {
                  "ruleId": "pure_color_description",
                  "source": "CONTEXT",
                  "risk": "LOW",
                  "field": "tags[1]",
                  "start": 0,
                  "end": 26,
                  "snippet": "royal blue white pinstripe",
                  "mark": null,
                  "matchType": "CONTEXT",
                  "score": null,
                  "insideColorPhrase": false,
                  "otherRuleIds": [],
                  "sourceIds": [],
                  "sourceLinks": [],
                  "riskAdjustments": [],
                  "watchlistEntry": null,
                  "message": "Cụm 'royal blue white pinstripe' ở tags[1] chỉ gồm 4 từ chỉ màu và hoa văn. Không phát hiện tham chiếu nhãn hiệu nào trong cụm này.",
                  "suggestion": "Thông tin này chỉ có ý nghĩa tham khảo cho riêng cụm đó, không phải kết luận pháp lý về cả listing."
                }
              ]
            }
            """;

    public static final String TRADEMARK_RESULT_CACHED = """
            {
              "checkId": "0b9f4c1e-7d2a-4e58-9a63-2f1d8c5b7a40",
              "marketplace": "ETSY",
              "productType": null,
              "rulesetVersion": "trademark-risk-2026-11b",
              "catalogVersion": "synthetic-2026-11-0123456789ab",
              "catalogStatus": "SERVED",
              "analysisVersion": "9f2c0e7a4b1d5c3e8a6f0b2d4c6e8a0b1c3d5e7f9a1b3c5d7e9f0a2b4c6d8e0f",
              "cached": true,
              "completeness": "COMPLETE",
              "riskLevel": "HIGH",
              "failedRuleIds": [],
              "skippedRuleIds": [],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo, không phải kết luận pháp lý về việc một nội dung có vi phạm nhãn hiệu hay không.",
              "createdAt": "2026-10-30T09:15:30.123456Z",
              "expiresAt": "2026-11-29T09:15:30.123456Z",
              "watchlist": null,
              "findings": [
                {
                  "ruleId": "catalog_exact",
                  "source": "CATALOG",
                  "risk": "HIGH",
                  "field": "title",
                  "start": 0,
                  "end": 6,
                  "snippet": "Zorvex",
                  "mark": "ZORVEX",
                  "matchType": "EXACT",
                  "score": 1.0,
                  "insideColorPhrase": false,
                  "otherRuleIds": [],
                  "sourceIds": ["S-001", "S-002"],
                  "sourceLinks": [],
                  "riskAdjustments": [],
                  "watchlistEntry": null,
                  "message": "Từ 'Zorvex' ở title trùng với nhãn hiệu 'ZORVEX' trong danh mục tham chiếu.",
                  "suggestion": "Xem lại việc dùng 'ZORVEX' ở title. Đây chỉ là cảnh báo tham khảo, không phải kết luận pháp lý."
                },
                {
                  "ruleId": "geo_sport_combination",
                  "source": "CONTEXT",
                  "risk": "MEDIUM",
                  "field": "title",
                  "start": 13,
                  "end": 31,
                  "snippet": "Northvale Baseball",
                  "mark": null,
                  "matchType": "CONTEXT",
                  "score": null,
                  "insideColorPhrase": false,
                  "otherRuleIds": [],
                  "sourceIds": [],
                  "sourceLinks": [],
                  "riskAdjustments": [],
                  "watchlistEntry": null,
                  "message": "title có địa danh 'northvale' đi cùng từ thể thao 'baseball' (cách nhau 1 từ, ngưỡng 3 từ). Tổ hợp này có thể gợi đến một đội thể thao.",
                  "suggestion": "Xem lại cách mô tả sản phẩm ở title. Đây chỉ là cảnh báo tham khảo, không phải kết luận pháp lý."
                },
                {
                  "ruleId": "pure_color_description",
                  "source": "CONTEXT",
                  "risk": "LOW",
                  "field": "tags[1]",
                  "start": 0,
                  "end": 26,
                  "snippet": "royal blue white pinstripe",
                  "mark": null,
                  "matchType": "CONTEXT",
                  "score": null,
                  "insideColorPhrase": false,
                  "otherRuleIds": [],
                  "sourceIds": [],
                  "sourceLinks": [],
                  "riskAdjustments": [],
                  "watchlistEntry": null,
                  "message": "Cụm 'royal blue white pinstripe' ở tags[1] chỉ gồm 4 từ chỉ màu và hoa văn. Không phát hiện tham chiếu nhãn hiệu nào trong cụm này.",
                  "suggestion": "Thông tin này chỉ có ý nghĩa tham khảo cho riêng cụm đó, không phải kết luận pháp lý về cả listing."
                }
              ]
            }
            """;

    /** The same envelope with a {@code product_type}: a mark outside the product type's Nice classes is reported one level lower. */
    public static final String TRADEMARK_REQUEST_PRODUCT_TYPE = """
            {
              "marketplace": "ETSY",
              "product_type": "mug",
              "listing": {
                "title": "Zorvex Ceramic Coffee Mug",
                "description": "A plain ceramic mug.",
                "tags": ["mug", "gift"]
              }
            }
            """;

    public static final String TRADEMARK_RESULT_PRODUCT_TYPE = """
            {
              "checkId": "5d2e8a17-3c4b-4f69-8b0e-6a1c9d7f2e35",
              "marketplace": "ETSY",
              "productType": "mug",
              "rulesetVersion": "trademark-risk-2026-11b",
              "catalogVersion": "synthetic-2026-11-0123456789ab",
              "catalogStatus": "SERVED",
              "analysisVersion": "9f2c0e7a4b1d5c3e8a6f0b2d4c6e8a0b1c3d5e7f9a1b3c5d7e9f0a2b4c6d8e0f",
              "cached": false,
              "completeness": "COMPLETE",
              "riskLevel": "MEDIUM",
              "failedRuleIds": [],
              "skippedRuleIds": [],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo, không phải kết luận pháp lý về việc một nội dung có vi phạm nhãn hiệu hay không.",
              "createdAt": "2026-11-11T09:15:30.123456Z",
              "expiresAt": "2026-12-11T09:15:30.123456Z",
              "watchlist": null,
              "findings": [
                {
                  "ruleId": "catalog_exact",
                  "source": "CATALOG",
                  "risk": "MEDIUM",
                  "field": "title",
                  "start": 0,
                  "end": 6,
                  "snippet": "Zorvex",
                  "mark": "ZORVEX",
                  "matchType": "EXACT",
                  "score": 1.0,
                  "insideColorPhrase": false,
                  "otherRuleIds": [],
                  "sourceIds": ["S-001", "S-002"],
                  "sourceLinks": [],
                  "riskAdjustments": [
                    {
                      "reason": "outside_product_classes",
                      "from": "HIGH",
                      "to": "MEDIUM",
                      "note": "Nhãn hiệu 'ZORVEX' đăng ký ở nhóm Nice 25, 35, không nhóm nào nằm trong các nhóm 21 của loại sản phẩm 'mug', nên mức rủi ro hạ từ HIGH xuống MEDIUM. Đây chỉ là cảnh báo tham khảo, không phải kết luận pháp lý."
                    }
                  ],
                  "watchlistEntry": null,
                  "message": "Từ 'Zorvex' ở title trùng với nhãn hiệu 'ZORVEX' trong danh mục tham chiếu. Nhãn hiệu 'ZORVEX' đăng ký ở nhóm Nice 25, 35, không nhóm nào nằm trong các nhóm 21 của loại sản phẩm 'mug', nên mức rủi ro hạ từ HIGH xuống MEDIUM. Đây chỉ là cảnh báo tham khảo, không phải kết luận pháp lý.",
                  "suggestion": "Xem lại việc dùng 'ZORVEX' ở title. Đây chỉ là cảnh báo tham khảo, không phải kết luận pháp lý."
                }
              ]
            }
            """;

    public static final String PROBLEM_UNKNOWN_PRODUCT_TYPE = """
            {
              "type": "urn:listing-guard:problem:unknown-product-type",
              "title": "Bad Request",
              "status": 400,
              "detail": "Unknown product type 'spaceship'; declared product types: [apparel, mug, poster, sticker, phone_case, jewelry, bag, furniture_decor, fabric, toy]",
              "instance": "/api/v1/trademark-checks",
              "known": ["apparel", "mug", "poster", "sticker", "phone_case", "jewelry", "bag", "furniture_decor", "fabric", "toy"],
              "code": "unknown-product-type",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    /** A check of a client with a watchlist on a deployment that serves no catalog (ADR-031). Synthetic names. */
    public static final String TRADEMARK_RESULT_WATCHLIST_ONLY = """
            {
              "checkId": "5d1e7c2a-9b40-4f63-8e21-3c7a9d0b4f12",
              "marketplace": "ETSY",
              "productType": null,
              "rulesetVersion": "trademark-risk-2026-11b",
              "catalogVersion": "none",
              "catalogStatus": "NOT_CONFIGURED",
              "analysisVersion": "3c5e7a9b1d2f4a6c8e0b2d4f6a8c0e2b4d6f8a0c2e4b6d8f0a2c4e6b8d0f2a4c",
              "cached": false,
              "completeness": "INCOMPLETE",
              "riskLevel": "HIGH",
              "failedRuleIds": [],
              "skippedRuleIds": ["catalog_exact", "catalog_phrase", "catalog_fuzzy", "color_name_contains_mark", "pure_color_description"],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo, không phải kết luận pháp lý về việc một nội dung có vi phạm nhãn hiệu hay không.",
              "createdAt": "2026-11-16T09:15:30.123456Z",
              "expiresAt": "2026-12-16T09:15:30.123456Z",
              "watchlist": {"revision": 3, "version": "8a1f3c5e7b9d0f2a4c6e8b0d2f4a6c8e0b2d4f6a8c0e2b4d6f8a0c2e4b6d8f0a", "entries": 2},
              "findings": [
                {
                  "ruleId": "watchlist_match",
                  "source": "WATCHLIST",
                  "risk": "HIGH",
                  "field": "title",
                  "start": 0,
                  "end": 15,
                  "snippet": "Brimwick Otters",
                  "mark": "Brimwick Otters",
                  "matchType": "PHRASE",
                  "score": 1.0,
                  "insideColorPhrase": false,
                  "otherRuleIds": [],
                  "sourceIds": ["uspto:12345678"],
                  "sourceLinks": [{"sourceId": "uspto:12345678", "label": "USPTO TSDR", "url": "https://tsdr.uspto.gov/#caseNumber=12345678&caseSearchType=US_APPLICATION&caseType=DEFAULT&searchType=statusSearch"}],
                  "riskAdjustments": [],
                  "watchlistEntry": {"entryId": "6f2a9c4e-1b3d-4e58-a7c9-0d2e4f6a8b1c", "mark": "Brimwick Otters", "matchedAlias": null, "niceClasses": [25], "serialNumber": "12345678", "note": "từng bị claim"},
                  "message": "Cụm 'Brimwick Otters' ở title trùng với mục 'Brimwick Otters' trong watchlist của khách hàng. Ghi chú trong watchlist: từng bị claim",
                  "suggestion": "Xem lại việc dùng 'Brimwick Otters' ở title: mục này do chính khách hàng đưa vào watchlist. Đây chỉ là cảnh báo tham khảo, không phải kết luận pháp lý."
                }
              ]
            }
            """;

    public static final String TRADEMARK_WATCHLIST = """
            {
              "revision": 3,
              "version": "8a1f3c5e7b9d0f2a4c6e8b0d2f4a6c8e0b2d4f6a8c0e2b4d6f8a0c2e4b6d8f0a",
              "updatedAt": "2026-11-16T08:02:11.512000Z",
              "entries": [
                {
                  "id": "6f2a9c4e-1b3d-4e58-a7c9-0d2e4f6a8b1c",
                  "mark": "Brimwick Otters",
                  "aliases": ["Otterz", "BWO"],
                  "niceClasses": [25],
                  "serialNumber": "12345678",
                  "note": "từng bị claim",
                  "enabled": true,
                  "addedBy": "console:2b7d9f1a-3c5e-4a6b-8d0f-1e3a5c7b9d2f",
                  "addedAt": "2026-11-10T03:40:00.000000Z",
                  "updatedBy": "api-key:k1a2b3c4",
                  "updatedAt": "2026-11-16T08:02:11.512000Z"
                },
                {
                  "id": "0c4e8a2b-6d1f-4b39-9e5a-7f3c1d9b5e20",
                  "mark": "Paddle Hard Brimwick Never Quits",
                  "aliases": [],
                  "niceClasses": [],
                  "serialNumber": null,
                  "note": null,
                  "enabled": true,
                  "addedBy": "api-key:k1a2b3c4",
                  "addedAt": "2026-11-16T08:02:11.512000Z",
                  "updatedBy": "api-key:k1a2b3c4",
                  "updatedAt": "2026-11-16T08:02:11.512000Z"
                }
              ],
              "limits": {"maxEntries": 500, "maxAliases": 20, "maxTextChars": 100, "maxNoteChars": 500, "maxTokens": 12}
            }
            """;

    public static final String TRADEMARK_WATCHLIST_REQUEST = """
            {
              "entries": [
                {"mark": "Brimwick Otters", "aliases": ["Otterz", "BWO"], "niceClasses": [25], "serialNumber": "12345678",
                 "note": "từng bị claim", "enabled": true},
                {"mark": "Paddle Hard Brimwick Never Quits"}
              ]
            }
            """;

    public static final String PROBLEM_WATCHLIST_INVALID = """
            {
              "type": "urn:listing-guard:problem:invalid-request",
              "title": "Bad Request",
              "status": 400,
              "detail": "The watchlist is not valid; see errors.",
              "instance": "/api/v1/trademark-watchlist",
              "code": "invalid-request",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11",
              "errors": [
                {"field": "entries[1].mark", "message": "'brimwick-otters' is the same as entries[0].mark after normalization (case, accents and punctuation are ignored)."},
                {"field": "entries[2].serialNumber", "message": "A serial number is eight digits."}
              ]
            }
            """;

    public static final String PROBLEM_WATCHLIST_REVISION_MISMATCH = """
            {
              "type": "urn:listing-guard:problem:watchlist-revision-mismatch",
              "title": "Precondition Failed",
              "status": 412,
              "detail": "The watchlist is at revision 4, not 3: it changed since it was read. Read it again and apply the change to the current list.",
              "instance": "/api/v1/trademark-watchlist",
              "code": "watchlist-revision-mismatch",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11",
              "currentRevision": 4
            }
            """;

    public static final String PROBLEM_TRADEMARK_NOT_CONFIGURED = """
            {
              "type": "urn:listing-guard:problem:trademark-not-configured",
              "title": "Service Unavailable",
              "status": 503,
              "detail": "Trademark checks are unavailable: no catalog version is configured (listing-guard.trademark.catalog-version)",
              "instance": "/api/v1/trademark-checks",
              "code": "trademark-not-configured",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_TRADEMARK_NOT_FOUND = """
            {
              "type": "urn:listing-guard:problem:trademark-check-not-found",
              "title": "Not Found",
              "status": 404,
              "detail": "No trademark check with id 0b9f4c1e-7d2a-4e58-9a63-2f1d8c5b7a40",
              "instance": "/api/v1/trademark-checks/0b9f4c1e-7d2a-4e58-9a63-2f1d8c5b7a40",
              "code": "trademark-check-not-found",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    // ---- variation checks (ADR-015); synthetic SKUs and titles only

    public static final String VARIATION_REQUEST_AMAZON = """
            {
              "marketplace": "AMAZON",
              "parent": {"sku": "TEE-P", "product_type": "SHIRT", "variation_theme": "Color-Size", "title": "Retro Sunset Tee"},
              "children": [
                {"sku": "TEE-RED-S", "parent_sku": "TEE-P", "title": "Retro Sunset Tee - Red - S",
                 "attributes": {"color": "Red", "size": "S", "size_system": "as1", "size_class": "alpha", "body_type": "regular"}},
                {"sku": "TEE-RED-M", "parent_sku": "TEE-X", "title": "Retro Sunset Tee - Red - M",
                 "attributes": {"color": "Red", "size": "M", "size_system": "as1", "size_class": "alpha", "body_type": "regular"}}
              ]
            }
            """;

    public static final String VARIATION_REQUEST_ETSY = """
            {
              "marketplace": "ETSY",
              "variation_properties": ["Primary color", "Size", "Holiday"],
              "children": [
                {"sku": "TEE-RED-S", "attributes": {"Primary color": "Red", "Size": "S", "Holiday": "Christmas"}},
                {"sku": "TEE-RED-M", "attributes": {"Primary color": "Red", "Size": "M", "Holiday": "Christmas"}}
              ]
            }
            """;

    public static final String VARIATION_RESULT = """
            {
              "checkId": "3c7a91f2-5d84-4b16-8e0a-6f2b9d4c1e73",
              "marketplace": "AMAZON",
              "rulesetVersion": "variation-checks-2026-11",
              "analysisVersion": "d1f0b7c4e9a3582b6c0e4f7a1d9b3c5e8f2a4b6d0c1e3f5a7b9d1c3e5f708192",
              "cached": false,
              "completeness": "COMPLETE",
              "failedRuleIds": [],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo dựa trên nguồn thứ cấp và quy tắc nội bộ, không phải xác nhận hay kết luận của Amazon hoặc Etsy.",
              "createdAt": "2026-11-06T09:15:30.123456Z",
              "expiresAt": "2026-12-06T09:15:30.123456Z",
              "summary": {"errors": 0, "warnings": 1, "infos": 0},
              "findings": [
                {"ruleId": "parent_child_structure", "kind": "child_parent_sku_mismatch", "severity": "WARNING",
                 "sourceStatus": "SECONDARY", "field": "children[1].parent_sku", "value": "TEE-X",
                 "relatedFields": ["parent.sku"],
                 "message": "Child thứ 2 có parent_sku 'TEE-X', khác SKU của parent 'TEE-P'.",
                 "suggestion": "Sửa parent_sku của child này cho trùng SKU của parent 'TEE-P', hoặc đưa child sang parent đúng."}
              ]
            }
            """;

    public static final String VARIATION_RESULT_CACHED = """
            {
              "checkId": "3c7a91f2-5d84-4b16-8e0a-6f2b9d4c1e73",
              "marketplace": "AMAZON",
              "rulesetVersion": "variation-checks-2026-11",
              "analysisVersion": "d1f0b7c4e9a3582b6c0e4f7a1d9b3c5e8f2a4b6d0c1e3f5a7b9d1c3e5f708192",
              "cached": true,
              "completeness": "COMPLETE",
              "failedRuleIds": [],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo dựa trên nguồn thứ cấp và quy tắc nội bộ, không phải xác nhận hay kết luận của Amazon hoặc Etsy.",
              "createdAt": "2026-11-06T09:15:30.123456Z",
              "expiresAt": "2026-12-06T09:15:30.123456Z",
              "summary": {"errors": 0, "warnings": 1, "infos": 0},
              "findings": [
                {"ruleId": "parent_child_structure", "kind": "child_parent_sku_mismatch", "severity": "WARNING",
                 "sourceStatus": "SECONDARY", "field": "children[1].parent_sku", "value": "TEE-X",
                 "relatedFields": ["parent.sku"],
                 "message": "Child thứ 2 có parent_sku 'TEE-X', khác SKU của parent 'TEE-P'.",
                 "suggestion": "Sửa parent_sku của child này cho trùng SKU của parent 'TEE-P', hoặc đưa child sang parent đúng."}
              ]
            }
            """;

    public static final String PROBLEM_VARIATION_NOT_FOUND = """
            {
              "type": "urn:listing-guard:problem:variation-check-not-found",
              "title": "Not Found",
              "status": 404,
              "detail": "No variation check with id 3c7a91f2-5d84-4b16-8e0a-6f2b9d4c1e73 was found for this client.",
              "instance": "/api/v1/variation-checks/3c7a91f2-5d84-4b16-8e0a-6f2b9d4c1e73",
              "code": "variation-check-not-found",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    // ---- personalization screening (ADR-016); synthetic names and numbers only, and the answer never repeats the buyer's text

    public static final String PERSONALIZATION_REQUEST = """
            {
              "marketplace": "ETSY",
              "product_type": "jersey",
              "print_profile": "latin_basic",
              "values": [
                {"label": "name", "text": "Đạt"},
                {"label": "number", "text": "1234"}
              ]
            }
            """;

    public static final String PERSONALIZATION_RESULT = """
            {
              "checkId": "5e1b7d90-2c4f-4a8e-b3d6-9f0a1c2e4b58",
              "marketplace": "ETSY",
              "rulesetVersion": "personalization-screening-2026-11",
              "analysisVersion": "9a4e1c7d03b85f26e1d0c9b8a7f6e5d4c3b2a19087766554433221100ffeeddc",
              "cached": false,
              "printProfile": "latin_basic",
              "completeness": "COMPLETE",
              "failedRuleIds": [],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo theo hồ sơ in nội bộ và danh mục nhãn hiệu tham chiếu, không phải kết luận của xưởng in, của sàn hay kết luận pháp lý. Không có cảnh báo chỉ có nghĩa là các quy tắc này không phát hiện gì.",
              "createdAt": "2026-11-06T09:15:30.123456Z",
              "expiresAt": "2026-12-06T09:15:30.123456Z",
              "summary": {"errors": 0, "warnings": 2, "infos": 0},
              "findings": [
                {"ruleId": "unsupported_characters", "kind": "character_not_allowed", "severity": "WARNING",
                 "sourceStatus": "UNVERIFIED", "field": "personalization[0]", "label": "name", "start": 0, "end": 2,
                 "value": "Đạ",
                 "message": "personalization[0] (name): ký tự 'Đạ' (U+0110 U+1EA1) từ ký tự thứ 1 nằm ngoài tập ký tự của hồ sơ in 'latin_basic'.",
                 "suggestion": "Hỏi lại khách về nội dung này hoặc đối chiếu với xưởng trước khi đưa đơn vào sản xuất. Hệ thống không tự sửa nội dung."},
                {"ruleId": "too_long", "kind": "too_long", "severity": "WARNING",
                 "sourceStatus": "UNVERIFIED", "field": "personalization[1]", "label": "number", "start": 3, "end": 4,
                 "value": null,
                 "message": "personalization[1] (number) dài 4 ký tự, vượt giới hạn 3 của hồ sơ in 'latin_basic' (1 ký tự cuối, từ ký tự thứ 4).",
                 "suggestion": "Hỏi lại khách hoặc xưởng xem nội dung có vừa vùng in không. Hệ thống không tự rút gọn nội dung."}
              ],
              "trademark": {
                "status": "COMPLETE",
                "riskLevel": "LOW",
                "catalogVersion": "demo-2026-11-0a1b2c3d4e5f",
                "rulesetVersion": "trademark-risk-2026-11b",
                "failedRuleIds": [],
                "findings": []
              }
            }
            """;

    public static final String PERSONALIZATION_RESULT_CACHED = """
            {
              "checkId": "5e1b7d90-2c4f-4a8e-b3d6-9f0a1c2e4b58",
              "marketplace": "ETSY",
              "rulesetVersion": "personalization-screening-2026-11",
              "analysisVersion": "9a4e1c7d03b85f26e1d0c9b8a7f6e5d4c3b2a19087766554433221100ffeeddc",
              "cached": true,
              "printProfile": "latin_basic",
              "completeness": "COMPLETE",
              "failedRuleIds": [],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo theo hồ sơ in nội bộ và danh mục nhãn hiệu tham chiếu, không phải kết luận của xưởng in, của sàn hay kết luận pháp lý. Không có cảnh báo chỉ có nghĩa là các quy tắc này không phát hiện gì.",
              "createdAt": "2026-11-06T09:15:30.123456Z",
              "expiresAt": "2026-12-06T09:15:30.123456Z",
              "summary": {"errors": 0, "warnings": 2, "infos": 0},
              "findings": [
                {"ruleId": "unsupported_characters", "kind": "character_not_allowed", "severity": "WARNING",
                 "sourceStatus": "UNVERIFIED", "field": "personalization[0]", "label": "name", "start": 0, "end": 2,
                 "value": "Đạ",
                 "message": "personalization[0] (name): ký tự 'Đạ' (U+0110 U+1EA1) từ ký tự thứ 1 nằm ngoài tập ký tự của hồ sơ in 'latin_basic'.",
                 "suggestion": "Hỏi lại khách về nội dung này hoặc đối chiếu với xưởng trước khi đưa đơn vào sản xuất. Hệ thống không tự sửa nội dung."},
                {"ruleId": "too_long", "kind": "too_long", "severity": "WARNING",
                 "sourceStatus": "UNVERIFIED", "field": "personalization[1]", "label": "number", "start": 3, "end": 4,
                 "value": null,
                 "message": "personalization[1] (number) dài 4 ký tự, vượt giới hạn 3 của hồ sơ in 'latin_basic' (1 ký tự cuối, từ ký tự thứ 4).",
                 "suggestion": "Hỏi lại khách hoặc xưởng xem nội dung có vừa vùng in không. Hệ thống không tự rút gọn nội dung."}
              ],
              "trademark": {
                "status": "COMPLETE",
                "riskLevel": "LOW",
                "catalogVersion": "demo-2026-11-0a1b2c3d4e5f",
                "rulesetVersion": "trademark-risk-2026-11b",
                "failedRuleIds": [],
                "findings": []
              }
            }
            """;

    public static final String PROBLEM_PERSONALIZATION_NOT_FOUND = """
            {
              "type": "urn:listing-guard:problem:personalization-screening-not-found",
              "title": "Not Found",
              "status": 404,
              "detail": "No personalization screening with id 5e1b7d90-2c4f-4a8e-b3d6-9f0a1c2e4b58 was found for this client.",
              "instance": "/api/v1/personalization-screenings/5e1b7d90-2c4f-4a8e-b3d6-9f0a1c2e4b58",
              "code": "personalization-screening-not-found",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_UNKNOWN_PRINT_PROFILE = """
            {
              "type": "urn:listing-guard:problem:unknown-print-profile",
              "title": "Bad Request",
              "status": 400,
              "detail": "Unknown print profile 'latin_fancy'; declared profiles: [latin_basic, latin_extended]",
              "instance": "/api/v1/personalization-screenings",
              "known": ["latin_basic", "latin_extended"],
              "code": "unknown-print-profile",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    /** The metadata part of an image check request, the example of the multipart body (docs/input-schema.md, "Image checks"). */
    public static final String IMAGE_METADATA = """
            {
              "marketplace": "AMAZON",
              "profile": "default",
              "images": [
                {"role": "MAIN", "source": "SELLER"},
                {"role": "ADDITIONAL"}
              ]
            }
            """;

    public static final String IMAGE_RESULT = """
            {
              "checkId": "3c9d1e7a-6b24-4f08-a5d1-2e8b7c0f9a34",
              "marketplace": "AMAZON",
              "profile": "default",
              "rulesetVersion": "amazon-image-2026-11",
              "analysisVersion": "4b7e0a19c3d85f62a1e0d9c8b7a6f5e4d3c2b1a09887766554433221100ffee1",
              "cached": false,
              "completeness": "INCOMPLETE",
              "summary": "INCOMPLETE",
              "failedRules": ["image_count", "images[0].image_dimensions", "images[0].aspect_ratio", "images[0].main_background",
                              "images[0].occupancy", "images[0].blur", "images[1].image_decode"],
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo, không xác nhận ảnh được Amazon chấp nhận.",
              "createdAt": "2026-11-11T09:15:30.123456Z",
              "expiresAt": "2026-12-11T09:15:30.123456Z",
              "findings": [],
              "images": [
                {"ordinal": 0, "imageHash": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                 "role": "MAIN", "source": "SELLER", "completeness": "INCOMPLETE",
                 "failedRules": ["image_dimensions", "aspect_ratio", "main_background", "occupancy", "blur"],
                 "metadata": {"format": "JPEG", "width": 1600, "height": 1200, "orientation": 1, "hadAlpha": false,
                              "hadIccProfile": false},
                 "findings": []},
                {"ordinal": 1, "imageHash": "5f70bf18a086007016e948b04aed3b82103a36bea41755b6cddfaf10ace3c6ef",
                 "role": "ADDITIONAL", "source": "CUSTOMER_CONTENT", "completeness": "INCOMPLETE",
                 "failedRules": ["image_decode"],
                 "findings": [
                   {"ruleId": "customer_content", "severity": "WARNING", "sourceStatus": "unverified",
                    "message": "Ảnh do khách hàng cung cấp có thể chứa logo hoặc nhãn hiệu bên thứ ba; hãy kiểm tra thủ công trước khi dùng.",
                    "evidence": "declared source=CUSTOMER_CONTENT"}]}
              ]
            }
            """;

    public static final String PROBLEM_IMAGE_CHECK_NOT_FOUND = """
            {
              "type": "urn:listing-guard:problem:image-check-not-found",
              "title": "Not Found",
              "status": 404,
              "detail": "No image check with id 3c9d1e7a-6b24-4f08-a5d1-2e8b7c0f9a34 was found for this client.",
              "instance": "/api/v1/image-checks/3c9d1e7a-6b24-4f08-a5d1-2e8b7c0f9a34",
              "code": "image-check-not-found",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_UNKNOWN_IMAGE_PROFILE = """
            {
              "type": "urn:listing-guard:problem:unknown-image-profile",
              "title": "Bad Request",
              "status": 400,
              "detail": "Unknown image profile 'square'. Declared profiles: [default].",
              "instance": "/api/v1/image-checks",
              "known": ["default"],
              "code": "unknown-image-profile",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_TOO_MANY_IMAGES = """
            {
              "type": "urn:listing-guard:problem:too-many-images",
              "title": "Bad Request",
              "status": 400,
              "detail": "A request may hold at most 20 images; 21 were sent.",
              "instance": "/api/v1/image-checks",
              "maxImages": 20,
              "submitted": 21,
              "code": "too-many-images",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_IMAGE_CHECKS_NOT_CONFIGURED = """
            {
              "type": "urn:listing-guard:problem:image-checks-not-configured",
              "title": "Service Unavailable",
              "status": 503,
              "detail": "Image checks are not enabled in this deployment (listing-guard.image.enabled).",
              "instance": "/api/v1/image-checks",
              "code": "image-checks-not-configured",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String USAGE_RESULT = """
            {
              "enforced": true,
              "plan": "SELLER",
              "monthlyQuota": 1000,
              "used": 42,
              "remaining": 958,
              "periodStart": "2026-11-01",
              "resetAt": "2026-12-01T00:00:00Z",
              "packs": ["batch", "image-checks", "listing-rules", "personalization-screening", "sheet-connector", "trademark-risk", "variation-checks"]
            }
            """;

    /** The answer of a default deployment: no trademark catalog, plans off, fixes off. */
    public static final String CAPABILITIES = """
            {
              "packs": [
                {"id": "image-checks", "available": false, "rulesetVersions": {"AMAZON": "amazon-image-2026-11", "ETSY": "etsy-image-2026-11"}},
                {"id": "listing-rules", "available": true, "rulesetVersions": {"AMAZON": "amazon-2026-12c", "ETSY": "etsy-2026-12"}},
                {"id": "personalization-screening", "available": true, "rulesetVersions": {"AMAZON": "personalization-screening-2026-11", "ETSY": "personalization-screening-2026-11"}},
                {"id": "trademark-risk", "available": false, "rulesetVersions": {"AMAZON": "trademark-risk-2026-11b", "ETSY": "trademark-risk-2026-11b"}},
                {"id": "variation-checks", "available": true, "rulesetVersions": {"AMAZON": "variation-checks-2026-11", "ETSY": "variation-checks-2026-11"}}
              ],
              "trademarkCatalog": {"state": "DISABLED", "demo": false},
              "plans": {"enforced": false},
              "fixes": {"enabled": false}
            }
            """;

    public static final String PROBLEM_PLAN_NOT_ALLOWED = """
            {
              "type": "urn:listing-guard:problem:plan-not-allowed",
              "title": "Forbidden",
              "status": 403,
              "detail": "The FREE plan does not include trademark-risk. Ask the operator for a plan that does.",
              "instance": "/api/v1/trademark-checks",
              "code": "plan-not-allowed",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11",
              "plan": "FREE",
              "pack": "trademark-risk"
            }
            """;

    public static final String PROBLEM_QUOTA_EXCEEDED = """
            {
              "type": "urn:listing-guard:problem:quota-exceeded",
              "title": "Too Many Requests",
              "status": 429,
              "detail": "The monthly quota of the FREE plan is used up (20 of 20). It resets at 2026-12-01T00:00:00Z. Results already stored are still answered from the cache.",
              "instance": "/api/v1/checks",
              "code": "quota-exceeded",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11",
              "plan": "FREE",
              "quota": 20,
              "used": 20,
              "resetAt": "2026-12-01T00:00:00Z"
            }
            """;

    /** The limits of {@code etsy-2026-12}; a test holds it equal to what the endpoint answers. */
    public static final String RULESET_LIMITS_ETSY = """
            {
              "marketplace": "ETSY",
              "rulesetVersion": "etsy-2026-12",
              "productType": null,
              "limits": [
                {"field": "title", "ruleId": "title_length", "kind": "MAX_LENGTH", "value": 140, "unit": "CODE_POINTS",
                 "severity": "ERROR", "sourceStatus": "VERIFIED", "enabled": true},
                {"field": "title", "ruleId": "title_repeated_special_chars", "kind": "MAX_OCCURRENCES", "value": 1,
                 "unit": "OCCURRENCES", "severity": "WARNING", "sourceStatus": "SECONDARY", "enabled": true},
                {"field": "title", "ruleId": "title_word_count", "kind": "MAX_COUNT", "value": 15, "unit": "WORDS",
                 "severity": "INFO", "sourceStatus": "SECONDARY", "enabled": true},
                {"field": "title", "ruleId": "title_repeated_words", "kind": "MAX_OCCURRENCES", "value": 1,
                 "unit": "OCCURRENCES", "severity": "WARNING", "sourceStatus": "SECONDARY", "enabled": true},
                {"field": "tags", "ruleId": "tag_count", "kind": "MAX_COUNT", "value": 13, "unit": "ITEMS",
                 "severity": "ERROR", "sourceStatus": "SECONDARY", "enabled": true},
                {"field": "tags", "ruleId": "tag_length", "kind": "MAX_LENGTH", "value": 20, "unit": "CODE_POINTS",
                 "severity": "ERROR", "sourceStatus": "SECONDARY", "enabled": true},
                {"field": "personalization.questions", "ruleId": "personalization_question_count", "kind": "MAX_COUNT",
                 "value": 5, "unit": "ITEMS", "severity": "ERROR", "sourceStatus": "VERIFIED", "enabled": true},
                {"field": "personalization.questions[type=UPLOAD]", "ruleId": "personalization_question_count",
                 "kind": "MAX_COUNT", "value": 1, "unit": "ITEMS", "severity": "ERROR", "sourceStatus": "VERIFIED",
                 "enabled": true},
                {"field": "personalization.questions[].question_text", "ruleId": "personalization_question_text",
                 "kind": "MAX_LENGTH", "value": 45, "unit": "CODE_POINTS", "severity": "ERROR", "sourceStatus": "VERIFIED",
                 "enabled": true},
                {"field": "personalization.questions[type=DROPDOWN].options", "ruleId": "personalization_dropdown_options",
                 "kind": "MAX_COUNT", "value": 30, "unit": "ITEMS", "severity": "ERROR", "sourceStatus": "VERIFIED",
                 "enabled": true},
                {"field": "personalization.questions[type=DROPDOWN].options", "ruleId": "personalization_dropdown_options",
                 "kind": "MAX_LENGTH", "value": 20, "unit": "CODE_POINTS", "severity": "ERROR", "sourceStatus": "VERIFIED",
                 "enabled": true},
                {"field": "personalization.questions[type=UPLOAD].max_files", "ruleId": "personalization_upload_files",
                 "kind": "MAX_COUNT", "value": 10, "unit": "ITEMS", "severity": "ERROR", "sourceStatus": "VERIFIED",
                 "enabled": true},
                {"field": "personalization.questions[].instructions", "ruleId": "personalization_instructions_length",
                 "kind": "MAX_LENGTH", "value": 120, "unit": "CODE_POINTS", "severity": "WARNING",
                 "sourceStatus": "SECONDARY", "enabled": true}
              ]
            }
            """;

    public static final String PROBLEM_RULESET_NOT_FOUND = """
            {
              "type": "urn:listing-guard:problem:ruleset-not-found",
              "title": "Not Found",
              "status": 404,
              "detail": "No ruleset is active for marketplace WALMART. Supported: AMAZON, ETSY.",
              "instance": "/api/v1/rulesets/WALMART/limits",
              "code": "ruleset-not-found",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_TOO_LARGE = """
            {
              "type": "urn:listing-guard:problem:payload-too-large",
              "title": "Payload Too Large",
              "status": 413,
              "detail": "The request body is larger than the limit of 262144 bytes.",
              "instance": "/api/v1/checks",
              "code": "payload-too-large",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    /**
     * A week of the listing health report (ADR-018) with every pack and one entry in each list, so it shows every field. The
     * mark is the invented one of the synthetic catalog. A test holds its fields equal to what the endpoint answers.
     */
    public static final String REPORT_SUMMARY = """
            {
              "period": {"from": "2026-11-02", "to": "2026-11-08", "days": 7},
              "marketplace": null,
              "generatedAt": "2026-11-09T03:00:00Z",
              "versions": {
                "rulesets": [
                  {"pack": "listing-rules", "marketplace": "ETSY", "version": "etsy-2026-12"},
                  {"pack": "trademark-risk", "marketplace": "ETSY", "version": "trademark-risk-2026-11b"}
                ],
                "trademarkCatalog": {"state": "READY", "version": "synthetic-2026-11-0123456789ab"}
              },
              "packs": {
                "listingRules": {
                  "pack": "listing-rules",
                  "checks": 12,
                  "statuses": {"COMPLETED": 12, "FAILED": 0, "PENDING": 0},
                  "findings": [
                    {"severity": "ERROR", "findings": 4, "checksAffected": 3},
                    {"severity": "WARNING", "findings": 6, "checksAffected": 5},
                    {"severity": "INFO", "findings": 2, "checksAffected": 2}
                  ],
                  "readiness": {"checksWithReadiness": 8, "scoredChecks": 8, "incompleteChecks": 0, "readyChecks": 5,
                                "readyRate": 0.625, "averageScore": 78.5, "checksWithoutReadiness": 4,
                                "versions": ["readiness-2026-11"]},
                  "topRules": {"limit": 10, "distinctRules": 3, "items": [
                    {"ruleId": "title_length", "severity": "ERROR", "findings": 3, "checksAffected": 3}
                  ]}
                },
                "trademarkRisk": {
                  "pack": "trademark-risk",
                  "checks": 9,
                  "completeness": {"COMPLETE": 8, "INCOMPLETE": 1},
                  "riskLevels": {"HIGH": 1, "MEDIUM": 2, "LOW": 5, "UNKNOWN": 1},
                  "topMarks": {"limit": 10, "distinctMarks": 2, "items": [
                    {"mark": "ZORVEX", "findings": 3, "checksAffected": 2, "highestRisk": "HIGH"}
                  ]}
                },
                "variationChecks": {
                  "pack": "variation-checks",
                  "checks": 4,
                  "completeness": {"COMPLETE": 4, "INCOMPLETE": 0},
                  "findings": [
                    {"severity": "ERROR", "findings": 0, "checksAffected": 0},
                    {"severity": "WARNING", "findings": 2, "checksAffected": 2},
                    {"severity": "INFO", "findings": 1, "checksAffected": 1}
                  ],
                  "topRules": {"limit": 10, "distinctRules": 2, "items": [
                    {"ruleId": "duplicate_sku", "severity": "WARNING", "findings": 2, "checksAffected": 2}
                  ]}
                },
                "personalizationScreening": {
                  "pack": "personalization-screening",
                  "checks": 6,
                  "completeness": {"COMPLETE": 5, "INCOMPLETE": 1},
                  "trademarkStatus": {"COMPLETE": 5, "INCOMPLETE": 0, "NOT_CONFIGURED": 1},
                  "trademarkRiskLevels": {"HIGH": 0, "MEDIUM": 0, "LOW": 5, "UNKNOWN": 1},
                  "findings": [
                    {"severity": "ERROR", "findings": 0, "checksAffected": 0},
                    {"severity": "WARNING", "findings": 3, "checksAffected": 2},
                    {"severity": "INFO", "findings": 0, "checksAffected": 0}
                  ],
                  "topRules": {"limit": 10, "distinctRules": 1, "items": [
                    {"ruleId": "unsupported_characters", "severity": "WARNING", "findings": 3, "checksAffected": 2}
                  ]}
                }
              },
              "byWeek": [
                {
                  "isoWeek": "2026-W45", "from": "2026-11-02", "to": "2026-11-08", "partial": false,
                  "listingRules": {
                    "checks": 12,
                    "statuses": {"COMPLETED": 12, "FAILED": 0, "PENDING": 0},
                    "findings": [
                      {"severity": "ERROR", "findings": 4, "checksAffected": 3},
                      {"severity": "WARNING", "findings": 6, "checksAffected": 5},
                      {"severity": "INFO", "findings": 2, "checksAffected": 2}
                    ],
                    "readiness": {"checksWithReadiness": 8, "scoredChecks": 8, "incompleteChecks": 0, "readyChecks": 5,
                                  "readyRate": 0.625, "averageScore": 78.5, "checksWithoutReadiness": 4}
                  },
                  "trademarkRisk": {
                    "checks": 9,
                    "completeness": {"COMPLETE": 8, "INCOMPLETE": 1},
                    "riskLevels": {"HIGH": 1, "MEDIUM": 2, "LOW": 5, "UNKNOWN": 1}
                  },
                  "variationChecks": {
                    "checks": 4,
                    "completeness": {"COMPLETE": 4, "INCOMPLETE": 0},
                    "findings": [
                      {"severity": "ERROR", "findings": 0, "checksAffected": 0},
                      {"severity": "WARNING", "findings": 2, "checksAffected": 2},
                      {"severity": "INFO", "findings": 1, "checksAffected": 1}
                    ]
                  },
                  "personalizationScreening": {
                    "checks": 6,
                    "completeness": {"COMPLETE": 5, "INCOMPLETE": 1},
                    "trademarkStatus": {"COMPLETE": 5, "INCOMPLETE": 0, "NOT_CONFIGURED": 1},
                    "trademarkRiskLevels": {"HIGH": 0, "MEDIUM": 0, "LOW": 5, "UNKNOWN": 1},
                    "findings": [
                      {"severity": "ERROR", "findings": 0, "checksAffected": 0},
                      {"severity": "WARNING", "findings": 3, "checksAffected": 2},
                      {"severity": "INFO", "findings": 0, "checksAffected": 0}
                    ]
                  }
                }
              ],
              "coverageNote": {
                "complete": true,
                "text": "Every pack covers the whole period. Results of trademark-risk (kept P30D), variation-checks (kept P30D), personalization-screening (kept P30D) are deleted after the time in brackets; listing-rules results are not deleted.",
                "retention": [
                  {"pack": "trademark-risk", "period": "P30D", "coveredFrom": "2026-10-11"},
                  {"pack": "variation-checks", "period": "P30D", "coveredFrom": "2026-10-11"},
                  {"pack": "personalization-screening", "period": "P30D", "coveredFrom": "2026-10-11"}
                ]
              },
              "feedback": {
                "verdicts": 12,
                "byVerdict": {"CORRECT": 8, "FALSE_POSITIVE": 3, "NOT_USEFUL": 1},
                "falsePositiveRate": 0.25,
                "topFalsePositiveRules": {
                  "limit": 10,
                  "distinctRules": 2,
                  "items": [
                    {"pack": "listing-rules", "ruleId": "title_repeated_words", "falsePositives": 2, "verdicts": 4, "falsePositiveRate": 0.5},
                    {"pack": "trademark-risk", "ruleId": "catalog_exact", "falsePositives": 1, "verdicts": 3, "falsePositiveRate": 0.3333}
                  ]
                }
              },
              "reaudit": {
                "runs": 3,
                "clients": 1,
                "listingsChecked": 540,
                "findings": 41,
                "newFindings": 6,
                "servedCatalog": "uspto-2026-11-0123456789ab",
                "scopesToReaudit": 2
              }
            }
            """;

    public static final String PROBLEM_INVALID_REPORT_PERIOD = """
            {
              "type": "urn:listing-guard:problem:invalid-report-period",
              "title": "Bad Request",
              "status": 400,
              "detail": "from must not be after to.",
              "instance": "/api/v1/reports/summary",
              "code": "invalid-report-period",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_REPORT_PERIOD_TOO_LONG = """
            {
              "type": "urn:listing-guard:problem:report-period-too-long",
              "title": "Bad Request",
              "status": 400,
              "detail": "The period covers 120 days, more than the 92 a report may cover (both ends count). Ask for a shorter period.",
              "instance": "/api/v1/reports/summary",
              "code": "report-period-too-long",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11",
              "maxDays": 92,
              "requestedDays": 120
            }
            """;

    // ---- finding feedback (ADR-034); invented ids and notes only

    public static final String FEEDBACK_REQUEST = """
            {
              "pack": "listing-rules",
              "checkId": "0f9e7c1a-2b3c-4d5e-8f90-1a2b3c4d5e6f",
              "findingIndex": 0,
              "verdict": "FALSE_POSITIVE",
              "note": "The word is part of the product name."
            }
            """;

    public static final String FEEDBACK_RESULT = """
            {
              "pack": "listing-rules",
              "checkId": "0f9e7c1a-2b3c-4d5e-8f90-1a2b3c4d5e6f",
              "findingIndex": 0,
              "marketplace": "ETSY",
              "ruleId": "title_repeated_words",
              "source": "RULE",
              "level": "WARNING",
              "analysisVersion": "etsy-2026-12",
              "verdict": "FALSE_POSITIVE",
              "note": "The word is part of the product name.",
              "created": true,
              "createdAt": "2026-11-16T03:00:00Z",
              "updatedAt": "2026-11-16T03:00:00Z"
            }
            """;

    public static final String FEEDBACK_STATS = """
            {
              "period": {"from": "2026-10-20", "to": "2026-11-16", "days": 28},
              "marketplace": null,
              "generatedAt": "2026-11-16T03:00:00Z",
              "totals": {"verdicts": 12, "byVerdict": {"CORRECT": 8, "FALSE_POSITIVE": 3, "NOT_USEFUL": 1}, "falsePositiveRate": 0.25},
              "byRule": [
                {"pack": "listing-rules", "ruleId": "title_repeated_words", "source": "RULE", "findings": 25, "verdicts": 4,
                 "correct": 2, "falsePositive": 2, "notUseful": 0, "falsePositiveRate": 0.5},
                {"pack": "trademark-risk", "ruleId": "catalog_exact", "source": "CATALOG", "findings": 6, "verdicts": 3,
                 "correct": 2, "falsePositive": 1, "notUseful": 0, "falsePositiveRate": 0.3333},
                {"pack": "listing-rules", "ruleId": "tag_length", "source": "RULE", "findings": 9, "verdicts": 0,
                 "correct": 0, "falsePositive": 0, "notUseful": 0, "falsePositiveRate": null}
              ],
              "byReviewer": [
                {"kind": "ACCOUNT", "id": "5b1c9d2e-3f4a-4b6c-8d7e-9f0a1b2c3d4e", "verdicts": 10, "correct": 7, "falsePositive": 2, "notUseful": 1},
                {"kind": "API_KEY", "id": "lgk_7f3a9c", "verdicts": 2, "correct": 1, "falsePositive": 1, "notUseful": 0}
              ]
            }
            """;

    public static final String PROBLEM_INVALID_FEEDBACK = """
            {
              "type": "urn:listing-guard:problem:invalid-feedback",
              "title": "Bad Request",
              "status": 400,
              "detail": "note is 312 characters long; the limit is 280.",
              "instance": "/api/v1/feedback",
              "code": "invalid-feedback",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    public static final String PROBLEM_FINDING_NOT_FOUND = """
            {
              "type": "urn:listing-guard:problem:finding-not-found",
              "title": "Not Found",
              "status": 404,
              "detail": "No finding of this client at that address. The result may be unknown, expired, or the index outside it.",
              "instance": "/api/v1/feedback",
              "code": "finding-not-found",
              "requestId": "7f0c2f3e-6a52-4a58-9c6e-0d7f2c1d9a11"
            }
            """;

    // ---- mark intelligence (ADR-093); synthetic marks and serials only

    public static final String MARK_LOOKUP_FOUND = """
            {
              "normalized": "zorvex",
              "catalogVersion": "trademark-risk-2026-11b",
              "bundleVersion": "uspto-2026-11-0123456789ab",
              "distinctiveness": {
                "liveSerialCount": 3,
                "distinctOwnerCount": 2,
                "niceClassCount": 2,
                "dictionaryWord": false,
                "wordZipf": null,
                "charLength": 6,
                "wordCount": 1,
                "tier": "COINED",
                "reason": "No dictionary match; low token frequency."
              },
              "disclaimer": false,
              "famousEntities": [
                {"wikidataId": "Q42", "label": "Zorvex Studios", "kind": "BRAND", "aliases": ["Zorvex"]}
              ],
              "serials": [
                {
                  "serialNo": "90010001",
                  "drawingCode": null,
                  "register": "PRINCIPAL",
                  "owners": ["Zorvex Studios LLC"],
                  "classes": [25],
                  "hasDisclaimer": false,
                  "oppositionCount": 0,
                  "cancellationCount": 0
                }
              ],
              "totalSerials": 1,
              "capped": false,
              "page": 0,
              "size": 20,
              "sourceLinks": [{"sourceId": "uspto:90010001", "label": "USPTO TSDR", "url": "https://tsdr.uspto.gov/#caseNumber=90010001&caseSearchType=US_APPLICATION&caseType=DEFAULT&searchType=statusSearch"}],
              "dataVersions": {
                "catalog": {
                  "version": "trademark-risk-2026-11b",
                  "sourceName": "USPTO TSDR",
                  "sourceReference": "https://tsdr.uspto.gov/",
                  "sourceLicense": "US government work",
                  "sourceDate": "2026-11-01",
                  "importedAt": "2026-11-02T00:00:00Z"
                },
                "bundle": null,
                "scorer": {"enabled": false, "version": null, "rulesetVersion": "trademark-risk-2026-11b"}
              }
            }
            """;

    public static final String MARK_SCREEN_REQUEST = """
            {
              "marketplace": "ETSY",
              "phrases": ["ZORVEX", "harmless plain mug"],
              "product_type": "apparel"
            }
            """;

    public static final String MARK_SCREEN_RESULT = """
            {
              "marketplace": "ETSY",
              "rulesetVersion": "trademark-risk-2026-11b",
              "catalogVersion": "trademark-risk-2026-11b",
              "catalogStatus": "SERVED",
              "completeness": "COMPLETE",
              "disclaimer": "Kết quả chỉ là cảnh báo tham khảo, không phải kết luận pháp lý về việc một nội dung có vi phạm nhãn hiệu hay không.",
              "dataVersions": {
                "catalog": {
                  "version": "trademark-risk-2026-11b",
                  "sourceName": "USPTO TSDR",
                  "sourceReference": "https://tsdr.uspto.gov/",
                  "sourceLicense": "US government work",
                  "sourceDate": "2026-11-01",
                  "importedAt": "2026-11-02T00:00:00Z"
                },
                "bundle": null,
                "scorer": {"enabled": false, "version": null, "rulesetVersion": "trademark-risk-2026-11b"}
              },
              "phrases": [
                {
                  "text": "ZORVEX",
                  "verdict": "HIGH",
                  "completeness": "COMPLETE",
                  "fuzzySkipped": false,
                  "candidates": [
                    {
                      "ruleId": "catalog_exact",
                      "risk": "HIGH",
                      "mark": "ZORVEX",
                      "matchType": "EXACT",
                      "sourceIds": ["S-001", "S-002"],
                      "sourceLinks": [],
                      "riskScore": null,
                      "proposedRiskLevel": null,
                      "reasons": [],
                      "floorReason": null
                    }
                  ]
                },
                {
                  "text": "harmless plain mug",
                  "verdict": "LOW",
                  "completeness": "COMPLETE",
                  "fuzzySkipped": false,
                  "candidates": []
                }
              ],
              "totalPhrases": 2
            }
            """;

    public static final String DATA_VERSIONS_RESULT = """
            {
              "catalog": {
                "version": "trademark-risk-2026-11b",
                "sourceName": "USPTO TSDR",
                "sourceReference": "https://tsdr.uspto.gov/",
                "sourceLicense": "US government work",
                "sourceDate": "2026-11-01",
                "importedAt": "2026-11-02T00:00:00Z"
              },
              "bundle": null,
              "scorer": {"enabled": false, "version": null, "rulesetVersion": "trademark-risk-2026-11b"}
            }
            """;
}
