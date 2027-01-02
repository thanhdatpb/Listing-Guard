# ADR-149 — A read-only Copilot answers fixed questions about one listing

Proposed, 2027-01-02 (AI-CP01). Builds on ADR-037 (verified rewrite preview), ADR-065 and ADR-066 (projects), ADR-068 (listing page), ADR-146 and ADR-148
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
   version, `P` an official policy page (https, only while policy reading is on), `K` approved knowledge by document number and version, never its title or
   text. A section names only references of the same answer.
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
