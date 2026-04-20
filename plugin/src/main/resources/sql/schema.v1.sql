-- Hindsight local SQLite schema v1.
-- Idempotent via IF NOT EXISTS; re-runnable on every startup.
-- Per OG_SPEC §3.2. Order chosen so foreign-key targets precede their referers.

CREATE TABLE IF NOT EXISTS schema_version (
  version INTEGER NOT NULL PRIMARY KEY
);

CREATE TABLE IF NOT EXISTS tasks (
  id          TEXT PRIMARY KEY,
  project_id  TEXT NOT NULL,
  title       TEXT,
  source      TEXT NOT NULL,
  branch      TEXT,
  created_at  INTEGER NOT NULL,
  closed_at   INTEGER,
  status      TEXT NOT NULL CHECK (status IN ('ongoing','closed_success','closed_abandoned'))
);
CREATE INDEX IF NOT EXISTS idx_tasks_project_status ON tasks(project_id, status);

CREATE TABLE IF NOT EXISTS attempts (
  id                TEXT PRIMARY KEY,
  task_id           TEXT NOT NULL REFERENCES tasks(id),
  parent_attempt_id TEXT REFERENCES attempts(id),
  actor_type        TEXT NOT NULL CHECK (actor_type IN ('agent','human','mixed')),
  actor_name        TEXT NOT NULL,
  started_at        INTEGER NOT NULL,
  ended_at          INTEGER,
  status            TEXT NOT NULL CHECK (status IN (
                      'in_progress','accepted','failed','reverted','abandoned','superseded')),
  summary           TEXT,
  summary_embedding BLOB,
  embedding_state   TEXT NOT NULL DEFAULT 'none' CHECK (embedding_state IN (
                      'none','pending','ready','failed')),
  file_count        INTEGER NOT NULL DEFAULT 0,
  lines_added       INTEGER NOT NULL DEFAULT 0,
  lines_removed     INTEGER NOT NULL DEFAULT 0,
  synced_at         INTEGER,
  created_at        INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_attempts_task           ON attempts(task_id);
CREATE INDEX IF NOT EXISTS idx_attempts_status         ON attempts(status);
CREATE INDEX IF NOT EXISTS idx_attempts_embedding_pending
  ON attempts(embedding_state) WHERE embedding_state IN ('pending','failed');

CREATE TABLE IF NOT EXISTS events (
  id           TEXT PRIMARY KEY,
  task_id      TEXT NOT NULL REFERENCES tasks(id),
  attempt_id   TEXT REFERENCES attempts(id),
  ts           INTEGER NOT NULL,
  kind         TEXT NOT NULL CHECK (kind IN (
                 'task_start','task_end','checkpoint','agent_apply','human_edit',
                 'test_run','build_run','revert','annotation')),
  actor        TEXT NOT NULL,
  payload_json TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_events_task_ts  ON events(task_id, ts);
CREATE INDEX IF NOT EXISTS idx_events_attempt  ON events(attempt_id);
CREATE INDEX IF NOT EXISTS idx_events_kind     ON events(kind);

CREATE TABLE IF NOT EXISTS artifacts (
  id                 TEXT PRIMARY KEY,
  attempt_id         TEXT NOT NULL REFERENCES attempts(id),
  event_id           TEXT REFERENCES events(id),
  kind               TEXT NOT NULL CHECK (kind IN (
                       'prompt','diff','test_output','build_output','stack_trace','note')),
  created_at         INTEGER NOT NULL,
  path               TEXT,
  content_compressed BLOB NOT NULL,
  original_size      INTEGER NOT NULL,
  truncated          INTEGER NOT NULL DEFAULT 0,
  metadata_json      TEXT
);
CREATE INDEX IF NOT EXISTS idx_artifacts_attempt ON artifacts(attempt_id);

CREATE TABLE IF NOT EXISTS file_touches (
  id               TEXT PRIMARY KEY,
  attempt_id       TEXT NOT NULL REFERENCES attempts(id),
  path             TEXT NOT NULL,
  symbol           TEXT,
  change_kind      TEXT NOT NULL CHECK (change_kind IN ('create','edit','delete','rename')),
  added_lines      INTEGER NOT NULL DEFAULT 0,
  removed_lines    INTEGER NOT NULL DEFAULT 0,
  line_ranges_json TEXT
);
CREATE INDEX IF NOT EXISTS idx_ft_attempt ON file_touches(attempt_id);
CREATE INDEX IF NOT EXISTS idx_ft_path    ON file_touches(path);
CREATE INDEX IF NOT EXISTS idx_ft_symbol  ON file_touches(symbol);

CREATE TABLE IF NOT EXISTS outcomes (
  id           TEXT PRIMARY KEY,
  attempt_id   TEXT NOT NULL REFERENCES attempts(id),
  outcome_type TEXT NOT NULL CHECK (outcome_type IN (
                 'tests_passed','tests_failed','build_failed','build_passed',
                 'reverted','committed','manual_accept')),
  severity     TEXT CHECK (severity IN ('low','medium','high') OR severity IS NULL),
  error_sig    TEXT,
  created_at   INTEGER NOT NULL,
  details_json TEXT
);
CREATE INDEX IF NOT EXISTS idx_out_attempt ON outcomes(attempt_id);
CREATE INDEX IF NOT EXISTS idx_out_errsig  ON outcomes(error_sig);

CREATE TABLE IF NOT EXISTS task_links (
  id              TEXT PRIMARY KEY,
  from_attempt_id TEXT NOT NULL REFERENCES attempts(id),
  to_attempt_id   TEXT NOT NULL REFERENCES attempts(id),
  relation        TEXT NOT NULL CHECK (relation IN (
                    'similar_to','supersedes','retries','resurrects')),
  score           REAL NOT NULL,
  created_at      INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_links_from ON task_links(from_attempt_id);
CREATE INDEX IF NOT EXISTS idx_links_to   ON task_links(to_attempt_id);

CREATE TABLE IF NOT EXISTS sync_outbox (
  id            TEXT PRIMARY KEY,
  entity_type   TEXT NOT NULL CHECK (entity_type IN ('task','attempt','file_touch','outcome')),
  entity_id     TEXT NOT NULL,
  op            TEXT NOT NULL CHECK (op IN ('insert','update')),
  queued_at     INTEGER NOT NULL,
  synced_at     INTEGER,
  attempt_count INTEGER NOT NULL DEFAULT 0,
  last_error    TEXT
);
CREATE INDEX IF NOT EXISTS idx_outbox_pending ON sync_outbox(synced_at, queued_at)
  WHERE synced_at IS NULL;
