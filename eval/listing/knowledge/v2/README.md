# knowledge/v2

AI-KB02: the same eligible knowledge ranked as `LEXICAL`, `SEMANTIC` and `HYBRID`. Every document is made up. It is a
public development set written together with the ranking, not a blind holdout. [v1](../v1/) is unchanged.

- `documents.json`: `{where, fixture}`. `served` is the tenant-wide ETSY scope the queries read; every other value
  marks a document that must never be returned and says how the test loads it (another tenant, marketplace or project,
  or retired after loading). The fixture itself carries the rest (pending, expired, not yet effective, another product
  or brand).
- `queries.json`: topic, product, optional brand, the keys a reviewer would want among the three citations, and the
  expected status.

`KnowledgeRetrievalModesIntegrationTest` runs it and writes `api/target/eval-listing/knowledge-v2/retrieval.json`. With
hashing vectors the semantic numbers mean nothing; add `-Dlg.knowledge.sidecar=<address of a local AI sidecar>` to
measure the pinned model. Results and limits:
[AI-KB01/02 evaluation](../../../../docs/architecture/internal-ip-knowledge-evaluation.md).
