-- Authoritative PostgreSQL schema for PR Preview Deployment Platform.
-- Reference DDL for Slices 1-2 (in-memory) and applied to PostgreSQL in Slice 3.

CREATE TABLE IF NOT EXISTS users (
    id           UUID PRIMARY KEY,
    github_id    BIGINT NOT NULL UNIQUE,
    username     TEXT NOT NULL,
    display_name TEXT NOT NULL,
    avatar_url   TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_users_username_lower
    ON users (LOWER(username));

CREATE TABLE IF NOT EXISTS organizations (
    id          UUID PRIMARY KEY,
    name        TEXT NOT NULL,
    slug        TEXT NOT NULL UNIQUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS organization_members (
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role            VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN', 'MEMBER')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (organization_id, user_id)
);

CREATE TABLE IF NOT EXISTS projects (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    name            TEXT NOT NULL,
    repo_url        TEXT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (organization_id, repo_url)
);

CREATE TABLE IF NOT EXISTS deployments (
    id           UUID PRIMARY KEY,
    project_id   UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    pr_number    INTEGER NOT NULL CHECK (pr_number > 0),
    commit_sha   VARCHAR(40) NOT NULL,
    status       VARCHAR(20) NOT NULL CHECK (status IN (
                     'PENDING_APPROVAL', 'REJECTED', 'QUEUED',
                     'BUILDING', 'READY', 'FAILED', 'DESTROYED'
                 )),
    requested_by UUID REFERENCES users(id),
    approved_by  UUID REFERENCES users(id),
    preview_url  TEXT,
    build_logs   TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE deployments ALTER COLUMN requested_by DROP NOT NULL;

CREATE INDEX IF NOT EXISTS idx_deployments_project_created
    ON deployments (project_id, created_at DESC);

CREATE TABLE IF NOT EXISTS processed_webhooks (
    delivery_id TEXT PRIMARY KEY,
    received_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
