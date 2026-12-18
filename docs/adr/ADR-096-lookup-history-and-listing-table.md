# ADR-096: Lookup history, listing levels and listing table

## Context

Staff use two screens every day: the keyword check (`/app/check/keywords`) and the listing list (`/app/listings`). The keyword
check kept its result for 59 minutes and kept no history. The listing list showed what needs attention but no level per row.

## Decision

- Levels are "Cần sửa ngay", "Nên xem", "Ổn" and "Chưa kiểm". The server names them; the screen only draws them.
- **A listing is "Chưa kiểm"** when it has no audit result, the result belongs to other content (`workspace_listing_audit.content_hash`,
  added by V91), or the trademark part did not run completely. A set is "Chưa kiểm" when any of its listings is.
- **Lookup history** is a new table, `phrase_check_history`: tenant, account, phrase, level, marketplace, catalog version and date,
  time. Only checks run from `/app` are recorded; `POST /api/v1/phrase-screenings` is unchanged. Rows are shown and then deleted
  after `listing-guard.phrase-screening.history-retention-days` (90; 0 keeps none). This changes what the screen kept before:
  the phrases a person checks are now stored, so the line "not saved" was removed from the screen.
- **Listings using a phrase** searches the listings of the projects the person may read, over title, bullets, search terms, tags and
  image text. A trigram index narrows by the longest word, then Java compares the words normalized as the scanner does.
- A **dead mark** is shown with a note and never raises a level.
- **Title edit** in the list goes through the save of the listing page, so content hash, audit and history follow. The server names
  the title column (`titleColumn`).
- **Group by** account or brand is a table of subtotals above the list, counted by the server over the whole filtered tab.

## Consequences

- The catalog holds no filing or registration date, so none is shown. An owner is shown only when the loaded data bundle has owners.
- The level of a row follows the currency of the content, not of the rule profile or template requirements.
- The narrowing by the longest word can miss a text that writes that word differently (for example with accents).
- Past checks hold text typed by sellers. They are tenant-scoped, not logged, and deleted after the retention time.
