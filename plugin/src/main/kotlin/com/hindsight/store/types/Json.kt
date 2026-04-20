package com.hindsight.store.types

import kotlinx.serialization.json.Json

object HindsightJson {
    val codec: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        classDiscriminator = "t"
    }

    inline fun <reified T> encode(value: T): String = codec.encodeToString(value)
    inline fun <reified T> decode(s: String): T = codec.decodeFromString(s)
}
