# ADR-149 — A read-only Copilot answers fixed questions about one listing

Proposed, 2027-01-02 (AI-CP01, extended the same day by AI-CP02, see below). Builds on ADR-037 (verified rewrite preview), ADR-065 and ADR-066 (projects), ADR-068 (listing page), ADR-146 and ADR-148
(model routes), and [the context intelligence design](../architecture/ai-context-intelligence.md).

## Why

A person reads "Cần sửa ngay" and a list of findings, and still has to work out what the label rests on, what is missing and what to do next. The stored check,
the reviewed knowledge, the context advisory and the verified rewrite preview already hold that. A chat that writes its own prose could name a registration
number, an owner or a legal conclusion that no source holds, and this product must not say any of them.

## Decision

1. **Fixed questions, no free text.** `WHY_REVIEW`, `TRADEMARK_SUMMARY`, `NEXT_ACTIONS`, `REWRITE_PREVIEW`, and `POLICY_QUESTION` with one of the seven
   knowledge topics. No text a person types reaches a model. There is no chat history and no tool loop; AI-AG01 stays a design.
2. **The server writes every sentence.** A model is asked in two places only: the context advisory of `WHY_REVIEW`, where it picks from a fixed set of
   readings for at most five marks, and the rewrite preview of ADR-037, whose proposals pass the existing checks before they are shown. A context answer with
   anything of its own is refused as a whole and the server's words are shown (`ai: FALLBACK`, with the reason).
3. **References come from stored data.** `F` a finding (serial number and TSDR address as the check stored them; no owner is ever named), `C` the catalog
   version, `P` an official policy page (https, only while policy reading is on), `K` approved knowledge by document key, revision, domain and case outcome
   (AI-CP02; AI-CP01 named the database id), never its title or text. A section or finding names only references of the same answer, and each reference says
   its kind.
4. **The label is the stored one.** It is read from the stored check and never computed here. A check older than the listing's text or pictures is `CHANGED` or
   `NOT_CHECKED` with no label. The only write is the counted run of a rewrite preview: no listing, check, finding or status changes, and nothing approves
   publication.
5. **Access is read on every request**: the view permission of the listing page, and the row must be the listing of the address or a member of its set. A
   preview needs the edit permission of that listing. After a model took its seconds the person, the membership and the row's version are read again. A
   trademark reviewer and a designer have no access: their allowed routes do not include these.
6. **Off by default, and a model only for named companies.** `listing-guard.workspace.copilot.enabled` is `false`. A model is asked only for a company in
   `listing-guard.llm.context.tenants` with a provider that allows listing text, within the AI-OPS01 budgets and the `listing-context` route. The preview also
   needs `listing-guard.llm.rewrite.enabled`; this is stricter than the preview of Quick Check, which does not ask for the company list. Without a model every
   question but the preview is still answered.
7. **Routes** `GET` and `POST /app-api/listings/{id}/copilot/{rowId}`, internal like the rest of `/app-api`. `/api/v1`, the risk levels and the three labels do
   not change. Answers follow the console language; both bundles hold every sentence.

## AI-CP02: what an answer shows

The five questions, their routes, their rights and decisions 1 to 7 stay. The changes are additive in `/app-api` and change no table, level or status.

- **Findings are structured.** Each has its severity and level, the place ("Bullet point 3"), the words the listing has there, the mark, and how it matched:
  exact, similar spelling, famous name, watchlist, context or listing rule. The words come from the listing as it is; a text read from a picture has none.
- **The trademark summary groups by mark.** One group, one reference for each registration, with the catalog the check used, and whether that catalog is old or
  another one is served now. It says the stored check holds no owner, current status or goods and services.
- **Next actions come worst first** and set apart what the editor of the listing can change from what a reviewer should look at.
- **Reviewed knowledge stands beside the explanation** for at most two topics of the explained findings, read for the tenant and project of the listing. A
  conflict asks for a reviewer.
- **A rewrite preview shows before and after**, why a change was made (only a stored finding that the check of the preview reported before and no longer
  reports after), the new words, and the stored findings that stay open. A changed row says that no stored finding was compared.
- **The page** lists what was found, then what to do, with the full evidence one click away, and marks what a model chose or wrote.

## Consequences

- The page of a listing gets a Copilot block under the findings of a row. Its code is loaded only when the flag is on; it asks nothing before it is opened.
- `WorkspaceAccess.account` now keeps the project of the shop it reads for the rest of the request, so the next permission check does not read every shop again.
  The rewrite preview stays within the 15 statements of a request.

## Not done

- No live model was called. Whether the answers help on real listings is not measured ([eval/ai](../../eval/ai/README.md), track `listing-copilot`).
- No route for the Hub and no `/api/v1` access: PR 09 is a condition of both.

## Before it is turned on for a company

A measured live run (AI-LIVE01), a held-out set labelled by a person, resource figures from the target host, approval of the data sent and its retention, and a
check of prompt injection, guessed ids and revoked membership on that installation.
