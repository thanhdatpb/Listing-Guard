# Google Sheets add-on (SHEET-1)

Check listings inside the Google Sheet the seller already uses. The seller's
guide (in Vietnamese) is [`docs/google-sheets-addon.md`](../../docs/google-sheets-addon.md);
the API contract is [ADR-089](../../docs/adr/ADR-089-sheet-checks-api-and-google-sheets-add-on.md).

## Files

| File | What it is |
| --- | --- |
| `appsscript.json` | Apps Script project manifest: minimal scopes (`spreadsheets.currentonly`, `script.external_request`, `script.container.ui`), V8 runtime. |
| `Code.gs` | The add-on itself: menu, settings sidebar calls, API calls, writing the three result columns, notes, Developer Metadata, resume after the 6-minute limit. |
| `pure.gs` | Pure logic only (column guessing, batching, result cells, notes, Vietnamese error sentences). No Apps Script service, so it runs under `node --test`. |
| `Sidebar.html` | The settings sidebar: API address + key, marketplace, scope, test connection, column mapping. |
| `test/pure.test.js` | Tests of `pure.gs`. |

This is not a Maven module: nothing here is built by `./mvnw`.

## Install (for a test Sheet)

1. In the Sheet: Extensions → Apps Script.
2. Paste the contents of `appsscript.json`, `Code.gs`, `pure.gs` and `Sidebar.html` (create one file per name; `Sidebar.html` is an HTML file).
3. Reload the Sheet, open Listing Guard → Cài đặt, enter the API address and key, and press "Thử kết nối".

Or with [`clasp`](https://github.com/google/clasp): `clasp push` from this directory.

## Tests

```bash
node --test integrations/google-sheets/test/pure.test.js
```

CI runs the same command (see `.github/workflows/ci.yml`). The add-on code
itself (Code.gs, Sidebar.html) cannot run outside Apps Script; it is only
syntax-checked there by the editor.
