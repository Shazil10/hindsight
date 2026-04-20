export type AttemptStatus =
  | "in_progress"
  | "accepted"
  | "failed"
  | "reverted"
  | "abandoned"
  | "superseded";

export type ActorType = "agent" | "human" | "mixed";

export type OutcomeType =
  | "tests_passed"
  | "tests_failed"
  | "build_failed"
  | "build_passed"
  | "reverted"
  | "committed"
  | "manual_accept";

export type Severity = "low" | "medium" | "high";

export type EmbeddingState = "none" | "pending" | "ready" | "failed";

export interface SimilarAttempt {
  attempt_id: string;
  status: AttemptStatus;
  actor_type: ActorType;
  actor_name: string;
  summary: string | null;
  started_at: string;
  ended_at: string | null;
  paths: string[];
  error_sigs: string[];
  score: number;
}

export interface RecordIntentResponse {
  task_id: string;
  attempt_id: string;
  similar: SimilarAttempt[];
}

export interface RecordOutcomeResponse {
  attempt_id: string;
  transitioned_to: AttemptStatus | null;
}

export interface QuerySimilarResponse {
  similar: SimilarAttempt[];
}

export interface EpisodeAttempt {
  id: string;
  parent_attempt_id: string | null;
  actor_type: ActorType;
  actor_name: string;
  status: AttemptStatus;
  started_at: string;
  ended_at: string | null;
  summary: string | null;
}

export interface GetEpisodeResponse {
  task_id: string;
  attempts: EpisodeAttempt[];
}

export interface FileHistoryEntry {
  attempt_id: string;
  status: AttemptStatus;
  actor_name: string;
  started_at: string;
  ended_at: string | null;
  added_lines: number;
  removed_lines: number;
  change_kind: string;
}

export interface GetFileHistoryResponse {
  path: string;
  entries: FileHistoryEntry[];
}
