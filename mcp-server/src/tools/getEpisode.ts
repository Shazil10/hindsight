import type { GetEpisodeResponse, EpisodeAttempt } from "../types.js";
import type { ToolContext } from "../toolContext.js";

export const getEpisodeToolSpec = {
  name: "hindsight_get_episode",
  description:
    "Return every attempt within a single task, in chronological order with parent/child links. " +
    "Call when the user asks 'how did we get here?' or you need to understand the full trajectory " +
    "of a task — not needed for routine edits.",
  inputSchema: {
    type: "object",
    required: ["task_id"],
    properties: { task_id: { type: "string" } }
  }
} as const;

export async function getEpisode(
  args: { task_id: string },
  ctx: ToolContext
): Promise<GetEpisodeResponse> {
  const rows = ctx.db
    .prepare(
      `SELECT id, parent_attempt_id, actor_type, actor_name, status,
              started_at, ended_at, summary
       FROM attempts
       WHERE task_id = ?
       ORDER BY started_at ASC`
    )
    .all(args.task_id) as Array<{
      id: string;
      parent_attempt_id: string | null;
      actor_type: EpisodeAttempt["actor_type"];
      actor_name: string;
      status: EpisodeAttempt["status"];
      started_at: number;
      ended_at: number | null;
      summary: string | null;
    }>;

  return {
    task_id: args.task_id,
    attempts: rows.map((r) => ({
      id: r.id,
      parent_attempt_id: r.parent_attempt_id,
      actor_type: r.actor_type,
      actor_name: r.actor_name,
      status: r.status,
      started_at: new Date(r.started_at).toISOString(),
      ended_at: r.ended_at ? new Date(r.ended_at).toISOString() : null,
      summary: r.summary
    }))
  };
}
