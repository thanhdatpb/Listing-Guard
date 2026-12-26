# ADR-140: the monthly catalog with one command, classes 9 and 27, and restores without owners

Status: proposed, 2026-12-25.

## Context

- The served trademark data ends on 2026-10-31. "Quản trị" says how old it is (ADR-126), but renewing it was a page of commands in
  [deploy-vps.md section 9](../deploy-vps.md): download, convert, import, count, pin.
- Phone cases (class 9) and doormats (class 27) were in neither filter, so a mark registered only there was never found
  ([ADR-134](ADR-134-the-classes-of-a-product-and-words-the-catalog-shows.md), open question 3).
- `deploy/oracle/restore.sh` kept the access lists of a dump, so restoring into a new server failed when the dump named a role that server does
  not have ([ADR-137](ADR-137-clearer-import-and-quality-screens.md), open question 5).
- Found while measuring: right after an import, PostgreSQL searched the whole catalog for similar marks instead of using the trigram index, so
  a listing whose answers were not yet remembered took 9 seconds at the 95th percentile (13 seconds with classes 9 and 27). A server that
  imported its catalog with the documented conversion, which writes the distinctiveness columns, is likely to have the same; not checked on one.

## Decision

### 1. `trademark-setup.sh catalog latest`

`bash scripts/vps/trademark-setup.sh catalog latest` does the whole renewal, and can be run again after a stop:

1. Asks the Hugging Face dataset `illeatmyhat/uspto-trademarks` for its newest revision. It stops when the licence on the dataset card is no
   longer the one that was read, or when the revision's data is not newer than the served catalog's ("Không có gì mới").
2. Lists the files of that revision and downloads the case and class parts, the status codes and the lineage into
   `catalogs/raw/hf-<month>-<revision>/`, resuming a file that was cut off, and checks the size and hash of each (SHA-256, or the git blob id of a
   small file).
3. Before anything is downloaded it checks that `catalogs/raw` is writable, that the disk holds the remaining download and 6 GB more, that
   2.5 GB of RAM are free, and that the running API has the preview job. It names the month and the size, and asks once.
4. Converts with `hf-convert` (its report and licence step are unchanged), imports the file as a new version, and counts the words.
5. **Preview.** The one-shot job `catalog-preview` checks at most 200 listings on sale, a sample fixed by the hash of their ids, with the served
   catalog and then with the new one, and prints totals only: how many would keep their level and how many would move from which level to
   which. Its database session is read-only, so it writes nothing. A preview that fails stops before the pin. A server without the stored
   listings or their background check has no preview and says so.
6. Asks before it pins (`--yes` answers both questions). `trademark-setup.sh catalog --back` returns to the catalog served before.

`trademark-setup.sh check` and "Quản trị" warn when the data is older than 45 days and name this command. Nothing downloads without a person
running it: there is no timer.

### 2. Classes 9 and 27

The import filter of the script, of `scripts/measure-trademark.sh` and of the conversion (a new immutable `hf-convert-filters-2026-12`) add
classes 9 and 27.

Measured with the October 2026 dataset, converted as documented (with the distinctiveness columns), on the same machine for each row:

| Classes | Marks imported | Database size | p95 a listing right after the import | p95 with the fix of section 3 |
| --- | ---: | ---: | ---: | ---: |
| before (14, 16, 18, 20, 21, 24, 25, 28) | 1,040,779 | 568 MB | 9.1 s | 0.54 s |
| with 27 | 1,053,318 (+1.2%) | 575 MB (+1.1%) | 9.1 s | not measured |
| with 9 and 27 | 1,447,014 (+39.0%) | 780 MB (+37.2%) | 12.6 s | 0.51 s |

The database grows by less than 40%, so both classes join. The converted file grows more (from 352 MB to 505 MB). The p95 is over 100 listings
of the open sets, each with a scanner that remembers nothing, the database having read the same pages once before.

### 3. The similar search never scans the catalog

`PostgresTrademarkCatalog` sets `enable_seqscan = off` for the one transaction of the similar search, beside the threshold and the plan setting of
ADR-068. The answer is the same; only the plan changes. The measurement's copy of the query does the same.

Added after the merge: `jit` is off for the same transaction. Where there is no index to use, as in the synthetic catalog of the evaluation test,
the penalty of `enable_seqscan = off` makes the plan look so dear that PostgreSQL compiled every query (466 ms, then 48 ms, against 0.03 ms with
`jit` off), and the build on `main` went over its 35 minutes.

### 4. Restores leave owners and grants to the new server

`restore.sh` restores with `--no-owner --no-acl`, as `restore-drill.sh` already did; `scripts/vps/restore-test.sh` proves it with a dump that
grants a table to a role the new server lacks. A server that uses its own read role (`lg_eval`) grants it again after a restore. The rollback of
`lg-update.sh` restores into the same server and keeps the grants as before.

## Consequences

- No migration and no change to `/api/v1`.
- A renewal asks for disk space and time once a month; each imported version stays in the database (about 800 MB each with both classes).
  An estimate for a server: 780 MB to download, 500 MB converted, and 10 to 30 minutes in all, depending on the download speed (the first
  run also builds the `hf-convert` image).
- A mark registered only in class 9 or 27 is now found, after the next renewal. A catalog imported before keeps its classes.

## Open questions

1. `--yes` also pins. Proposal: keep; a person types the command, and `catalog --back` returns.
2. On a server that follows the newest activation (`TRADEMARK_FOLLOW_ACTIVATION=true`), `catalog latest` pins the new version, and
   `catalog --back` follows again. Proposal: keep: nothing is served before a yes.
3. Old folders in `catalogs/raw` and old versions in the database are not removed, and there is no command to remove a version imported by hand.
   Proposal: a later `catalog prune` that keeps the served version and the one before it.
4. `--no-owner --no-acl` drops grants that a server's owner gave to roles of their own. Proposal: keep; the runbook says which grant to give again.
5. The filters of the ODP path (`uspto-convert-filters-2026-12`, not used yet: no ODP key) have class 9 but not 27. Proposal: add 27 before its
   first use.
6. The preview is a sample. The level of every listing is known only after the background check that the new catalog starts. Proposal: keep.
