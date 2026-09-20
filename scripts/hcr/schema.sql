-- Only used inside a dedicated hcr_* schema in the synthetic hcr_experiment DB.
-- Production conversation/chunk columns are retained; hcr_memory provides the
-- explicit benchmark identifier absent from the conversation chunk store.
CREATE TABLE IF NOT EXISTS conversation_message (
    id UUID PRIMARY KEY,
    user_id VARCHAR(255) NOT NULL,
    session_id VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('user', 'assistant', 'system')),
    content TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb
);
CREATE TABLE IF NOT EXISTS hcr_memory (
    memory_id TEXT PRIMARY KEY,
    source_message_id UUID UNIQUE NOT NULL REFERENCES conversation_message(id)
);
CREATE TABLE IF NOT EXISTS memory_chunk (
    id UUID PRIMARY KEY,
    user_id VARCHAR(255) NOT NULL,
    source_message_ids UUID[] NOT NULL,
    chunk_text TEXT NOT NULL,
    embedding VECTOR(384) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb
);
CREATE TABLE IF NOT EXISTS hcr_classification (
    memory_id TEXT NOT NULL REFERENCES hcr_memory(memory_id),
    classification_index INTEGER NOT NULL CHECK (classification_index BETWEEN 0 AND 2),
    description TEXT NOT NULL CHECK (length(btrim(description)) > 0),
    embedding VECTOR(384) NOT NULL,
    PRIMARY KEY (memory_id, classification_index),
    UNIQUE (memory_id, description)
);
-- Deliberately no ANN index: exact cosine search over this tiny pilot corpus.
