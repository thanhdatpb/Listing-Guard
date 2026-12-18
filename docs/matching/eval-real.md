# Evaluating the matchers against the real trademark catalog

`RealCatalogEval` runs the three golden sets and the must-catch list through the old `TrademarkScanner`,
Step5, H1, H2, and H3 side by side in one read-only pass over one PostgreSQL catalog version.
It writes a single Markdown summary with recall, false positives, accuracy, and must-catch counts.

The report includes a machine-readable JSON block in mode `REAL_CATALOG_AGGREGATE` with dataset fingerprints,
catalog and snapshot identities, and aggregate confusion matrices, metrics, and must-catch counts.
The legacy scanner’s UNKNOWN outcomes have a separate prediction column. The synthetic release gate
requires its own run. Changed-decision details contain only synthetic IDs, levels, mode, and reason code;
the report excludes listing text, marks, serials, owners, and catalog rows. H3 uses a HIGH old finding's
matched mark with the packaged entity kind, or the old sports rule. Uncategorized real-catalog marks
cannot trigger its strict floor. **Keep the report outside the checkout and never commit it.**

## 1. Build the bundle

On any machine with JDK 21 and this checkout:

```bash
./mvnw -B -pl trademark-scanner -Peval-real package -DskipTests
tar -C trademark-scanner/target -czf /tmp/eval-real.tgz eval-real
scp /tmp/eval-real.tgz <user>@<vps>:/tmp/
```

`target/eval-real/` contains the tool, the golden sets and every jar it needs.

## 2. Create a read-only database user (once)

On the VPS, in the directory of the compose file. Choose your own password.

```bash
docker compose exec postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
```

```sql
CREATE ROLE lg_eval LOGIN PASSWORD '<password>';
GRANT USAGE ON SCHEMA public TO lg_eval;
GRANT SELECT ON trademark_catalog_version, trademark_entry TO lg_eval;
ALTER ROLE lg_eval SET default_transaction_read_only = on;
```

The tool refuses to start when its user can write to `trademark_entry`, so it cannot be run as the
application user by mistake.

## 3. Run it in the api container

The api container already has a JRE 21 and reaches `postgres` on the compose network.

```bash
work=$(mktemp -d)
tar -C "$work" -xzf /tmp/eval-real.tgz
docker compose cp "$work/eval-real" api:/tmp/eval-real

read -rs LG_EVAL_DB_PASSWORD && export LG_EVAL_DB_PASSWORD   # type the lg_eval password

docker compose exec \
  -e LG_EVAL_DB_URL=jdbc:postgresql://postgres:5432/listingguard \
  -e LG_EVAL_DB_USER=lg_eval \
  -e LG_EVAL_DB_PASSWORD \
  api java -Xmx4g -Dmatching.hybrid.mode=off -cp '/tmp/eval-real/*' \
  com.thanhdatpb.listingguard.trademark.evalreal.RealCatalogEval /tmp/eval-real-report.md

docker compose cp api:/tmp/eval-real-report.md "$HOME/eval-real-report.md"
cat "$HOME/eval-real-report.md"
```

Replace `listingguard` in the URL if `POSTGRES_DB` is set to something else.

## 4. Clean up

```bash
docker compose exec --user root api rm -rf /tmp/eval-real /tmp/eval-real-report.md
rm -rf "$work" /tmp/eval-real.tgz
unset LG_EVAL_DB_PASSWORD
```

## Settings

| Variable | Required | Meaning |
|---|---|---|
| `LG_EVAL_DB_URL` | yes | JDBC URL of the database. |
| `LG_EVAL_DB_USER` | yes | A role with `SELECT` only. |
| `LG_EVAL_DB_PASSWORD` | yes | Its password. |
| `LG_EVAL_CATALOG_VERSION` | no | `trademark_catalog_version.version` to evaluate. Default: the newest version whose name does not start with `demo`. If production serves another version, name it here. |
| `LG_EVAL_RULESET` | no | Classpath ruleset of the old scanner. Default: `rulesets/trademark-risk-2026-11b.yaml`. Set it to the value of `LISTING_GUARD_TRADEMARK_RULESET` if production overrides that. |

## What to expect

- The commands for the compose deployment have not been run on the VPS. The packaged bundle was run
  locally, in a JRE 21 container, against PostgreSQL 16 with synthetic rows and a read-only role.
- The new scorer's index and records are built in the JVM heap, and heap use grows with the number of
  catalog entries. `-Xmx4g` is a starting value that has not been measured on a full catalog. Check the
  free memory of the VPS first: the api process keeps running next to the evaluation.
- The old scanner queries PostgreSQL with `pg_trgm`, as production does, so the run also puts read load
  on the database. Prefer a quiet hour. The run time on a full catalog has not been measured.
- The catalog stores no owner, serial or goods text. The new scorer therefore runs without them
  (no goods-text relatedness, no known-enforcer signal) and maps `EXPIRED` and `CANCELLED` to DEAD.
- Famous entities come from the packaged Wikidata snapshot. There is no lyric data.

## Tests

`RealCatalogEvalTest` runs the tool against PostgreSQL 16 in Testcontainers with invented catalog rows
(needs Docker). It asserts that the report has all four option summaries and none of the listing or catalog text, that the catalog is
unchanged, and that a writable user, an unknown version and an empty version are refused.
