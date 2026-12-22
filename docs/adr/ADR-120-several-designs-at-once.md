# ADR-120: several designs at once on "Kiểm thiết kế"

Status: proposed, 2026-12-22. Extends [ADR-111](ADR-111-design-check-before-listing.md).

## Context

Checked in the code: the form of "Kiểm thiết kế" takes one file, goes to its result, and the list shows the newest two hundred checks without any count or choice. A
designer who finishes fifteen designs in a day repeats the same steps fifteen times, and a lead cannot see which designs still need a look. The browser also wrote
the name of the file into the request; the server never read it, but it left the computer.

## Decision

### 1. The browser sends one design after another

- The form takes up to twenty pictures. Each is a row with its own name and its own printed text; the project and the marketplace are common to all.
- Each design is one `POST /app-api/design-checks`, as before, and the next one starts when the answer is there. So the limits of size, the limit of pictures sent
  at the same time, the rights and the audit log stay as they are, and one bad file stops nothing. Twenty is a limit of the form, said by the server (`batchMax`).
- A row says "Chưa gửi", "Đang gửi", "Đã gửi" or the reason of the refusal in the words of the server. "Gửi lại những thiết kế chưa gửi được" sends only what did
  not arrive. When the person is signed out or lost the project, the sending stops and the rest stays in the form.
- One design still opens its result. After several the person stays on the page, and each row links to its result.
- The name of a file is shown on the page, so that the person knows which design they name, and is never sent: the part of the request is always called `design`.
  A new row is called "Thiết kế 1", "Thiết kế 2", not by the file.

### 2. The list counts and filters

- `DesignCheckList` gains `filters` with a count each: all, the three levels, and "Chưa kiểm xong"; and each row `unfinished`: the text is not read in full, the
  trademark part did not run in full, or, when they are on, the picture was not looked at (ADR-112), not compared with the logos (ADR-118) or not compared with the
  designs that were taken down (ADR-119). "Chưa kiểm xong" is not a fourth level: such a design is also counted in its own.
- The server counts the checks it shows, the newest two hundred. When there can be older ones the page says so.
- The choice is in the address (`?level=FIX`), so it survives the way to a result and back.

### 3. From one result to the next

The result page has "Trước" and "Tiếp" within the choice of the list. It takes them from the same list, which the browser already has or asks for once; the page of
a check needs no further statement. A design that leaves the choice meanwhile, because a person answered a question, keeps its place, so that "Tiếp" goes on.

No migration, no new setting, and nothing on `/api/v1`. It is part of the design check and off with it.

## Measurements

On the development machine, 2026-12-22, with the object check, the gallery of logos and the takedowns on.

| What | Measured | Budget |
| --- | --- | --- |
| Statements of the list, 200 checks | 7 | 15 |
| Bytes of the list, 200 checks whose names have the full 120 characters | 127,118 | 150,000 |
| Statements of one check, at most | 9 | 15 |
| Statements of sending one design | 13 | 15 |
| JavaScript of the shell and Listing, gzip | 116,854 | 120,000 |
| JavaScript of a result page, gzip | 15,497 | 60,000 |

The statements and bytes are asserted in `DesignCheckBatchIntegrationTest`. The browser tests of the design check run at 1440 and 390 px, in Vietnamese and English,
light and dark: no serious finding of axe and no horizontal overflow. They use answers written by hand; `web/e2e/baseline.spec.ts`, which measures against a running
server, was not run for this change.

## Open questions

1. A design whose answer was lost on the way (the connection broke after the server had kept it) is shown as not sent, and sending it again makes a second check.
   Recommendation: keep; the list shows both, and a check has no side effect.
2. The sending goes on when the person opens another page of the app, but what failed is then no longer shown. Recommendation: keep; the page says to stay.
3. Older checks than the newest two hundred are neither shown nor counted. Recommendation: add pages when a company has more than that in a month.
4. Twenty is a guess. Recommendation: keep; reading one picture takes seconds, and more than twenty would wait for minutes.
