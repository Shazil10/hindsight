/**
 * Minimal OpenAI embeddings client. Returns null on any failure (missing key,
 * network, non-200) so callers can degrade to structured-only retrieval without
 * special-casing. Mirrors the Kotlin `OpenAIClient.embed()`.
 */
export function createEmbedder(
  apiKey: string | undefined
): (text: string) => Promise<number[] | null> {
  if (!apiKey || apiKey.trim().length === 0) {
    return async () => null;
  }
  const bearer = `Bearer ${apiKey}`;

  return async (text: string): Promise<number[] | null> => {
    try {
      const resp = await fetch("https://api.openai.com/v1/embeddings", {
        method: "POST",
        headers: {
          "Authorization": bearer,
          "Content-Type": "application/json"
        },
        body: JSON.stringify({ model: "text-embedding-3-small", input: text })
      });
      if (!resp.ok) return null;
      const body = (await resp.json()) as { data?: Array<{ embedding: number[] }> };
      return body.data?.[0]?.embedding ?? null;
    } catch {
      return null;
    }
  };
}
