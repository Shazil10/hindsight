# Hindsight — Implementation Spec

*Attempt memory for AI coding agents. Local-first by default, team-synced via the team's own Supabase project.*

**Tagline:** Git records what got merged. Hindsight records what got reverted.

---

## 0. Orientation

### 0.1 What the product does, in one paragraph

A JetBrains plugin watches what happens during a coding session — agent edits, human edits, test runs, build runs, reverts. It groups those signals into **attempts**: discrete trials with a start, an end, and an outcome. When an agent is about to try its next move, Hindsight retrieves the relevant prior attempts (same files, same error, or semantically similar intent) and warns the user + injects the warning into the agent's chat context. If the team enables cloud sync, each user's attempts flow into a shared Supabase-backed memory layer, visible through a Next.js dashboard, so teammates' dead ends warn the next teammate who touches the same bug.

### 0.2 The three demo beats the whole spec is engineered for

1. **Intra-session warn.** Agent tries fix A → fails → reverts. Agent tries fix B (similar approach) → warning balloon fires before apply, warning is injected into chat → agent pivots → tests pass.
2. **Cross-user warn.** Switch IDE profile to "Bob." Same repo, fresh IDE. Agent proposes fix A. Warning shows "Alice tried this 2 days ago, unicode tests failed" — pulled from team's Supabase.
3. **Dashboard.** hindsight.vercel.app. Project overview with aggregate failure stats, attempt graph for a task, search by error signature, live updates when new attempts land.

### 0.3 Components at a glance

| # | Component | Stack | Process | Owner |
|---|---|---|---|---|
| 1 | JetBrains plugin | Kotlin 2.3.20, IntelliJ Platform 2026.1+ (build 261+), JDK 21 | Hosts IDE | Owner |
| 2 | Local SQLite store | SQLite 3.53+ via `sqlite-jdbc` 3.53.0.0 | In-plugin | Owner |
| 3 | Sync worker | Kotlin coroutine + ktor-client 3.x | In-plugin | Owner |
| 4 | MCP server | Node 24 LTS, TypeScript 6.0, `@modelcontextprotocol/sdk` 1.29+, `better-sqlite3` 12.9+ | Child process of plugin; also `npx`-runnable | Owner |
| 5 | Supabase cloud projection | Postgres 17 + pgvector 0.8.2 + Realtime | Supabase-hosted (team's own project) | P3 |
| 6 | Next.js dashboard | Next.js 16.2 (App Router), React 19.2, TypeScript 6.0, `@supabase/supabase-js` 2.103+, `@xyflow/react` 12.10+, Tailwind CSS 4.2 | Vercel | P2 |
| 7 | Demo repo + priming | Python 3.13 + FastAPI 0.136+ + pytest 8+ | Local | P3 |

---

## 1. System architecture

```
┌───────────────────────────────────────────────────────────────┐
│ Developer workstation                                         │
│                                                               │
│  ┌─────────────────────────────────┐                          │
│  │ IntelliJ IDEA Ultimate          │                          │
│  │                                 │                          │
│  │ ┌─────────────────────────────┐ │  ┌────────────────────┐  │
│  │ │ Hindsight Plugin (Kotlin)   │ │  │ Hindsight MCP      │  │
│  │ │                             │ │  │ Server (Node/TS)   │  │
│  │ │ - Event listeners           │ │  │                    │  │
│  │ │ - Attempt state machine     │ │  │ stdio tools:       │  │
│  │ │ - Tool Window (Swing)       │ │  │   record_intent    │  │
│  │ │ - Notification balloons     │ │  │   record_outcome   │  │
│  │ │ - Chat injection            │ │  │   query_similar    │  │
│  │ │ - Sync worker (coroutine)   │ │  │   get_episode      │  │
│  │ │ - Summarization pipeline    │ │  │   get_file_history │  │
│  │ └──────────────┬──────────────┘ │  └──────────┬─────────┘  │
│  └─────────────── │ ───────────────┘             │            │
│                   │                              │            │
│                   ▼                              ▼            │
│   ┌───────────────────────────────────────────────────────┐   │
│   │ ~/.hindsight/<project_hash>.db  (SQLite, WAL mode)    │   │
│   │ 8 tables: tasks, events, attempts, artifacts,         │   │
│   │   file_touches, outcomes, task_links, sync_outbox     │   │
│   └───────────────┬───────────────────────────────────────┘   │
│                   │                                           │
└───────────────────┼───────────────────────────────────────────┘
                    │ sync worker (HTTPS to team's Supabase)
                    │
     ┌──────────────▼────────────────────┐    ┌───────────────────────┐
     │ Supabase (team-owned project)     │    │ Vercel (Next.js)      │
     │                                   │◄───┤ hindsight.vercel.app  │
     │ 5 tables: projects, tasks,        │    │                       │
     │   attempts, file_touches,         │    │ 4 pages:              │
     │   outcomes                        │    │   /                   │
     │ pgvector, Realtime on             │    │   /tasks/[id]         │
     │   attempts + outcomes             │    │   /search             │
     │                                   │    │   /attempts/[id]      │
     └───────────────────────────────────┘    └───────────────────────┘
```

### 1.1 Data flow summary

- **Plugin writes** all events to local SQLite (source of truth).
- **MCP server reads and writes** same SQLite via `better-sqlite3` in WAL mode (shared-reader, single-writer at any moment).
- **Sync worker** (in-plugin Kotlin coroutine) pushes projected rows to Supabase via REST.
- **Dashboard** reads from Supabase directly via `@supabase/supabase-js` (anon key). Subscribes to Realtime for `attempts` + `outcomes`.
- **Cross-user retrieval:** plugin queries both local SQLite and remote Supabase at query time, merges, ranks.

---

## 2. JetBrains plugin

### 2.1 Target & build

- **IntelliJ Platform:** 2026.1 (build 261) minimum. Target IntelliJ IDEA Ultimate only.
- **Kotlin:** 2.3.20
- **JDK:** 21 (LTS)
- **Build:** IntelliJ Platform Gradle Plugin 2.14.0 — new plugin ID `org.jetbrains.intellij.platform` (NOT the legacy 1.x `org.jetbrains.intellij`; the 2.x config shape is different — see note below)
- **Plugin ID:** `com.hindsight.intellij`

> **Gradle 2.x vs 1.x note.** The 2.x plugin replaces the old `intellij { ... }` block with `intellijPlatform { ... }` and requires declaring the target IDE via `dependencies { intellijPlatform { intellijIdeaUltimate("2026.1") } }`. Do not copy-paste old 1.x tutorials — the config is incompatible.

### 2.2 Module layout

```
plugin/
  build.gradle.kts
  src/main/
    kotlin/com/hindsight/
      HindsightPlugin.kt              # plugin entry, service wiring
      config/
        HindsightSettings.kt          # persistent state component
        HindsightSettingsUI.kt        # Settings panel
      store/
        Schema.kt                     # SQL DDL as String constants
        Db.kt                         # JDBC connection, WAL pragma
        Migrations.kt                 # v1 → vN
        repositories/
          TaskRepository.kt
          EventRepository.kt
          AttemptRepository.kt
          ArtifactRepository.kt
          FileTouchRepository.kt
          OutcomeRepository.kt
          SyncOutboxRepository.kt
        types/
          Ids.kt                      # UUIDv7 gen + parse
          Enums.kt                    # AttemptStatus, EventKind, etc.
          Entities.kt                 # data classes
      events/
        EventBus.kt                   # internal dispatcher
        hooks/
          DocumentEditHook.kt         # DocumentListener, debounced
          TestRunHook.kt              # SMTRunnerEventsListener
          BuildHook.kt                # CompilationStatusListener
          VcsHook.kt                  # GitVcs + LocalHistory
          AIAssistantHook.kt          # AI Assistant integration
          ManualActionHooks.kt        # user-invoked actions
      attempts/
        AttemptStateMachine.kt        # enforces transitions
        AttemptDeriver.kt             # runs on every event write
        CheckpointManager.kt
        RevertDetector.kt
      retrieval/
        StructuredQuery.kt            # SQL-based
        SemanticQuery.kt              # cosine in Kotlin
        RemoteQuery.kt                # Supabase RPC
        Ranker.kt                     # unified scoring
        EmbeddingClient.kt            # OpenAI embeddings wrapper
      summarize/
        SummarizerJob.kt              # runs on attempt close
        OpenAIClient.kt
      warn/
        WarningBalloon.kt             # JetBrains Notification
        ChatInjector.kt               # AI Assistant prompt prepend
        WarningDedup.kt
      ui/
        ToolWindow/
          HindsightToolWindowFactory.kt
          TimelinePanel.kt
          AttemptListRenderer.kt
          AttemptDetailPanel.kt
        gutter/
          PriorFailureGutterProvider.kt
      sync/
        SyncWorker.kt                 # coroutine
        SupabaseClient.kt             # ktor-based REST
        OutboxProcessor.kt
        ProjectIdentity.kt            # git remote → project_id
      mcp/
        McpServerLauncher.kt          # starts Node subprocess
      util/
        Hashing.kt                    # SHA1, content hashes
        ErrorSig.kt                   # normalized signature
        Zstd.kt
  src/main/resources/
    META-INF/plugin.xml
    sql/
      schema.v1.sql
```

### 2.3 Configurable settings (Settings → Tools → Hindsight)

Stored via `PersistentStateComponent`.

```kotlin
data class HindsightSettings(
    var displayName: String = System.getProperty("user.name"),
    var supabaseUrl: String = "",                // blank → local-only mode
    var supabaseAnonKey: String = "",
    var openAiApiKey: String = "",               // required for summaries + embeddings
    var syncEnabled: Boolean = true,             // false = local only even if URL set
    var includeDiffBodies: Boolean = false,      // opt-in: send diffs to Supabase
    var warnThreshold: Double = 0.70,            // min combined score to warn
    var semanticThreshold: Double = 0.72,        // min cosine for a semantic match
    var toolWindowDefaultScope: String = "CURRENT_TASK"
)
```

**API keys:** stored via `PasswordSafe`, not as plain settings fields. UI reads/writes through `PasswordSafe.instance`.

### 2.4 Services lifecycle

- `HindsightAppService` — application-level, holds DB connection pool, MCP server process handle, sync worker.
- `HindsightProjectService` — project-level, holds per-project `project_id`, current task/attempt refs.

### 2.5 IDE event hooks → our event kinds

| IDE listener / source | Our event kind | Payload shape |
|---|---|---|
| `DocumentListener` (debounced 5s idle) | `human_edit` / `agent_apply` | `{ files: [{path, addedLines, removedLines, lineRanges, contentHash}], source: "human"\|"agent" }` |
| `SMTRunnerEventsListener` (test run ends) | `test_run` | `{ framework, passed: n, failed: n, failing: [testId], durationMs }` |
| `CompilationStatusListener` | `build_run` | `{ success: bool, errors: [{file, line, message}], durationMs }` |
| `LocalHistoryAction` / our "Revert to checkpoint" | `revert` | `{ checkpointId, filesAffected }` |
| Git commit (`GitRepositoryChangeListener`) | `task_end` (on main branch) OR `annotation` | `{ sha, message, branch }` |
| Our "Start task" / "Close task" actions | `task_start` / `task_end` | `{ title?, source? }` |
| Our "Checkpoint now" action + auto-before-agent_apply | `checkpoint` | `{ filesHashed: [{path, sha256}] }` |
| AI Assistant chat submit hook | `task_start` (if first in project) + sets next `agent_apply` actor | `{ prompt, model }` |

### 2.6 Agent-vs-human detection (decision #9)

Three layers, in priority order:

1. **API probe.** At plugin init, try to resolve `com.intellij.ml.llm` extension points. If AI Assistant registers an agent-action listener, subscribe. Any edit emitted while the listener's "agent executing" flag is true → `agent_apply`.
2. **Heuristic.** If no API available: edits affecting ≥2 files within 2000ms AND the IDE has no editor focus (user isn't typing) → `agent_apply`. Else → `human_edit`.
3. **Manual override.** Action group "Hindsight → Mark last edit as agent / human" rewrites the most recent event's `actor` field.

Heuristic config constants are in `HindsightSettings` (not user-visible).

### 2.7 Checkpoints (decision #20)

- **Auto-trigger:** immediately before every `agent_apply` event is committed. `CheckpointManager.autoCheckpoint()` snapshots SHA-256 of every file currently in the project's VCS scope (bounded to ≤500 files; skips binaries and ≥1MB files) and writes one `checkpoint` event.
- **Manual action:** `Hindsight → Checkpoint now` (default no keybinding).
- **Revert detector** uses checkpoints to define "reverted": see §5.3.

### 2.8 Tool Window (Swing)

- Registered as `hindsight.TimelineToolWindow`, anchor `RIGHT`.
- Default scope: `CURRENT_TASK` (decision #15).
- Scope selector dropdown: `Current task` / `Current file (any task)` / `All history`.
- Renders a `JBList<AttemptRowVM>` with a custom `ListCellRenderer` producing:
    - Status chip (colored by `AttemptStatus`)
    - Actor icon (agent/human/mixed)
    - Relative time (`"14:32 · 3m ago"`)
    - Summary (truncated to 2 lines)
    - Paths touched (first 3, "+N more")
    - Outcome chip (`tests_failed` / `tests_passed` / `reverted` / etc.)
- Click → detail panel on right side: full summary, file touches table, outcomes, key diff snippet (first 40 lines of compressed diff artifact), related prior attempts.
- Footer: `"N attempts awaiting embedding"` when applicable.

### 2.9 Manual actions registered

```
Hindsight → Start task
Hindsight → Close task as successful
Hindsight → Close task as abandoned
Hindsight → Checkpoint now
Hindsight → Revert to last checkpoint
Hindsight → Mark last edit as agent
Hindsight → Mark last edit as human
Hindsight → Open dashboard   (opens SUPABASE_URL-derived Vercel link)
```

---

## 3. Local SQLite store

### 3.1 File layout & connection

- File: `~/.hindsight/<project_hash>.db` where `project_hash = sha1(project_id)[:16]`.
- Driver: `org.xerial:sqlite-jdbc:3.53.0.0`.
- Mode: `PRAGMA journal_mode = WAL;`, `PRAGMA synchronous = NORMAL;`, `PRAGMA foreign_keys = ON;`.
- Both plugin (JDBC) and MCP server (`better-sqlite3`) open the file in WAL mode.

### 3.2 Full DDL (v1)

```sql
-- tasks: one per user intent / session
CREATE TABLE tasks (
  id          TEXT PRIMARY KEY,                -- UUIDv7 (decision #3)
  project_id  TEXT NOT NULL,                   -- UUIDv5 of normalized git remote
  title       TEXT,                            -- nullable until first agent prompt
  source      TEXT NOT NULL,                   -- 'codex' | 'claude' | 'junie' | 'human' | 'manual'
  branch      TEXT,                            -- current git branch at task start
  created_at  INTEGER NOT NULL,                -- epoch ms (decision #4)
  closed_at   INTEGER,
  status      TEXT NOT NULL CHECK (status IN (
                'ongoing', 'closed_success', 'closed_abandoned'
              ))
);
CREATE INDEX idx_tasks_project_status ON tasks(project_id, status);

-- events: append-only source of truth
CREATE TABLE events (
  id          TEXT PRIMARY KEY,                -- UUIDv7
  task_id     TEXT NOT NULL REFERENCES tasks(id),
  attempt_id  TEXT REFERENCES attempts(id),    -- populated by deriver
  ts          INTEGER NOT NULL,                -- epoch ms
  kind        TEXT NOT NULL CHECK (kind IN (
                'task_start', 'task_end', 'checkpoint',
                'agent_apply', 'human_edit',
                'test_run', 'build_run',
                'revert', 'annotation'
              )),
  actor       TEXT NOT NULL,                   -- 'agent:<name>' | 'human' | 'system'
  payload_json TEXT NOT NULL                   -- kind-specific shape, see §3.4
);
CREATE INDEX idx_events_task_ts ON events(task_id, ts);
CREATE INDEX idx_events_attempt ON events(attempt_id);
CREATE INDEX idx_events_kind ON events(kind);

-- attempts: derived, one per trial
CREATE TABLE attempts (
  id                 TEXT PRIMARY KEY,          -- UUIDv7
  task_id            TEXT NOT NULL REFERENCES tasks(id),
  parent_attempt_id  TEXT REFERENCES attempts(id),
  actor_type         TEXT NOT NULL CHECK (actor_type IN ('agent','human','mixed')),
  actor_name         TEXT NOT NULL,             -- 'codex' | user display name | etc
  started_at         INTEGER NOT NULL,
  ended_at           INTEGER,
  status             TEXT NOT NULL CHECK (status IN (
                       'in_progress','accepted','failed',
                       'reverted','abandoned','superseded'
                     )),
  summary            TEXT,                      -- ≤180 chars, set when closed
  summary_embedding  BLOB,                      -- float32[1536], null until embedded
  embedding_state    TEXT NOT NULL DEFAULT 'none' CHECK (embedding_state IN (
                       'none', 'pending', 'ready', 'failed'
                     )),
  file_count         INTEGER NOT NULL DEFAULT 0,
  lines_added        INTEGER NOT NULL DEFAULT 0,
  lines_removed      INTEGER NOT NULL DEFAULT 0,
  synced_at          INTEGER,                   -- epoch ms of last successful sync
  created_at         INTEGER NOT NULL
);
CREATE INDEX idx_attempts_task ON attempts(task_id);
CREATE INDEX idx_attempts_status ON attempts(status);
CREATE INDEX idx_attempts_embedding_state ON attempts(embedding_state)
  WHERE embedding_state IN ('pending','failed');

-- artifacts: diffs, prompts, test output, etc.
CREATE TABLE artifacts (
  id          TEXT PRIMARY KEY,                 -- UUIDv7
  attempt_id  TEXT NOT NULL REFERENCES attempts(id),
  event_id    TEXT REFERENCES events(id),
  kind        TEXT NOT NULL CHECK (kind IN (
                'prompt','diff','test_output',
                'build_output','stack_trace','note'
              )),                               -- no 'snapshot' (decision #21)
  created_at  INTEGER NOT NULL,
  path        TEXT,                             -- file path for diff artifacts
  content_compressed BLOB NOT NULL,             -- zstd-compressed UTF-8
  original_size INTEGER NOT NULL,               -- uncompressed byte count
  truncated   INTEGER NOT NULL DEFAULT 0,       -- 1 if cap applied
  metadata_json TEXT                            -- kind-specific extras
);
CREATE INDEX idx_artifacts_attempt ON artifacts(attempt_id);

-- file_touches: normalized per-file view of what an attempt changed
CREATE TABLE file_touches (
  id              TEXT PRIMARY KEY,             -- UUIDv7
  attempt_id      TEXT NOT NULL REFERENCES attempts(id),
  path            TEXT NOT NULL,                -- project-relative
  symbol          TEXT,                         -- resolved via PSI when possible
  change_kind     TEXT NOT NULL CHECK (change_kind IN (
                    'create','edit','delete','rename'
                  )),
  added_lines     INTEGER NOT NULL DEFAULT 0,
  removed_lines   INTEGER NOT NULL DEFAULT 0,
  line_ranges_json TEXT                         -- [[start,end],...] 1-indexed inclusive (decision #23)
);
CREATE INDEX idx_ft_attempt ON file_touches(attempt_id);
CREATE INDEX idx_ft_path ON file_touches(path);
CREATE INDEX idx_ft_symbol ON file_touches(symbol);

-- outcomes: clean surface for "what happened"
CREATE TABLE outcomes (
  id            TEXT PRIMARY KEY,               -- UUIDv7
  attempt_id    TEXT NOT NULL REFERENCES attempts(id),
  outcome_type  TEXT NOT NULL CHECK (outcome_type IN (
                  'tests_passed','tests_failed',
                  'build_failed','build_passed',
                  'reverted','committed','manual_accept'
                )),
  severity      TEXT CHECK (severity IN ('low','medium','high') OR severity IS NULL),
  error_sig     TEXT,                           -- sha1(normalize(err))[:16] (decision #6)
  created_at    INTEGER NOT NULL,
  details_json  TEXT                            -- {failing_tests, stack, etc.}
);
CREATE INDEX idx_out_attempt ON outcomes(attempt_id);
CREATE INDEX idx_out_errsig ON outcomes(error_sig);

-- task_links: inferred similarity edges
CREATE TABLE task_links (
  id                 TEXT PRIMARY KEY,
  from_attempt_id    TEXT NOT NULL REFERENCES attempts(id),
  to_attempt_id      TEXT NOT NULL REFERENCES attempts(id),
  relation           TEXT NOT NULL CHECK (relation IN (
                       'similar_to','supersedes','retries','resurrects'
                     )),
  score              REAL NOT NULL,
  created_at         INTEGER NOT NULL
);
CREATE INDEX idx_links_from ON task_links(from_attempt_id);
CREATE INDEX idx_links_to ON task_links(to_attempt_id);

-- sync_outbox: queue for Supabase push
CREATE TABLE sync_outbox (
  id            TEXT PRIMARY KEY,
  entity_type   TEXT NOT NULL CHECK (entity_type IN (
                  'task','attempt','file_touch','outcome'
                )),
  entity_id     TEXT NOT NULL,
  op            TEXT NOT NULL CHECK (op IN ('insert','update')),
  queued_at     INTEGER NOT NULL,
  synced_at     INTEGER,
  attempt_count INTEGER NOT NULL DEFAULT 0,
  last_error    TEXT
);
CREATE INDEX idx_outbox_pending ON sync_outbox(synced_at, queued_at) WHERE synced_at IS NULL;
```

### 3.3 Kotlin data classes (complete)

```kotlin
// store/types/Ids.kt
@JvmInline value class TaskId(val value: String)
@JvmInline value class AttemptId(val value: String)
@JvmInline value class EventId(val value: String)
@JvmInline value class ArtifactId(val value: String)
@JvmInline value class FileTouchId(val value: String)
@JvmInline value class OutcomeId(val value: String)
@JvmInline value class ProjectId(val value: String)

fun newUuidV7(): String // returns 36-char lowercase hyphenated

// store/types/Enums.kt
enum class EventKind { TASK_START, TASK_END, CHECKPOINT, AGENT_APPLY, HUMAN_EDIT,
                      TEST_RUN, BUILD_RUN, REVERT, ANNOTATION }
enum class AttemptStatus { IN_PROGRESS, ACCEPTED, FAILED, REVERTED, ABANDONED, SUPERSEDED }
enum class ActorType { AGENT, HUMAN, MIXED }
enum class ArtifactKind { PROMPT, DIFF, TEST_OUTPUT, BUILD_OUTPUT, STACK_TRACE, NOTE }
enum class ChangeKind { CREATE, EDIT, DELETE, RENAME }
enum class OutcomeType { TESTS_PASSED, TESTS_FAILED, BUILD_FAILED, BUILD_PASSED,
                         REVERTED, COMMITTED, MANUAL_ACCEPT }
enum class TaskStatus { ONGOING, CLOSED_SUCCESS, CLOSED_ABANDONED }
enum class EmbeddingState { NONE, PENDING, READY, FAILED }

// store/types/Entities.kt
data class Task(
    val id: TaskId,
    val projectId: ProjectId,
    val title: String?,
    val source: String,
    val branch: String?,
    val createdAt: Long,
    val closedAt: Long?,
    val status: TaskStatus
)

data class Event(
    val id: EventId,
    val taskId: TaskId,
    val attemptId: AttemptId?,
    val ts: Long,
    val kind: EventKind,
    val actor: String,                 // "agent:codex" | "human" | "system"
    val payload: EventPayload          // sealed, see §3.4
)

data class Attempt(
    val id: AttemptId,
    val taskId: TaskId,
    val parentAttemptId: AttemptId?,
    val actorType: ActorType,
    val actorName: String,
    val startedAt: Long,
    val endedAt: Long?,
    val status: AttemptStatus,
    val summary: String?,
    val summaryEmbedding: FloatArray?, // 1536-dim
    val embeddingState: EmbeddingState,
    val fileCount: Int,
    val linesAdded: Int,
    val linesRemoved: Int,
    val syncedAt: Long?,
    val createdAt: Long
)

data class Artifact(
    val id: ArtifactId,
    val attemptId: AttemptId,
    val eventId: EventId?,
    val kind: ArtifactKind,
    val createdAt: Long,
    val path: String?,
    val contentCompressed: ByteArray,
    val originalSize: Int,
    val truncated: Boolean,
    val metadata: Map<String, Any?> = emptyMap()
)

data class FileTouch(
    val id: FileTouchId,
    val attemptId: AttemptId,
    val path: String,
    val symbol: String?,
    val changeKind: ChangeKind,
    val addedLines: Int,
    val removedLines: Int,
    val lineRanges: List<IntRange>
)

data class Outcome(
    val id: OutcomeId,
    val attemptId: AttemptId,
    val outcomeType: OutcomeType,
    val severity: Severity?,
    val errorSig: String?,
    val createdAt: Long,
    val details: Map<String, Any?> = emptyMap()
)
```

### 3.4 Event payload discriminated union

```kotlin
sealed class EventPayload {
    data class TaskStart(val title: String?, val source: String) : EventPayload()
    data class TaskEnd(val resolution: String) : EventPayload() // "success" | "abandoned"
    data class Checkpoint(val fileHashes: Map<String, String>) : EventPayload()
    data class AgentApply(
        val prompt: String?,          // nullable if we couldn't grab it
        val files: List<TouchedFile>,
        val agentName: String
    ) : EventPayload()
    data class HumanEdit(val files: List<TouchedFile>) : EventPayload()
    data class TestRun(
        val framework: String,
        val passed: Int,
        val failed: Int,
        val failing: List<String>,    // "ClassName::methodName"
        val durationMs: Long
    ) : EventPayload()
    data class BuildRun(
        val success: Boolean,
        val errors: List<BuildError>,
        val durationMs: Long
    ) : EventPayload()
    data class Revert(val checkpointId: EventId, val filesAffected: List<String>) : EventPayload()
    data class Annotation(val text: String) : EventPayload()
}

data class TouchedFile(
    val path: String,
    val addedLines: Int,
    val removedLines: Int,
    val lineRanges: List<IntRange>,
    val contentHashAfter: String      // sha256 of file content after edit
)

data class BuildError(val file: String, val line: Int?, val message: String)
```

Serialized to JSON via kotlinx-serialization with a polymorphic discriminator field `t`.

### 3.5 Migrations

- `sql/schema.v1.sql` = everything above.
- `Migrations.kt` tracks current schema version in table `schema_version (version INTEGER)`. On plugin startup, runs any `vN → vN+1` migration whose version > current. For hackathon: v1 only.

---

## 4. Attempt derivation

### 4.1 State machine (decision #22)

```
      ┌─────────────┐
 ────►│ in_progress │──────────┐
      └──────┬──────┘          │
             │                 │
      ┌──────┼──────┬──────────┼──────────┐
      ▼      ▼      ▼          ▼          ▼
  accepted failed reverted abandoned  (no other)
      │
      ▼
  superseded
```

Transitions (enforced in `AttemptStateMachine.kt`; illegal transitions throw `IllegalStateTransition`):

| From | To | Trigger |
|---|---|---|
| `in_progress` | `accepted` | VCS commit touching attempt's files on a non-throwaway branch |
| `in_progress` | `failed` | Outcome `tests_failed` or `build_failed` |
| `in_progress` | `reverted` | Revert event matches attempt's files |
| `in_progress` | `abandoned` | Task closed as abandoned, or task closed without other transition, or new task_start while this is still open |
| `accepted` | `superseded` | Later accepted attempt touches the same files |

### 4.2 Deriver rules

Runs inline on every `events` insert, same transaction:

```
onEvent(e):
  task = getOrCreateTask(e.task_id)
  switch e.kind:
    TASK_START:
      newAttempt = createAttempt(task_id=task.id, parent=null, status=IN_PROGRESS,
                                 actor_type=AGENT if e.actor starts with "agent:" else HUMAN,
                                 actor_name=parseActorName(e.actor))
      e.attempt_id = newAttempt.id
    CHECKPOINT:
      // checkpoints don't change current attempt; they just enable revert detection
      e.attempt_id = currentOpenAttempt(task)?.id
    AGENT_APPLY | HUMAN_EDIT:
      a = currentOpenAttempt(task) ?? createAttempt(...)
      updateActorTypeIfMixed(a, e)
      e.attempt_id = a.id
      upsertFileTouches(a, e.payload.files)
      storeDiffArtifact(a, e)                // up to 256KB zstd
      a.file_count = distinctPaths(a)
      a.lines_added += sum(e.payload.files.addedLines)
      a.lines_removed += sum(e.payload.files.removedLines)
    TEST_RUN:
      a = currentOpenAttempt(task) or latestFailedInLastMinute(task)
      e.attempt_id = a?.id
      writeOutcome(a, tests_passed/tests_failed, failing, errorSig)
      if failed: transitionAttempt(a, FAILED); openSibling(a)
    BUILD_RUN:
      same pattern as TEST_RUN
    REVERT:
      a = attemptMatching(e.payload.filesAffected)
      if a: transitionAttempt(a, REVERTED); openSibling(a)
    ANNOTATION:
      e.attempt_id = currentOpenAttempt(task)?.id
    TASK_END:
      for each open attempt in task:
        if has failed outcome: transitionAttempt(a, FAILED)
        elif has accepted outcome: transitionAttempt(a, ACCEPTED)
        else: transitionAttempt(a, ABANDONED)
      task.status = payload.resolution == "success" ? CLOSED_SUCCESS : CLOSED_ABANDONED
```

On any `attempt.status` change to a terminal state (non-`IN_PROGRESS`), `SummarizerJob.enqueue(attemptId)` fires.

### 4.3 "One in-progress task per project" invariant

Enforced at insert time. `task_start` while another task for the same `project_id` is `ongoing` → the prior task gets `TASK_END` with resolution=`abandoned` synthesized immediately before the new task's row.

### 4.4 `openSibling(a)` semantics

When an attempt ends in failure/revert mid-session, the derivation logic creates a new `IN_PROGRESS` attempt with `parent_attempt_id = a.id` so the next edits attach to it. This gives us the lineage graph for free.

---

## 5. Warning detection & surfaces

### 5.1 When warnings fire

Three triggers:

1. **Agent prompt submit** (primary). AI Assistant chat listener fires before the message reaches the model. `Ranker.query()` runs; if top score ≥ `warnThreshold`, we both display the balloon AND prepend the warning block into the outgoing chat message.
2. **Agent apply** (backup). If we missed the prompt submit hook, the upcoming `agent_apply` event still triggers a query; if warning score high, balloon fires (the edit itself can't be blocked, but the human can revert).
3. **MCP `record_intent` tool call.** The MCP server calls into the plugin's HTTP-less local query endpoint (a file-based IPC to avoid port binding) OR runs the query itself. It returns similar attempts synchronously in the tool response. See §8.

### 5.2 Balloon

`Notifications.Bus.notify(Notification(...))` with:
- Group: `Hindsight.Warnings` (ERROR-severity-ish styling)
- Title: `"Hindsight · 2 similar prior attempts"`
- Content: top-1 summary + actor + time. Expand button.
- Actions: `View details` (opens tool window on that attempt) · `Dismiss` · `Always ignore for this task`

### 5.3 Chat injection

Prepends a system-style block to the user's outgoing message (before it reaches Codex):

```
<hindsight:prior_attempts>
These prior attempts in this project hit closely-related problems. Consider before proceeding.

1. [reverted, agent:codex, 3m ago] Escaped apostrophes in UserRepository.search(); UserSearchIT::unicode and ::emoji failed; reverted.
   files: src/UserRepository.ts
   error_sig: 7a3f2e81b9c4d5a6

2. [failed, agent:codex, 12m ago] Whitelist-filtered input in SearchService; 2 unicode tests failed.
   files: src/SearchService.ts
   error_sig: 7a3f2e81b9c4d5a6

If your plan repeats one of these, pivot to a different approach.
</hindsight:prior_attempts>
```

Uses an opening XML-ish tag so the model treats it as structured context. Injection adds up to 3 attempts, ≤1500 tokens.

### 5.4 Dedup

`WarningDedup` tracks `(task_id, attempt_ids_shown_set, content_hash)`. The same warning content within the same task is shown at most once per 10 min.

### 5.5 Thresholds

- `warnThreshold` (combined score) default `0.70`.
- `semanticThreshold` (min cosine) default `0.72`. A row under this threshold from semantic is dropped before ranking — prevents noise when no attempt is actually similar.

---

## 6. Retrieval

### 6.1 `query_similar(queryContext)` — top-level contract

Input:
```kotlin
data class QueryContext(
    val projectId: ProjectId,
    val promptText: String?,          // current agent prompt if known
    val currentFiles: List<String>,   // files open / mentioned
    val errorSig: String?,            // if we know the failure we're trying to fix
    val currentTaskId: TaskId?,       // bias results to the same task
    val excludeAttemptIds: Set<AttemptId> = emptySet()
)
```

Output: `List<SimilarAttempt>` ranked, up to 3.

### 6.2 Parallel retrieval fanout

Three sub-queries run **in parallel**. All three always run. None is a fallback.

1. **Structured local** (`StructuredQuery.kt`):
   ```sql
   SELECT a.*, group_concat(DISTINCT ft.path) as paths,
          group_concat(DISTINCT o.error_sig) as error_sigs
   FROM attempts a
   LEFT JOIN file_touches ft ON ft.attempt_id = a.id
   LEFT JOIN outcomes o ON o.attempt_id = a.id
   WHERE a.id NOT IN (:exclude)
     AND (ft.path IN (:currentFiles)
          OR o.error_sig = :errorSig
          OR a.task_id = :currentTaskId)
   GROUP BY a.id
   LIMIT 50;
   ```
2. **Semantic local** (`SemanticQuery.kt`):
    - Compute query embedding if `promptText != null` (OpenAI call, ~80ms).
    - Load all `attempts.summary_embedding` rows WHERE `embedding_state = 'ready'`.
    - Compute cosine similarity in Kotlin (branchless, SIMD when available via `jdk.incubator.vector`).
    - Return top 50 with cosine ≥ `semanticThreshold`.
3. **Remote** (`RemoteQuery.kt`, only if `syncEnabled`):
    - Parallel: `POST /rest/v1/rpc/match_attempts_semantic` with query embedding, AND a structured REST query against `file_touches` / `outcomes`.
    - Returns matches authored by other team members.

### 6.3 Ranker (decision-embedded formula)

```kotlin
fun score(a: AttemptCandidate, ctx: QueryContext): Double {
    var s = 0.0
    // exact error signature match is the killer feature
    if (a.errorSigs.contains(ctx.errorSig)) s += 5.0
    // file overlap
    val overlap = a.paths.intersect(ctx.currentFiles).size
    s += 3.0 * overlap.coerceAtMost(3)
    // semantic
    a.semanticScore?.let { s += 2.0 * it }
    // same task bias
    if (a.taskId == ctx.currentTaskId) s += 1.0
    // recency: exponential decay, half-life 30 min
    val ageMin = (now() - a.endedAt.orElse(a.startedAt)) / 60_000.0
    s *= Math.pow(0.5, ageMin / 30.0) + 0.3  // floor at 0.3 to keep old hits retrievable
    // status weight: reverted/failed rank ABOVE accepted (what to warn about)
    s *= when (a.status) {
        REVERTED, FAILED -> 1.0
        ABANDONED -> 0.7
        ACCEPTED, SUPERSEDED -> 0.4
        IN_PROGRESS -> 0.2
    }
    return s
}
```

Dedup: if two candidates have same attempt_id (local + remote copy), prefer local. Remove duplicates by id.

Sort descending, take top 3, filter where combined score ≥ `warnThreshold`.

### 6.4 Timings budget

- Structured local: <5ms
- Semantic local (10K embeddings × 1536 dim cosine): <10ms
- Remote RPC: 150-400ms (network bound)
- Embedding call: ~80ms (single text-embedding-3-small)

All parallelized. Total query latency: dominated by remote/embedding (~400ms worst case). Warning balloon shows within 500ms of prompt submit — imperceptible gap.

---

## 7. Embeddings pipeline

### 7.1 Write path

Triggered by `AttemptStateMachine` on terminal transition:

```kotlin
fun onAttemptClosed(a: Attempt) {
    SummarizerJob.enqueue(a.id)
}

// in SummarizerJob (coroutine, bounded to 4 concurrent):
suspend fun process(attemptId: AttemptId) {
    val ctx = gatherContext(attemptId) // prompt, diffs, outcomes
    val summary = openAI.chatCompletion(
        model = "gpt-4o-mini",
        system = SUMMARY_SYSTEM_PROMPT,
        user = buildSummaryUserPrompt(ctx),
        maxTokens = 80
    ).trim().take(180)

    db.transaction {
        attemptRepo.setSummary(attemptId, summary)
        attemptRepo.setEmbeddingState(attemptId, PENDING)
    }
    try {
        val emb = openAI.embedding(model = "text-embedding-3-small", input = summary)
        db.transaction {
            attemptRepo.setEmbedding(attemptId, emb)
            attemptRepo.setEmbeddingState(attemptId, READY)
            outboxRepo.enqueue("attempt", attemptId, "update")
        }
    } catch (e: Exception) {
        attemptRepo.setEmbeddingState(attemptId, FAILED)
        // periodic retryer picks it up
    }
}
```

`SUMMARY_SYSTEM_PROMPT` (decision #19):
```
Summarize this code-change attempt in at most 180 characters.
Format: "<verb past tense> <what> in <where>; <outcome>; <status>."
Example: "Escaped apostrophes in UserRepository.search(); UserSearchIT::unicode and ::emoji failed; reverted."
Do not add commentary. Output the summary only.
```

### 7.2 Retry loop for FAILED embeddings

A separate coroutine runs every 30s:
```kotlin
while (active) {
    delay(30_000)
    attemptRepo.listByEmbeddingState(FAILED, limit=20).forEach { process(it.id) }
}
```

### 7.3 Read path (query embedding)

No caching. Every retrieval call that receives a non-null `promptText` runs one fresh OpenAI embedding call. If OpenAI is unreachable, semantic returns empty and structured/remote still fire.

### 7.4 Honest state (decision: "no stupid fallbacks")

- Attempts with `embedding_state != READY` are **excluded from semantic retrieval**. Never included with a zero vector or placeholder.
- Tool window footer shows `"N attempts awaiting embedding"` sourced from `SELECT COUNT(*) WHERE embedding_state IN ('pending','failed')`.
- No demo-mode stub that returns canned similar attempts. Demo uses real pre-seeded attempts.

---

## 8. MCP server

### 8.1 Target

- Node 24 LTS, TypeScript 6.0.
- `@modelcontextprotocol/sdk` 1.29+ (stable; v2 anticipated in Q1 2026 but not required).
- `better-sqlite3` 12.9+ (compiled native, shipped with the package).
- stdio transport only.

### 8.2 Launch

- In-IDE: `McpServerLauncher` in the plugin spawns `node dist/server.js` as a child process on plugin init. Piped stdio. One process per IDE instance.
- Standalone (for Codex CLI users): `npx @hindsight/mcp --project-db ~/.hindsight/<hash>.db`. User must set `HINDSIGHT_DB_PATH` env var or pass `--project-db`.

### 8.3 Package layout

```
mcp-server/
  package.json
  tsconfig.json
  src/
    server.ts                 # MCP entry, tool registration
    db.ts                     # better-sqlite3 + WAL + prepared stmts
    tools/
      recordIntent.ts
      recordOutcome.ts
      querySimilar.ts
      getEpisode.ts
      getFileHistory.ts
    embeddings.ts             # OpenAI client
    config.ts                 # env parsing
    types.ts                  # mirrors plugin data classes
  bin/
    hindsight-mcp             # shebang wrapper for npx
```

### 8.4 Tool catalog (JSON Schemas)

```typescript
// tools/recordIntent.ts
export const recordIntentTool = {
  name: "hindsight_record_intent",
  description:
    "Announce what the agent is about to attempt. Call BEFORE applying any changes. " +
    "Returns prior similar attempts — consider them before proceeding to avoid repeating failures.",
  inputSchema: {
    type: "object",
    required: ["prompt"],
    properties: {
      prompt: { type: "string", description: "The user's request or the agent's planned approach." },
      task_id: { type: "string", description: "UUID of an existing task to append to. Omit to start a new task." },
      current_files: {
        type: "array",
        items: { type: "string" },
        description: "Project-relative paths the agent plans to touch."
      },
      error_sig: { type: "string", description: "If fixing a known failure, provide its error signature." }
    }
  }
};

// Response:
interface RecordIntentResponse {
  task_id: string;
  attempt_id: string;
  similar: SimilarAttempt[];      // top 3
}
interface SimilarAttempt {
  attempt_id: string;
  status: "accepted" | "failed" | "reverted" | "abandoned" | "superseded";
  actor_name: string;
  summary: string;
  started_at: string;             // ISO-8601
  ended_at: string | null;
  paths: string[];
  error_sigs: string[];
  score: number;                  // combined ranker score
}
```

```typescript
// tools/recordOutcome.ts
export const recordOutcomeTool = {
  name: "hindsight_record_outcome",
  description: "Record the result of an attempt after running tests or builds.",
  inputSchema: {
    type: "object",
    required: ["attempt_id", "outcome_type"],
    properties: {
      attempt_id: { type: "string" },
      outcome_type: {
        type: "string",
        enum: ["tests_passed","tests_failed","build_failed","build_passed",
               "reverted","committed","manual_accept"]
      },
      error_sig: { type: "string" },
      severity: { type: "string", enum: ["low","medium","high"] },
      details: { type: "object", additionalProperties: true }
    }
  }
};
```

```typescript
// tools/querySimilar.ts
export const querySimilarTool = {
  name: "hindsight_query_similar",
  description:
    "Find prior attempts similar to the current situation. Use when planning a fix " +
    "for a bug, to discover whether the same issue has been attempted before.",
  inputSchema: {
    type: "object",
    properties: {
      prompt: { type: "string" },
      current_files: { type: "array", items: { type: "string" } },
      error_sig: { type: "string" },
      limit: { type: "integer", default: 3, maximum: 10 }
    }
  }
};
```

```typescript
// tools/getEpisode.ts — full attempt tree for a task
export const getEpisodeTool = {
  name: "hindsight_get_episode",
  description: "Return the full attempt lineage for a task — all attempts with parent/child relationships.",
  inputSchema: {
    type: "object",
    required: ["task_id"],
    properties: { task_id: { type: "string" } }
  }
};
```

```typescript
// tools/getFileHistory.ts
export const getFileHistoryTool = {
  name: "hindsight_get_file_history",
  description: "All prior attempts that touched a given file, across all tasks.",
  inputSchema: {
    type: "object",
    required: ["path"],
    properties: { path: { type: "string" }, limit: { type: "integer", default: 20 } }
  }
};
```

### 8.5 Concurrency & WAL

- MCP server opens SQLite with `better-sqlite3` in WAL mode.
- Writes (`record_intent`, `record_outcome`) use IMMEDIATE transactions.
- Plugin opens with `journal_mode=WAL` via JDBC. Both processes use short transactions. Busy timeout set to 5s on both sides.

### 8.6 Coordination with plugin

- The MCP server does NOT run its own attempt state machine. It writes raw events with `kind='agent_apply'` or `kind='annotation'`, and the plugin-side deriver (which watches events as they appear or re-runs on plugin poll) fills in attempt derivation.
- Alternative simpler approach adopted for hackathon: MCP server writes directly to `attempts` table for `record_intent`/`record_outcome` using the same Kotlin-equivalent derivation rules ported to TS. Since both components speak the same schema, this works. The TS port of `AttemptStateMachine` lives in `mcp-server/src/stateMachine.ts`, kept in sync by hand.

---

## 9. Sync worker

### 9.1 Lifecycle

Runs as a Kotlin coroutine scope owned by `HindsightAppService`:

```kotlin
class SyncWorker(private val settings: HindsightSettings, ...) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        scope.launch { reconcileOnBoot() }
        scope.launch { periodicDrain() }
    }

    suspend fun reconcileOnBoot() {
        if (!settings.syncEnabled || settings.supabaseUrl.isBlank()) return
        drain()
    }

    suspend fun periodicDrain() {
        while (isActive) {
            delay(30_000)
            if (settings.syncEnabled && settings.supabaseUrl.isNotBlank()) drain()
        }
    }

    suspend fun drain() {
        val pending = outboxRepo.listPending(limit = 100)
        for (row in pending) {
            try {
                pushOne(row)
                outboxRepo.markSynced(row.id)
            } catch (e: Exception) {
                outboxRepo.recordFailure(row.id, e.message)
            }
        }
    }

    fun onAttemptClosedFireAndForget(id: AttemptId) {
        scope.launch { drain() }
    }
}
```

### 9.2 Outbox enqueuing

Every write path that mutates a synced entity appends an outbox row in the same transaction. Writes that enqueue:

- `TaskRepository.insert / updateStatus` → `entity_type="task"`
- `AttemptRepository.insert / transition / setSummary / setEmbedding` → `entity_type="attempt"`
- `FileTouchRepository.upsert` → `entity_type="file_touch"`
- `OutcomeRepository.insert` → `entity_type="outcome"`

### 9.3 Supabase REST payloads

Projection (decision #11 + privacy default):

```kotlin
// For entity_type="attempt":
fun toSupabaseAttempt(a: Attempt, projectId: ProjectId, displayName: String): JsonObject {
    return buildJsonObject {
        put("id", a.id.value)
        put("project_id", projectId.value)
        put("task_id", a.taskId.value)
        put("parent_attempt_id", a.parentAttemptId?.value)
        put("actor_type", a.actorType.name.lowercase())
        put("actor_name", a.actorName)
        put("started_at", Instant.ofEpochMilli(a.startedAt).toString())
        put("ended_at", a.endedAt?.let { Instant.ofEpochMilli(it).toString() })
        put("status", a.status.name.lowercase())
        put("summary", a.summary)
        put("summary_embedding", a.summaryEmbedding?.let { "[${it.joinToString(",")}]" })
        put("file_count", a.fileCount)
        put("lines_added", a.linesAdded)
        put("lines_removed", a.linesRemoved)
        put("synced_by", displayName)
    }
}

// For entity_type="file_touch":
// deliberately omits line_ranges_json (decision #23)
```

Upsert via PostgREST:
```
POST /rest/v1/attempts?on_conflict=id
Prefer: resolution=merge-duplicates
apikey: <anon>
Authorization: Bearer <anon>
Content-Type: application/json

{ ...payload }
```

### 9.4 Failure handling

On network error, `recordFailure(outboxId, msg)` increments `attempt_count`, leaves `synced_at = NULL`. Next drain picks it up again. No exponential backoff (decision #13: simple is fine here).

### 9.5 Opt-in diff bodies

If `settings.includeDiffBodies = true`, sync worker additionally pushes `artifacts` rows of kind `diff` to a Supabase `artifacts` table. Off by default (privacy).

---

## 10. Supabase cloud projection (P3)

### 10.1 Provisioning

Each team creates their own Supabase project on app.supabase.com (free tier). For the demo, P3 provisions one and shares the URL + anon key + service-role-key-NEVER-shipped-anywhere via a shared doc.

### 10.2 DDL (`shared/supabase/migrations/0001_init.sql`)

```sql
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE projects (
  id          UUID PRIMARY KEY,                -- deterministic UUIDv5 from git remote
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
  summary_embedding  vector(1536),              -- decision #5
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
  -- deliberately no line_ranges_json (decision #23)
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
```

### 10.3 RPC for semantic search

```sql
CREATE OR REPLACE FUNCTION match_attempts_semantic(
  query_embedding vector(1536),
  project_id_filter uuid,
  match_count int DEFAULT 5,
  similarity_threshold float DEFAULT 0.72
) RETURNS TABLE (
  id uuid,
  task_id uuid,
  summary text,
  status text,
  actor_name text,
  started_at timestamptz,
  ended_at timestamptz,
  score float
)
LANGUAGE sql STABLE PARALLEL SAFE AS $$
  SELECT id, task_id, summary, status, actor_name, started_at, ended_at,
         1 - (summary_embedding <=> query_embedding) AS score
  FROM attempts
  WHERE project_id = project_id_filter
    AND summary_embedding IS NOT NULL
    AND 1 - (summary_embedding <=> query_embedding) >= similarity_threshold
  ORDER BY summary_embedding <=> query_embedding
  LIMIT match_count;
$$;
```

Dashboard calls via: `supabase.rpc('match_attempts_semantic', { query_embedding, project_id_filter, ... })`.

### 10.4 Embedding for dashboard search queries — Edge Function

```
supabase/functions/embed/index.ts
```

Receives `{ text: string }`, calls OpenAI `text-embedding-3-small` using `OPENAI_API_KEY` secret, returns `{ embedding: number[] }`. Dashboard never sees the OpenAI key.

### 10.5 Realtime

Enable Realtime replication on `attempts` and `outcomes` tables via the Supabase dashboard (or migration: `ALTER PUBLICATION supabase_realtime ADD TABLE attempts, outcomes;`).

Dashboard subscribes:
```typescript
supabase.channel('attempts-stream')
  .on('postgres_changes', { event: 'INSERT', schema: 'public', table: 'attempts',
      filter: `project_id=eq.${projectId}` },
      (payload) => { /* update UI */ })
  .subscribe();
```

### 10.6 Access model (decision #11)

- No Supabase Auth.
- Anon key has `SELECT/INSERT/UPDATE` on all 5 tables.
- The Supabase project itself IS the team boundary. Anyone with URL + anon key can read/write.
- RLS is **disabled** on these tables (team-level isolation is the project boundary).

This is a deliberate simplification for the hackathon. For a post-hackathon production build, reintroduce RLS keyed on a `team_id` column.

---

## 11. Next.js dashboard (P2)

### 11.1 Stack

- Next.js 16.2 (App Router), React 19.2, TypeScript 6.0.
- Tailwind CSS 4.2 (note: v4 replaces the PostCSS pipeline with a CSS-first config — no `tailwind.config.ts` by default; use `@import "tailwindcss"` in `globals.css`; customize via `@theme` block. Don't copy v3 config examples.)
- `@supabase/supabase-js` 2.103+.
- `@xyflow/react` 12.10+ — React Flow v12, the renamed `reactflow` package. Install with `npm i @xyflow/react`, import from `@xyflow/react`.
- `date-fns` 4.1 for relative times.
- Deployed to Vercel, auto-deploy from `main` branch.

### 11.2 Config

Env vars (set in Vercel + `.env.local`):
```
NEXT_PUBLIC_SUPABASE_URL=<team's Supabase url>
NEXT_PUBLIC_SUPABASE_ANON_KEY=<team's anon key>
```

For multi-team support (Sunday polish, not MVP): read from URL params `?supabase=...&key=...` and persist in `localStorage`. Single-team MVP uses env vars baked into the Vercel deploy.

### 11.3 Page map

```
app/
  layout.tsx                 # shell, Supabase provider
  page.tsx                   # "/" — projects list or auto-redirect if one project
  projects/
    [projectId]/
      page.tsx               # project overview
      tasks/
        [taskId]/
          page.tsx           # task episode + attempt graph
      attempts/
        [attemptId]/
          page.tsx           # single attempt detail
      search/
        page.tsx             # search UI
```

### 11.4 Key data fetches

```typescript
// projects/[projectId]/page.tsx (RSC)
async function ProjectOverview({ params }: { params: { projectId: string } }) {
  const supabase = createServerClient();
  const [tasks, stats] = await Promise.all([
    supabase.from('tasks').select('*').eq('project_id', params.projectId).order('created_at', { ascending: false }).limit(20),
    supabase.rpc('project_stats', { project_id_input: params.projectId }) // custom RPC, see below
  ]);
  return <ProjectOverviewClient initialTasks={tasks.data} stats={stats.data} projectId={params.projectId} />;
}
```

`project_stats` RPC returns:
```sql
CREATE OR REPLACE FUNCTION project_stats(project_id_input uuid)
RETURNS TABLE (
  failed_attempts_24h int,
  successful_pivots_24h int,
  top_dead_end_files jsonb,
  active_tasks int
)
LANGUAGE sql STABLE AS $$
  SELECT
    (SELECT COUNT(*)::int FROM attempts WHERE project_id = project_id_input
       AND status IN ('failed','reverted') AND started_at > NOW() - INTERVAL '24 hours'),
    (SELECT COUNT(*)::int FROM attempts a WHERE project_id = project_id_input
       AND status = 'accepted' AND started_at > NOW() - INTERVAL '24 hours'
       AND EXISTS (
         SELECT 1 FROM attempts sib WHERE sib.task_id = a.task_id
           AND sib.status IN ('failed','reverted'))),
    (SELECT jsonb_agg(row_to_json(t)) FROM (
       SELECT ft.path, COUNT(*) as fail_count
       FROM file_touches ft JOIN attempts a ON a.id = ft.attempt_id
       WHERE a.project_id = project_id_input AND a.status IN ('failed','reverted')
       GROUP BY ft.path ORDER BY COUNT(*) DESC LIMIT 5
     ) t),
    (SELECT COUNT(*)::int FROM tasks WHERE project_id = project_id_input AND status = 'ongoing');
$$;
```

### 11.5 Attempt graph component

`components/AttemptGraph.tsx` uses `@xyflow/react` (React Flow v12). Nodes = attempts, edges = `parent_attempt_id` relationships. Node color by status:
- `accepted` → green
- `failed` → red
- `reverted` → orange
- `abandoned` → gray
- `superseded` → blue
- `in_progress` → pulsing blue

Click node → navigate to `/attempts/[id]`.

### 11.6 Search page

Tabs: `Path` · `Symbol` · `Failing test` · `Error signature` · `Semantic`.

- Path / Symbol / Failing test / Error sig: plain PostgREST queries.
- Semantic: `POST supabase.functions.embed` → receive embedding → `supabase.rpc('match_attempts_semantic', ...)`.

### 11.7 Realtime integration

```typescript
useEffect(() => {
  const ch = supabase.channel(`project-${projectId}`)
    .on('postgres_changes',
        { event: '*', schema: 'public', table: 'attempts', filter: `project_id=eq.${projectId}` },
        (payload) => setAttempts(prev => applyRealtimeChange(prev, payload)))
    .subscribe();
  return () => { supabase.removeChannel(ch); };
}, [projectId]);
```

New attempts fade into the list; status changes animate the chip.

### 11.8 Empty states

- No attempts yet: "Start coding. Hindsight will fill in as your agent acts." with a link to the install guide.
- No Supabase configured: "Add `NEXT_PUBLIC_SUPABASE_URL` to view your team memory." with a link to Supabase setup doc.

---

## 12. Demo repo + priming (P3)

### 12.1 Demo repo (`demo/user-search-service`)

Tiny FastAPI service:

```
demo/user-search-service/
  pyproject.toml
  src/
    main.py                  # FastAPI app
    repository.py            # UserRepository with the buggy search
    models.py
  tests/
    test_search.py           # 6 tests, 2 failing on unicode+emoji
  README.md
```

`repository.py` has a naive search with apostrophe escaping that breaks on unicode inputs. The tests `test_search_unicode_name` and `test_search_emoji_in_name` fail.

### 12.2 Known wrong fixes (for priming)

P3 writes three .diff files that represent three "plausible but wrong" agent fixes:
- `priming/fix_a_manual_escape.diff` — manual apostrophe escape, still fails unicode
- `priming/fix_b_whitelist.diff` — whitelist-only input filter, rejects valid unicode
- `priming/fix_c_regex.diff` — regex replacement, breaks on emoji

Plus one right fix we apply during the demo:
- `priming/fix_correct_parameterized.diff` — parameterized query, passes all tests

### 12.3 Priming script (`priming/seed.py`)

Injects attempts into the local SQLite (and optionally Supabase via REST) so the demo doesn't require Alice to live-code three failed attempts:

```python
#!/usr/bin/env python3
"""Seed the local hindsight DB with a realistic prior-attempts history."""
import sqlite3, uuid, time, json
from pathlib import Path
from datetime import datetime, timedelta

DB = Path.home() / ".hindsight" / f"{sys.argv[1]}.db"  # project hash
NOW = int(time.time() * 1000)

def insert_task(conn, **kwargs):
    conn.execute("INSERT INTO tasks (...) VALUES (...)", (...))

# Seed: one task, three failed attempts by 'alice', each 2-3 days ago
# Attempts have realistic summaries + embeddings (pre-computed with OpenAI, cached)
```

Also writes the same rows to Supabase via REST (so Bob's demo pulls team memory that "came from Alice yesterday").

### 12.4 Demo script

**Total: 2:50.**

```
[0:00-0:20] Open IntelliJ with demo/user-search-service.
            Hindsight tool window visible, empty.
            "Codex fails at remembering what it tried 3 minutes ago. Watch."

[0:20-1:00] Prompt Codex: "fix the failing unicode tests in user search".
            Codex writes fix A (manual escape).
            Checkpoint auto-fires before apply.
            Tests run. 2 fail. Tool window shows Attempt A red.
            Revert via tool window action. Attempt A → reverted.

[1:00-1:30] Prompt again: "try a different approach".
            Codex starts writing fix B (whitelist).
            Balloon pops: "2 prior failed attempts touched UserRepository.search
            and both hit UserSearchIT::unicode." Chat context shows injection.
            Codex pivots mid-response to parameterized query approach.
            Apply. Tests green. Attempt B → accepted.

[1:30-2:15] "Now Bob opens the same repo on his machine."
            Switch IntelliJ to second profile (prepared). Fresh tool window.
            Prompt: "fix apostrophe handling".
            Balloon: "Alice's team attempt 2 days ago tried manual escaping
            and failed." — pulled from Supabase.
            Agent pivots before any edit.

[2:15-2:50] "And here's the team-level view." Open hindsight.vercel.app.
            Project overview: "12 failed attempts this week, 3 pivots,
            UserRepository.search hotspot."
            Click task → attempt graph. All three attempts visible.
            Search "UserSearchIT::unicode" → every time that test failed.
            "Local-first by default, team memory when you want it. Apache 2.0.
            Ships as a JetBrains plugin, an MCP server, and a Next.js dashboard."
```

---

## 13. Configuration & deployment

### 13.1 Plugin settings UI

Settings → Tools → Hindsight:

```
Display name:           [Shazil Farukh            ]  (used as synced_by)
Supabase URL:           [https://xxx.supabase.co    ]  (blank = local only)
Supabase anon key:      [••••••••••••••••••••        ]  (PasswordSafe)
OpenAI API key:         [••••••••••••••••••••        ]  (PasswordSafe)

[✓] Enable cloud sync
[ ] Include full diff bodies in sync (default off)

Advanced:
  Warn threshold (0-1):     [0.70]
  Semantic threshold (0-1): [0.72]
  Default tool scope:       [Current task ▾]

[Test connection]  [Save]
```

### 13.2 Environment variables expected

**MCP server child process:**
- `HINDSIGHT_DB_PATH` — absolute path to SQLite file
- `HINDSIGHT_OPENAI_API_KEY` — passed down from plugin (for embeddings in queries)
- `HINDSIGHT_PROJECT_ID` — UUIDv5 of git remote

**Vercel (dashboard):**
- `NEXT_PUBLIC_SUPABASE_URL`
- `NEXT_PUBLIC_SUPABASE_ANON_KEY`

**Supabase Edge Function (`embed`):**
- `OPENAI_API_KEY` (Supabase secret)

### 13.3 First-run flow

1. User installs plugin.
2. Plugin opens a welcome wizard: "Paste your OpenAI API key to enable summaries + retrieval."
3. Optional: "Paste your team's Supabase URL + anon key to enable team memory."
4. Plugin creates `~/.hindsight/<project_hash>.db` on first file opened in a VCS-tracked project.
5. MCP server child spawned. Tool window appears.

---

## 14. Work division

### IDE-side scope
- JetBrains plugin: all modules under §2.2
- Local SQLite: schema, migrations, repositories (§3)
- Attempt derivation state machine (§4)
- Warning balloon + chat injection (§5)
- Retrieval (structured + semantic local, ranker, Supabase RPC client call-out) (§6)
- Embeddings pipeline + summarizer job (§7)
- MCP server: all of §8
- Sync worker: all of §9

### P2 — Dashboard (Next.js on Vercel)
- Scaffold Next.js 16.2 project, Tailwind 4.2, TS 6 config
- Deploy to Vercel from hour 2, auto-deploy on main
- All four pages per §11.3
- Attempt graph component (React Flow) (§11.5)
- Search page with all five tabs (§11.6)
- Realtime subscriptions (§11.7)
- Empty states, loading skeletons, error boundaries
- Coordinates with P3 on Supabase schema & RPCs

### P3 — Cloud infra + demo assets
- Provision Supabase project, set up all 5 tables + RPCs per §10
- Enable pgvector, Realtime, Edge Function `embed`
- Write `shared/supabase/migrations/0001_init.sql` + `0002_rpcs.sql`
- Build demo repo (FastAPI user-search service) per §12.1
- Write priming script + seed embeddings cache per §12.3
- Coordinate with the IDE-side scope on fixture JSON (at kickoff hour 1)
- Record demo video, write pitch deck, prepare the two-profile IntelliJ setup for demo
- Stress-test end-to-end flow Sunday morning

### Integration contract (all three agree at kickoff)

The canonical fixture JSON — committed as `shared/fixture.json` at hour 1 — is what P1/P2/P3 all build against until real data flows:

```json
{
  "project": {
    "id": "2f6f5c50-1a88-5f9d-9e27-0e6c6e6b4c1a",
    "name": "user-search-service",
    "repo_url": "github.com/hindsight-demo/user-search-service"
  },
  "tasks": [
    {
      "id": "018f2a3c-7a10-7b00-9c00-000000000001",
      "project_id": "2f6f5c50-...",
      "title": "Fix unicode apostrophe bug in user search",
      "source": "codex",
      "branch": "bugfix/apostrophe",
      "status": "ongoing",
      "created_at": "2026-04-18T14:25:00.000Z"
    }
  ],
  "attempts": [
    {
      "id": "018f2a3c-7a10-7b00-9c00-000000000010",
      "project_id": "2f6f5c50-...",
      "task_id": "018f2a3c-7a10-7b00-9c00-000000000001",
      "parent_attempt_id": null,
      "actor_type": "agent",
      "actor_name": "codex",
      "started_at": "2026-04-18T14:25:05.000Z",
      "ended_at":   "2026-04-18T14:27:30.000Z",
      "status": "reverted",
      "summary": "Escaped apostrophes in UserRepository.search(); UserSearchIT::unicode and ::emoji failed; reverted.",
      "file_count": 1,
      "lines_added": 12,
      "lines_removed": 3,
      "synced_by": "alice@demo"
    }
  ],
  "file_touches": [
    {
      "id": "018f2a3c-7a10-7b00-9c00-000000000100",
      "attempt_id": "018f2a3c-7a10-7b00-9c00-000000000010",
      "path": "src/repository.py",
      "symbol": "UserRepository.search",
      "change_kind": "edit",
      "added_lines": 12,
      "removed_lines": 3
    }
  ],
  "outcomes": [
    {
      "id": "018f2a3c-7a10-7b00-9c00-000000001000",
      "attempt_id": "018f2a3c-7a10-7b00-9c00-000000000010",
      "outcome_type": "tests_failed",
      "severity": "high",
      "error_sig": "7a3f2e81b9c4d5a6",
      "created_at": "2026-04-18T14:27:28.000Z",
      "details_json": {
        "failing_tests": ["test_search_unicode_name", "test_search_emoji_in_name"]
      }
    }
  ]
}
```

Changes to this shape after hour 1 require all three to ack.

---

## 15. Repo layout

**Two git repos.** Rationale: the plugin derives `project_id` from the normalized git remote URL (decision #8). If the demo target lives inside the main monorepo, it inherits Hindsight's own remote and its attempts get mis-keyed. The demo must be its own repo so it has its own project identity — which is also how "Alice's machine" and "Bob's machine" will both see the same project in the team-memory demo beat.

### Repo 1 — `hindsight` (monorepo: the product)

```
hindsight/
├── plugin/                       # IDE-side
│   ├── build.gradle.kts
│   ├── src/main/kotlin/...       # §2.2
│   └── src/main/resources/
│       ├── META-INF/plugin.xml
│       └── sql/schema.v1.sql
├── mcp-server/                   # IDE-side
│   ├── package.json
│   ├── tsconfig.json
│   └── src/...                   # §8.3
├── dashboard/                    # P2 (Vercel root directory = dashboard/)
│   ├── package.json
│   ├── next.config.js
│   ├── tailwind.config.ts
│   └── app/...                   # §11.3
├── priming/                      # P3
│   ├── seed.py
│   ├── fix_a_manual_escape.diff
│   ├── fix_b_whitelist.diff
│   ├── fix_c_regex.diff
│   └── fix_correct_parameterized.diff
├── shared/                       # all
│   ├── fixture.json              # the contract (§14)
│   └── supabase/
│       └── migrations/
│           ├── 0001_init.sql     # §10.2
│           └── 0002_rpcs.sql     # §10.3, §11.4
├── docs/
│   ├── SPEC.md                   # this document
│   ├── DEMO.md                   # §12.4 expanded
│   └── ARCHITECTURE.md           # diagrams + sequences
└── LICENSE                       # Apache 2.0
```

### Repo 2 — `hindsight-demo-user-search` (demo target)

```
hindsight-demo-user-search/
├── pyproject.toml
├── README.md                     # "Seeded bug for Hindsight demo"
├── src/
│   ├── main.py                   # FastAPI app
│   ├── repository.py             # naive search with apostrophe bug
│   └── models.py
└── tests/
    └── test_search.py            # 6 tests; 2 failing on unicode+emoji
```

Lives under the `hindsight-demo` GitHub org/user. Cloned independently by judges. Owned by P3.

### Deployment notes

- **Vercel** deploys `dashboard/` from Repo 1. Set *Root Directory* = `dashboard/` in Vercel project settings.
- **JetBrains Marketplace** takes the built zip from `plugin/build/distributions/` of Repo 1.
- **npm** publishes `@hindsight/mcp` from `mcp-server/` of Repo 1 (Sunday-post-demo housekeeping, not required for demo).
- **Supabase** migrations in `shared/supabase/migrations/` of Repo 1 apply via Supabase CLI (`supabase db push`).

---

## Appendix A — Locked decisions

All 24 decisions below are approved and binding. If any turns out to be wrong during build, call it out explicitly — don't silently drift.

| # | Decision | Chosen | Why |
|---|---|---|---|
| 1 | Sync worker runtime | Kotlin coroutine inside plugin | One process, no IPC, no second runtime to package |
| 2 | MCP server process | Node, stdio, plugin-spawned; also npx-runnable | MCP spec blesses stdio for local; zero extra install for IDE users |
| 3 | ID format | UUIDv7 everywhere | Sortable AND standard; no client/server type mismatch |
| 4 | Timestamps | epoch ms in SQLite, TIMESTAMPTZ in Postgres | SQLite has no native timestamp; ms for sub-second ordering |
| 5 | Embedding model | text-embedding-3-small, 1536-dim float32 | Overkill already for 180-char summaries; cheap |
| 6 | Error signature | sha1(normalize(error_text))[:16] | Stable across cosmetic diffs, short enough to eyeball |
| 7 | Local semantic search | Pure-Kotlin cosine on BLOBs, no sqlite-vec | Avoid native-extension packaging trap; <10ms at 10K vectors |
| 8 | Project identity | Normalized git remote URL → UUIDv5, fallback root SHA | Covers 95% of cases zero-setup |
| 9 | Agent detection | API → heuristic → manual override | Layered so we never have zero signal; manual is stage safety net |
| 10 | Revert definition | Explicit action OR file-hash match OR VCS rollback | Narrow, non-magical, explainable in one sentence |
| 11 | Team auth | One Supabase project per team, no auth, no RLS | Project boundary IS the access boundary; zero auth code |
| 12 | Realtime | Supabase Realtime on attempts + outcomes | Free, flashy, 10 lines of code, demo magic |
| 13 | Sync cadence | Event-triggered + 30s drain + boot reconcile | Covers happy path, transient failure, crash recovery |
| 14 | Warning surface | Balloon + chat injection (both) | Balloon for human, injection for agent, same data |
| 15 | Timeline scope | Current task default, dropdown to expand | Matches where attention is |
| 16 | Demo repo | Python FastAPI user-search service | Most universally readable language for mixed judges |
| 17 | IDE target | IntelliJ IDEA Ultimate 2026.1+ only (build 261+) | AI Assistant ships there; no cross-IDE Gradle fiddling |
| 18 | Artifact cap | 256KB post-zstd, truncate with marker | Prevents pathological diffs blowing SQLite |
| 19 | Summary format | ≤180 chars, prescribed verb-what-where-outcome-status | Consistent summaries → consistent embeddings |
| 20 | Checkpoints | Auto before every agent_apply + manual action | Gives revert detection a clean anchor |
| 21 | Artifact kinds | prompt/diff/test_output/build_output/stack_trace/note; no snapshots | Git + Local History handle snapshots for free |
| 22 | Attempt state machine | 6 states, 5 legal transitions, enforced at write | Makes UI color logic trivial; prevents bad data |
| 23 | file_touches.line_ranges | Local only, stripped at sync | Useful locally, sensitive for cloud projection |
| 24 | What gets embedded | Only the 180-char summary | Curated & consistent; no diff/prompt noise |

---

## Appendix B — Formulas & normalizations

### B.1 Error signature normalization (decision #6)

```kotlin
fun normalizeErrorText(raw: String): String =
    raw.lineSequence()
       .filter { it.isNotBlank() }
       .map { stripAnsi(it) }
       .map { it.replace(Regex("""[A-Za-z]:[\\/][\w/\\.-]+"""), "<path>") }        // Windows paths
       .map { it.replace(Regex("""/[\w/\\.-]+"""), "<path>") }                    // Unix paths
       .map { it.replace(Regex(""":\d+(:\d+)?"""), ":<n>") }                      // line numbers
       .map { it.lowercase() }
       .sorted()
       .joinToString("\n")

fun errorSigOf(raw: String): String =
    Hashing.sha1().hashString(normalizeErrorText(raw), UTF_8).toString().substring(0, 16)
```

For test failures specifically:
```kotlin
fun errorSigFromTestFailures(failing: List<String>): String =
    Hashing.sha1().hashString(failing.sorted().joinToString("|"), UTF_8).toString().substring(0, 16)
```

### B.2 Project identity (decision #8)

```kotlin
private val HINDSIGHT_NAMESPACE = UUID.fromString("c3b2d9e4-5f7a-4e2b-9a1d-6c7d8e9f0a1b")

fun projectIdFor(project: Project): ProjectId {
    val remote = gitRemoteUrl(project)?.let(::normalizeGitRemote)
    val seed = remote ?: gitRootCommitSha(project) ?: project.basePath ?: project.name
    return ProjectId(UuidV5.generate(HINDSIGHT_NAMESPACE, seed).toString())
}

fun normalizeGitRemote(url: String): String {
    return url
        .replace(Regex("""^git@([^:]+):"""), "$1/")   // git@github.com:foo → github.com/foo
        .replace(Regex("""^https?://"""), "")
        .removeSuffix(".git")
        .lowercase()
}
```

### B.3 Cosine similarity (decision #7)

```kotlin
fun cosine(a: FloatArray, b: FloatArray): Float {
    require(a.size == b.size) { "dim mismatch" }
    var dot = 0f; var na = 0f; var nb = 0f
    for (i in a.indices) {
        dot += a[i] * b[i]
        na += a[i] * a[i]
        nb += b[i] * b[i]
    }
    return if (na == 0f || nb == 0f) 0f else (dot / (sqrt(na) * sqrt(nb)))
}
```

For 10K+ vectors, optional SIMD path via `jdk.incubator.vector` (falls back to scalar if module unavailable).

---

## Appendix C — Open TODOs

Deliberately left for the build:

- Exact class name of JetBrains AI Assistant's agent-action listener (decision #9 layer 1). Find at project init and wire.
- Confirm whether Codex in JetBrains AI Assistant can be pointed at a locally-registered MCP tool server. If yes, register `hindsight-mcp` as a local tool provider (it's already runnable). If no, the MCP server still serves Codex CLI users outside the IDE.
- ivfflat `lists=100` in the pgvector index is a reasonable default for ≤10K rows; retune only if search feels slow.

---

*Spec locked. Start building.*