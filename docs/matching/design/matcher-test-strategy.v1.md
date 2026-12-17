# Matcher + import test strategy (v1, 2026-12-14)
Source: DeepSeek prompt 38 reviewed. Versions checked on Maven Central 2026-12-14.

## Versions: follow the Spring Boot BOM already in the repo
- Do NOT pin JUnit / Testcontainers by hand; use what the project's Spring Boot parent manages. Check `mvn dependency:tree` first.
- For reference (Maven Central): JUnit 5.14.5 is the latest 5.x (6.x exists, 6.2.0-M1 milestone),
  Testcontainers 2.0.5 (artifact `testcontainers-postgresql`; old `postgresql` artifact ends at 1.21.4),
  JMH 1.37 (2023, still latest), ApprovalTests 32.2.0 (not 31.0.0).
- Testcontainers 2.x renamed artifacts/packages; Spring Boot 3.x BOM manages 1.x. Only move to 2.x together with a Boot upgrade.

## 1. Golden set (PR gate)
- Two layers (correction vs DeepSeek, whose per-case assertEquals makes every miss a build failure):
  a) `must-catch.jsonl` (small, curated): per-case @ParameterizedTest, must pass 100%.
  b) `golden-set.jsonl` (large, synthetic): ONE aggregate test computing per-level metrics for
     Cần sửa ngay / Nên xem / Ổn, compared with `baseline.json`.
- Gates: recall(Cần sửa ngay) drop > 2 pts -> fail; false-positive rate on Ổn-labelled rows rise > 2 pts -> fail.
- Write `target/golden-report.json` with per-case diffs for review; update baseline only in a separate reviewed commit.
- Use try-with-resources for Files.lines.

## 2. Properties (JUnit 5, PR)
- Port each property to `@RepeatedTest` with a fixed, per-property `java.util.Random` seed; preserve 1,000 normalizer
  repetitions and 300 exact/fuzzy index repetitions.
- Normalizer properties cover idempotence, repeat-collapse, whitespace removal, lowercase output, and confusable pairs;
  index properties compare exact and fuzzy lookups with independent brute-force results.
- Failure output includes the JUnit repetition number; rerunning the same repetition reproduces its input.

## 3. Integration (Testcontainers, PR)
- Image pgvector/pgvector:pg16, @ServiceConnection, Flyway migrations + data-pipeline/uspto-weekly-upsert.v1.sql on a synthetic fixture.
- Cases: insert new, update with newer status, same status_date but changed row_hash, goods class removed, re-run same file (idempotent, import_log skip), crash mid-file (rollback).
- No withReuse in CI (reuse only on dev machines via ~/.testcontainers.properties).

## 4. JMH (nightly, not PR)
- Separate module/profile; -rf json; store results as CI artifact; alert by email only if > 25% slower for 3 nights in a row (shared runners are noisy). No hard PR gate.

## 5. Approval tests (PR)
- Report JSON/CSV and Amazon template export: ApprovalTests or plain golden files; scrub timestamps/ids before compare.

## 6. Data rules
- Synthetic only, deterministic seeds, large fixtures (50k marks) generated at test time, never committed. Real notices/listings stay local.
