# ADR-110: Minimal sign-in at the public root

**Status:** Accepted

## Context

Staff need a direct sign-in page at the bare domain. The `/login` route must remain available as the form target and compatibility alias, while Cloudflare Access protects only the application routes. A two-column marketing panel obscures the sign-in task and makes the sign-in, recovery, refusal and paused pages feel unrelated.

## Decision

- A signed-out `GET /` renders the sign-in page with HTTP 200. A signed-in request to `/` redirects to `/app/`, or `/console/` when the app shell is off.
- `/login` remains the password form target and a sign-in alias. Sign-in redirects remember a safe `/app/**` or `/console/**` return path in the session and send the browser to `/`.
- Cloudflare Access covers only `/console/*`. `/`, `/login` and `/app/*` stay outside Access, because the sign-in page loads its assets from `/app/assets/*`: an Access application on `/app/*` redirects those requests to the Cloudflare sign-in and leaves `/` blank. `/app/*` needs no Access, since the app sends signed-out requests for `/app/**` to `/` itself. Sign-out ends at `/?logout`; when Access is enabled, the host expires `CF_Authorization` with `Path=/`, `Max-Age=0`, `Secure`, `HttpOnly` and `SameSite=Lax`.
- The sign-in and recovery pages share one frame, drawn as in `docs/design/signin-v3/login-final.png` (2026-12-22, replacing the signin-v2 look): the sign-in picture (`/brand/login/login-bg.webp`, JPEG fallback) covers the page under the theme's `--page-overlay`, the logo tile and the name sit centered above one white 440px card, and the language links sit at the bottom. React is the primary renderer and Thymeleaf remains the fallback. The paused page keeps the CSRF-protected sign-out form.
- Access and password modes render only their enabled controls: the heading "Đăng nhập", then the password form, the divider and the Access button. With Access alone the Access button is the one primary button. The card has no subtitle and no first-use note.
- A `/console/` request without an Access assertion writes a rate-limited INFO diagnostic without identity or token data.

## Consequences

The public root is now an intentional HTML entry point. Return paths remain session-scoped and validated by `SignInReturn`. The sign-in view model carries finished localized copy, not authorization decisions. Both renderer paths must be updated together when the sign-in design changes.

## Verification

Module-scoped API integration tests cover root, return paths and sign-out. Web unit and Playwright tests cover sign-in modes and responsive page states. The fallback stylesheet and locale bundles are checked by the Maven reactor.
