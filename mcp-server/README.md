# Hindsight MCP Server

MCP server exposing Hindsight's attempt memory to any MCP-aware agent (Codex, Claude, etc.) over stdio. Reads/writes the same SQLite file the JetBrains plugin uses (`~/.hindsight/<project_hash>.db`).

## Tools

| Name | Purpose |
|---|---|
| `hindsight_record_intent` | **Call before any edit.** Creates an attempt, runs retrieval, returns up to 3 similar prior attempts. If a failed/reverted attempt matches your plan, pivot. |
| `hindsight_record_outcome` | Record tests/build/commit result for an attempt. Transitions attempt status per the state machine. |
| `hindsight_query_similar` | Read-only retrieval. Same ranker as `record_intent` but doesn't create state. |
| `hindsight_get_episode` | Full attempt lineage for a task. |
| `hindsight_get_file_history` | Every prior attempt touching a given file. |

Full response shapes in [src/types.ts](src/types.ts).

## Install & build

```bash
cd mcp-server
npm install
npm run build
```

Output: `dist/server.js` (the MCP entry point).

## Run standalone

Either set env vars or pass CLI flags. Flags override env.

```bash
# Env-var form
export HINDSIGHT_DB_PATH=~/.hindsight/<hash>.db
export HINDSIGHT_PROJECT_ID=<uuidv5-of-git-remote>
export HINDSIGHT_OPENAI_API_KEY=sk-...
node dist/server.js

# Flag form
node dist/server.js --project-db ~/.hindsight/<hash>.db --project-id <uuid>
```

For **Codex CLI / Claude Desktop / any MCP host**, config typically looks like:

```json
{
  "mcpServers": {
    "hindsight": {
      "command": "node",
      "args": ["/absolute/path/to/hindsight/mcp-server/dist/server.js"],
      "env": {
        "HINDSIGHT_DB_PATH": "/Users/you/.hindsight/<hash>.db",
        "HINDSIGHT_PROJECT_ID": "<uuid>",
        "HINDSIGHT_OPENAI_API_KEY": "sk-..."
      }
    }
  }
}
```

Copy `.env.example` → `.env` for a starting point.

## Interactive testing

[MCP Inspector](https://github.com/modelcontextprotocol/inspector) gives you a UI for calling tools:

```bash
npx @modelcontextprotocol/inspector node dist/server.js
```

Point its env sidebar at `HINDSIGHT_DB_PATH` and `HINDSIGHT_PROJECT_ID`, then call the tools from the UI.

## Without an OpenAI key

`hindsight_record_intent` and `hindsight_query_similar` still work — they fall back to structured retrieval (file path + error signature + same task) and skip semantic. Results are usually still useful; you just lose the "similar intent phrased differently" matches.

## How does this share state with the plugin?

Both open the same SQLite DB in WAL mode with a 5-second busy timeout. The plugin owns IDE-side event capture (edits, test runs, git), the MCP owns agent-driven events (intent, outcome). They never touch each other's rows in ways that conflict. The attempt state machine lives in both codebases and must agree — see [src/stateMachine.ts](src/stateMachine.ts) and the Kotlin `AttemptStateMachine.kt`.

## Package ID

`@hindsight/mcp` (unpublished during hackathon). `bin.hindsight-mcp` → `dist/server.js` so you can wire it into agents that expect a binary name.
