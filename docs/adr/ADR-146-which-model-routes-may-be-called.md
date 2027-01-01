# ADR-146 — Which model routes may be called

Proposed, 2027-01-01. Amends ADR-036 (free-tier providers and the judge), ADR-011 (the policy analyzer) and the AI-OPS01 runtime (V128).

## Why

The shared client called any provider that had a key. Whether a request cost money, whether the price was still what it was when the route
was set up, and whether a vendor's hosted API may serve production at all were facts outside the program. Two more vendors are wanted:
OpenRouter, which can route one request to several upstream providers and to paid models, and NVIDIA, whose hosted API is meant for
development. Routes of one vendor account spend one quota, which the program counted per route.

## Decision

### What is declared decides

A route is one provider entry. `LlmRoutePolicy` decides from what the entry declares, never from what a model says about itself: `enabled`,
`pricing` (`free-endpoint`, `free-allocation`, `free-trial`, `unverified`, `paid`), `verified-on`, `deployment` (`production` or
`development-only`), the vendor (by the host of `base-url`), the model id, and for a route that is used, limits and capabilities.

`listing-guard.llm.free-only` is **true** by default. Then:

- a route needs a free price and a `verified-on` date no older than `free-only-max-age-days` (180), checked at start-up and again on
  every UTC day of use;
- a loopback address is a model on this machine and needs no price;
- an OpenRouter model id ends in `:free`;
- a route that fails is never built. If that leaves none, the application starts and the AI features are unavailable.

An OpenRouter or NVIDIA model id that is an alias or a router (`openrouter/auto`, `openrouter/free`, `~…`, `…latest`) is refused with or
without free-only. A development-only route (NVIDIA by default) needs the `dev` profile and no `prod` profile.

The program cannot see the billing state of a vendor account. A declared free allocation is free only while the account cannot be charged;
the operator keeps that true at the vendor, or declares the route `paid`.

### What a request says

For OpenRouter: `provider.allow_fallbacks=false`, `require_parameters=true`, `data_collection=deny`, `zdr` (default on), under free-only
`max_price` of zero for prompt, completion, request and image; the web plugin off; reasoning off. For NVIDIA: reasoning off. Other
vendors get the same body as before. An answer of OpenRouter or NVIDIA that names another model is refused (the route waits 10 minutes);
an OpenRouter free model may answer by its dated name. A reported cost above zero under free-only stops the account for 24 hours.

### One account, one quota

Routes of one account share the smallest request and token limits among them, one minute window and one day counter, and wait together
after a refusal of the account (401, 402, 403 for 10 minutes; 429 for its `Retry-After`, at most a day, else 60 seconds). The account is
`account-group`, else the host of `base-url`.

### Token budgets

Beside the request limits, the managed runtime can count reserved tokens per day for the host, a purpose, a tenant, a provider and an
account: the estimated input (UTF-8 bytes / 4) plus the output ceiling, corrected when the vendor reports usage. An attempt without
reported usage keeps its reservation. Reasoning tokens reported over the output count are added. Migration V130 adds the columns.

### The policy analyzer

Its own route follows the same rule: under free-only an address that is not loopback needs `listing-guard.analyzer.llm.pricing` and
`verified-on`. Without them policy checks are unavailable and spend no quota.

## Consequences

- **Behaviour change:** a deployment that points the policy analyzer at a remote address must declare its price and date, or policy checks
  turn off.
- The shipped Groq, Cloudflare and Gemini routes are declared a free allocation verified on 2026-11-16. Without a newer
  `LISTING_GUARD_LLM_<PROVIDER>_VERIFIED_ON` they stop being called after 2027-05-15.
- 401, 402 and 403 now pause a route and its account for 10 minutes instead of being tried again at once.
- Embeddings (`listing-guard.embedding.provider=api`) are not a model route of this policy; free-only does not cover them.
- A token limit holds only on calls the managed runtime reserves.
- Accounts are counted per deployment. Another application that uses the same vendor key is not seen.

## Rejected

- Asking a vendor or a model for its price at run time: a network call on the request path, and a model's claim is not evidence.
- `openrouter/free` or a fallback list as a default: the model that answers would not be the one evaluated.
- Removing `:free` from an OpenRouter id when the free variant is busy: it is a paid route.
- Rotating keys or accounts when a quota is used up.
