# ADR-107 Review of the printed design and human confirmation

## Context

On print-on-demand products a trademark may appear only on the printed design. ADR-105 keeps the typed text on the design and ADR-104 reads the text on pictures, but a reviewer could not see the design when reviewing, a change that touched only the design showed an empty review difference, and there was no way to say "the design has no text" or "a person looked at this design".

## Decision

Design verification is a state of its own, separate from the three trademark risk levels, which do not change.

- **Text state** of a listing: entered, stated to have no text, or not provided. Entered text is the existing `design_text`. The statement is kept in `workspace_design_declaration` and holds only while no text is typed and the pictures are the same ones.
- **Confirmation** by a person is kept in the append-only `workspace_design_review` with the text, the statement, the pictures, the person and the time. It is of an *identity*: the hash of the text, the statement and the live pictures (id and content hash). Any change to these makes it stale. Reading a picture again does not change the identity.
- **State** of the confirmation: not reviewed, confirmed, or changed since confirmed. Taking a confirmation back adds a row; nothing is deleted.
- **Who.** Who may edit the listing may state that there is no text. Who reviews in the project may confirm and take a confirmation back. A project that does not allow self-approval (`review.self-approve`) does not let a person confirm a design that they own, declared or uploaded a picture of.
- **Policy.** Project setting `design.review`: `OFF` (default) or `REQUIRE_CONFIRMATION`. It is applied in `ListingStatusService.Verdict`, the one gate for mark ready, send to review, approval, export and posting. The blocks are design text missing, design not confirmed and design changed; an override does not open them. A listing with text or a statement may be sent to review before it is confirmed, because the reviewer is who confirms. A family is confirmed row by row. Takedown and removal output stays allowed, as under ADR-106.
- **Screens.** "Chữ in trên thiết kế" on the listing and on the review of a set: current text, approved text and the line difference, pictures with what was read from them, what changed since the approval and since the last confirmation, what evidence is missing, and the history. Pictures are served by the existing listing image endpoint with the same rights; no storage path is shown. Text on the design is never part of an export.
- **API.** Internal `/app-api/listings/{id}/design` and three actions under it. `/api/v1` is unchanged. Migration V104 is additive.

## Limits

- Text reading finds text only. It does not recognise logos, characters or copyrighted artwork, and finding no text does not mean a design is safe.
- The approval hash of the content (ADR-072) does not include the pictures. Replacing a picture after approval does not change the status; the confirmation goes stale and, under the policy, the export gate holds the listing until a reviewer confirms again.
- The approved text is found in the kept history. When that version has been pruned (`history-keep`), the screen says it is no longer kept.

## Rollout and rollback

Nothing changes for a project until it opts in. Setting `design.review` back to `OFF` restores the earlier gate and keeps the statements and the confirmation history. The [reviewer checklist](../operations/trademark-reviewer/design-review.md) describes the daily work.
