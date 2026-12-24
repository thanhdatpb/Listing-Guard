# ADR-116: one script sets the trademark check up on the server, and a job measures it on real designs

Status: proposed, 2026-12-22.

## Context

- The trademark check of ADR-079, 082, 105, 111, 112, 114 and 115 is off by default. Turning it on took about twenty commands of `docs/deploy-vps.md`
  section 9, with a hand-written manifest entry, two SHA-256 values to compare by eye and edits of `.env`. The person who runs the server pastes one line at a time.
- `lg-update.sh` did not know the AI sidecar. Its image is not published, so after an update the old sidecar kept running beside the new API, and the
  API refuses the answers of a sidecar with another object list.
- Every number about designs comes from synthetic pictures. Real designs may not leave the server and may not be committed.

## Decision

### 1. `scripts/vps/trademark-setup.sh`

Commands `status`, `words`, `catalog`, `noise on|off`, `pictures on|off`, `takedowns on|off`, `logos on|off`, `preview on|off`, `designs on|off`, `check`. A step that is done is
skipped, so each line can be pasted again.

- **`.env`.** The script says which variables it will set, asks (`--yes` skips the question; without a terminal and without `--yes` it stops), copies `.env` to
  `~/.lg-trademark`, changes only those lines, recreates the API and waits for `/health`. When that fails it puts the copy back byte for byte and
  recreates the API again. It prints names of variables and "bật" or "tắt", never a value. It shares the lock of `lg-update.sh`, because both write `.env`.
- **`words`.** The archive must have the SHA-256 that `scripts/build-common-words.py` pins; the load command compares the list with the ruleset.
- **`catalog`.** The manifest stays outside the repository, so the checkout stays clean. The source facts come from the options or from the report `hf-convert`
  writes beside its output, never from a guess: without a source, a licence and a date there is no import. An entry whose import fails is taken out.
  `--pin` serves the new version and remembers the one before; `--back` returns to it. No version is deleted.
- **`pictures on`** refuses under 12 GB of RAM (12,000,000,000 bytes of `MemTotal`, so that a "12 GB" server passes). It starts the sidecar first and
  switches the API only when the sidecar is healthy.
- **`takedowns on`** ([ADR-119](ADR-119-designs-that-were-taken-down.md), added 2026-12-23) refuses while the asset store is off. **`logos on`**
  ([ADR-118](ADR-118-gallery-of-logos.md)) refuses while the asset store, the object search or the sidecar is off, and warns when the gallery is empty.
  **`pictures off`** turned both off in the same change of `.env`. Since [ADR-128](ADR-128-the-design-check-on-a-server-that-reads-no-pictures.md) it turns off only
  what needs the sidecar: the text of pictures, the objects, the logos and the sidecar. `pictures on` does not turn the logos on again.
- **`designs on`** ([ADR-128](ADR-128-the-design-check-on-a-server-that-reads-no-pictures.md), added 2026-12-24) turns on the design check and the asset store, without
  the sidecar and without the rule of 12 GB. `check` reports the design check.
- **`preview on`** ([ADR-121](ADR-121-listing-preview.md), added 2026-12-23) turns on the tab "Xem trước" and the asset store, without the sidecar and so without the
  rule of 12 GB. It refuses while the page of a listing is not served and names the lines of `.env` that are missing. The asset store is shared: `preview off`
  and `designs off` leave it on while another part uses it and say which. The one that goes last turns it off.
- The jobs of `trademark-import` may not end by themselves. The script reads the result line and stops only the container it named itself.

### 2. `lg-update.sh` and the sidecar

When `.env` points at `http://ai-sidecar`, the sidecar is built at the same commit and started after `/health` and the smoke check passed. If it fails, the
update stays: the script reports it and pictures wait until the sidecar runs. A failed API goes back as before and the sidecar is not touched.

### 3. `measure-designs.sh` and the job `design-measure`

The one-shot profile `design-measure` takes each JPEG or PNG of a folder through the text reading, the text check and the object search of "Kiểm thiết kế" and
prints totals: pictures per level, findings per rule, time per picture and, with labels, missed and false flags. It has the rulesets, the catalog and the
sidecar settings of the API. It writes no row and no file, the folder is mounted read-only, and the script prints only the lines between the two markers of
the job. A file name, a text, a mark or the name of an object is never printed; an error is counted by its kind.

It belongs to no client, so no watchlist, allowlist or rule profile applies. The numbers are those of the check without them.

## Consequences

- The report of the job is totals of private designs. It is not committed.
- `docs/deploy-vps.md` section 9 is these commands. The long form stays in `docs/trademark-catalog.md` and `docs/trademark-noise-reduction.md`.
- Building the sidecar on the server takes time and disk at each update (the image is about 4.7 GB).

## Open questions

1. `pictures on` also turns `LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS` on. Recommended: keep it, and compare one run of `measure-designs.sh` with it off.
2. An update that finds a broken sidecar ends with exit code 0. Recommended: keep it; `trademark-setup.sh check` returns 1 in that case and can run from cron.
3. The copies of `.env` in `~/.lg-trademark` hold secrets (mode 600, folder 700) and are not deleted. Recommended: delete old ones by hand after a month.
4. The labels file has three levels per picture. Whether a team also wants labels per mark is open; that would need texts in the file.

## Not verified

The scripts ran against stand-ins for `docker` and `curl` in a Linux container and never on a server. The download from SourceForge, a sidecar build on
the server and a run on real designs have not been done.
