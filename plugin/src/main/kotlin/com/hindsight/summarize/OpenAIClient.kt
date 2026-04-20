package com.hindsight.summarize

import com.hindsight.config.HindsightSecrets
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Minimal OpenAI REST client. Two endpoints: chat completions + embeddings.
 * Returns nulls on any failure (missing key, network error, non-200) so callers
 * can degrade gracefully instead of propagating exceptions into user-facing flows.
 */
class OpenAIClient(
    private val apiKeyProvider: () -> String? = { HindsightSecrets.openAiApiKey }
) : AutoCloseable {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private val client = HttpClient(CIO) {
        expectSuccess = false
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            requestTimeoutMillis = REQUEST_TIMEOUT_MS
            connectTimeoutMillis = CONNECT_TIMEOUT_MS
            socketTimeoutMillis  = SOCKET_TIMEOUT_MS
        }
    }

    suspend fun chatCompletion(
        system: String,
        user: String,
        model: String = "gpt-4o-mini",
        maxTokens: Int = 80
    ): String? {
        val key = apiKeyProvider().nullIfBlank() ?: return null
        val req = ChatRequest(
            model = model,
            messages = listOf(ChatMsg("system", system), ChatMsg("user", user)),
            maxTokens = maxTokens
        )
        val resp = client.post("https://api.openai.com/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Bearer $key")
            contentType(ContentType.Application.Json)
            setBody(req)
        }
        if (!resp.status.isSuccess()) return null
        val body: ChatResponse = resp.body()
        return body.choices.firstOrNull()?.message?.content
    }

    suspend fun embed(input: String, model: String = "text-embedding-3-small"): FloatArray? {
        val key = apiKeyProvider().nullIfBlank() ?: return null
        val req = EmbedRequest(model = model, input = input)
        val resp = client.post("https://api.openai.com/v1/embeddings") {
            header(HttpHeaders.Authorization, "Bearer $key")
            contentType(ContentType.Application.Json)
            setBody(req)
        }
        if (!resp.status.isSuccess()) return null
        val body: EmbedResponse = resp.body()
        return body.data.firstOrNull()?.embedding?.toFloatArray()
    }

    override fun close() { client.close() }

    private fun String?.nullIfBlank(): String? = this?.takeIf { it.isNotBlank() }

    companion object {
        private const val REQUEST_TIMEOUT_MS: Long = 15_000
        private const val CONNECT_TIMEOUT_MS: Long = 5_000
        private const val SOCKET_TIMEOUT_MS: Long = 15_000
    }

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<ChatMsg>,
        @SerialName("max_tokens") val maxTokens: Int
    )
    @Serializable private data class ChatMsg(val role: String, val content: String)
    @Serializable private data class ChatResponse(val choices: List<ChatChoice>)
    @Serializable private data class ChatChoice(val message: ChatMsg)

    @Serializable
    private data class EmbedRequest(val model: String, val input: String)
    @Serializable private data class EmbedResponse(val data: List<EmbedData>)
    @Serializable private data class EmbedData(val embedding: List<Float>)
}
