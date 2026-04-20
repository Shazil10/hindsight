# Hindsight — status

Comprehensive snapshot of what's built across the **plugin + MCP server + sync contract**. Written against the state in `main` as of build 0.1.0.

Canonical spec: [OG_SPEC.md](OG_SPEC.md). Deltas from canon: [DECISIONS.md](DECISIONS.md).

---

## Executive summary

Hindsight is an **agent attempt memory system**. It remembers every meaningful coding attempt — who tried what, whether tests passed, whether it was reverted — and surfaces that history back to the *next* agent call so AI coding tools stop re-proposing dead ends.

Three cooperating pieces, all local-first by default, optionally team-synced via Supabase:

1. **JetBrains plugin** — captures events, derives attempts, shows the timeline + warnings, pushes to Supabase.
2. **MCP server** — exposes the same memory to any MCP-aware agent (Codex, Claude Desktop, Codex CLI) over stdio.
3. **AGENTS.md template** — project-root instruction file that makes the agent reliably consult memory across model tiers.

All three share one SQLite file per project at `~/.hindsight/<sha1(project_id)[:16]>.db`, WAL mode, concurrent-safe.

---

## Architecture at a glance

```
┌─ Developer workstation ────────────────────────────────────────────┐
│                                                                    │
│  ┌─ Any IntelliJ Platform IDE ─────────────┐                       │
│  │  (WebStorm / PyCharm / IDEA / GoLand...) │                       │
│  │                                         │                       │
│  │  ┌─ Hindsight plugin (Kotlin) ────────┐ │  ┌─ Hindsight MCP ──┐ │
│  │  │                                    │ │  │  (Node, stdio)   │ │
│  │  │ • Document / test / VCS listeners  │ │  │                  │ │
│  │  │ • Attempt state machine + deriver  │ │  │  record_intent   │ │
│  │  │ • Tool window + toolbar            │ │  │  record_outcome  │ │
│  │  │ • Summarizer (OpenAI) + embeddings │ │  │  query_similar   │ │
│  │  │ • Sync worker (Supabase REST)      │ │  │  get_episode     │ │
│  │  │ • PasswordSafe for API keys        │ │  │  get_file_history│ │
│  │  └──────────────┬─────────────────────┘ │  └────────┬─────────┘ │
│  └───────────────── │ ─────────────────────┘            │           │
│                     ▼                                   ▼           │
│   ┌───────────────────────────────────────────────────────────────┐ │
│   │    ~/.hindsight/<sha1(project_id)[:16]>.db  (SQLite, WAL)     │ │
│   │    9 tables — tasks, attempts, events, artifacts,             │ │
│   │    file_touches, outcomes, task_links, sync_outbox,           │ │
│   │    schema_version                                             │ │
│   └───────────────────────────────┬───────────────────────────────┘ │
│                                   │                                  │
└─────────────────────────────────── │ ─────────────────────────────── ┘
                                    │ sync_worker (30s drain + boot)
                                    │ HTTPS upsert via Supabase PostgREST
                                    ▼
                ┌──────────────────────────────────────┐
                │   Supabase (team-owned project)      │
                │   • tasks, attempts, file_touches,   │
                │     outcomes, projects               │
                │   • pgvector + Realtime              │
                │   • match_attempts_semantic RPC      │
                │   • embed Edge Function (OpenAI)     │
                └──────────────────────────────────────┘
```

---

## What's built

| Layer | Files | LoC | Status |
|---|---|---|---|
| **Plugin** — 11 packages | 55 `.kt` files | ~3,400 | ✅ builds, `verifyPlugin` passes |
| **MCP server** — 5 tools + pipeline | 14 `.ts` files | ~900 | ✅ typechecks, MCP-Inspector-verified |
| **Supabase schema** (teammate PR) | 2 `.sql` migrations + 1 Edge Function | ~200 | ✅ applied, anon key read/write works |
| **Docs** | `README.md`, `docs/*.md`, `templates/AGENTS.md` | — | ✅ |
| **Plugin artifact** | `hindsight-plugin-0.1.0.zip` | 25 MB | ✅ installable via *Plugins → Install from Disk* |

### Plugin source layout

```
plugin/src/main/kotlin/com/hindsight/
├── HindsightAppService.kt           — app-level lifecycle marker
├── HindsightProjectService.kt       — project-scoped: DB, repos, hooks, scope, sync
├── HindsightProjectActivity.kt      — post-startup eager-init hook
├── actions/
│   └── HindsightActions.kt          — Tools → Hindsight → Start/Close/Checkpoint/Revert/Mark
├── attempts/
│   ├── AttemptStateMachine.kt       — enforces spec §4.1 transitions
│   ├── AttemptDeriver.kt            — §4.2 inline derivation
│   ├── CheckpointManager.kt         — VFS snapshot, 500-file cap
│   └── RevertDetector.kt            — file-overlap heuristic per decision #10
├── config/
│   ├── HindsightSettings.kt         — PersistentStateComponent
│   ├── HindsightSecrets.kt          — PasswordSafe wrapper
│   └── HindsightConfigurable.kt     — Settings → Tools → Hindsight
├── events/
│   ├── EventBus.kt                  — in-process pub/sub
│   ├── EventWriter.kt               — tx-wrapped append + deriver
│   ├── ActorDetector.kt             — heuristic + MCP window signal
│   └── hooks/
│       ├── DocumentEditHook.kt      — 5s debounced DocumentListener
│       ├── TestRunHook.kt           — SMTRunnerEventsListener
│       └── VcsHook.kt               — Git4Idea repo-state listener
├── retrieval/
│   ├── QueryModels.kt               — QueryContext / AttemptCandidate / RankedAttempt
│   ├── Cosine.kt                    — pure-Kotlin cosine
│   ├── StructuredQuery.kt           — SQL-based file/err-sig/task overlap
│   ├── SemanticQuery.kt             — in-memory cosine over READY embeddings
│   ├── Ranker.kt                    — combined score per spec §6.3
│   └── RemoteQuery.kt               — Supabase match_attempts_semantic RPC call
├── store/
│   ├── Db.kt                        — JDBC + WAL + busy-timeout
│   ├── Schema.kt                    — loads schema.v1.sql from resources
│   ├── Migrations.kt                — version tracking + idempotent DDL
│   ├── repositories/
│   │   ├── Jdbc.kt                  — shared ResultSet / PreparedStatement helpers
│   │   ├── TaskRepository.kt
│   │   ├── AttemptRepository.kt
│   │   ├── EventRepository.kt
│   │   ├── ArtifactRepository.kt
│   │   ├── FileTouchRepository.kt
│   │   ├── OutcomeRepository.kt
│   │   ├── TaskLinkRepository.kt
│   │   └── SyncOutboxRepository.kt
│   └── types/
│       ├── Ids.kt                   — inline value classes, UUIDv7 generator
│       ├── Enums.kt                 — wire-format enums for all 11 enum types
│       ├── Entities.kt              — data classes for each table
│       ├── Payloads.kt              — sealed EventPayload (9 variants)
│       └── Json.kt                  — kotlinx-serialization codec
├── summarize/
│   ├── OpenAIClient.kt              — ktor-client chat + embedding
│   └── SummarizerJob.kt             — enqueue + retry, pulls intent from annotations
├── sync/
│   ├── ProjectIdentity.kt           — normalized git remote → UUIDv5, sha1 → db filename
│   ├── SupabaseClient.kt            — ktor-client upsert + RPC
│   ├── OutboxProjections.kt         — local row → Supabase JSON shape
│   ├── OutboxProcessor.kt           — drain with dependency-order sort
│   └── SyncWorker.kt                — coroutine: boot reconcile + 30s drain + on-event
├── tasks/
│   └── TaskManager.kt               — §4.3 one-ongoing-per-project invariant
├── ui/
│   └── HindsightToolWindow.kt       — toolbar + status bar + list + detail
└── util/
    ├── Hashing.kt                   — SHA-1 / SHA-256 hex
    ├── ErrorSig.kt                  — §B.1 normalized signature
    └── Zstd.kt                      — 256KB-cap compress w/ truncation marker
```

### MCP server source layout

```
mcp-server/src/
├── server.ts                        — MCP SDK init, tool registration, stdio
├── config.ts                        — env + CLI flag parsing
├── db.ts                            — better-sqlite3 open + WAL pragmas
├── uuidv7.ts                        — Kotlin-matching UUIDv7
├── stateMachine.ts                  — TS port of AttemptStateMachine
├── embeddings.ts                    — OpenAI embeddings fetch
├── retrieval.ts                     — port of structured + semantic + ranker
├── toolContext.ts                   — shared {db, config, embed} injected into tools
├── types.ts                         — all 7 response types
└── tools/
    ├── recordIntent.ts              — REQUIRED before edits
    ├── recordOutcome.ts             — after tests/builds/commits
    ├── querySimilar.ts              — read-only search
    ├── getEpisode.ts                — all attempts in a task
    └── getFileHistory.ts            — prior attempts touching a file
```

---

## Data model

### Local SQLite (9 tables)

| Table | Role | Rows synced to Supabase? |
|---|---|---|
| `schema_version` | Tracks v1 | No |
| `projects` *(implicit)* | N/A locally; Supabase-side | Auto-upserted on first drain |
| `tasks` | One per user intent / session | ✅ |
| `attempts` | Derived, one per discrete trial | ✅ |
| `events` | Append-only source of truth | ❌ (local only) |
| `artifacts` | Diffs / test output / prompts (zstd) | ❌ unless `includeDiffBodies=true` |
| `file_touches` | Per-file change rows | ✅ (without `line_ranges_json`, per decision #23) |
| `outcomes` | tests_passed / tests_failed / reverted / etc. | ✅ |
| `task_links` | Inferred similarity edges | ❌ (local only) |
| `sync_outbox` | Queue of pending Supabase writes | ❌ (internal) |

### State machine

```
      ┌─────────────┐
 ────►│ IN_PROGRESS │──────────┐
      └──────┬──────┘          │
             │                 │
      ┌──────┼──────┬──────────┼──────────┐
      ▼      ▼      ▼          ▼          ▼
  ACCEPTED FAILED REVERTED ABANDONED  (none)
      │
      ▼
  SUPERSEDED
```

Enforced in `AttemptStateMachine.kt`. Mirrored in `stateMachine.ts` for MCP-side writes.

| From | Legal next states |
|---|---|
| `in_progress` | `accepted`, `failed`, `reverted`, `abandoned` |
| `accepted` | `superseded` |
| `failed` / `reverted` / `abandoned` / `superseded` | **terminal** |

### Transition triggers (what causes each)

| Trigger | Effect | For demo |
|---|---|---|
| Git commit on a non-throwaway branch touching the attempt's files | `in_progress → accepted` | *manual click during demo: Tool window → Close ✓* |
| `test_run` or `build_run` outcome with `failed: > 0` | `in_progress → failed`, opens sibling `in_progress` | *automatic from test hook* |
| `revert` event whose `filesAffected` overlap the attempt's touches | `in_progress|accepted → reverted`, opens sibling | *manual click: Tool window → Revert* |
| `task_end` while open attempt has no outcome | `in_progress → abandoned` | *manual click: Tool window → Close ✗* |
| Idle timeout (deferred) | Would fire `task_end(resolution=abandoned)` automatically | Narrate this in the pitch; not built |
| Later accepted attempt touches the same files | Prior `accepted → superseded` | Automatic from deriver |

Spec §2.5 maps more IDE signals (git push, local-history rollback) to these state transitions. For the hackathon demo those are manually clicked; the narrative is *"in production this becomes automatic; for the demo we're exposing the buttons so you see it happen."*

---

## Event flow — from keystroke to memory

```
User types in editor
    │
    ▼  DocumentListener fires (debounced 5s idle)
DocumentEditHook.flush()
    │  builds TouchedFile list with SHA-256 hashes
    ▼
HindsightProjectService.eventWriter.writeNew(HUMAN_EDIT | AGENT_APPLY)
    │  same transaction:
    │   1. events.insert
    │   2. deriver.deriveFromEvent → finds or creates current Attempt
    │   3. fileTouches.insert (with sync_outbox enqueue)
    │   4. attempts.updateCounts (with sync_outbox enqueue)
    │   5. eventBus.publish  → WarningManager, ToolWindow, SyncWorker
    ▼
WarningManager (async)
    │  parallel fan-out: StructuredQuery + SemanticQuery + RemoteQuery
    │  Ranker merges + scores + filters by warnThreshold
    │  WarningDedup checks 10-min window
    ▼
WarningBalloon.show()   ← user sees it

─── simultaneously ───

SyncWorker.onEntityChanged()
    │  30s periodic drain also running
    ▼
OutboxProcessor.drain()
    │  1. ensure `projects` row (one-time per session)
    │  2. sort pending by entity type order: TASK → ATTEMPT → FILE_TOUCH → OUTCOME
    │  3. upsert each to Supabase PostgREST
    │  4. markSynced or recordFailure
    ▼
Supabase (tables update, Realtime fires)
    │
    ▼
Dashboard (teammate's scope) renders live
```

The equivalent agent-side path is identical except the top half: instead of DocumentListener, Codex calls `hindsight_record_intent` over MCP stdio, MCP creates the attempt + annotation event directly in SQLite, and the `similar[]` response flows back to Codex which then writes code, triggering the normal DocumentEditHook path that attaches file_touches to the MCP-created attempt.

---

## Integration contract: plugin ↔ MCP ↔ Supabase

### Plugin ↔ MCP
Both open the same SQLite file in WAL mode with `busy_timeout=5000`. They share the same 9-table schema and the same state machine. Coordinations live in:
- `HindsightProjectService.ioScope` — Kotlin coroutine scope owned by the project service, cancels on dispose.
- `ActorDetector.markAgentWindow()` — in-memory signal (plugin-process-local). MCP could write a sentinel to a file in `~/.hindsight/` if we wanted cross-process detection; deferred.

### Plugin ↔ Supabase
REST via PostgREST with anon key. Upserts use `?on_conflict=id` + `Prefer: resolution=merge-duplicates,return=minimal`. RPC call for `match_attempts_semantic`. Sync worker is the only caller.

Dependency ordering in drain: `TASK → ATTEMPT → FILE_TOUCH → OUTCOME`. This avoids FK-violation failures when an `attempt` hasn't yet landed remotely but its `file_touches` already queued.

### MCP ↔ agent host
stdio protocol via `@modelcontextprotocol/sdk@^1.29`. 5 tools registered in `server.ts`. Each tool returns JSON-text content. Failures surface as `isError: true` with message text.

---

## Config & secrets

### Plugin (per-user, PasswordSafe-backed)
Settings → Tools → Hindsight:

- **Display name** — used as `synced_by` on attempts pushed to Supabase.
- **OpenAI API key** — stored in `PasswordSafe` (OS keychain: macOS Keychain / Windows Credential Manager / Linux libsecret).
- **Supabase URL** — plain field, no secret.
- **Supabase anon key** — `PasswordSafe`.
- **Enable cloud sync** — off disables the sync worker entirely.
- **Include full diff bodies in sync** — off by default (privacy); when on, would project `artifacts` too (wiring deferred).
- **Warn threshold** / **Semantic threshold** — 0.70 / 0.72 defaults, tunable via spinner.

### MCP server (env vars, only when standalone)
Plugin-spawned MCP is deferred; for now the MCP runs standalone under WebStorm's Settings → Tools → AI Assistant → MCP panel, configured with:

```json
{
  "mcpServers": {
    "hindsight": {
      "command": "node",
      "args": ["/absolute/path/to/mcp-server/dist/server.js"],
      "env": {
        "HINDSIGHT_DB_PATH": "/Users/<you>/.hindsight/<hash>.db",
        "HINDSIGHT_PROJECT_ID": "<uuidv5-from-idea.log>",
        "HINDSIGHT_OPENAI_API_KEY": "sk-..."
      }
    }
  }
}
```

### AGENTS.md
Ships as a template at [templates/AGENTS.md](../templates/AGENTS.md) for users to drop into their own repo root. Makes even weaker models (GPT-5.2 medium, Haiku) reliably call the Hindsight tools per-turn by forcing the workflow as persistent context.

---

## Concrete demo-visible behaviors

| Behavior | How it manifests | Notes |
|---|---|---|
| Agent calls MCP before editing | "Run command `mcp.hindsight.hindsight_record_intent`" block in Codex chat | With AGENTS.md + hardened tool descriptions, reliable across GPT-5.4 and 5.2 |
| Prior attempts surfaced to agent | `similar: [{...}]` in tool response; Codex's reply often references summaries | Quality depends on summary specificity — summarizer now pulls `intent:` annotations for richer context |
| Warning balloon (human-facing) | Top-right notification with top-ranked prior attempt | Fires on `agent_apply` events; dedupe window 10 min |
| Tool window live-updates | New rows appear as events land; summary + embedding flip after terminal transition | Subscribes to EventBus |
| Sync to Supabase | Rows appear in Supabase Table Editor within 30 s | Dependency-ordered upsert; FKs satisfied |
| Team memory | Teammate's reverted attempt flows through `match_attempts_semantic` RPC on remote query | Only with Supabase configured |

---

## What's deferred (consciously)

These are all listed in [DECISIONS.md](DECISIONS.md) and [ARCHITECTURE.md](ARCHITECTURE.md):

- **Plugin auto-launches MCP as child process.** Spec §8.2. Today you register MCP in the host's MCP panel.
- **Gutter icons on files with prior failures.** Listed in spec §2.8; additive.
- **Scope dropdown in the tool window** (current task / current file / all history). UI has a single "all attempts in project" view.
- **Git commit auto-closes matching task** with resolution=success / VCS rollback auto-writes revert event. Spec §2.5 rows 5-6. Demo clicks these manually.
- **Idle detection auto-closes task as abandoned.** Narrated as "in production" but not built.
- **Artifacts sync when `includeDiffBodies=true`.** Column projection exists but `artifacts` type not enqueued.
- **`AGENTS.md` prompt-template / MCP prompts feature.** Harder enforcement beyond the static file.
- **Rich error_sig tuning for non-test failures.** Today only test-failure sigs are consistently generated.

---

## Honest self-assessment

**Works end-to-end, proven:**
- Plugin + MCP + Supabase pipeline verified with real GPT-5.4 and 5.2 calls
- Cross-session memory works (new Codex chat saw prior reverted attempts via `record_intent`)
- Summarizer + embeddings populate attempts with 1536-float vectors
- `verifyPlugin` passes JetBrains binary-compat check
- Sync worker drains successfully, dependency-ordered

**Weakest area and what improved it:**
- Summaries were too generic ("attempted changes; reverted") to give agents pivot signal. Summarizer now ingests the `intent:` annotation from `record_intent` + per-file change_kind + outcome details, producing specific summaries that name functions and approaches.

**What the demo actually proves:**
1. The infrastructure works end-to-end across two agent sessions in two different models.
2. Memory survives across chat sessions for a single user.
3. Supabase projection gives the team-memory story credibility (you can show Alice's reverted attempt on Bob's machine).
4. Tool descriptions + AGENTS.md reliably drive MCP adoption on weaker models.

**What the demo doesn't yet measure:**
- Token / time savings in a real workflow (we'd need instrumentation).
- Value for tasks that *don't* pattern-match to prior work (by design, retrieval returns nothing there).
