CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE projects (
  id          UUID PRIMARY KEY,
  name        TEXT NOT NULL,
  repo_url    TEXT,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE tasks (
  id          UUID PRIMARY KEY,
  project_id  UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
  title       TEXT,
  source      TEXT NOT NULL,
  branch      TEXT,
  status      TEXT NOT NULL,
  created_at  TIMESTAMPTZ NOT NULL,
  closed_at   TIMESTAMPTZ,
  synced_by   TEXT
);
CREATE INDEX idx_tasks_project ON tasks(project_id);

CREATE TABLE attempts (
  id                 UUID PRIMARY KEY,
  project_id         UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
  task_id            UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
  parent_attempt_id  UUID,
  actor_type         TEXT NOT NULL,
  actor_name         TEXT NOT NULL,
  started_at         TIMESTAMPTZ NOT NULL,
  ended_at           TIMESTAMPTZ,
  status             TEXT NOT NULL,
  summary            TEXT,
  summary_embedding  vector(1536),
  file_count         INT NOT NULL DEFAULT 0,
  lines_added        INT NOT NULL DEFAULT 0,
  lines_removed      INT NOT NULL DEFAULT 0,
  synced_by          TEXT,
  synced_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_attempts_project ON attempts(project_id);
CREATE INDEX idx_attempts_task ON attempts(task_id);
CREATE INDEX idx_attempts_status ON attempts(status);
CREATE INDEX idx_attempts_embedding ON attempts
  USING ivfflat (summary_embedding vector_cosine_ops) WITH (lists = 100);

CREATE TABLE file_touches (
  id            UUID PRIMARY KEY,
  attempt_id    UUID NOT NULL REFERENCES attempts(id) ON DELETE CASCADE,
  path          TEXT NOT NULL,
  symbol        TEXT,
  change_kind   TEXT NOT NULL,
  added_lines   INT NOT NULL DEFAULT 0,
  removed_lines INT NOT NULL DEFAULT 0
);
CREATE INDEX idx_ft_attempt ON file_touches(attempt_id);
CREATE INDEX idx_ft_path ON file_touches(path);

CREATE TABLE outcomes (
  id            UUID PRIMARY KEY,
  attempt_id    UUID NOT NULL REFERENCES attempts(id) ON DELETE CASCADE,
  outcome_type  TEXT NOT NULL,
  severity      TEXT,
  error_sig     TEXT,
  created_at    TIMESTAMPTZ NOT NULL,
  details_json  JSONB
);
CREATE INDEX idx_out_attempt ON outcomes(attempt_id);
CREATE INDEX idx_out_errsig ON outcomes(error_sig);
