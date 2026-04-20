import { retrieveSimilar } from "../retrieval.js";
import type { QuerySimilarResponse } from "../types.js";
import type { ToolContext } from "../toolContext.js";

export const querySimilarToolSpec = {
  name: "hindsight_query_similar",
  description:
    "Read-only search over prior attempts. Call when you want to check history without creating an " +
    "attempt record yourself (e.g. when answering a question about prior work, or exploring before " +
    "committing to a plan). If you ARE about to edit, use hindsight_record_intent instead — it does " +
    "the same lookup AND records your new attempt in one call.",
  inputSchema: {
    type: "object",
    properties: {
      prompt: { type: "string" },
      current_files: { type: "array", items: { type: "string" } },
      error_sig: { type: "string" },
      task_id: {
        type: "string",
        description: "Limit results to this task's attempts when present."
      },
      limit: { type: "integer", default: 3, maximum: 10 }
    }
  }
} as const;

export async function querySimilar(
  args: {
    prompt?: string;
    current_files?: string[];
    error_sig?: string;
    task_id?: string;
    limit?: number;
  },
  ctx: ToolContext
): Promise<QuerySimilarResponse> {
  const similar = await retrieveSimilar(ctx.db, ctx.embed, {
    prompt: args.prompt,
    currentFiles: args.current_files ?? [],
    errorSig: args.error_sig,
    currentTaskId: args.task_id,
    excludeAttemptIds: new Set(),
    warnThreshold: 0.7,
    semanticThreshold: 0.72,
    limit: Math.max(1, Math.min(10, args.limit ?? 3))
  });
  return { similar };
}
