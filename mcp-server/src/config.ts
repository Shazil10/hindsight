export interface HindsightConfig {
  dbPath: string;
  openAiApiKey?: string;
  projectId?: string;
}

/**
 * Loads config from env + CLI flags. Flags override env.
 * Recognized flags:
 *   --project-db <path>    → dbPath
 *   --project-id <uuid>    → projectId
 */
export function loadConfig(
  env: NodeJS.ProcessEnv = process.env,
  argv: string[] = process.argv.slice(2)
): HindsightConfig {
  let dbPath = env.HINDSIGHT_DB_PATH;
  let projectId = env.HINDSIGHT_PROJECT_ID;
  const openAiApiKey = env.HINDSIGHT_OPENAI_API_KEY;

  for (let i = 0; i < argv.length; i++) {
    const flag = argv[i];
    const value = argv[i + 1];
    if (!value) continue;
    if (flag === "--project-db") { dbPath = value; i++; }
    else if (flag === "--project-id") { projectId = value; i++; }
  }

  if (!dbPath) {
    throw new Error(
      "HINDSIGHT_DB_PATH (or --project-db <path>) is required. " +
        "Point it at ~/.hindsight/<project_hash>.db for the project you're working on."
    );
  }

  return { dbPath, openAiApiKey, projectId };
}
