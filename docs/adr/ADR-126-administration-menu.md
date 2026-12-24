# ADR-126: one menu for administration

Status: proposed, 2026-12-24. Changes the place of the administration pages in the menu of [ADR-080](ADR-080-role-based-console-and-app-api-ready-frontend.md); no right of it.

## Context

- The pages of administration were one long list in the personal menu of an ADMIN. An OWNER may open nearly all of them, but their row led to the report only.
- People are listed for each project. Nobody saw everybody of the company in one place: a person who signs in with Google for the first time can get an account without a project
  ([ADR-027](ADR-027-console-access-login.md)), sees an empty list, and nobody is told.
- Which checks run was known only to whoever runs the server. Staff could believe that the text on a picture is read while that part is off.

## Decision

### 1. "Quản trị"

One entry, the last of the row, for an OWNER and an ADMIN. Its pages have a menu beside them:

| Group | Pages |
| --- | --- |
| (first, without a heading) | Tổng quan; Báo cáo, for an ADMIN (an OWNER has it in the row) |
| Người và quyền | Mọi người, Thành viên project |
| Project | Tất cả project, Brand, Tài khoản & template; Nhập file, for whoever has no list of listings in the row |
| Quy tắc | Quy tắc theo project, Watchlist, Gợi ý xử lý lỗi, Kiểm nhanh |
| Hệ thống | Dữ liệu trademark, Rà nền, Khóa API |

- `AdminMenu` is the one list behind the entry, the quick search and the menu beside the pages. It gives no right: a page is in it only while `ScreenAccess` opens it to the viewer, as before.
- Every old address stays. The new pages are `/app/admin`, `/app/admin/people` and `/app/admin/trademark-data`. The last one was the third block of "Tất cả project" and is shown unchanged.
- A lead keeps "Cài đặt" as it was. An ADMIN who leads a project has "Quản trị" in its place, so no page is in two menus.
- An ADMIN without work of their own in a project, and an OWNER of a company without a project, start on "Tổng quan" of this menu.

### 2. "Tổng quan": what waits, and what the system checks

| What waits | When |
| --- | --- |
| Người chưa có project | An account that is neither OWNER nor ADMIN is in no project |
| Dữ liệu trademark | The data is 45 days old or older, or it is switched on and cannot be used. Not on an installation that has none, and not for the demo company |
| Tài khoản Amazon chưa có template | The account and its project are on and no template file was uploaded for it (Etsy has one built in) |

Each leads to the page where it is done. With nothing to do the page says so.

"Hệ thống đang kiểm được gì" has one row for every check that can find something on a listing, a design or a file and that a page of the app runs: the marketplace rules, US trademarks,
well-known names, the watchlist, the columns of the template, old text in a cloned listing, text, drawings and logos on pictures, designs that were taken down, near copies, the design check, the
keyword check, asking the USPTO, and advertising files. A check that only lowers a finding (noise reduction, the judge of ADR-036) finds nothing and is no row.

| State | Meaning |
| --- | --- |
| Đang chạy | It is on and answers. Where only a part runs, the sentence says which |
| Đang tắt | It is not switched on, or the plan of the company does not include it |
| Có lỗi | It is on and does not work: the worker does not run, the data cannot be used, the reader of pictures does not answer, no logo was loaded, the USPTO asked us to wait |

- `AdminChecks` asks the running application (which parts exist, what they answer), not the text of its settings. The parts of the AI sidecar are asked at the same time and each for at most as
  long as a connection may take (2 s by default). A part that fails to answer is "Có lỗi"; the page opens all the same.
- Every row is one sentence for staff: what is found, or what they have to look at themselves. "Có lỗi" stands first. No row names a setting, a version, a key or an address, and none says that
  something is safe. A test reads every sentence in both languages for that.
- The page changes nothing. Switching a check on or off stays the work of the operator.

### 3. "Mọi người"

- One table with a line for each person and project: general role, project, role in it, state, and the number of listings in charge, which opens the list of listings with that person and that
  project chosen. Filters with counts: "Tất cả", "Chưa có project", "Đang khóa".
- An OWNER is one line, "Mọi project"; so is an ADMIN who is in none. A person who was taken out of a project while listings stayed theirs keeps the line "Không còn trong project" until somebody
  moves the listings.
- "Đang khóa" is a membership that was paused. The page of the members now uses the same word ("Khóa truy cập", "Đang khóa"; before: "Tạm dừng truy cập", "Đã tạm dừng").
- "Thêm người vào project" asks for the person, the project and the role, with one line that says what the chosen role means. "Thêm vào project" beside a person without a project starts the
  form with them. It calls `ProjectService.putMember`, the same as the page of the members: the same rules, the same refusals and the same line in the log. The page of the members has the
  same line for each role in its own form.
- At most 100 lines a page; the lines of one person are never on two pages. Up to 200 people are offered in a list; a larger company types the e-mail.

### 4. Pages that did not open, a repair on the way

Since the row of the app has one link for each entry (18 December 2026), the shell opened a page only when a link of the row led to it. "Không tìm thấy trang" was shown for the import, the export,
the brands and the accounts of a lead, for the listings and every page of the projects of an OWNER, and for the listings of an ADMIN in no project, although the server serves them. The server now
names the addresses that belong to an entry without a link of their own (`under`), and the shell opens them. On a narrow screen the entry of the page is brought into sight.

No migration and no new flag: the menu belongs to the app and its projects (`LISTING_GUARD_APP_NAV_ENABLED`, `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED`).

## Measurements

Synthetic data only.

| | SQL statements | Answer |
| --- | --- | --- |
| Tổng quan | 6 | 7 KB |
| Mọi người, 8 people | 4 | 9 KB |
| The same, 201 people, all of them offered in the form | 4 | 103 KB |
| The same, 268 people, the e-mail is typed | 4 | 57 KB |
| Dữ liệu trademark | 7 | 5 KB |

JavaScript, gzip: shell with "Listing" 118.1 KB of 120 KB, the settings and administration pages 9.1 KB of 60 KB. No serious axe finding and no sideways scroll at 1440 and 390 px, in both
languages, light and dark; a table is a list of cards on a phone. Adding a person was done in the browser test with the keyboard alone.

## Consequences

- The internal app API gains `GET /app-api/settings/admin`, `/people` and `/trademark-data` and `POST /app-api/settings/people/add`; a tab gains `group`, an option of a select gains `hint`.
  `/api/v1` is unchanged.
- The block of the trademark data is gone from "Tất cả project". The button "Xem tình trạng dữ liệu" of the Trademark page leads to its new page and is there for an OWNER too.
- The old list also named pages of the removed Console (readiness, statistics, pilot report, policy changes, cases, POD, components). Their addresses only redirected, so they are not in the menu.

## Open questions

1. **45 days.** The source is built once a month and is up to a month behind ([ADR-030](ADR-030-hugging-face-uspto-parquet-source.md)), so 45 days is one missed update. Recommendation: keep it, and
   14 days once the daily files of the USPTO are used.
2. **There is no lock for a whole account.** "Đang khóa" is per project, and an account can sign in as long as the sign-in lets it. Recommendation: a change of its own, because it touches the
   sign-in.
3. **The app does not store who signed in and when.** "Chưa có project" therefore also shows accounts that were imported and never used. Recommendation: accept it.
4. **An empty watchlist is "Đang tắt", an empty gallery of logos is "Có lỗi".** The first is filled on a page of the app by the company; the second was switched on by the operator and finds nothing.
   Recommendation: keep it.
5. **A newer catalog that was refused while the older one is still served** is shown on "Dữ liệu trademark" only. The table says "Đang chạy" with the date, and after 45 days it waits for
   somebody. Recommendation: keep it.
6. **The overview asks the AI sidecar each time it opens.** Recommendation: accept it, few people open the page; keep the answer for a minute if that changes.
7. **The table speaks for the instance of the API that answers.** With two of them and the worker on one, the other says "Có lỗi". Recommendation: accept it, the server runs one.
8. **"Kiểm nhanh" stands under "Quy tắc".** It was in the old list and none of the five groups is about it. Recommendation: keep it until somebody misses it elsewhere.
9. **Adding a person who is in the project already changes their role**, as on the page of the members. The form says so. Recommendation: keep it.
10. **The form offers only projects that are on**; the page of the members also changes the people of one that is off. Recommendation: keep it.
