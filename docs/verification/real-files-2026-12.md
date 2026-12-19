# Real-file verification, 2026-12

Date: 2026-12-19. Goal: compare the template-driven parsers with real company files without copying or showing their content.

## Result

**Nothing is verified yet.** The folder the files were expected in (`D:\LG-real-files`) did not exist on the machine that ran the
checks, so no real file was read. No alias, value or fixture was changed. The statements in ADR-097 to ADR-101 that the layouts
are unverified still hold.

| File kind | File name expected | State | Header names, roles, valid values, counts |
| --- | --- | --- | --- |
| Amazon flat template | `flat-template.xlsm` | Not present | None |
| Processing Report | `processing-report.txt` | Not present | None |
| Sponsored Products template | `sp-template.xlsx` | Not present | None |
| Sponsored Products download | `sp-download.xlsx` | Not present | None |
| Sponsored Products results | `sp-results.xlsx` | Not present | None |
| Suggested bids | `bids.xlsx` | Not present | None |

**Does the flat template's operation list have a partial-update value and a delete value? Unknown.** No real template was read.

## Running the checks

Put the files in a folder outside the repository, set the variables for the files you have, and run in PowerShell:

```powershell
$env:LISTING_GUARD_CHECK_FLAT_TEMPLATE = 'D:\LG-real-files\flat-template.xlsm'
$env:LISTING_GUARD_REPORT_CHECK_FILE   = 'D:\LG-real-files\processing-report.txt'
$env:LISTING_GUARD_CHECK_ADS_TEMPLATE  = 'D:\LG-real-files\sp-template.xlsx'
$env:LISTING_GUARD_CHECK_ADS_DOWNLOAD  = 'D:\LG-real-files\sp-download.xlsx'
$env:LISTING_GUARD_CHECK_ADS_RESULTS   = 'D:\LG-real-files\sp-results.xlsx'
$env:LISTING_GUARD_CHECK_BID_FILE      = 'D:\LG-real-files\bids.xlsx'
.\mvnw.cmd -pl api -am -Dskip.web=true "-Dtest=*LocalCheckTest" -Dsurefire.failIfNoSpecifiedTests=false test
```

A check is skipped when its variable is not set, the file does not exist, or the file is inside the repository. A report in a
single-byte encoding also needs `LISTING_GUARD_REPORT_CHECK_ENCODING` (`windows-1252`).

The checks print the layout, header names, column roles found and missing, the words of the list columns and counts. A cell that
looks like an ASIN, an address or a long number is withheld, and a failure is reported by code or source line, not by message.
This is a filter, not a guarantee: read the output before copying any of it into this file, and copy only Amazon's own header
names and values, never a column your company added. The same output is kept under `api/target/surefire-reports/` (ignored by Git).

The six checks ran on made-up files kept outside the repository, which shows that they work, not that any real file is recognised.

## Open questions

Each one is answered by running the check named in it. The second column is what the code accepts today.

| Question | Accepted today | Check |
| --- | --- | --- |
| Name of the flat template's operation column | `update_delete`, `thao_tac` (`workspace/standard-targets.yaml`) | flat template |
| Words for partial update and delete in its list | `PartialUpdate`, `Partial Update`; `Delete` | flat template |
| Wording in Data Definitions for "required for partial update" and "for delete" | a level holding "required" with "partial", or with "delete" | flat template |
| Header names and levels of the Processing Report | `feed-report-header-aliases.properties`; `error`, `warning`, `info` and their variants | report |
| Header names and list words of the ads template and download | `ads/sp-aliases.json`, `ads/sp-values.json` | ads template, ads download |
| Entity words of the download other than the five the application writes | left out of the index | ads download |
| Error columns of the ads results, and whether rows carry IDs | `Error Code`, `Error Message`, `Result`, and their variants | ads results |
| Columns of the suggested-bid file | `ads/bid-aliases.json`; low, suggested and high are all required | bid file |
| Number format of the bids | a point as decimal separator, `$` and `USD` removed; a comma is refused | bid file |
