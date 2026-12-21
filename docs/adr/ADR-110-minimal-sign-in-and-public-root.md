# ADR-110: Minimal sign-in at the public root

**Status:** Accepted

## Context

Staff need a direct sign-in page at the bare domain. The `/login` route must remain available as the form target and compatibility alias, while Cloudflare Access protects only the application routes. A two-column marketing panel obscures the sign-in task and makes the sign-in, recovery, refusal and paused pages feel unrelated.

## Decision

- A signed-out `GET /` renders the sign-in page with HTTP 200. A signed-in request to `/` redirects to `/app/`, or `/console/` when the app shell is off.
- `/login` remains the password form target and a sign-in alias. Sign-in redirects remember a safe `/app/**` or `/console/**` return path in the session and send the browser to `/`.
- Cloudflare Access applications cover `/console/*` and `/app/*`. `/` and `/login` stay outside Access. Sign-out ends at `/?logout`; when Access is enabled, the host expires `CF_Authorization` with `Path=/`, `Max-Age=0`, `Secure`, `HttpOnly` and `SameSite=Lax`.
- The sign-in and recovery pages use one centered 400px column, a top-left brand lockup and the shared surface token, which follows the system theme. React is the primary renderer and Thymeleaf remains the fallback. The paused page keeps the CSRF-protected sign-out form.
- Access and password modes render only their enabled controls. The first-use note appears only when Access auto-create is enabled.
- A `/console/` request without an Access assertion writes a rate-limited INFO diagnostic without identity or token data.

## Consequences

The public root is now an intentional HTML entry point. Return paths remain session-scoped and validated by `SignInReturn`. The sign-in view model carries finished localized copy, not authorization decisions. Both renderer paths must be updated together when the sign-in design changes.

## Verification

Module-scoped API integration tests cover root, return paths and sign-out. Web unit and Playwright tests cover sign-in modes and responsive page states. The fallback stylesheet and locale bundles are checked by the Maven reactor.
