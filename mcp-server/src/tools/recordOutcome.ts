import { newUuidV7 } from "../uuidv7.js";
import { enforce, outcomeTypeToStatus } from "../stateMachine.js";
import type {
  AttemptStatus,
  OutcomeType,
  RecordOutcomeResponse,
  Severity
} from "../types.js";
import type { ToolContext } from "../toolContext.js";

export const recordOutcomeToolSpec = {
  name: "hindsight_record_outcome",
  description:
    "REQUIRED after running tests, builds, or committing. Records the result against the attempt_id " +
    "from your earlier hindsight_record_intent call so the attempt transitions to its terminal state " +
    "(accepted/failed/reverted/committed). Future sessions and teammates depend on this data to avoid " +
    "repeating your dead ends — if you don't record outcomes, the memory is incomplete.",
  inputSchema: {
    type: "object",
    required: ["attempt_id", "outcome_type"],
    properties: {
      attempt_id: { type: "string" },
      outcome_type: {
        type: "string",
        enum: [
          "tests_passed",
          "tests_failed",
          "build_failed",
          "build_passed",
          "reverted",
          "committed",
          "manual_accept"
        ]
      },
      error_sig: { type: "string" },
      severity: { type: "string", enum: ["low", "medium", "high"] },
      details: { type: "object", additionalProperties: true }
    }
  }
} as const;

export async function recordOutcome(
  args: {
    attempt_id: string;
    outcome_type: OutcomeType;
    error_sig?: string;
    severity?: Severity;
    details?: Record<string, unknown>;
  },
  ctx: ToolContext
): Promise<RecordOutcomeResponse> {
  const { db } = ctx;
  const now = Date.now();

  const attempt = db
    .prepare("SELECT status FROM attempts WHERE id = ?")
    .get(args.attempt_id) as { status: AttemptStatus } | undefined;
  if (!attempt) throw new Error(`attempt ${args.attempt_id} not found`);

  db.prepare(
    `INSERT INTO outcomes (id, attempt_id, outcome_type, severity, error_sig,
                           created_at, details_json)
     VALUES (?, ?, ?, ?, ?, ?, ?)`
  ).run(
    newUuidV7(),
    args.attempt_id,
    args.outcome_type,
    args.severity ?? null,
    args.error_sig ?? null,
    now,
    args.details ? JSON.stringify(args.details) : null
  );

  let transitionedTo: AttemptStatus | null = null;
  if (attempt.status === "in_progress") {
    const next = outcomeTypeToStatus(args.outcome_type);
    if (next) {
      enforce(attempt.status, next);
      db.prepare("UPDATE attempts SET status = ?, ended_at = ? WHERE id = ?").run(
        next,
        now,
        args.attempt_id
      );
      transitionedTo = next;
    }
  }

  return { attempt_id: args.attempt_id, transitioned_to: transitionedTo };
}
