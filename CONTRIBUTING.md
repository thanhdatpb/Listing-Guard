# Contributing (internal)

Listing Guard is proprietary software ([LICENSE](LICENSE)). This repository takes changes from the Author and from people the
Author has asked to work on it. It does not take public contributions, forks or unsolicited pull requests.

- **Rights in your contribution:** by contributing a change, you assign to the owner of the repository (Thanh Dat Tran) all
  rights in that contribution, or, where the law does not allow an assignment, you grant the owner an exclusive, perpetual,
  worldwide, irrevocable license to use, change, sublicense and distribute it. Contribute only work you have the right to
  assign: no code, text or data copied from another project, an employer or a customer without permission.
- **Branches:** branch from an up-to-date `main`; use a short lowercase name such as
  `feature/<change>`, `fix/<problem>`, `docs/<topic>`, or `chore/<topic>`.
- **Commits:** use small, focused Conventional Commits, for example `fix: validate listing input`.
- **Pull requests:** open a PR against `main`, describe the change and its scope, and include relevant
  test results. Keep unrelated work separate and wait for CI to pass before requesting merge.
- **Validation:** run `mvnw -B verify` before opening or updating a PR. On Windows, use
  `mvnw.cmd -B verify`.
- **Dependencies:** a new third-party library or dataset needs its license checked first and an entry in
  [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md). Do not add a library under a copyleft license (GPL, AGPL, LGPL, EUPL, MPL
  beyond file level) without the owner's written agreement.
- **Customer data:** no real customer, brand, seller account, listing, e-mail address or secret in the repository, in tests or
  in pictures. Use synthetic data only.

Major Maven dependency upgrades are intentionally handled as dedicated migrations, not automatic
Dependabot PRs.

Do not merge your own change into `main`, force-push shared branches, or commit secrets.
