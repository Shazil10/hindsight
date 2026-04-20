import type { GetFileHistoryResponse } from "../types.js";
import type { ToolContext } from "../toolContext.js";

export const getFileHistoryToolSpec = {
  name: "hindsight_get_file_history",
  description:
    "Every prior attempt that touched a given file path, newest first, across all tasks. " +
    "Call before refactoring or significantly editing a file so you can see who changed it, " +
    "what the attempts accomplished, and whether any were reverted.",
  inputSchema: {
    type: "object",
    required: ["path"],
    properties: {
      path: { type: "string", description: "Project-relative file path." },
      limit: { type: "integer", default: 20, maximum: 100 }
    }
  }
} as const;

export async function getFileHistory(
  args: { path: string; limit?: number },
  ctx: ToolContext
): Promise<GetFileHistoryResponse> {
  const limit = Math.max(1, Math.min(100, args.limit ?? 20));
  const rows = ctx.db
    .prepare(
      `SELECT a.id, a.status, a.actor_name, a.started_at, a.ended_at,
              ft.added_lines, ft.removed_lines, ft.change_kind
       FROM attempts a
       JOIN file_touches ft ON ft.attempt_id = a.id
       WHERE ft.path = ?
       ORDER BY a.started_at DESC
       LIMIT ?`
    )
    .all(args.path, limit) as Array<{
      id: string;
      status: GetFileHistoryResponse["entries"][number]["status"];
      actor_name: string;
      started_at: number;
      ended_at: number | null;
      added_lines: number;
      removed_lines: number;
      change_kind: string;
    }>;

  return {
    path: args.path,
    entries: rows.map((r) => ({
      attempt_id: r.id,
      status: r.status,
      actor_name: r.actor_name,
      started_at: new Date(r.started_at).toISOString(),
      ended_at: r.ended_at ? new Date(r.ended_at).toISOString() : null,
      added_lines: r.added_lines,
      removed_lines: r.removed_lines,
      change_kind: r.change_kind
    }))
  };
}
