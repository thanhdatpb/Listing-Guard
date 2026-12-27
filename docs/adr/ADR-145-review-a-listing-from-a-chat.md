# ADR-145 — Review a listing from a chat

Proposed, 2026-12-27. Uses API keys (ADR-005, ADR-007), finding feedback (ADR-034) and phrase screening (ADR-055).

## Why

A member of staff wants to paste a listing, or a list of ideas, into Claude and get a short and correct answer. The API needed two or three calls for
it, each answer lists every finding, and one API key is one client whose 60 requests a minute everybody who uses the key shares.

## Decision

### A short review

`POST /api/v1/listing-reviews` takes a listing as plain text (`marketplace`, `title`, and optionally `tags`, `bullet_points`, `description`,
`search_terms`, `brand`, `product` in plain words, `printed_text`). It runs the listing rules, the trademark check and, for the printed text, the
printed-text check, as the existing services run them. **Nothing new decides a level.**

| Finding | Level of its cause |
|---|---|
| listing rule `ERROR`, trademark `HIGH` | `NOW`, "Cần sửa ngay" |
| listing rule `WARNING`, trademark `MEDIUM` | `WATCH`, "Nên xem" |
| listing rule `INFO`, trademark `LOW` | not a cause |

- The review has the level of its worst cause. With no cause it is `OK` ("Ổn") only when `completeness` is `COMPLETE`; else it is `WATCH`. A missing
  catalog is never a low level.
- A field that is not given, a field the marketplace does not have (Etsy has no bullet points) and a product that was not recognised are listed
  under `notChecked`. A listing rule about a field that was not given is left out, so that a missing price is not a cause.
- `product` is read into a product type of the ruleset ("áo thun" is `apparel`); words that name two kinds, or none, leave the classes to the listing
  (ADR-134).
- At most 5 causes, one for a mark or a rule in one place, the worst first; `omittedCauses` counts the rest. A cause has its level, field, the
  words as written (cut to 80 characters), the mark, and its owner and serial number when the data names them, one sentence why and one what to do.
  The sentences are in `reviews.properties` and `reviews_vi.properties`; no model writes them. A test keeps a made-up risky answer under 6 KB.
- The listing rules check and the trademark check are stored and counted as `/checks` and `/trademark-checks` store and count them. The printed
  text is stored nowhere: for each of its causes the review keeps the rule, the level and the versions, so that `POST /api/v1/feedback` takes it as a
  `trademark-risk` finding of the review's id.

`POST /api/v1/phrase-screenings/short` is phrase screening with the same request and counting, answering only the phrases that are not clear (the
worst first, at most 50), one sentence why, and the count of the clear ones. A phrase that was not checked in full is never counted as clear. With
screening off it answers `200` with `enabled` false and no level.

### Who called

An API key can have the right to name its caller (`key names-caller <keyId> on|off`, off by default). Only such a key may send
`X-Listing-Guard-Caller` with one e-mail address; from any other key the header is refused with `400 caller-not-allowed`, not ignored. Each caller
then has a limit of their own (30 a minute, burst 15), beside the limit of the client, which for such a key is 300 a minute (burst 60) and counted
apart from the other keys of the client (`listing-guard.rate-limit.named-key.*`). A change of the right takes effect within the key cache time (30 s).
The server cannot tell who sent the address: it trusts the holder of the key, so the right is for a server we run, not for a person.

### The log

`V120` adds `api_key.names_caller` and `listing_review` (time, client, caller, tool, marketplace, level, completeness, number of causes) with
`listing_review_cause` for the printed causes. **No text, title or matched words.** The trademark retention cleanup deletes rows older than 90 days.
The admin job's `review stats [--weeks=8]` prints, for each week, the people, the checks and the share of each level. There is no page.

## Rejected

- A new page in the web app: the request was for none.
- Counting reviews from the application log: it cannot be asked per week, and it is rotated.
- Storing the printed text as a check of its own, only to have an address for feedback: a second place that keeps a seller's words.

## Open questions

1. With plans on, a review costs one listing check and one trademark check of the month's quota, as two calls would. Proposal: keep; the key for
   staff gets the plan that fits.
2. The 90-day deletion runs with the trademark cleanup; a server that turns that cleanup off keeps the rows. Proposal: keep, as the retention of the
   stored checks works the same way.
3. The caller's address is personal data kept for 90 days, as the request asks. Proposal: keep it; tell staff that checks are counted by person,
   without their text.
4. Are 30 a minute for a person and 300 for the key right? Proposal: start there and read `review stats` after a month.
