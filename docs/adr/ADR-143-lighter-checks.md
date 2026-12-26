# ADR-143 — Keep the evidence shown on listing pages and shorten superseded check retention

Proposed, 2026-12-26.

## Decision

V119 adds nullable metadata. No existing check is rewritten. With a ruleset specifying information examples, use separate
cache identities for app checks and public checks. Listing scope includes the listing, profile version and referenced marks.
Keep HIGH and MEDIUM before applying the existing page policy. For catalog information keep ten distinct examples plus
evidence still needed by alerts and dashboard risks. Never count a weak calibrated match away. Store the omitted counts
by rule in JSONB on the check. Rebuild the same total on cache hits. Workspace feedback still refers to the positions
of saved workspace findings. Public checks, comparisons and API batch jobs retain full results.

Only a successful write of a workspace audit moves its pointer. Within the existing lock and batch limit, an app check
at least seven days old can go if the current audit points to a later complete check for that client and listing.
Exclude checks with review cases or finding verdicts, and listings with workspace verdicts, dashboard risks or alerts.
The normal expiry still applies. Checks without a listing pointer, including imports, use normal expiry.

On the listing page, show the mark, kind and fields together, with an action, source and date. Expand details for the
explanation and source link. Give one disclaimer per panel. The Trademark header reads the runtime catalog ID.
When no listing is live and there are no immediate alerts, link to the drafts in the reader's scope. An OWNER can see
why the screen is off. Other roles lose the link. The endpoint checks the same setting and project alerts.

## Storage measurement

Run CheckStorageMeasureTest with -Dmeasure.checks=true on Testcontainers. Two isolated schemas copy the tables and indexes.
Each of 5,000 synthetic results has one high, one medium and 46 ordinary catalog matches. Times cover writing the pass,
including transactions, without scanning or OCR. Size includes both tables and their indexes. pg_dump -Fc runs inside
the PostgreSQL container. Synthetic evidence is shorter than some catalog evidence and has no pictures.

| Mode | Finding rows | Bytes including indexes | KiB/check | Write seconds | Dump bytes | Dump seconds |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Full | 240,000 | 128,237,568 | 25.05 | 245.47 | 1,871,975 | 0.70 |
| App | 60,000 | 33,112,064 | 6.47 | 13.08 | 651,948 | 0.26 |

One pass each, full first. Treat times as observations only. Warm caches, Docker I/O and other work on the host
are uncontrolled. The repeated synthetic marks compress well. Do not extrapolate the dump ratio to live data.

## Operation and rollback

Apply the three branches in order. Recreate the API after deploying. Check scripts/vps/trademark-setup.sh check.
To restore the old behavior use the prior API image and leave the additive columns in place. Restore 12k separately
through LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET. A rollback cannot recover expired rows.

## Open questions

Retain all marks still referenced even when this takes the page beyond ten examples. Protect an entire listing when a
workspace reference cannot identify the check. Revisit this conservative scope only with a direct reference.
Check actual aggregate disk usage after a complete production pass before using the synthetic result for capacity planning.
