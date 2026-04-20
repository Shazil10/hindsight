import type Database from "better-sqlite3";
import type { HindsightConfig } from "./config.js";

export interface ToolContext {
  db: Database.Database;
  config: HindsightConfig;
  embed: (text: string) => Promise<number[] | null>;
}
