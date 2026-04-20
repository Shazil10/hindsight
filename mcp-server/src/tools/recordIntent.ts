import { newUuidV7 } from "../uuidv7.js";
import { retrieveSimilar } from "../retrieval.js";
import type { RecordIntentResponse } from "../types.js";
import type { ToolContext } from "../toolContext.js";

export const recordIntentToolSpec = {
  name: "hindsight_record_intent",
  description:
    "REQUIRED — call this tool BEFORE any file edit or multi-step code change. It (1) records your plan " +
    "as an attempt in the project's memory and (2) returns prior similar attempts in `similar[]`. " +
    "If ANY returned attempt has status 'failed' or 'reverted' and matches your approach, you MUST NOT " +
    "repeat it — pivot to a different method and say so in your reply. Skipping this call is a workflow " +
    "violation and will lead to repeated dead ends. Call once per coherent task, not per file.",
  inputSchema: {
    type: "object",
    required: ["prompt"],
    properties: {
      prompt: {
        type: "string",
        description: "The user's request or the agent's planned approach."
      },
      task_id: {
        type: "string",
        description: "UUID of an existing task to append to. Omit to reuse the ongoing task or start a new one."
      },
      current_files: {
        type: "array",
        items: { type: "string" },
        description: "Project-relative paths the agent plans to touch."
      },
      error_sig: {
        type: "string",
        description: "If fixing a known failure, provide its error signature."
      },
      agent_name: {
        type: "string",
        description: "Tool caller identity, e.g. 'codex'. Defaults to 'unknown'."
      }
    }
  }
} as const;

export async function recordIntent(
  args: {
    prompt: string;
    task_id?: string;
    current_files?: string[];
    error_sig?: string;
    agent_name?: string;
  },
  ctx: ToolContext
): Promise<RecordIntentResponse> {
  const { db, config, embed } = ctx;
  const now = Date.now();
  const agentName = args.agent_name ?? "unknown";
  const actor = `agent:${agentName}`;

  // Resolve task.
  let taskId: string;
  if (args.task_id) {
    const row = db.prepare("SELECT id FROM tasks WHERE id = ?").get(args.task_id) as
      | { id: string }
      | undefined;
    if (!row) throw new Error(`task_id ${args.task_id} not found`);
    taskId = args.task_id;
  } else {
    if (!config.projectId) {
      throw new Error(
        "HINDSIGHT_PROJECT_ID is required to start a new task. Pass task_id or set the env var."
      );
    }
    const ongoing = db
      .prepare(
        "SELECT id FROM tasks WHERE project_id = ? AND status = 'ongoing' " +
          "ORDER BY created_at DESC LIMIT 1"
      )
      .get(config.projectId) as { id: string } | undefined;

    if (ongoing) {
      taskId = ongoing.id;
    } else {
      taskId = newUuidV7();
      db.prepare(
        `INSERT INTO tasks (id, project_id, title, source, branch, created_at, closed_at, status)
         VALUES (?, ?, NULL, ?, NULL, ?, NULL, 'ongoing')`
      ).run(taskId, config.projectId, agentName, now);
      db.prepare(
        `INSERT INTO events (id, task_id, attempt_id, ts, kind, actor, payload_json)
         VALUES (?, ?, NULL, ?, 'task_start', ?, ?)`
      ).run(
        newUuidV7(),
        taskId,
        now,
        actor,
        JSON.stringify({ t: "task_start", title: null, source: agentName })
      );
    }
  }

  // Create the in_progress attempt that record_outcome will later close.
  const attemptId = newUuidV7();
  db.prepare(
    `INSERT INTO attempts (id, task_id, parent_attempt_id, actor_type, actor_name,
                           started_at, ended_at, status, summary, summary_embedding,
                           embedding_state, file_count, lines_added, lines_removed,
                           synced_at, created_at)
     VALUES (?, ?, NULL, 'agent', ?, ?, NULL, 'in_progress', NULL, NULL,
             'none', 0, 0, 0, NULL, ?)`
  ).run(attemptId, taskId, agentName, now, now);

  // Drop an annotation event tagging the intent so the plugin's timeline shows it.
  db.prepare(
    `INSERT INTO events (id, task_id, attempt_id, ts, kind, actor, payload_json)
     VALUES (?, ?, ?, ?, 'annotation', ?, ?)`
  ).run(
    newUuidV7(),
    taskId,
    attemptId,
    now,
    actor,
    JSON.stringify({ t: "annotation", text: `intent: ${args.prompt.slice(0, 500)}` })
  );

  const similar = await retrieveSimilar(db, embed, {
    prompt: args.prompt,
    currentFiles: args.current_files ?? [],
    errorSig: args.error_sig,
    currentTaskId: taskId,
    excludeAttemptIds: new Set([attemptId]),
    warnThreshold: 0.7,
    semanticThreshold: 0.72,
    limit: 3
  });

  return { task_id: taskId, attempt_id: attemptId, similar };
}
