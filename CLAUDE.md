# Hindsight Repo Instructions

This file mirrors `AGENTS.md` so the same repo guidance is available across tools.

## Scope

Primary scope of this repo:

- JetBrains plugin
- local SQLite schema and storage layer
- attempt derivation and warning logic
- MCP server
- sync worker contracts
- repo docs and setup flow

## Working rules

- Preserve the locked implementation spec in `docs/SPEC.md`.
- Treat `shared/fixture.json` as the initial integration contract unless the team agrees to update it.
- Prefer additive scaffolding over speculative implementation.
- Keep local-first behavior as the default.
- Do not introduce fake demo stubs presented as production behavior.

## Testing guidance

- Dev loop: `cd plugin && ./gradlew runIde` launches a **WebStorm 2026.1 sandbox** (downloads on first run; no local IDE install required). See [docs/SETUP.md](docs/SETUP.md) for the full flow.
- Plugin loads on **any IntelliJ Platform IDE** (WebStorm, PyCharm, IDEA Community/Ultimate, GoLand, RustRover, CLion, PhpStorm) per [docs/DECISIONS.md](docs/DECISIONS.md) D-001. Target swappable via one line in `plugin/build.gradle.kts`.
- `./gradlew buildPlugin` produces the distributable `.zip`; install via *Plugins → Install from Disk*.
- WebStorm is also where `mcp-server/` TypeScript work happens (`npm install`, `npm run build`).
- Integration with JetBrains AI Assistant / Codex happens through the MCP server (not IDE extension points) per DECISIONS.md D-002.

