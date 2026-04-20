import type { AttemptStatus } from "./types.js";

/**
 * TypeScript port of Kotlin `AttemptStateMachine`. Must stay in sync with
 * `plugin/src/main/kotlin/com/hindsight/attempts/AttemptStateMachine.kt` —
 * both processes write to the same SQLite and must agree on legal transitions.
 */
const LEGAL: Record<AttemptStatus, ReadonlyArray<AttemptStatus>> = {
  in_progress: ["accepted", "failed", "reverted", "abandoned"],
  accepted: ["superseded"],
  failed: [],
  reverted: [],
  abandoned: [],
  superseded: []
};

export function canTransition(from: AttemptStatus, to: AttemptStatus): boolean {
  return LEGAL[from].includes(to);
}

export function enforce(from: AttemptStatus, to: AttemptStatus): void {
  if (!canTransition(from, to)) {
    throw new Error(`Illegal attempt transition: ${from} -> ${to}`);
  }
}

export function isTerminal(status: AttemptStatus): boolean {
  return status !== "in_progress";
}

export function outcomeTypeToStatus(
  outcomeType: string
): AttemptStatus | null {
  switch (outcomeType) {
    case "tests_failed":
    case "build_failed":
      return "failed";
    case "reverted":
      return "reverted";
    case "committed":
    case "manual_accept":
      return "accepted";
    default:
      return null;
  }
}
