# Hindsight — Setup & Testing

Practical developer guide for the plugin + MCP server. Dashboard / Supabase setup lives elsewhere.

---

## Prerequisites

| Tool | Version | Notes |
|---|---|---|
| **JDK** | 21 (Temurin or similar LTS) | `java -version` should report 21.x.x |
| **Gradle** | 8.14+ (bundled via `./gradlew`) | No system Gradle needed — wrapper provides it |
| **Node.js** | 24 LTS | For MCP server development |
| **npm** | 10+ | Ships with Node 24 |
| **sqlite3 CLI** | any recent | Optional — handy for inspecting the DB |
| **A JetBrains IDE** | 2026.1+ | For installing the built plugin. WebStorm, IDEA, PyCharm, GoLand, RustRover, CLion, PhpStorm all work. |

You do **not** need any JetBrains IDE installed to build or dev-iterate the plugin — `./gradlew runIde` downloads its own sandbox automatically.

---

## Key flow / secret handling

- **OpenAI key + Supabase anon key** live in the IDE's `PasswordSafe` (OS keychain: macOS Keychain / Windows Credential Manager / Linux libsecret). Entered once in *Settings → Tools → Hindsight*. Never written to XML settings or disk in plaintext.
- **Supabase URL** and **display name** live in plain persistent settings (not secret).
- **MCP child process** receives secrets via env vars (`HINDSIGHT_OPENAI_API_KEY`) when the plugin spawns it. Standalone MCP users (outside IDE) set their own env.

| Variable | Who sets it | Consumed by |
|---|---|---|
| `HINDSIGHT_DB_PATH` | Plugin (child-spawn) or user shell | MCP server |
| `HINDSIGHT_OPENAI_API_KEY` | Plugin (from PasswordSafe) or user shell | MCP server embeddings |
| `HINDSIGHT_PROJECT_ID` | Plugin (child-spawn) or user shell | MCP server |
| OpenAI key (PasswordSafe) | User via Settings UI | Plugin summarizer + embeddings |
| Supabase anon key (PasswordSafe) | User via Settings UI | Plugin sync worker |
| `NEXT_PUBLIC_SUPABASE_URL` / `_ANON_KEY` | Vercel env / `.env.local` | Dashboard (P2 scope) |

For standalone MCP testing outside the IDE: copy `mcp-server/.env.example` to `mcp-server/.env` and fill in (see MCP section below).

---

## Plugin — dev loop

### First run (downloads WebStorm sandbox, ~1 GB, cached once)

```bash
cd plugin
./gradlew runIde
```

This launches a fresh **WebStorm 2026.1** window with the Hindsight plugin loaded. Allow 5–10 minutes the first time — Gradle downloads the IDE dependency. Subsequent runs start in ~20 seconds.

### Switching the sandbox IDE

Edit one line in [plugin/build.gradle.kts](../plugin/build.gradle.kts):

```kotlin
intellijPlatform {
    webstorm("2026.1")               // current default
    // intellijIdeaCommunity("2026.1")  // free, platform-only
    // intellijIdeaUltimate("2026.1")   // AI Assistant included
    // pycharmCommunity("2026.1")
    // goland("2026.1")
    ...
}
```

The **produced plugin .zip** loads on any IntelliJ Platform IDE regardless of which one you picked for the sandbox. The target only affects where `runIde` spawns.

### Common Gradle tasks

```bash
./gradlew compileKotlin       # compile plugin sources
./gradlew buildPlugin         # produce plugin/build/distributions/hindsight-*.zip
./gradlew verifyPlugin        # JetBrains' binary-compat check against 2026.1
./gradlew runIde              # launch sandbox IDE
./gradlew test                # run unit tests (once we add them)
```

### Installing the built zip in your real IDE

1. `./gradlew buildPlugin`
2. In your JetBrains IDE: *Settings → Plugins → ⚙ → Install Plugin from Disk*
3. Point at `plugin/build/distributions/hindsight-0.1.0.zip`
4. Restart the IDE

---

## Stage 1 smoke test

**What Stage 1 delivers:** Plugin loads, settings panel works, DB auto-opens on project start, schema is applied.

**Steps:**

1. **Launch sandbox**
   ```bash
   cd plugin && ./gradlew runIde
   ```

2. **Plugin present in UI**
   - In the sandbox WebStorm that opens, *Help → About* should list "Hindsight 0.1.0".
   - *Settings → Plugins* → *Installed* tab should show Hindsight enabled.

3. **Settings panel**
   - *Settings → Tools → Hindsight* should open a form with: Display name, OpenAI API key, Supabase URL, Supabase anon key, Enable cloud sync, Include full diff bodies, Warn/Semantic thresholds.
   - Paste a dummy OpenAI key like `sk-test`, click *Apply*, close and reopen the Settings dialog — the key should **not** appear in plaintext (it's in PasswordSafe). Just seeing the masked password field re-populated means it persisted.

4. **DB bootstrap**
   - Open any git-backed project in the sandbox IDE (or import a folder).
   - Run in a terminal:
     ```bash
     ls ~/.hindsight/
     ```
   - You should see a file like `a1b2c3d4e5f67890.db`. The 16-hex-char name is `sha1(project_id)[:16]`.

5. **Schema applied**
   ```bash
   sqlite3 ~/.hindsight/<that-file>.db '.tables'
   ```
   Should print: `artifacts attempts events file_touches outcomes schema_version sync_outbox task_links tasks`.

   ```bash
   sqlite3 ~/.hindsight/<that-file>.db 'SELECT version FROM schema_version;'
   ```
   Should print `1`.

6. **IDE log (optional)**
   - *Help → Show Log in Finder* → open `idea.log`, search for `Hindsight`. You should see lines like:
     - `Hindsight application service initialized.`
     - `Hindsight project_id=... (seed: git-remote)` (or `project-path` if the project isn't a git repo)
     - `Hindsight DB ready at /Users/you/.hindsight/....db`

**Expected time:** 5–15 minutes on first run (sandbox download); ~30 s on subsequent runs.

**If any step fails:** grab the error from `idea.log` and the exact step it failed on. Most common issues are environment-related (wrong JDK, firewall blocking JetBrains CDN for the sandbox download).

---

## Stage 2 smoke test

**What Stage 2 delivers:** Events get captured from editor/test/git activity and the plugin derives attempts in real time. Manual actions let you start/close tasks, checkpoint, revert, and re-label edit actors.

**Steps:**

1. `./gradlew runIde` → sandbox opens.

2. Open any git-backed project (or clone a small one).

3. **Start a task** via *Tools → Hindsight → Start Task*. Give it a title like "smoke test". A toast confirms.

4. **Edit a file** — type some lines, delete some, save. Wait 5+ seconds after the last keystroke (the document hook is debounced).

5. **Query the DB** in a terminal:
   ```bash
   DB=~/.hindsight/$(ls ~/.hindsight/ | head -1)
   sqlite3 "$DB" 'SELECT kind, actor, payload_json FROM events ORDER BY ts;'
   ```
   Expect rows for: `task_start` and `human_edit`.

6. **Check attempts**:
   ```bash
   sqlite3 "$DB" 'SELECT id, status, actor_type, actor_name, file_count, lines_added, lines_removed FROM attempts;'
   ```
   Expect one `in_progress` attempt with your edit counts.

7. **Run a test** (any project with Jest/Vitest/Mocha/pytest/JUnit):
   ```bash
   sqlite3 "$DB" 'SELECT outcome_type, severity, error_sig FROM outcomes;'
   ```
   Expect a `tests_passed` or `tests_failed` row.

8. **Commit something** with git → another row appears in `events` with `kind='annotation'` carrying the new branch + SHA.

9. **Close the task** via *Tools → Hindsight → Close Task as Successful* (or Abandoned). `attempts.status` transitions to `accepted` / `abandoned`; `tasks.status` → `closed_success` / `closed_abandoned`.

10. **Try the Mark-as-Agent action** to re-label your last edit:
    ```bash
    sqlite3 "$DB" "SELECT actor FROM events WHERE kind='human_edit' ORDER BY ts DESC LIMIT 1;"
    ```
    Before action: your display name. After action: `agent:<name>`.

**What you're verifying:** end-to-end event → derivation → attempt-state-machine flow works without needing an agent at all. Stage 3 adds warnings; Stage 5 adds the MCP so Codex can drive attempts from its side.

---

## Stage 5 smoke test — MCP server

**What Stage 5 delivers:** the MCP server exposes all 5 tools (`hindsight_record_intent`, `hindsight_record_outcome`, `hindsight_query_similar`, `hindsight_get_episode`, `hindsight_get_file_history`), ported state machine + retrieval to TypeScript, stdio transport ready for Codex / Claude Desktop / MCP Inspector.

**Steps:**

1. Build:
   ```bash
   cd mcp-server
   npm install
   npm run build
   ```

2. Find your project's DB hash:
   ```bash
   ls ~/.hindsight/         # pick the *.db file for the project you want
   ```

3. **Interactive — MCP Inspector** (recommended):
   ```bash
   HINDSIGHT_DB_PATH=~/.hindsight/<hash>.db \
   HINDSIGHT_PROJECT_ID=<uuid-from-ide-log> \
   npx @modelcontextprotocol/inspector node dist/server.js
   ```
   A browser UI opens. Call `hindsight_query_similar` with a prompt → see live results from your local attempts.

4. **Wire into Codex CLI / Claude Desktop** by adding an entry to the host's MCP config (see [mcp-server/README.md](../mcp-server/README.md) for the exact JSON shape).

5. **Smoke-test from Codex in JetBrains AI Chat:** set Codex to agent mode, ask it to call `hindsight_record_intent` with a prompt. You should see the tool call in the chat, and the response JSON should include a `similar` array (possibly empty on an empty DB).

## MCP server — dev loop

```bash
cd mcp-server
npm install
npm run build            # emits dist/server.js
HINDSIGHT_DB_PATH=~/.hindsight/<hash>.db node dist/server.js
```

For interactive testing, use the MCP inspector:

```bash
npx @modelcontextprotocol/inspector node dist/server.js
```

---

## Stage 6 smoke test — sync worker

**What Stage 6 delivers:** outbox auto-drains to Supabase every 30 s when sync is on; remote semantic retrieval fires alongside local for cross-user warnings.

**Requires:** a Supabase project (from your teammate) — URL + anon key.

**Steps:**

1. In IDE: *Settings → Tools → Hindsight* — paste Supabase URL + anon key, keep *Enable cloud sync* checked, click *Apply*.

2. Create some activity locally (Start Task, edit files, run tests). Rows land in `sync_outbox` with `synced_at=NULL`.

3. Wait up to 30 s. Verify drain:
   ```bash
   sqlite3 ~/.hindsight/<hash>.db \
     "SELECT entity_type, COUNT(*) FROM sync_outbox WHERE synced_at IS NULL GROUP BY entity_type;"
   ```
   Should show zero rows or very few (the current in-flight batch).

4. In Supabase SQL editor (or `psql`), confirm rows arrived:
   ```sql
   SELECT id, status, actor_name, synced_by, synced_at FROM attempts ORDER BY synced_at DESC LIMIT 5;
   ```

5. For **cross-user retrieval:** have a teammate on a different machine work against the same Supabase. Their attempts flow into your remote-query results. Trigger a `hindsight_record_intent` via MCP or a warning balloon via an `agent_apply` — the `similar[]` list should include their attempt_ids even though you've never cached them locally.

**If sync is stuck:**
```bash
sqlite3 ~/.hindsight/<hash>.db \
  "SELECT last_error, attempt_count FROM sync_outbox WHERE synced_at IS NULL LIMIT 5;"
```

---

## Troubleshooting

### `runIde` fails with "Could not resolve webstorm"
- Check your internet / VPN. The IntelliJ CDN (`download.jetbrains.com`) must be reachable.
- `./gradlew runIde --info` shows which resolver step fails.

### Plugin doesn't show up in the sandbox
- Verify the sandbox window is the one Gradle spawned, not your daily IDE.
- `./gradlew clean runIde` to force a fresh sandbox.

### SQLite file doesn't appear
- The DB is created on `ProjectActivity.execute` (project-open). Open a project, wait a second.
- Check `~/.hindsight/` actually exists as a directory; the plugin auto-creates it.

### "Class not found: git4idea.repo.GitRepositoryManager"
- Only happens on IDEs without Git4Idea bundled (extremely rare). Plugin falls back to project basePath for project_id derivation — harmless, but opens an issue.

### PasswordSafe won't save on headless test systems
- PasswordSafe falls back to file-based encrypted storage if no OS keychain is available. No action needed.

---

## Adding to `~/.claude/` or other agent config

*(For users who want Codex CLI or Claude Desktop to use the standalone MCP.)*

### Claude Desktop
Edit `~/Library/Application Support/Claude/claude_desktop_config.json`:

```json
{
  "mcpServers": {
    "hindsight": {
      "command": "node",
      "args": ["/absolute/path/to/hindsight/mcp-server/dist/server.js"],
      "env": {
        "HINDSIGHT_DB_PATH": "/Users/you/.hindsight/<hash>.db",
        "HINDSIGHT_OPENAI_API_KEY": "sk-..."
      }
    }
  }
}
```

### Codex CLI (when applicable)
Codex CLI MCP config varies by version; consult `codex --help mcp` or the project's README.
