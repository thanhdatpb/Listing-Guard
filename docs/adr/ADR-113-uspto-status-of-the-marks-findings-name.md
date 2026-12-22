# ADR-113: the USPTO status of the marks our findings name

Status: proposed, 2026-12-22.

## Context

The job `tsdr-status` ([ADR-009, "TSDR status check"](ADR-009-trademark-risk-scanner.md#tsdr-status-check-job-tsdr-status), V34) asks the USPTO
TSDR whether marks of the served catalog are still alive. Two things were missing:

- It read only the findings of trademark checks of the last 30 days. A mark found in the text printed on a design
  ([ADR-105](ADR-105-text-printed-on-the-design.md)), in the text on a picture ([ADR-104](ADR-104-text-on-listing-pictures.md)) or in a design check
  ([ADR-111](ADR-111-design-check-before-listing.md)) was never asked about: those findings are not stored as trademark checks.
- A person looking at one finding could not ask, and could not see what is known.

## Decision

### Which marks the job picks

It also reads the serial numbers of the current findings of listings that are not deleted (`workspace_listing_finding.serial`) and of the findings of
design checks (`workspace_design_check.findings`), both with no time limit. Each serial number counts once, the highest finding level first, then the
number of listings and designs that name it. The limit of a run, the intervals and the join with the served catalog are unchanged. The details and the
privacy note are in ADR-009, "Choosing the marks".

### "Kiểm tra trạng thái USPTO" on one finding

- **Where**: a trademark finding with an eight-digit USPTO serial number, on the trademark screen, among the findings of a listing and on a design check.
- **Who**: whoever sees the finding, by the same query that shows it: tenant, project, and for a `DESIGNER` only their own checks. Asking about a serial
  number that no finding on that page names answers 404. A trademark reviewer
  ([ADR-109](ADR-109-project-scoped-trademark-investigation.md)) may ask too: it is a read, not a change of the listing.
- **A request** is a row of `workspace_tsdr_request` (V110): the client, the serial number, who asked, how far it is. One request per serial number is
  open at a time, whoever asked, because the answer is public register data and serves everybody. Each person has an hourly limit (20).
- **A worker** in the API (`TsdrRecheckWorker`) answers the requests, oldest first. It works only while it holds the advisory lock of the job, for at most
  five requests, so the two never ask at the same time, and `download.min-interval` holds between the last call of one and the first call of the other.
  The job waits up to two minutes (`lock-wait`) for it.
- No call is made inside a database transaction. A request left by a crash is taken again when its lease (five minutes) ends, at most three times.
- An answer goes through `TsdrStatusStore` under a `LIVE` run marked `requested`. An answer newer than 24 hours is shown at once and nobody is asked.
- A refused key, a key that is not proven (below) or a lasting limit pauses the check (five minutes, or as long as the TSDR asks, a day at most) and closes the requests that wait, so
  nobody looks at "checking" for hours.
- The screens read themselves again every five seconds while a check is under way, for two minutes. There is no new channel.

**Only the serial number leaves the server.** The key comes only from `LISTING_GUARD_TSDR_API_KEY` and is never logged.

### A 404 is believed only when the key is proven

A third party reports that the TSDR has a key of its own, and that a key of the Open Data Portal passes the gateway and then gets `404` for every
serial number. Read as "not found", one run with the wrong key would fill an append-only table with false answers. So the job and the worker store
`NOT_FOUND` only when the same run or batch proved the key: by an `OK` answer, or by one probe call to a serial number that exists
(`download.probe-serial`, default `78787878`, the example of the USPTO's FAQ page). When the probe brings no status, the run or batch ends `REFUSED`,
its message says that the key is most likely not a TSDR API key, and the requests that wait are closed as for a refused key. The probe keeps
`min-interval` and counts as a call.

`tsdr-status --check` makes that one call for the operator, before anything else runs: HTTP status, key accepted or not, which field names gave a value,
the status code and its class. It stores nothing and prints neither the key nor the document. Details of both are in ADR-009.

An answer that says it is about another serial number than the one asked for is stored as unreadable.

### The owner and the goods

The same answer also names the owner, the registration number and the goods and services by class. They are read with no further call and kept in three
nullable columns of `tsdr_status` (V111; V110 was already committed). Under the status the screens show "Chủ nhãn theo USPTO" and "Hàng hoá trong đơn", the
goods shortened with "Xem thêm" (a page carries at most 1000 characters of them for each finding, to stay under 150 KB).

- **The owner can be a private person.** The name is sent only beside a finding the viewer may see, by the same check as the status. It is in no log, no
  report and no export. An address, an e-mail, a phone number and an attorney are never read, so they cannot be stored.
- When a document names different owners, none is shown: which of them is the current one is not known yet. `fields.owner-when-several` (`NONE`, `FIRST`,
  `LAST`) says it once it is.
- A missing value never fails the status. The registration number is stored and not shown.
- What decides something reads a record without these three values.

### What changed

The report of the job lists the marks whose state differs from the one at the last report: from pending to registered first, then from live to dead, then
the rest, with the number of listings and designs that name each. It is a report only and opens no alert.

### What the status changes

Nothing. It is shown, with its date and when it was checked. It changes no level, gate, export, catalog, alert or analysis fingerprint.

The answers of the job can feed the LLM judge ([ADR-051](ADR-051-trademark-judge-evidence-pack.md), opt-in) and the date of an alert
([ADR-077](ADR-077-project-trademark-alerts.md)), as before. An answer a person asked for feeds neither: both read only runs that are not `requested`.
For the same reason it does not count for the intervals of the job: the job asks about that mark as if nobody had pressed the button, so the judge and the
alerts are not left with an older answer. The 24 hours of the worker count every answer, the job's too.

### Words

| Known | Shown |
| --- | --- |
| Nobody asked, or no call got through | "Chưa kiểm tra lại với USPTO" |
| `LIVE` | "Đơn này còn hiệu lực ở USPTO." |
| `DEAD` | "Đơn này không còn hiệu lực ở USPTO. Nhãn khác hoặc quyền khác vẫn có thể còn." |
| `UNKNOWN`, not found, or an answer nobody can read | "Chưa xác định được trạng thái" |

The class comes only from the status map. A code the map does not settle is `UNKNOWN`, also among the 6xx codes. No text says that a mark is safe or that
its use is allowed (a test reads both language files), and the only levels on the screens stay "Ổn", "Nên xem" and "Cần sửa ngay".

### Flag

`listing-guard.trademark.tsdr.recheck.enabled` (`LISTING_GUARD_TSDR_RECHECK_ENABLED`; `TSDR_RECHECK_ENABLED` in the Compose files), default `false`. Off:
no button, no worker, no call, and the three paths answer 404. On, the API does not start without `download.enabled` and a key.

## Not verified

**Nothing here has talked to the real TSDR**; there is no key yet. Every test uses synthetic documents and a server on this machine. Unverified are the
type of the key and its header, the names of all the fields, which of several owners is the current one, the reading of the status codes, the answers for an
unknown serial number and for a key of another service, and how the rate limit behaves. ADR-009 lists where each fact comes from and the steps to take when the key exists.

## Limits and consequences

- "Being checked" and "checked at" are the same for every client: a person may see that somebody, somewhere, asked about a public serial number. Who
  asked is not shown.
- A serial number a client typed in its own watchlist is sent to the USPTO when a person presses the button on its finding. The job does not ask about it
  (it is not a mark of the served catalog).
- The job may ask about a mark a person had an answer for a moment ago. That is one more call within the limit of a run.
- The pause is kept in the memory of the process. After a restart, or with a second instance, the first call finds out again.
- When a call fails after an earlier answer, the owner and the goods of that earlier answer stay, with the date it was checked.
- The names of owners stay in `tsdr_status`, which is append-only and has no retention (decision 4).
- A request is deleted after 30 days. A request that was closed without an answer still counts in the person's hour.
- When a listing is deleted, its last stored trademark check keeps naming its marks to the job until it expires (30 days at most).
- The `api` container does not read `catalogs/raw/tsdr.override.yml`; only the job does. A corrected header or field name must reach the API too.

## Decisions of the maintainer (2026-12-22)

1. The limit stays 20 requests per person and hour, and a request that was closed without an answer still counts.
2. An answer a person asked for does not count for the intervals of the job.
3. `fields.owner-when-several` stays `NONE` until a real document has been seen.
4. How long `tsdr_status` is kept is decided before the move to the company server. Until then it is append-only and has no retention (ADR-009), and it holds
   names of owners.

## Open question for the maintainer

1. The USPTO's FAQ page shows `https://tsdrapi.uspto.gov/ts/cd/rawImage/{serial}` as the address of a mark's image. It could feed a gallery of logos
   later; nothing of that is built.
