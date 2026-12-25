# ADR-132: the server shows how well the check does

Status: proposed, 2026-12-25.

## Context

- With the real USPTO catalog nearly every listing was "Cần sửa ngay" ([ADR-130](ADR-130-a-mark-made-of-ordinary-words.md)), and no page showed it. Staff met it one listing at a time.
- Nothing said how long a check takes on the company's own server, or how often people answer "Báo nhầm".
- [ADR-127](ADR-127-a-reason-belongs-to-what-it-is-about.md) left open that a lead cannot see the reasons of a project in one list.

## Decision

Nothing here changes a level, a finding or the queue. It reads what the audit stored, and the only action is the list of ignored marks that already exists
([ADR-067](ADR-067-project-rule-profiles-and-warning-precision.md)).

### 1. Where it is, and who sees it

- "Quản trị · Tổng quan" has one block **"Chất lượng kiểm"**: an OWNER and an ADMIN, every project of the company.
- A page "Chất lượng kiểm" (`/app/projects/quality`) with the same block, the causes, one cause and the written reasons: an OWNER and an ADMIN for every project or one, a **lead for the projects they
  lead only**. Nobody else; a project or a cause that is not theirs is 404 or says nothing is held back.
- The page exists only while the background audit runs, like the work queue.

### 2. The figures

- Counted: listings that are not deleted or discontinued and have a stored check. The levels are the queue's: an error is "Cần sửa ngay", a warning is "Nên xem", neither is "Ổn".
- A listing whose trademark check did not finish, or whose text or picture readings changed after its check, is not fully checked: it is left out of the shares and counted beside them.
- **A warning when more than half of the counted listings are "Cần sửa ngay".**
- **Time:** `V117` adds `workspace_listing_audit.check_millis`, the time of the check of one listing in the background audit, not the wait in the queue. The figures are the median and the 95th percentile
  of the last run that timed any (a run of a whole account before a run of some listings). Checks made before `V117` have no time.
- **Báo nhầm:** of the findings somebody answered, the share whose latest answer is "Báo nhầm".

### 3. The causes, and one cause

- The ten causes that hold back the most listings, with their number: a mark, or a rule where the finding names no mark. Only findings that make a listing "Cần sửa ngay" count.
- A cause opens its listings (the first 50 by SKU) and, per project, **"Cho phép trong dự án"**: the mark joins the list of ignored marks of the project with a reason, and the page then says who added it,
  when and why. It is offered only for what that list silences: a mark of the catalog or of the lists of well-known names. A watched mark is changed in the watchlist, and a rule under the rules of the
  project; the page says so and links there. Only a lead of the project or an owner may add ([ADR-067](ADR-067-project-rule-profiles-and-warning-precision.md)).

### 4. The written reasons

The latest 100 reasons people wrote when they answered a finding, newest first, with who, when, the listing, the answer and the mark. The mark is named only when the reason was given on the check that is
stored now, so it is never a guess. This answers the open question 5 of ADR-127.

### 5. On the server

`trademark-setup.sh check` prints the same figures for each company: the shares, the two times and "Báo nhầm"; more than half "Cần sửa ngay" is a `WARN` line. It prints no mark, listing or person.
The script has its own SQL; a test runs that SQL on the data of the page and compares.

## Consequences

- Migration `V117` adds one nullable column; nothing is filled in for old checks.
- "Quản trị · Tổng quan" runs two more statements. The page keeps the limit of 15.
- No change to `/api/v1`. The app API has `GET /app-api/settings/quality` and `POST /app-api/settings/quality/allow`.

## Open questions

1. The button says "Cho phép trong dự án"; the page of the rules calls the list "Nhãn bỏ qua". Proposal: keep both, the button says what the lead does.
2. An ADMIN who is not a lead reads a cause and cannot add the mark. Proposal: keep the permissions of ADR-067.
3. A cause from the watchlist or from a rule has no action on this page. Proposal: keep the links to where it is changed.
4. The block on "Tổng quan" counts all projects together. Proposal: keep; the page chooses one project.
5. The time is of the background audit only, not of the check in the editor. Proposal: keep.
6. `check` prints the names of the companies, the short names the operator chose for them. Proposal: keep.
