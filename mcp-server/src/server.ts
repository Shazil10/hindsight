#!/usr/bin/env node
import { Server } from "@modelcontextprotocol/sdk/server/index.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import {
  CallToolRequestSchema,
  ListToolsRequestSchema
} from "@modelcontextprotocol/sdk/types.js";
import { loadConfig } from "./config.js";
import { openDb } from "./db.js";
import { createEmbedder } from "./embeddings.js";
import {
  recordIntent,
  recordIntentToolSpec
} from "./tools/recordIntent.js";
import {
  recordOutcome,
  recordOutcomeToolSpec
} from "./tools/recordOutcome.js";
import {
  querySimilar,
  querySimilarToolSpec
} from "./tools/querySimilar.js";
import { getEpisode, getEpisodeToolSpec } from "./tools/getEpisode.js";
import {
  getFileHistory,
  getFileHistoryToolSpec
} from "./tools/getFileHistory.js";
import type { ToolContext } from "./toolContext.js";

async function main(): Promise<void> {
  const config = loadConfig();
  const db = openDb(config.dbPath);
  const embed = createEmbedder(config.openAiApiKey);
  const ctx: ToolContext = { db, config, embed };

  const server = new Server(
    { name: "hindsight", version: "0.1.0" },
    { capabilities: { tools: {} } }
  );

  const toolSpecs = [
    recordIntentToolSpec,
    recordOutcomeToolSpec,
    querySimilarToolSpec,
    getEpisodeToolSpec,
    getFileHistoryToolSpec
  ];

  server.setRequestHandler(ListToolsRequestSchema, async () => ({
    tools: toolSpecs.map((s) => ({
      name: s.name,
      description: s.description,
      inputSchema: s.inputSchema
    }))
  }));

  server.setRequestHandler(CallToolRequestSchema, async (req) => {
    const name = req.params.name;
    const args = (req.params.arguments ?? {}) as Record<string, unknown>;
    try {
      const result = await dispatch(name, args, ctx);
      return {
        content: [
          { type: "text", text: JSON.stringify(result, null, 2) }
        ]
      };
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      return {
        isError: true,
        content: [{ type: "text", text: `hindsight error: ${msg}` }]
      };
    }
  });

  const transport = new StdioServerTransport();
  await server.connect(transport);

  // Graceful close on signals so the SQLite WAL gets flushed.
  const shutdown = (): void => {
    try { db.close(); } catch { /* ignore */ }
    process.exit(0);
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

async function dispatch(
  name: string,
  args: Record<string, unknown>,
  ctx: ToolContext
): Promise<unknown> {
  switch (name) {
    case "hindsight_record_intent":
      return recordIntent(args as Parameters<typeof recordIntent>[0], ctx);
    case "hindsight_record_outcome":
      return recordOutcome(args as Parameters<typeof recordOutcome>[0], ctx);
    case "hindsight_query_similar":
      return querySimilar(args as Parameters<typeof querySimilar>[0], ctx);
    case "hindsight_get_episode":
      return getEpisode(args as Parameters<typeof getEpisode>[0], ctx);
    case "hindsight_get_file_history":
      return getFileHistory(args as Parameters<typeof getFileHistory>[0], ctx);
    default:
      throw new Error(`Unknown tool: ${name}`);
  }
}

main().catch((err) => {
  console.error("[hindsight-mcp] fatal:", err);
  process.exit(1);
});
