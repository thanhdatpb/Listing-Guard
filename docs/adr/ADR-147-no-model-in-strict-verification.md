# ADR-147 — No model has a say in a strict check

Proposed, 2027-01-01. Amends ADR-036 (the context judge) and the rewrite checks of ADR-037.

## Why

An audit of the optional context judge (AI-QA03) found three places where a model's answer reached further than intended.

- A project with `trademark.verification = REQUIRE_COMPLETE_CATALOG` still asked the judge, when the judge was on. The audit of saved
  listings records HIGH and MEDIUM trademark findings, not LOW ones, so a MEDIUM near-match the judge lowered to LOW left the listing's
  findings altogether. A provider that was down made the same strict check incomplete.
- The judge's reason is free text that a reviewer reads. A model could put a claim about a register or about the law in it.
- A rewrite proposal could add a word about rights or law ("trademarked", "legal", "patented") that the listing does not state.

## Decision

1. **Strict verification asks no judge.** The audit of a saved listing passes "no judge" to the trademark check when the project's
   verification is `REQUIRE_COMPLETE_CATALOG`. The check's analysis fingerprint then holds no judge component: it is the fingerprint of a
   server with the judge off. Nothing else about a strict check changes. A project with `LEGACY` keeps ADR-036.
2. **A reason that claims what only a register or a lawyer knows lowers nothing.** An answer whose reason speaks of registration, a serial
   number or another long number, a register or office, a goods class, legality, infringement, clearance or safety to sell, in Vietnamese or
   English, counts as `unsure`.
3. **A rewrite may not add a word about rights or law** that the listing does not state: `trademark`, `trademarked`, `copyright`,
   `copyrighted`, `patent`, `patented`, `registered`, `legal`, `legally`, `lawful`, `infringement`, `infringing`.

The judge stays off by default, and nothing here turns it on.

## Consequences

- With the judge on, a strict project shows the MEDIUM findings a model used to lower. The first audit after the update computes a new
  fingerprint for those listings.
- A judge reason that only mentions "Nice class" or "registered" is now `unsure`, even when it is harmless. The finding stays as the rules
  made it.
- A proposal with one of the added words is not shown; the seller can still type it.
- Not covered: a legacy project still asks the judge, and its audit still records no LOW finding. Turning the judge on there remains the
  owner's decision (`docs/llm.md`).

## Rollback

Revert the change. No migration and no stored data depend on it. The analysis version returns to its former value with the code.
