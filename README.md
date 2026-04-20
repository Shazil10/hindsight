# Hindsight

**Attempt memory for AI coding agents.** Local-first by default, team-synced via your team's own Supabase project.

> Git records what got merged. Hindsight records what got reverted.

---

## Live dashboard

[hindsight-frontend-sigma.vercel.app](https://hindsight-frontend-sigma.vercel.app/) — live attempt feed, failure stats, attempt graph, and search by error signature.

---

## What this is

A JetBrains plugin + MCP server pair that remembers every coding attempt — agent or human — and warns the next attempt when it's about to repeat a prior failure. Works in any IntelliJ Platform IDE (WebStorm, PyCharm, IDEA Community/Ultimate, GoLand, RustRover, CLion, PhpStorm).

Three demo beats the system targets:

1. **Intra-session warn.** Agent tries fix A → fails → reverts. Agent tries fix B → Hindsight fires a balloon / injects the warning into the MCP tool response → agent pivots → tests pass.
2. **Cross-user warn.** Different teammate on the same bug → Hindsight surfaces "Alice tried this 2 days ago, unicode tests failed" via the team's Supabase.
3. **Dashboard.** Project overview with aggregate failure stats, attempt graphs, search by error signature. Live-updated via Realtime.

---

## Repo layout

```
plugin/          # JetBrains plugin — event capture, attempt derivation,
                 # warnings, tool window, sync worker, settings
mcp-server/      # Node/TS MCP server exposing the same memory to agents
                 # (Codex, Claude, any MCP host)
shared/
  fixture.json   # integration contract / demo seed data
docs/
  OG_SPEC.md     # original locked spec (do not rewrite)
  DECISIONS.md   # deltas from OG_SPEC with rationale
  SETUP.md       # dev loop + stage smoke tests
  ARCHITECTURE.md
  HACKATHON.md
  SPEC.md        # pointer to OG_SPEC + DECISIONS
```

Teammate-owned:
- `dashboard/` — Next.js 16.2 on Vercel
- `shared/supabase/` — Postgres migrations + pgvector RPCs
- `priming/` — demo seed + scripts

---

## Quick start (plugin dev)

Prereqs: JDK 21, Node 24. No JetBrains IDE needs to be installed locally — the Gradle wrapper fetches a sandbox automatically.

```bash
cd plugin
./gradlew runIde
```

This launches a WebStorm 2026.1 sandbox with Hindsight loaded. Open any git-backed project → Settings → Tools → Hindsight to configure → your `~/.hindsight/<project_hash>.db` file appears on first project open.

Full walkthrough with stage-by-stage smoke tests: [docs/SETUP.md](docs/SETUP.md).

To install the built `.zip` into a daily-driver IDE: `./gradlew buildPlugin` → *Settings → Plugins → ⚙ → Install from Disk*.

---

## Quick start (MCP server)

```bash
cd mcp-server
npm install
npm run build
HINDSIGHT_DB_PATH=~/.hindsight/<hash>.db npm run start
```

Wire into Codex CLI / Claude Desktop — see [mcp-server/README.md](mcp-server/README.md) for the JSON config shape.

---

## Environment & key handling

Secrets (OpenAI, Supabase anon key) live in the IDE's **PasswordSafe** (OS keychain). Non-secret settings (display name, Supabase URL, thresholds) persist to `hindsight.xml`. Env vars only matter for the standalone MCP path.

| Where | Variable | Notes |
|---|---|---|
| Plugin settings panel | OpenAI key, Supabase URL, Supabase anon key, display name | Paste once; PasswordSafe handles the rest. |
| MCP child (spawned by plugin) | `HINDSIGHT_DB_PATH`, `HINDSIGHT_PROJECT_ID`, `HINDSIGHT_OPENAI_API_KEY` | Plugin sets these itself. |
| MCP standalone | Same three env vars, or `--project-db`/`--project-id` CLI flags | See [mcp-server/.env.example](mcp-server/.env.example). |
| Dashboard (Vercel) | `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY` | Not in this scope. |

More detail: [docs/SETUP.md § Key flow](docs/SETUP.md#key-flow--secret-handling).

---

## Implementation spec

- **Canonical spec:** [docs/OG_SPEC.md](docs/OG_SPEC.md). Never edited.
- **Deltas from canon:** [docs/DECISIONS.md](docs/DECISIONS.md). Appended when decisions diverge — currently: universal IDE support, drop AI-Assistant chat injection (MCP is primary), WebStorm as dev sandbox target, demo target swapped to a web project.
- **Architecture diagram:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

---

## Using Hindsight in your own project

Hindsight ships three cooperating pieces that together make agent memory work in any repo:

1. **The JetBrains plugin** — install the `.zip` in any IntelliJ-Platform IDE. It captures events, runs the state machine, syncs to Supabase.
2. **The MCP server** — point your agent (Codex in JetBrains AI Assistant, Claude Desktop, Codex CLI, any MCP host) at `mcp-server/dist/server.js` so the agent itself can read + write memory.
3. **An `AGENTS.md`** — drop [templates/AGENTS.md](templates/AGENTS.md) into your project root so the agent consistently uses the Hindsight tools on every task, regardless of which model you're running.

The `AGENTS.md` layer matters because stronger models (e.g. GPT-5.4 high) call the MCP autonomously, but smaller models can forget. A persistent instruction file eliminates the variance.

## Status

| Component | Status |
|---|---|
| Plugin foundation (DB, settings, repos, utilities) | ✅ Built |
| Event capture + attempt derivation | ✅ Built |
| Retrieval, ranker, warning balloon, embeddings pipeline | ✅ Built |
| Tool window timeline | ✅ Built |
| MCP server (5 tools + state machine port) | ✅ Built |
| Sync worker + Supabase REST client + remote query | ✅ Built |
| Packaging (`buildPlugin` .zip) | ⏳ Stage 8 |
| Dashboard | teammate scope |
| Supabase schema + RPCs + Edge Function | teammate scope |
| Demo repo + priming | teammate scope |

---

## License

Apache 2.0. See [LICENSE](LICENSE).
