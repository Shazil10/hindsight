# AGENTS.md — Hindsight workflow template

Copy this file to the **root of any project** where you want AI coding agents (Codex, Claude, Cursor — any MCP-aware agent) to consistently use Hindsight's attempt memory.

Most MCP-aware agents read a root-level `AGENTS.md` at session start and treat it as persistent context. That makes it the cleanest way to enforce Hindsight usage without tuning every prompt by hand.

---

Replace the section below with your own project conventions after the Hindsight block.

# Agent guidelines — <your project name>

Conventions for AI coding agents working in this repo.

## Hindsight — attempt memory is required

This project uses [Hindsight](https://github.com/Shazil10/hindsight) for agent attempt memory. Before and after any non-trivial code change, you **must** use the Hindsight MCP tools so the project's memory stays complete. This is the same requirement as "write a test" — not optional, not only when you feel like it.

### Before any file edit

Call `hindsight_record_intent` with:

- `prompt` — a one- to two-sentence summary of the task you're about to do.
- `current_files` — paths you expect to touch.
- `agent_name` — your identifier (e.g. `"codex"`, `"claude"`).

Read the response's `similar[]` field. If any entry has `status` of `failed`, `reverted`, or `abandoned` **and** overlaps with the approach you're about to take:

- Do **not** repeat that approach.
- Pick a different angle.
- Explain the pivot in your reply so the human can see it.

### After tests, builds, or commits

Call `hindsight_record_outcome` with the `attempt_id` from `hindsight_record_intent`, plus `outcome_type` (one of `tests_passed`, `tests_failed`, `build_passed`, `build_failed`, `committed`, `reverted`, `manual_accept`). Include `error_sig` on failures for future matching.

### When the user asks about history

Use `hindsight_query_similar` (read-only search), `hindsight_get_file_history` (by path), or `hindsight_get_episode` (all attempts in a task).

## Project conventions

<your code-style, testing, and workflow rules here>

## What not to do

<anti-patterns specific to your project>
