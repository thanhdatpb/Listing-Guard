# ADR-103: sign-in by e-mail and password

Status: accepted, 2026-12-19.

## Context

The maintainer asked to remove the magic link and to make the sign-in page as the approved design: e-mail, password, "Forgot password?",
and the Google button. Until now the application's own sign-in was a one-time link sent by e-mail (UX-7).

## Decision

- `account.password_hash` (V100) holds a BCrypt hash, or nothing until the person sets a password.
- `POST /login` signs in by e-mail and password. A wrong password, an unknown address and an account without a password give the same
  answer and do the same hash work.
- The one-time link stays for one purpose: it sets a password (`/login/forgot`, then `/login/verify`). It is also how a new person gets
  the first password, and it still creates the account and its client for an unknown address, as the link sign-in did.
- A password has at least 10 characters and at most 72 bytes (what BCrypt reads).
- Failed sign-ins are limited per address and per remote IP with the limits and table of the link requests, under separate keys.
- The auth mode keeps the names `MAGIC_LINK` and `BOTH`, so that no deployment setting changes. SMTP is still required for them.

## Consequences

- Every existing account has to set a password once. A deployment without working mail cannot do that.
- A new password ends the unused links of the address. It does not end sessions that are already open; there is no session registry.
  This is an open item.
