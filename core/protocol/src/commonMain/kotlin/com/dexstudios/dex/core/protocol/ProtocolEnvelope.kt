package com.dexstudios.dex.core.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The canonical `{type, data}` envelope every control-channel message rides in.
 * Build with [ProtocolEnvelope.envelopeOf] or [ProtocolEnvelope.envelopeOfPayload],
 * decode with [ProtocolEnvelope.decode], [ProtocolEnvelope.decodeType],
 * [ProtocolEnvelope.decodeData], or [ProtocolEnvelope.decodePayload]. No call site may
 * hand-roll the envelope shape.
 */
object ProtocolEnvelope {
    /**
     * One shared Json for protocol decode/encode:
     * - `ignoreUnknownKeys = true`: forward-compatible with newer peers.
     * - `encodeDefaults = true`: ensures canonical wire fields (`protocolVersion`, `sensitive`,
     *   `incognito`, `codec`, `audioEnabled`, `heldCount`, etc.) are always emitted on the wire
     *   for non-Kotlin peers, byte-compatible with [envelopeOf].
     * - `explicitNulls = false`: omits absent optional fields instead of emitting `null`.
     */
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** Builds the canonical `{type, data}` envelope as a sendable JSON string. */
    inline fun envelopeOf(type: String, crossinline data: JsonObjectBuilder.() -> Unit = {}): String = buildJsonObject {
        put(FieldNames.TYPE, type)
        putJsonObject(FieldNames.DATA) { data() }
    }.toString()

    /** Builds the envelope as a structured [JsonObject] for senders that serialize later. */
    inline fun envelopeObjectOf(type: String, crossinline data: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
        put(FieldNames.TYPE, type)
        putJsonObject(FieldNames.DATA) { data() }
    }

    /** Builds the canonical `{type, data}` envelope from a `@Serializable` payload DTO. */
    inline fun <reified T> envelopeOfPayload(type: String, payload: T): String = envelopeObjectOfPayload(type, payload).toString()

    /** Builds the structured `{type, data}` [JsonObject] from a `@Serializable` payload DTO. */
    inline fun <reified T> envelopeObjectOfPayload(type: String, payload: T): JsonObject {
        val dataObj = json.encodeToJsonElement(payload).jsonObject
        return buildJsonObject {
            put(FieldNames.TYPE, type)
            put(FieldNames.DATA, dataObj)
        }
    }

    data class DecodedEnvelope(val type: String?, val data: JsonObject?)

    /** Decodes both `type` and `data` in a single JSON pass, or null when malformed. */
    fun decode(frame: String): DecodedEnvelope? = runCatching {
        val obj = frame.parseJson()
        DecodedEnvelope(
            type = obj[FieldNames.TYPE]?.jsonPrimitive?.contentOrNull,
            data = obj[FieldNames.DATA] as? JsonObject,
        )
    }.getOrNull()

    /** Extracts the `type` discriminator, or null when absent/malformed. */
    fun decodeType(frame: String): String? = runCatching {
        frame.parseJson().jsonObject[FieldNames.TYPE]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    /** Extracts the `data` object, or null when absent/malformed. */
    fun decodeData(frame: String): JsonObject? = runCatching {
        frame.parseJson().jsonObject[FieldNames.DATA] as? JsonObject
    }.getOrNull()

    /** Decodes a previously extracted `data` [JsonObject] into a typed payload DTO, or null on error. */
    inline fun <reified T> decodePayload(data: JsonObject): T? = runCatching {
        json.decodeFromJsonElement<T>(data)
    }.getOrNull()

    /**
     * Decodes a raw envelope frame into [T], optionally verifying that `type` matches
     * [expectedType]. Returns null when malformed, mismatched, or missing `data`.
     */
    inline fun <reified T> decodeEnvelopePayload(frame: String, expectedType: String? = null): T? {
        val decoded = decode(frame) ?: return null
        if (expectedType != null && decoded.type != expectedType) return null
        val data = decoded.data ?: return null
        return decodePayload<T>(data)
    }

    private fun String.parseJson(): JsonObject = json.parseToJsonElement(this).jsonObject
}
