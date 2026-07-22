#!/bin/bash
# =============================================================================
# Jarvis pgvector Postgres initialisation (Docker Compose)
# -----------------------------------------------------------------------------
# Mirrors k8s/overlays/prod/postgres-init-scripts.yaml so the compose backend is
# faithful to the production cluster:
#   * main DB ($POSTGRES_DB, default "jarvis")  -> planner-service (schema "planner")
#   * DB "jarvis_memory"                         -> memory-service (pgvector)
# Runs ONCE, on first container init, via /docker-entrypoint-initdb.d.
# =============================================================================
set -euo pipefail

echo "=== Jarvis pgvector Postgres initialisation ==="

# 1) Create the memory-service database if it does not already exist.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
	SELECT 'CREATE DATABASE jarvis_memory'
	WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'jarvis_memory')\gexec
	GRANT ALL PRIVILEGES ON DATABASE jarvis_memory TO "$POSTGRES_USER";
EOSQL

# 2) Enable the pgvector extension in the memory database (required by
#    memory-service Flyway migration V2/V5/V7 — CREATE EXTENSION vector).
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "jarvis_memory" <<-EOSQL
	CREATE EXTENSION IF NOT EXISTS vector;
	DO \$\$
	BEGIN
	    IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector') THEN
	        RAISE NOTICE 'pgvector extension enabled in jarvis_memory';
	    ELSE
	        RAISE EXCEPTION 'pgvector extension failed to enable in jarvis_memory';
	    END IF;
	END \$\$;
EOSQL

# 3) Also enable pgvector in the main DB (harmless; keeps parity with prod).
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
	CREATE EXTENSION IF NOT EXISTS vector;
EOSQL

echo "=== Jarvis Postgres initialisation complete ==="
