-- Isolated diploma records; legacy conversation/note APIs retain their contracts.
CREATE TABLE hcr_memory_record (
    owner_id VARCHAR(255) NOT NULL,
    memory_id VARCHAR(64) NOT NULL CHECK (memory_id ~ '^[A-Za-z0-9_-]{1,64}$'),
    original_text TEXT NOT NULL CHECK (length(btrim(original_text)) BETWEEN 1 AND 4000),
    version BIGINT NOT NULL CHECK (version > 0),
    PRIMARY KEY (owner_id, memory_id)
);
CREATE TABLE hcr_memory_representation (
    owner_id VARCHAR(255) NOT NULL,
    memory_id VARCHAR(64) NOT NULL,
    kind VARCHAR(14) NOT NULL CHECK (kind IN ('original', 'classification')),
    ordinal INTEGER NOT NULL CHECK (ordinal >= 0),
    description TEXT NOT NULL CHECK (length(btrim(description)) > 0),
    embedding VECTOR(384) NOT NULL,
    PRIMARY KEY (owner_id, memory_id, kind, ordinal),
    FOREIGN KEY (owner_id, memory_id) REFERENCES hcr_memory_record(owner_id, memory_id) ON DELETE CASCADE,
    CHECK (kind <> 'classification' OR ordinal BETWEEN 0 AND 2)
);
-- No ANN index: exact cosine scan, maximum per memory before candidate limit.
