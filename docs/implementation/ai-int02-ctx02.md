# AI-INT02 · AI-CTX02 checkpoint

- Base `7f1d99673c19ed8a40cf7dc385413e63cf24dda4`, main CI [52890680279](https://github.com/thanhdatpb/Listing-Guard/actions/runs/52890680279).
- AI-OPS01 [PR #391](https://github.com/thanhdatpb/Listing-Guard/pull/391), head `09c0e6b1`, merge `f8573e8d`. PR CI `52761762679`, CodeQL `52761762656`, main CI after merge `52767274520`.
- AI-KB02 [PR #392](https://github.com/thanhdatpb/Listing-Guard/pull/392), merge `c46f4728`, main CI after merge `52878060328`.
- Branch `feature/ai-evidence-guided-listing-intelligence` carries the localized context action plan. AI-RISK02 and AI-EVAL02 are under `feature/ai-risk-shadow-evaluation`. AI-RW01 is under `feature/ai-rewrite-evidence-preview`.

## Verification on Windows

`mvnw.cmd -B verify` with Java 21, Maven-managed Node and isolated PostgreSQL 16.16 passed. Java reported 18,174 tests with 37 skipped and zero failures or errors. The run covered both OpenAPI contracts, /api/v1 compatibility, AI PR07/PR08, AI-KB01/02, design evidence, rewrite rounds, TM-QA02, and strict Amazon and Etsy publication. The initial targeted reactor invocation ran `test` before upstream packaging and encountered classpath failures. The full verification used packaged reactor dependencies and passed.

The AI-OPS01 benchmark admitted 5 of 96 requests from two local runtime instances and eight concurrent callers. PostgreSQL rejected 91 at the quota boundary. Local p50/p95 were 4.749/28.688 ms, including rejected calls. This is a synthetic quota test. VPS throughput, RSS and provider billing remain unverified.

The AI-KB02 test returned 23 valid citations in each mode and zero unauthorized retrievals. Recall@3 was 0.625 in lexical mode and 0.8125 in both other modes with hashing vectors. These vectors test plumbing. Semantic relevance for real knowledge remains unverified.

## Release decision

GO for a review PR. NO-GO for production AI activation. Image-region attribution and performance on an authorized blind holdout remain unverified. Rollback removes the additive action-plan field by reverting the application change. Keep V128 and V129.
