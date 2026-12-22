package com.example

import com.example.data.repository.PasswordResetRequest
import com.example.data.repository.PasswordResetResponse
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression test untuk bug "Fail to prepare request body for sending"
 * pada fitur Reset Password Biller (admin-password-reset).
 *
 * Root cause: body JsonObject mentah tanpa ContentNegotiation ->
 * Content-Type: null dan Ktor gagal menyiapkan body.
 *
 * Fix: encode manual via @Serializable data class + contentType(Application.Json).
 */
class PasswordResetRequestTest {

    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun encodeRequest(request: PasswordResetRequest): String =
        json.encodeToString(PasswordResetRequest.serializer(), request)

    private fun decodeResponse(raw: String): PasswordResetResponse =
        json.decodeFromString(PasswordResetResponse.serializer(), raw)

    private fun parse(encoded: String): JsonElement = json.parseToJsonElement(encoded)

    private fun buildRequestBuilder(bodyJson: String): HttpRequestBuilder =
        HttpRequestBuilder().apply {
            setBody(bodyJson)
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
        }

    @Test
    fun request_serializes_to_edge_function_contract() {
        val request = PasswordResetRequest(target_user_id = "abc-123", new_password = "rahasia123")
        val encoded: String = encodeRequest(request)
        val obj = parse(encoded).jsonObject

        // Kontrak Edge Function: snake_case fields
        assertEquals("abc-123", obj["target_user_id"]!!.jsonPrimitive.content)
        assertEquals("rahasia123", obj["new_password"]!!.jsonPrimitive.content)
        // Tidak boleh ada field lain / camelCase
        assertEquals(2, obj.size)
        assertTrue(!obj.containsKey("targetUserId"))
    }

    @Test
    fun request_does_not_leak_password_into_extra_fields() {
        val request = PasswordResetRequest(target_user_id = "u", new_password = "p@ssw0rd9")
        val encoded: String = encodeRequest(request)
        // Password tepat satu kemunculan: hanya sebagai nilai field new_password.
        assertEquals(1, encoded.split("p@ssw0rd9").size - 1)
        assertTrue(encoded.contains("\"new_password\":\"p@ssw0rd9\""))
    }

    @Test
    fun response_decodes_including_unknown_fields() {
        val response = decodeResponse(
            """{"success":true,"message":"Password berhasil direset","user_id":"abc-123","extra":"ignored"}"""
        )
        assertTrue(response.success)
        assertEquals("Password berhasil direset", response.message)
        assertEquals("abc-123", response.user_id)
    }

    @Test
    fun failure_response_decodes() {
        val response = decodeResponse("""{"success":false,"message":"Anda tidak memiliki izin."}""")
        assertFalse(response.success)
        assertEquals("Anda tidak memiliki izin.", response.message)
    }

    @Test
    fun ktor_builder_sends_application_json_content_type() {
        // Simulasi persis builder yang dipakai resetBillerPassword()
        val builder = buildRequestBuilder("""{"target_user_id":"abc-123","new_password":"x"}""")

        val contentType: String? = builder.headers[HttpHeaders.ContentType]
        val accept: String? = builder.headers[HttpHeaders.Accept]

        // SEBELUM: Content-Type null -> "Fail to prepare request body" / HTTP 415
        assertEquals("application/json", contentType)
        assertEquals("application/json", accept)
    }
}
