package com.example.data.repository

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

object SyncResponseParser {

    /**
     * Parses the RPC result robustly.
     * The new production schema returns a JsonObject.
     * The legacy/fallback schema returned a JsonArray containing the object.
     */
    fun <T> parse(jsonString: String, serializer: KSerializer<T>, defaultInstance: () -> T): T {
        val element = try {
            val trimmed = jsonString.trim()
            if (trimmed.isEmpty() || trimmed == "null") {
                return defaultInstance()
            }
            Json.parseToJsonElement(trimmed)
        } catch (e: Exception) {
            throw SerializationException("Format response tidak valid: ${e.message}")
        }

        val json = Json { ignoreUnknownKeys = true }
        
        return when (element) {
            is JsonObject -> {
                try {
                    json.decodeFromJsonElement(serializer, element)
                } catch (e: Exception) {
                    throw SerializationException("Format response tidak valid (Object): ${e.message}")
                }
            }
            is JsonArray -> {
                if (element.isEmpty()) {
                    defaultInstance()
                } else {
                    try {
                        json.decodeFromJsonElement(serializer, element.first())
                    } catch (e: Exception) {
                        throw SerializationException("Format response tidak valid (Array): ${e.message}")
                    }
                }
            }
            else -> {
                throw SerializationException("Format response tidak valid: Expected Object or Array")
            }
        }
    }
}
