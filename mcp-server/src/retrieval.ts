import type Database from "better-sqlite3";
import type { AttemptStatus, ActorType, SimilarAttempt } from "./types.js";

export interface QueryCtx {
  prompt?: string;
  currentFiles: string[];
  errorSig?: string;
  currentTaskId?: string;
  excludeAttemptIds: Set<string>;
  warnThreshold: number;
  semanticThreshold: number;
  limit: number;
}

interface AttemptRow {
  id: string;
  task_id: string;
  actor_type: ActorType;
  actor_name: string;
  status: AttemptStatus;
  started_at: number;
  ended_at: number | null;
  summary: string | null;
  summary_embedding: Buffer | null;
  embedding_state: string;
}

interface Candidate {
  row: AttemptRow;
  paths: Set<string>;
  errorSigs: Set<string>;
  semanticScore?: number;
}

/**
 * TypeScript port of the Kotlin retrieval pipeline
 * (StructuredQuery + SemanticQuery + Ranker). See OG_SPEC §6.
 */
export async function retrieveSimilar(
  db: Database.Database,
  embed: (text: string) => Promise<number[] | null>,
  ctx: QueryCtx
): Promise<SimilarAttempt[]> {
  const candidates = new Map<string, Candidate>();

  if (ctx.currentFiles.length > 0) {
    const placeholders = ctx.currentFiles.map(() => "?").join(",");
    const rows = db
      .prepare(
        `SELECT a.*, ft.path AS ft_path FROM attempts a
         JOIN file_touches ft ON ft.attempt_id = a.id
         WHERE ft.path IN (${placeholders})
         LIMIT 200`
      )
      .all(...ctx.currentFiles) as Array<AttemptRow & { ft_path: string }>;
    for (const row of rows) {
      if (ctx.excludeAttemptIds.has(row.id)) continue;
      const existing = candidates.get(row.id) ?? {
        row,
        paths: new Set<string>(),
        errorSigs: new Set<string>()
      };
      existing.paths.add(row.ft_path);
      candidates.set(row.id, existing);
    }
  }

  if (ctx.errorSig) {
    const rows = db
      .prepare(
        `SELECT a.*, o.error_sig AS o_sig FROM attempts a
         JOIN outcomes o ON o.attempt_id = a.id
         WHERE o.error_sig = ?
         LIMIT 200`
      )
      .all(ctx.errorSig) as Array<AttemptRow & { o_sig: string }>;
    for (const row of rows) {
      if (ctx.excludeAttemptIds.has(row.id)) continue;
      const existing = candidates.get(row.id) ?? {
        row,
        paths: new Set<string>(),
        errorSigs: new Set<string>()
      };
      existing.errorSigs.add(row.o_sig);
      candidates.set(row.id, existing);
    }
  }

  if (ctx.currentTaskId) {
    const rows = db
      .prepare(`SELECT * FROM attempts WHERE task_id = ?`)
      .all(ctx.currentTaskId) as AttemptRow[];
    for (const row of rows) {
      if (ctx.excludeAttemptIds.has(row.id)) continue;
      if (!candidates.has(row.id)) {
        candidates.set(row.id, {
          row,
          paths: new Set<string>(),
          errorSigs: new Set<string>()
        });
      }
    }
  }

  if (ctx.prompt && ctx.prompt.trim().length > 0) {
    const qEmb = await embed(ctx.prompt);
    if (qEmb) {
      const ready = db
        .prepare(
          `SELECT * FROM attempts WHERE embedding_state = 'ready' LIMIT 10000`
        )
        .all() as AttemptRow[];
      for (const row of ready) {
        if (!row.summary_embedding) continue;
        const emb = bufferToNumbers(row.summary_embedding);
        const score = cosine(qEmb, emb);
        if (score < ctx.semanticThreshold) continue;
        if (ctx.excludeAttemptIds.has(row.id)) continue;
        const existing = candidates.get(row.id) ?? {
          row,
          paths: new Set<string>(),
          errorSigs: new Set<string>()
        };
        existing.semanticScore = score;
        candidates.set(row.id, existing);
      }
    }
  }

  const ranked = [...candidates.values()]
    .map((c) => ({ c, score: rank(c, ctx) }))
    .filter((x) => x.score >= ctx.warnThreshold)
    .sort((a, b) => b.score - a.score)
    .slice(0, ctx.limit);

  return ranked.map(({ c, score }) => ({
    attempt_id: c.row.id,
    status: c.row.status,
    actor_type: c.row.actor_type,
    actor_name: c.row.actor_name,
    summary: c.row.summary,
    started_at: new Date(c.row.started_at).toISOString(),
    ended_at: c.row.ended_at ? new Date(c.row.ended_at).toISOString() : null,
    paths: [...c.paths],
    error_sigs: [...c.errorSigs],
    score
  }));
}

function rank(c: Candidate, ctx: QueryCtx): number {
  let s = 0;
  if (ctx.errorSig && c.errorSigs.has(ctx.errorSig)) s += 5;

  const files = new Set(ctx.currentFiles);
  let overlap = 0;
  for (const p of c.paths) if (files.has(p)) overlap++;
  s += 3 * Math.min(3, overlap);

  if (c.semanticScore !== undefined) s += 2 * c.semanticScore;
  if (ctx.currentTaskId && c.row.task_id === ctx.currentTaskId) s += 1;

  const refTs = c.row.ended_at ?? c.row.started_at;
  const ageMin = Math.max(0, (Date.now() - refTs) / 60_000);
  s *= Math.pow(0.5, ageMin / 30) + 0.3;

  switch (c.row.status) {
    case "reverted":
    case "failed":
      s *= 1.0; break;
    case "abandoned":
      s *= 0.7; break;
    case "accepted":
    case "superseded":
      s *= 0.4; break;
    case "in_progress":
      s *= 0.2; break;
  }
  return s;
}

function cosine(a: number[], b: number[]): number {
  if (a.length !== b.length) return 0;
  let dot = 0, na = 0, nb = 0;
  for (let i = 0; i < a.length; i++) {
    dot += a[i] * b[i];
    na  += a[i] * a[i];
    nb  += b[i] * b[i];
  }
  if (na === 0 || nb === 0) return 0;
  return dot / (Math.sqrt(na) * Math.sqrt(nb));
}

function bufferToNumbers(buf: Buffer): number[] {
  const view = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
  const out: number[] = new Array(Math.floor(buf.length / 4));
  for (let i = 0; i < out.length; i++) out[i] = view.getFloat32(i * 4, true);
  return out;
}
