# Architecture

Reflects the built system, not the speculative original. Canonical spec: [OG_SPEC.md](OG_SPEC.md). Deltas: [DECISIONS.md](DECISIONS.md).

---

## Process topology

```
┌─ Developer workstation ────────────────────────────────────────────┐
│                                                                    │
│  ┌─ Any IntelliJ Platform IDE ─────────────┐                       │
│  │  (WebStorm / PyCharm / IDEA / GoLand...)│                       │
│  │                                         │                       │
│  │  ┌─ Hindsight plugin (Kotlin) ────────┐ │  ┌─ Hindsight MCP ──┐ │
│  │  │                                    │ │  │  (Node, stdio)   │ │
│  │  │ • Document / test / VCS listeners  │ │  │                  │ │
│  │  │ • Attempt state machine + deriver  │ │  │  record_intent   │ │
│  │  │ • Tool window, balloon, settings   │ │  │  record_outcome  │ │
│  │  │ • Summarizer (OpenAI) + embeddings │ │  │  query_similar   │ │
│  │  │ • Sync worker (Supabase REST)      │ │  │  get_episode     │ │
│  │  │ • Coroutine IO scope               │ │  │  get_file_history│ │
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
                │   • pgvector, Realtime on            │
                │     attempts + outcomes              │
                │   • RPC match_attempts_semantic      │
                │   • Edge function embed/ (OpenAI)    │
                └──────────────┬───────────────────────┘
                               │ Realtime WebSocket
                               ▼
                ┌──────────────────────────────────────┐
                │   Next.js dashboard (Vercel)         │
                │   hindsight.vercel.app               │
                └──────────────────────────────────────┘
```

---

## Data flow

- **Plugin writes** every captured event to local SQLite (source of truth). Inline `AttemptDeriver` derives/updates attempts in the same transaction.
- **MCP server writes** agent-initiated rows — `record_intent` creates tasks/attempts directly in the same SQLite. Uses the TypeScript port of the state machine (`mcp-server/src/stateMachine.ts`), which must match the Kotlin version.
- **Both processes** open SQLite in WAL mode with `busy_timeout=5000` to share writes safely. Writes are short; contention is rare.
- **Sync worker** reads `sync_outbox` in 30s drain cycles, projects rows to Supabase shape, upserts via REST. Never blocks the main flow; failures retry on the next cycle.
- **Retrieval** runs **three parallel sub-queries**: local structured (SQL on `file_touches` / `outcomes` / `tasks`), local semantic (in-memory cosine over READY embeddings), and remote (`match_attempts_semantic` RPC). Ranker merges and scores.
- **Dashboard** reads directly from Supabase via anon key and subscribes to Realtime for live updates.

---

## Integration surfaces

### Agent ↔ plugin
Agents talk via **MCP tools**, not via an IDE extension point — this is the key simplification vs. the original spec (see DECISIONS.md D-002). When an MCP-aware agent like Codex calls `hindsight_record_intent` before editing, it receives the similar-prior-attempts payload as tool output and can factor that into its next response. Works in any host that speaks MCP: JetBrains AI Assistant, Claude Desktop, Codex CLI.

The plugin's `WarningBalloon` is the *human-facing* backup — it fires post-hoc on `agent_apply` events so a user who bypassed MCP still sees the warning.

### Plugin ↔ MCP
Same SQLite file. No IPC, no shared memory. Both attempt state machines must agree — kept in sync by manual review of `AttemptStateMachine.kt` ↔ `stateMachine.ts`.

### Plugin ↔ Supabase
REST via PostgREST (`/rest/v1/{table}`) for upserts, RPC (`/rest/v1/rpc/{fn}`) for semantic search. Anon key + `Prefer: resolution=merge-duplicates` for idempotent upserts. Sync worker is the only caller.

---

## Key modules

### plugin/ (Kotlin)

| Package | Role |
|---|---|
| `com.hindsight` | App & project services, startup activity |
| `com.hindsight.config` | Settings (PersistentStateComponent), secrets (PasswordSafe), configurable UI |
| `com.hindsight.store` | JDBC Db + migrations + schema.v1.sql; repositories per entity |
| `com.hindsight.store.types` | IDs (inline value), enums, sealed EventPayload, UuidV7 generator |
| `com.hindsight.events` | EventBus (subscribe/publish), EventWriter (tx-wrapped append), ActorDetector, hooks/ |
| `com.hindsight.events.hooks` | DocumentEditHook (debounced), TestRunHook (SMTRunner), VcsHook (Git4Idea) |
| `com.hindsight.attempts` | AttemptStateMachine, AttemptDeriver (spec §4.2), CheckpointManager, RevertDetector |
| `com.hindsight.tasks` | TaskManager (one-ongoing-per-project invariant) |
| `com.hindsight.retrieval` | StructuredQuery, SemanticQuery, RemoteQuery, Ranker, Cosine |
| `com.hindsight.summarize` | OpenAIClient (ktor), SummarizerJob (queue + retry) |
| `com.hindsight.warn` | WarningManager (EventBus listener), WarningBalloon, WarningDedup |
| `com.hindsight.sync` | SupabaseClient, OutboxProjections, OutboxProcessor, SyncWorker, ProjectIdentity |
| `com.hindsight.ui` | HindsightToolWindow (factory + timeline + detail) |
| `com.hindsight.actions` | 7 actions in Tools → Hindsight group |
| `com.hindsight.util` | Hashing, ErrorSig, Zstd |

### mcp-server/ (TypeScript)

| File | Role |
|---|---|
| `server.ts` | MCP SDK init, tool registration, stdio transport, dispatch |
| `db.ts` | better-sqlite3 open + WAL pragmas |
| `config.ts` | Env + CLI flag parsing |
| `uuidv7.ts` | Matching UUIDv7 generator |
| `stateMachine.ts` | Port of Kotlin AttemptStateMachine — must stay in sync |
| `embeddings.ts` | OpenAI embeddings fetch |
| `retrieval.ts` | Port of structured + semantic + ranker |
| `toolContext.ts` | Shared `{db, config, embed}` injected into tools |
| `tools/*.ts` | Five tool specs + handlers |

---

## Things we deferred on purpose

- **AI Assistant chat-injection** — dropped per DECISIONS D-002; MCP tool output is stronger and IDE-agnostic.
- **Gutter icons** for prior-failure files — Stage 4 could include this; deferred for polish.
- **Rich tool-window scope selector** — only "all attempts in project" today; per-task / per-file dropdown is additive.
- **Compilation status hook** (`CompilationStatusListener`) — only meaningful on JVM IDEs; WebStorm doesn't have it. JS/TS failures flow through TestRunHook instead.
- **LineMarkerProvider for line-level warnings** — needs PSI symbol resolution; listed as "Appendix C open TODO" in the spec.
- **`artifacts` sync when `includeDiffBodies=true`** — the plumbing exists, but the projection for `artifacts` is not yet wired into the outbox. Enabling it is a small follow-up.

---

## Failure modes & graceful degradation

- **No OpenAI key** → summarizer leaves attempts without summaries (`embedding_state = 'none'`); semantic retrieval skips those. Structured retrieval still works. No user-visible error.
- **No Supabase URL / key** → sync worker's `drain()` short-circuits; remote query returns empty map. Local warnings still fire.
- **OpenAI timeout** → 15s request timeout on embedding calls; the warning pipeline has a 2s ceiling beyond which it falls through to structured-only.
- **MCP subprocess dies** (when plugin spawns it) → restart logic planned for Stage 7+; today a stale child just means the plugin keeps writing to SQLite and local warnings still fire.
- **Supabase down** → sync_outbox rows accumulate; next successful drain catches up. `synced_at` remains null; `attempt_count` increments.
- **Schema drift** between plugin and MCP → both verify `schema_version = 1` on open; mismatch is an explicit error on migrate.
