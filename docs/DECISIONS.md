# Hindsight Implementation Decisions — deltas from `docs/OG_SPEC.md`

Living index of intentional divergences from the locked spec in [OG_SPEC.md](OG_SPEC.md). Each entry points at the spec section it amends and records the rationale. Entries are appended; `OG_SPEC.md` itself is never rewritten.

---

## D-001: Universal IntelliJ Platform plugin, not IDEA Ultimate-only

**Amends:** OG_SPEC §2.1, §17 (decision #17).

**OG says:** "IntelliJ IDEA Ultimate 2026.1+ only. AI Assistant ships there; no cross-IDE Gradle fiddling."

**Delta:** Plugin declares only `<depends>com.intellij.modules.platform</depends>`, making it loadable on **any IntelliJ Platform product** — WebStorm, PyCharm, IDEA Community & Ultimate, GoLand, RustRover, CLion, PhpStorm, DataGrip, RubyMine. The produced `.zip` is the same artifact for all of them.

**Why:** JetBrains AI Assistant is no longer Ultimate-exclusive (runs in WebStorm on the Free plan with Codex as the agent backend) and it natively supports MCP tool calls. The single technical reason for Ultimate-only has evaporated. Broader IDE coverage is essentially free.

**How to apply:** Plugin code uses only platform APIs — no imports from `com.intellij.ml.llm.*`, no Ultimate- or WebStorm-exclusive modules. VCS integration via `Git4Idea` is present in Community, WebStorm, and Ultimate alike. Any time a contributor is tempted to reach for an Ultimate-specific class, stop.

---

## D-002: Drop AI Assistant chat injection + extension-point agent detection

**Amends:** OG_SPEC §2.5 (AI Assistant row), §2.6 (layer 1), §5.1 (trigger 1), §5.3 (chat injection block).

**OG says:** Prepend a warning block to outbound AI Assistant chat messages via `com.intellij.ml.llm` extension point; detect agent-vs-human via that extension's "agent executing" flag.

**Delta:** Both dropped. The primary integration surface is now the **MCP server** (spec §8). When an MCP-aware agent calls `hindsight_record_intent` before acting, the tool response carries the similar-prior-attempts payload. The agent incorporates that via normal tool-output handling, which is stronger than string-prepending its user prompt.

**Why:**
- Not portable across IDEs (see D-001).
- Natively handled by MCP-aware agents, which is now the default for JetBrains AI Assistant + Codex in 2026.
- Cleaner architecture: one integration surface (MCP) instead of two (MCP + chat injection).

**Retained fallbacks:**
- **Agent-vs-human detection:** spec §2.6 layer 2 (heuristic: ≥2 files in 2 s + no editor focus → agent) + layer 3 (manual *Mark last edit as agent/human* action). Plus a new, more reliable signal: when the MCP server writes a `record_intent`, it opens a short-lived "agent-applying" window; `DocumentListener` firings inside that window are attributed to the agent.
- **Human-facing warning:** `WarningBalloon` (spec §5.2) still fires post-hoc on `agent_apply` events, giving a dual warning path even when an agent ignores its tool output.

---

## D-003: Dev sandbox target = WebStorm 2026.1

**Amends:** OG_SPEC testing guidance, CLAUDE.md / AGENTS.md.

**Delta:** `plugin/build.gradle.kts` sets `intellijPlatform { webstorm("2026.1") }`, so `./gradlew runIde` launches a WebStorm sandbox. The produced `.zip` still loads in any IntelliJ Platform IDE per D-001.

**Why:** User's daily driver is WebStorm; dev iteration should match. Matches the Codex-in-WebStorm demo path.

**How to apply:** To change the sandbox IDE, swap the single line in `build.gradle.kts` — `intellijIdeaCommunity("2026.1")`, `intellijIdeaUltimate("2026.1")`, `pycharmCommunity("2026.1")`, etc. No other code changes needed.

---

## D-004: Demo target = fresh web project (TBD shape), not Python/FastAPI

**Amends:** OG_SPEC §12.1, §16 (decision #16).

**OG says:** `demo/user-search-service` = Python/FastAPI user-search service with seeded unicode-apostrophe bug.

**Delta:** Demo target is still a separate fresh repo per spec §15's two-repo rationale, but in a **web-project shape** (JS/TS or similar WebStorm-native stack). Exact scenario and bug to be agreed with user; the spec's pattern (bugged function + failing tests + multiple plausible wrong fixes + one correct parameterized fix) is preserved.

**Why:** WebStorm is the host IDE; Python tooling is second-class there. A web-project demo is natural to run, natural to show, and matches what real users in this IDE already work on.

---

*Entries added here as further decisions land. Rationale + amended spec reference + apply-to-code notes on every entry.*
