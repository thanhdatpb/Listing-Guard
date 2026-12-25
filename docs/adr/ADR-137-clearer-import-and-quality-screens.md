# ADR-137: clearer import and quality screens, and a count of the stored listings

Status: proposed, 2026-12-25.

## Context

- On 2026-12-25, 120 listings imported as an Etsy file without the category column were all "Cần sửa ngay" for a missing required field, and the import preview said nothing.
- The block "Chất lượng kiểm" then showed 100% "Cần sửa ngay" and hid how the trademark check does.
- A lead who saw a wrong alarm on the page of a cause had to open the listing elsewhere to answer "Báo nhầm".
- There was no way to count the listings a server holds without the screens of each company, and without showing what is in them.

## Decision

### 1. The import preview names the required columns a file does not have

- For an Etsy file: the fields of the Etsy required-fields rule that no column is mapped to, and how many of the listings the write would create, update or overwrite will be "Cần sửa ngay" for it.
  Those rows get exactly the columns of the file; an unchanged row keeps its last check. It is the first note of the preview. Nothing is blocked.
- Only where the rule is "Cần sửa ngay" for the project of the account: a rule profile can lower it or turn it off (ADR-067).

### 2. "Chất lượng kiểm" shows the two parts of the check apart

- A table: for all projects and for each, "Kiểm nhãn hiệu" (pack `trademark-risk`) and "Trường thiếu và quy tắc sàn" (every other pack), each with how many listings it holds at "Cần sửa ngay" and at
  "Nên xem" and how many it leaves "Ổn", as a share of the listings with a whole answer. A listing can be held by both parts.
- The warning over half says which part it is: the trademark check, the fields and rules, both, or only the two together.
- `trademark-setup.sh check` prints the same figures.

### 3. "Báo nhầm" from the page of a cause

- For one listing of a cause, with a reason, through the verdict that exists (ADR-065, `WorkspaceFindingFeedback`), by who can open the page and may edit the listing. It answers the findings of that cause on that
  listing, changes no level, and the row says it was answered while the stored check is the one answered.

### 4. A count of the stored listings, on the server

- `scripts/vps/measure-listings.sh` (SQL in `measure-listings.sql`): for all listings, for Etsy and for Amazon, how many stand at each level, by part and by cause (pack and rule, and the source of a
  trademark finding), and by the ruleset and catalog of their last check. No title, SKU, mark, shop or client name. It reads the stored results and runs no check.
- One transaction that creates a role which cannot sign in and can read only the counted columns, switches to it, sets the transaction read only and rolls back. The role is not kept: a kept role would
  be named in every database dump, and restoring such a dump on a server without it would stop.
- At most five minutes: `timeout` around the run, four minutes for a statement.

## Consequences

- No migration, no change to `/api/v1`. `/app-api/settings/quality` takes an optional `listing` and the action `quality/wrong`. New message keys in VI and EN.
- The quality page still needs at most 15 statements (5 measured) and the admin overview too (9 measured).

## Open questions

1. An Amazon file without a required column: the value is outside what is checked (ADR-052), so the preview does not warn. Proposal: keep.
2. "Trường thiếu và quy tắc sàn" counts every pack but the trademark check, so also template requirements, text left from a clone, notes on pictures and taken-down designs. Proposal: keep two parts;
   the causes under them name each.
3. "Báo nhầm" from the page is given one listing at a time. Proposal: keep, so a reason belongs to one case.
4. The server count reads stored results: after a new ruleset they are the old ones until the background check has run again. Proposal: keep; the lines by ruleset show it.
5. A role made on a server as the measuring runbook says (`lg_eval`, section 2) is named in a database dump, so `deploy/oracle/restore.sh` on a server without that role would stop. Not tested.
   Proposal: restore with `--no-acl`, in its own change.
