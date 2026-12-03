-- The vector of the text of a stored listing, for the search of near duplicates inside a client (ADR-082 §3). Additive: five nullable columns of
-- workspace_listing and three indexes. The vector is written by a background job of the application and only while
-- listing-guard.workspace.duplicates.enabled is on and an AI sidecar is configured (ADR-081); until then the columns stay null and nothing reads them.
-- Writing them does not change version, updated_at or content_hash and leaves no history row.
--
--   content_embedding        the 384 dimensions of the model of the sidecar, for the paragraph `dedup-text-1` (title, tags, text read from the pictures)
--   embedding_model          which model made it: vectors of two models are never compared
--   embedding_input_hash     SHA-256 of that paragraph: a change of the listing that leaves it as it was needs no new vector
--   embedding_source_hash    the content_hash of the listing when the vector was made; null or different means "to be computed again"
--   embedded_at              when
ALTER TABLE workspace_listing
    ADD COLUMN content_embedding     vector(384),
    ADD COLUMN embedding_model       VARCHAR(200),
    ADD COLUMN embedding_input_hash  CHAR(64),
    ADD COLUMN embedding_source_hash CHAR(64),
    ADD COLUMN embedded_at           TIMESTAMPTZ;

-- the nearest neighbours by cosine distance (ADR-082 §3.1); only a listing that is still there and has a vector is in it
CREATE INDEX ix_workspace_listing_embedding ON workspace_listing USING hnsw (content_embedding vector_cosine_ops)
    WHERE deleted_at IS NULL AND content_embedding IS NOT NULL;

-- what the job still has to do, oldest first: a listing whose text changed (or that was never embedded) since its vector was made
CREATE INDEX ix_workspace_listing_embedding_stale ON workspace_listing (updated_at, id)
    WHERE deleted_at IS NULL AND embedding_source_hash IS DISTINCT FROM content_hash;
