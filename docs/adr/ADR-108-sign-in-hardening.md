# ADR-108: sign-in hardening

Status: proposed, 2026-12-21. Changes two decisions of [ADR-103](ADR-103-password-sign-in.md): the link no longer creates an account, and a new
password now ends the other sessions.

## Context

Sign-in by e-mail and password (ADR-103) can run next to the Google button that goes through Cloudflare Access (`BOTH`). Running it that way
showed four problems.

1. `POST /login/forgot` issued a link to any address, and using the link created an account and a client of its own with the role ADMIN. Anybody
   who could read a mailbox could make an account in a system that otherwise adds people on purpose.
2. A new password left every session that was already open signed in. ADR-103 recorded that as an open item.
3. Opening `/app` or `/console` before signing in sent the browser to `/login?access=denied`, which answered 403 and said that Cloudflare Access
   "did not say who you are", although nothing had gone wrong. The Google button pointed at the remembered `/app` page, which an Access
   application that covers only `/console/*` does not intercept, so the button led back to the same page.
4. The pages before sign-in named the products, settings and roles behind the system: Cloudflare Access, the console, projects, a lead or an
   administrator, the version of the server, the name of the workspace, and the environment variables that turn the screens on.

## Decision

**No self sign-up through the password path.**

- `POST /login/forgot` issues and e-mails a link only when an account with that address exists. The answer comes from the rate limits alone, so a
  known and an unknown address get the same page. The mail is sent after the answer is chosen (`listing-guard.console.mail-async`, on by default),
  so the two take about the same time and a mail server that is slow or down shows nowhere. The limits count both cases alike.
- `MagicLinkService.setPassword` never creates an account or a client. A link for an address without an account is refused, and `isValid` says so
  too. `MagicLinkService` no longer depends on the client repository.
- The text of the page no longer says that the address "was added". It says that a link arrives if the address has an account.
- The Google sign-in with `access-auto-create` is unchanged. It is the only way an account appears by itself, and only while the operator turns it
  on. Accounts also come from the account import.

**A new password ends the other sessions.**

- `account.session_epoch` (V106, integer, default 0) goes up by one each time the password is set. A session keeps the epoch it signed in with, in
  its `ConsoleUser`; a session from before the field reads as 0.
- `SessionEpochFilter` compares it with the epoch of the account on each request, using the account lookup that the request makes anyway for the
  role (ADR-031), so a page sends no extra statement. When they differ, the session is ended and the request goes on as one with no session: a page
  is sent to `/login` and `/app-api` answers 401, with no error text. With Access on, a person who has a Google session is signed in again at once.
  The session that set the password has the new epoch and stays.

**No false error on the first arrival, and no loop.**

- With no `Cf-Access-Jwt-Assertion` the filter sends the browser to `/login` and the page is the plain card (200, no error). The error "could not
  sign you in" (403) shows only when an assertion was present and could not be verified, once. A verified identity that the console refuses still
  gets the page that names it.
- The Google button always points at `/console/`. The page the person asked for stays in the session (as before), and after Access answers at
  `/console/` the filter sends them to it. A page that is under `/console` is left to the console.

**Neutral wording before sign-in.**

- No page before sign-in (`login`, `forgot`, `login-sent`, `verify`, `no-access`, `app-off`, and the same pages drawn by `/app`) and none of the
  messages they use contains: Cloudflare, Access as a product name, console, project, workspace, Lead, administrator, version, or the name of a
  setting. The footer line with the workspace name and the version of the server is gone; the app-off page no longer lists settings and says
  only that the system is paused. `SignInWordingTest` reads both message bundles and the templates and fails on a banned word.
- `login.project.*` (the choice of a project after sign-in) is outside the rule.

## Consequences

- A person who has no account cannot get one by asking for a link. A new staff member needs an account first (Google sign-in with auto-create, or
  `admin account import`), then "Forgot password?" gives the first password. [deploy-vps.md](../deploy-vps.md#6a-bật-đăng-nhập-email--mật-khẩu-both)
  says how.
- Setting a password signs the same person out of their other browsers, Google sessions included (they sign in again without a prompt).
- Mail is sent on a background thread. A failure is logged without the address and the link, and it is not shown to the person; they ask again.
  The tests turn it off in `application-test.yml`.
- Migration V106 is additive. Rolling back the code leaves the column in place, unused.
- An older deployment whose Access application covers `/app/*` as well kept working when this ADR was written. Since [ADR-110](ADR-110-minimal-sign-in-and-public-root.md)
  it does not: the sign-in page at `/` loads its assets from `/app/assets/*`, so such an application leaves `/` blank. Keep Access on `/console/*` only.

## Not changed

Rate limits, the 15-minute lifetime of a link, the password rules, the API under `/api/v1`, and who may sign in with Google.
