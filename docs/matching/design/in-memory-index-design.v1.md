# In-memory mark index, JVM design (v1, 2026-12-14)
Source: DeepSeek prompt 36, reviewed. All memory numbers are ESTIMATES until measured with JOL/NMT on real data.

## Versions (checked on Maven Central 2026-12-14)
- fastutil 8.5.19 (2026-07-22, Apache-2.0): allowed for build-time helpers.
- Eclipse Collections 13.0.0 (2025-06-23), JOL 0.17 (2023-02, still latest), Agrona 2.7.2 (not 2.7.1; not needed).
- Not used: Koloboke (dead), Chronicle Map (LGPL/commercial), MapDB, off-heap.

## Structure (no HashMap<String, List<Integer>>)
1. Key arena: one byte[] of ASCII keys + int[] offsets (length = next offset). Key id = int.
2. Open-addressing int map: slot -> keyId, hashing the arena bytes (FNV-1a or xxHash), load 0.7.
3. Postings in CSR form (correction vs DeepSeek): two passes at build: count per key -> prefix-sum int[] start -> fill int[] ids.
   DeepSeek's `nextPosting[recordId]` linked list is WRONG: one record sits in several lists (word windows, deletes) and would overwrite its own link.
4. Per-record metadata as parallel arrays: byte status, long classMask (45 classes -> long), int dates (epoch day), int ownerId (owner dictionary).
- ESTIMATE main index ~150-250 MB for 4M records incl. windows; measure.

## Fuzzy (symmetric delete), correction
- Index deletes of TOKENS (distinct words, est. 1-2M), not whole 1-6 word phrases; phrase match is assembled from token hits.
- Length-adaptive distance: len <=4 -> exact only; 5-8 -> d=1; >=9 -> d=2. No prefixLength truncation (it inflates postings for common prefixes and loses tail differences).
- Store deletes as 64-bit hash -> CSR postings of token ids; always verify candidates with real Damerau-Levenshtein.
- Memory rule: postings cost = total generated deletes x 4 B (NOT unique x 1.2 as DeepSeek assumed) + unique hashes x ~17 B.
- Budget target <= 1 GB for fuzzy; measure with JOL before fixing thresholds.

## Weekly updates (link to data-pipeline/uspto-weekly-upsert.v1.sql)
- Base index is immutable (CSR). Weekly changes from trademark_change go into a small delta overlay (fastutil maps) + tombstone bitset for changed/dead records.
- Queries = base + overlay - tombstones. Rebuild base + snapshot off-peak after each weekly import, swap atomically (AtomicReference).

## Snapshot
- Binary file: magic, format version, data version = last import_id, arrays, CRC32C. Load if version matches DB max(import_id) else rebuild.
- Write to temp file then atomic rename. ESTIMATE reload a few seconds vs minutes from DB.

## JVM
- G1, -Xms4g -Xmx4g (or 5g), -XX:+AlwaysPreTouch, -XX:+UseStringDeduplication not needed (no String keys).
- Gen ZGC only if p99 < 10 ms becomes a hard requirement. Container memory limit must cover heap + metaspace + ONNX native (~1.5 GB) + threads.
- Build: JDBC autocommit off, fetchSize 10k, select only needed columns; 2-3 worker threads max (share CPU with PG/ONNX).
- Measure: -XX:NativeMemoryTracking=summary; jcmd <pid> VM.native_memory summary; jcmd <pid> GC.class_histogram; JOL GraphLayout.parseInstance(x).totalSize().
