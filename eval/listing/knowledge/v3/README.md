# knowledge/v3

AI-KB03: failure cases of reviewed-knowledge retrieval, category by category. Every document is made up. It is a
**development set**, written while looking for what the AI-KB02 ranking misses: what it gains here shows that those
cases are handled, not that retrieval generalises. [v2](../v2/), written before the change, is the cross-check.

- `documents.json`: 73 documents as `{where, fixture}`. `served` is the tenant-wide ETSY scope; `amazon`, `project-a`,
  `project-b` and `other-tenant` are other scopes, and `retired` is withdrawn after loading. The fixture carries the
  rest (pending, expired, not yet effective, another product or brand, a prompt-injection sentence).
- `queries.json`: 20 queries. `expected` is a list of groups of equivalent documents (copies of one text): a group is
  found when any of its keys is cited. `status` is `READY`, `CONFLICT` or `ABSTAINED`.

Categories: exact words, morphology, paraphrase, Vietnamese notes, an ambiguous word ("brand new"), a long chunk,
duplicated text, contradictory cases, lifecycle, isolation, marketplace, product, brand, injection, insufficient
evidence. Stale, missing and other-model vectors are covered by `KnowledgeRetrievalModesIntegrationTest`.

`KnowledgeRetrievalEvaluationTest` loads it, computes from the dataset which documents each query may see, and measures
every ranking: recall and precision at 3, mean reciprocal rank, valid citations, unauthorized retrievals, repeated
texts, conflicts kept, abstentions, latency, indexing time, vector storage and the generic query plans. It writes
`api/target/eval-listing/knowledge-v3/retrieval.json`.

It asserts for every ranking: nothing ineligible, only text that is there, the expected status, both sides of a
conflict, abstention, no text cited twice; and for the deterministic lexical ranking also that the Vietnamese,
morphology and duplicate cases are all found. With hashing vectors the semantic numbers mean nothing; add
`-Dlg.knowledge.sidecar=<address of a local AI sidecar>` to measure the pinned model.
