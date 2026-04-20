package com.hindsight.sync

import com.hindsight.config.HindsightSecrets
import com.hindsight.config.HindsightSettings
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Minimal Supabase REST client. Two verbs used:
 *   - `upsertTable("attempts", json)` → POST /rest/v1/attempts?on_conflict=id
 *   - `rpc("match_attempts_semantic", json)` → POST /rest/v1/rpc/<fn>
 *
 * Returns null / false on any failure (missing URL or key, non-200, network);
 * callers degrade to local-only behavior cleanly.
 */
class SupabaseClient(
    private val urlProvider: () -> String = { HindsightSettings.getInstance().state.supabaseUrl },
    private val anonKeyProvider: () -> String? = { HindsightSecrets.supabaseAnonKey }
) : AutoCloseable {

    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private val client = HttpClient(CIO) {
        expectSuccess = false
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            requestTimeoutMillis = REQUEST_TIMEOUT_MS
            connectTimeoutMillis = CONNECT_TIMEOUT_MS
            socketTimeoutMillis  = SOCKET_TIMEOUT_MS
        }
    }

    fun isConfigured(): Boolean =
        !baseUrl().isNullOrBlank() && !anonKeyProvider().isNullOrBlank()

    suspend fun upsertTable(table: String, body: JsonElement): Boolean {
        val base = baseUrl() ?: return false
        val key = anonKeyProvider()?.takeIf { it.isNotBlank() } ?: return false
        val resp = client.post("$base/rest/v1/$table?on_conflict=id") {
            header("apikey", key)
            header(HttpHeaders.Authorization, "Bearer $key")
            header("Prefer", "resolution=merge-duplicates,return=minimal")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        return resp.status.isSuccess()
    }

    suspend fun rpc(functionName: String, body: JsonElement): JsonElement? {
        val base = baseUrl() ?: return null
        val key = anonKeyProvider()?.takeIf { it.isNotBlank() } ?: return null
        val resp = client.post("$base/rest/v1/rpc/$functionName") {
            header("apikey", key)
            header(HttpHeaders.Authorization, "Bearer $key")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        if (!resp.status.isSuccess()) return null
        return runCatching { resp.body<JsonElement>() }.getOrNull()
    }

    private fun baseUrl(): String? {
        val raw = urlProvider().trim()
        if (raw.isBlank()) return null
        return raw.removeSuffix("/")
    }

    override fun close() { client.close() }

    companion object {
        private const val REQUEST_TIMEOUT_MS: Long = 10_000
        private const val CONNECT_TIMEOUT_MS: Long = 5_000
        private const val SOCKET_TIMEOUT_MS: Long = 10_000
    }
}
