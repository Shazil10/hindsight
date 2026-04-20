CREATE OR REPLACE FUNCTION match_attempts_semantic(
  query_embedding vector(1536),
  project_id_filter uuid,
  match_count int DEFAULT 5,
  similarity_threshold float DEFAULT 0.72
) RETURNS TABLE (
  id uuid,
  task_id uuid,
  summary text,
  status text,
  actor_name text,
  started_at timestamptz,
  ended_at timestamptz,
  score float
)
LANGUAGE sql STABLE PARALLEL SAFE AS $$
  SELECT id, task_id, summary, status, actor_name, started_at, ended_at,
         1 - (summary_embedding <=> query_embedding) AS score
  FROM attempts
  WHERE project_id = project_id_filter
    AND summary_embedding IS NOT NULL
    AND 1 - (summary_embedding <=> query_embedding) >= similarity_threshold
  ORDER BY summary_embedding <=> query_embedding
  LIMIT match_count;
$$;

CREATE OR REPLACE FUNCTION project_stats(project_id_input uuid)
RETURNS TABLE (
  failed_attempts_24h int,
  successful_pivots_24h int,
  top_dead_end_files jsonb,
  active_tasks int
)
LANGUAGE sql STABLE AS $$
  SELECT
    (SELECT COUNT(*)::int FROM attempts WHERE project_id = project_id_input
       AND status IN ('failed','reverted') AND started_at > NOW() - INTERVAL '24 hours'),
    (SELECT COUNT(*)::int FROM attempts a WHERE project_id = project_id_input
       AND status = 'accepted' AND started_at > NOW() - INTERVAL '24 hours'
       AND EXISTS (
         SELECT 1 FROM attempts sib WHERE sib.task_id = a.task_id
           AND sib.status IN ('failed','reverted'))),
    (SELECT jsonb_agg(row_to_json(t)) FROM (
       SELECT ft.path, COUNT(*) as fail_count
       FROM file_touches ft JOIN attempts a ON a.id = ft.attempt_id
       WHERE a.project_id = project_id_input AND a.status IN ('failed','reverted')
       GROUP BY ft.path ORDER BY COUNT(*) DESC LIMIT 5
     ) t),
    (SELECT COUNT(*)::int FROM tasks WHERE project_id = project_id_input AND status = 'ongoing');
$$;

ALTER PUBLICATION supabase_realtime ADD TABLE attempts, outcomes;
