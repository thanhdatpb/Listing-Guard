-- AI-KB02: vectors of reviewed knowledge chunks, made by the local AI sidecar. They are apart from policy_chunk.embedding,
-- which holds the 768-dimension vectors of the policy corpus. A vector is read only for the model that made it and only while
-- the chunk still has the content it was made from. No approximate index: a read compares the chunks of at most 40 documents.
CREATE TABLE knowledge_chunk_vector (
    chunk_id BIGINT NOT NULL REFERENCES policy_chunk (id) ON DELETE CASCADE,
    model_id VARCHAR(200) NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    embedding vector(384) NOT NULL,
    PRIMARY KEY (chunk_id, model_id)
);
