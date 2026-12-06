-- Applied ONLY to a newly named hcr_study_* namespace, after the existing
-- research schema. Never applied to public / historic experiment schemas.
ALTER TABLE hcr_memory DROP CONSTRAINT IF EXISTS hcr_memory_source_message_id_fkey;
ALTER TABLE hcr_memory ADD CONSTRAINT hcr_memory_source_message_id_fkey
    FOREIGN KEY (source_message_id) REFERENCES conversation_message(id) ON DELETE CASCADE;
ALTER TABLE hcr_classification DROP CONSTRAINT IF EXISTS hcr_classification_memory_id_fkey;
ALTER TABLE hcr_classification ADD CONSTRAINT hcr_classification_memory_id_fkey
    FOREIGN KEY (memory_id) REFERENCES hcr_memory(memory_id) ON DELETE CASCADE;
ALTER TABLE memory_chunk ADD COLUMN IF NOT EXISTS study_memory_id TEXT
    REFERENCES hcr_memory(memory_id) ON DELETE CASCADE;
ALTER TABLE memory_chunk ALTER COLUMN study_memory_id SET NOT NULL;
CREATE INDEX IF NOT EXISTS study_chunk_source ON memory_chunk(study_memory_id);
CREATE TABLE IF NOT EXISTS study_record (
    memory_id TEXT PRIMARY KEY REFERENCES hcr_memory(memory_id) ON DELETE CASCADE,
    scenario_id TEXT NOT NULL,
    input_hash TEXT NOT NULL,
    config_hash TEXT NOT NULL,
    state TEXT NOT NULL CHECK(state IN ('pending','ready','error')),
    representation JSONB NOT NULL DEFAULT '{}'::jsonb,
    error JSONB,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS study_cache (
    cache_key TEXT PRIMARY KEY,
    kind TEXT NOT NULL CHECK(kind IN ('query','result')),
    config_hash TEXT NOT NULL,
    revision BIGINT NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS study_snapshot (
    snapshot_id TEXT PRIMARY KEY,
    manifest_hash TEXT NOT NULL,
    valid BOOLEAN NOT NULL DEFAULT true,
    invalidation_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS study_state (
    singleton BOOLEAN PRIMARY KEY DEFAULT true CHECK(singleton),
    revision BIGINT NOT NULL DEFAULT 0,
    deletion_incomplete BOOLEAN NOT NULL DEFAULT false
);
INSERT INTO study_state(singleton) VALUES(true) ON CONFLICT DO NOTHING;
-- No ANN index: cosine scans provide the exact control for this small corpus.
