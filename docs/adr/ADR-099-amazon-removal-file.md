# ADR-099: A file that takes listings off Amazon

## Status

Proposed. Not verified with a real Amazon template.

## Context

The export could write text in the operation column of a template (ADR-070 §4), but the list of listings had no way to make a file that
removes listings. Which values Amazon accepts in that column is unverified, and a wrong value in an uploaded file can change listings.

## Decision

- "Gỡ khỏi Amazon" on the list of listings takes the chosen sets of **one Amazon seller account**, with every listing of each set.
- The file uses the account's newest bulk template and the account's export format. Its rows hold the SKU and the delete value, plus a column
  whose level in *Data Definitions* names a delete as what requires it ("Required for Delete"). The reader has no other per-operation level,
  so a column that is only "Required" is left empty.
- The delete value is the one in the template's own valid values of the operation column that matches `delete_values` in
  `workspace/standard-targets.yaml`. No value, no operation column, no SKU column or no workbook: the request is refused and nothing is written.
- The permission is the export permission of each listing. A listing the person may not export is left out and counted.
- No gate and no approval is asked: the file carries no content of a listing.
- Each listing gets a new version and a history entry of kind `EXPORT`; status, content and the last-export marks do not change.
  The export log gets one row of counts with scope `REMOVE`, which the dashboards do not count as an export.
- No migration and no SP-API: a person uploads the file.

## Consequences

- The history of a listing shows the removal file as an export; only the export log says it was a removal. A history kind of its own needs a
  migration of the check constraint.
- The Processing Report of a removal upload is read like any other (ADR-098).
