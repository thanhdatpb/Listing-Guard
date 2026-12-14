# USPTO trademark XML parsing (v1, 2026-12-14)
Source: DeepSeek prompt 41, reviewed. Items marked VERIFY must be checked on one real daily file before coding is frozen.

## Datasets (ODP, header `x-api-key`)
- Daily: TRTDXFAP "Trademark Full Text XML Data (No Images) - Daily Applications", files apcYYMMDD.zip.
  List: GET https://api.uspto.gov/api/v1/datasets/products/TRTDXFAP ; download: .../datasets/products/files/TRTDXFAP/{fileName}
  Limits: 60 req/min, ZIP downloads 4/min (12/min off-peak). Download a handful of files/week -> no issue.
- Annual backfile: CORRECTION. `apc18840407-20231231-23.zip` is ONE PART of a multi-part set (the -NN suffix), not the whole backfile.
  Expect dozens of parts and tens of GB uncompressed. Get the full file list from the product metadata. VERIFY.
- VERIFY no gap: annual ends 2023-12-31, DeepSeek says daily starts 2025-01-01 -> check how 2024 is covered (newer annual release or daily files kept).
- Assignments: TRTDXFAG (VERIFY id). Phase 2 only.

## Element paths (DTD v2.x, no namespace)
- case-file/serial-number, registration-number (zeros = none), transaction-date (YYYYMMDD)
- case-file-header/: filing-date, registration-date, status-code, status-date, mark-identification, mark-drawing-code, abandonment-date
- case-file-owners/case-file-owner/: party-name, party-type, legal-entity-type-code, entry-number; country under nationality/ or address (VERIFY which)
- classifications/classification/: international-code (CAN REPEAT), us-code (CAN REPEAT), first-use-anywhere-date, first-use-in-commerce-date
- case-file-statements/case-file-statement/: type-code, text
  Type codes (VERIFY on sample / HF statement table): GS + 3-digit class + seq = goods/services (e.g. GS0251 = class 25), D0.. disclaimer, TR.. translation, DM.. description of mark.
- design-searches/design-search/code ; prior-registration-applications/prior-registration-application/number

## Data rules
- Goods text: text inside [square brackets] = goods DELETED from the registration -> strip before relatedness matching. VERIFY on samples.
- Owner: several case-file-owner rows (applicant, new owner after assignment...). Current owner = row with the highest party-type in the owner series; VERIFY rule on 20 samples.
- Change detection uses row_hash + transaction-date (status-date alone misses changes) -> matches data-pipeline/uspto-weekly-upsert.v1.sql.
- Mark drawing code 4xxx = standard characters (word mark); 2xxx = design only (mark-identification may be empty).
- Read XML straight from ZipInputStream; do not extract to disk.

## Parser: CORRECTION
DeepSeek skeleton has a depth bug: it does depth++ on every START_ELEMENT, then readText() consumes the END_ELEMENT without depth--, so the loop never stops at </case-file> and swallows the next records. Use "read until END_ELEMENT with this local name" instead:

```java
static TrademarkCaseFile parseCaseFile(XMLStreamReader r) throws XMLStreamException {
    var b = new CaseFileBuilder();
    while (r.hasNext()) {
        int e = r.next();
        if (e == XMLStreamConstants.END_ELEMENT && r.getLocalName().equals("case-file")) break;
        if (e != XMLStreamConstants.START_ELEMENT) continue;
        switch (r.getLocalName()) {
            case "serial-number"        -> b.serial(r.getElementText().trim());
            case "transaction-date"     -> b.transactionDate(date(r.getElementText()));
            case "mark-identification"  -> b.markText(r.getElementText().trim());
            case "status-code"          -> b.statusCode(r.getElementText().trim());
            // ... other leaf fields with getElementText()
            case "case-file-owner"      -> b.owner(parseBlock(r, "case-file-owner"));
            case "classification"       -> b.classification(parseBlock(r, "classification"));
            case "case-file-statement"  -> b.statement(parseBlock(r, "case-file-statement"));
            case "design-search"        -> b.designCode(parseBlock(r, "design-search").get("code"));
            case "case-file-event-statements" -> skip(r, "case-file-event-statements"); // only latest status needed
            default -> { }
        }
    }
    return b.build();
}
// parseBlock: read leaf texts into Map<String, List<String>> until END_ELEMENT of `name` (keeps repeated international-code).
// skip: advance until END_ELEMENT of `name`.
```
XMLInputFactory: SUPPORT_DTD=false, IS_SUPPORTING_EXTERNAL_ENTITIES=false, ACCESS_EXTERNAL_DTD="", ACCESS_EXTERNAL_SCHEMA="", IS_COALESCING=true.
Test: golden tests on 3 synthetic case-files incl. two owners, repeated classes, bracketed goods, missing registration number.

## v1.1 update (2026-12-14, DeepSeek prompt 44 + our check of 2 public sample files on GitHub)
Samples: TheJagStudio/openpto ingest-service/samples/apc240102-trademark-sample.xml ; nickschuetz/chktm tests/fixtures/sample_daily.xml (fixtures, may be trimmed).
- Statement type-code (6 chars): GS + 3-digit class + seq digit = goods/services (seen GS0091, GS0251, GS0301, GS0461...). Last digit 2/3 can mark "less goods" text (DeepSeek, from USPTO doc, unverified by us).
  Seen also: D00000 / D10000 = disclaimer, DM0000 = description of mark, A00001 = unknown (keep raw). Store all statements raw (type_code, text); use only GS* for goods.
- Goods text conventions (TMEP 1402.12): [ ] = deleted goods -> strip; (( )) = not claimed in Section 15 affidavit -> keep; ( ) = explanation -> keep; { } = ID Manual fill-in, should not appear in registrations; * * = TSDR display of new wording -> strip the asterisks, keep text.
- party-type: 10 original applicant, 11-19 new owner before publication, 20 owner at publication, 21-29 after publication, 30 original registrant, 40-49 new owner after registration (seen 40, 41 in sample). Current owner = highest party-type; joint owners share it (order by entry-number).
- Country: address/country (where the owner is) vs nationality/country (citizenship / place of organization). Store both.
- legal-entity-type-code: 01 individual, 03 corporation, 16 LLC, 99 other (full table in DeepSeek answer from USPTO doc).
- mark-drawing-code first digit: 1 typed (before 2003-11-02), 2 design only, 3 design + words, 4 standard characters, 5 stylized words, 6 no drawing. Word marks for text matching = 1xxx, 4xxx (strong), 3xxx/5xxx (words present, styled).
- Coverage: pyUSPTO docs list TRTDXFAP "2025-Jan-01 - Present" and annual TRTYRAP "1884-Apr-07 - Present" -> the annual product is refreshed, so 2024 is in the annual set (still check part count/size on data.uspto.gov when downloading).
