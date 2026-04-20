import "jsr:@supabase/functions-js/edge-runtime.d.ts";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const OPENAI_EMBEDDINGS_URL = "https://api.openai.com/v1/embeddings";
const OPENAI_EMBEDDING_MODEL = "text-embedding-3-small";

type EmbedRequest = {
  text?: unknown;
};

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  if (request.method !== "POST") {
    return Response.json(
      { error: "Method not allowed. Use POST." },
      { status: 405, headers: corsHeaders },
    );
  }

  const apiKey = Deno.env.get("OPENAI_API_KEY");
  if (!apiKey) {
    return Response.json(
      { error: "OPENAI_API_KEY is not configured." },
      { status: 500, headers: corsHeaders },
    );
  }

  let payload: EmbedRequest;
  try {
    payload = await request.json();
  } catch {
    return Response.json(
      { error: "Invalid JSON body." },
      { status: 400, headers: corsHeaders },
    );
  }

  const text = typeof payload.text === "string" ? payload.text.trim() : "";
  if (!text) {
    return Response.json(
      { error: "Request body must include a non-empty `text` string." },
      { status: 400, headers: corsHeaders },
    );
  }

  const openAiResponse = await fetch(OPENAI_EMBEDDINGS_URL, {
    method: "POST",
    headers: {
      "Authorization": `Bearer ${apiKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      model: OPENAI_EMBEDDING_MODEL,
      input: text,
      encoding_format: "float",
    }),
  });

  if (!openAiResponse.ok) {
    const errorText = await openAiResponse.text();
    return Response.json(
      {
        error: "OpenAI embeddings request failed.",
        details: errorText,
      },
      { status: openAiResponse.status, headers: corsHeaders },
    );
  }

  const data = await openAiResponse.json();
  const embedding = data?.data?.[0]?.embedding;

  if (!Array.isArray(embedding)) {
    return Response.json(
      { error: "OpenAI response did not include an embedding vector." },
      { status: 502, headers: corsHeaders },
    );
  }

  return Response.json(
    { embedding },
    { status: 200, headers: corsHeaders },
  );
});
