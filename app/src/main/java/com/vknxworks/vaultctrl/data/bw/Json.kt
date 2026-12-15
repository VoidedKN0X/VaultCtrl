package com.vknxworks.vaultctrl.data.bw

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Reading the server's JSON the forgiving way the official clients do: field names in any case ("Key", "key"),
 * null and missing treated alike, numbers that come as strings.
 */
val BwJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

fun JsonElement?.field(name: String): JsonElement? {
    val o = this as? JsonObject ?: return null
    val v = o[name] ?: o.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    return v?.takeIf { it !is JsonNull }
}

fun JsonElement?.str(name: String): String? = (field(name) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

fun JsonElement?.long(name: String): Long? {
    val p = field(name) as? JsonPrimitive ?: return null
    return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
}

fun JsonElement?.bool(name: String): Boolean? = (field(name) as? JsonPrimitive)?.booleanOrNull

fun JsonElement?.arr(name: String): List<JsonElement> = (field(name) as? JsonArray) ?: emptyList()

fun JsonElement?.obj(name: String): JsonObject? = field(name) as? JsonObject

/** The key under which [o] keeps [name], whatever its case, or [name] itself. */
fun JsonObject.keyFor(name: String): String = keys.firstOrNull { it.equals(name, ignoreCase = true) } ?: name

/** [o] with [name] (in whatever case it already has) set to [value]. */
fun JsonObject.with(name: String, value: JsonElement): JsonObject = JsonObject(toMutableMap().also { it[keyFor(name)] = value })

fun js(s: String?): JsonElement = if (s == null) JsonNull else JsonPrimitive(s)

/** The readable part of an error answer (Bitwarden and Vaultwarden put it in different places). */
fun errorMessage(v: JsonElement?): String? {
    v.obj("ErrorModel")?.str("Message")?.let { return it }
    val ve = v.obj("validationErrors")
    if (ve != null) {
        val msgs = ve.values.flatMap { (it as? JsonArray) ?: emptyList() }.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        if (msgs.isNotEmpty()) return msgs.joinToString(" ")
    }
    return v.str("message") ?: v.str("error_description") ?: v.str("error")
}

object Dates {
    fun now(): Long = System.currentTimeMillis() / 1000

    /** ISO 8601 in UTC with milliseconds, as the server writes dates ("2026-12-14T10:00:00.000Z"). */
    fun iso(secs: Long): String = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(secs))

    fun isoNow(): String = iso(now())

    /** Unix seconds from an ISO 8601 date ("2026-12-14T10:00:00.123456Z", "+01:00" offsets); null when unreadable. */
    fun parse(s: String?): Long? {
        val t = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { OffsetDateTime.parse(t).toEpochSecond() }.getOrNull()
            ?: runCatching { Instant.parse(t).epochSecond }.getOrNull()
            ?: runCatching { java.time.LocalDateTime.parse(t).toEpochSecond(ZoneOffset.UTC) }.getOrNull()
    }
}
