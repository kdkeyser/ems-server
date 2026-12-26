package io.konektis.cardata

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.roundToInt

/** The car's charge level in %, and when the car measured it, if the message says so readably. */
data class SocReading(val soc: Int, val measuredAt: Instant?)

/**
 * The charge level under [descriptor] in a CarData MQTT [payload]. Null on any unexpected shape, a
 * missing descriptor, or a value that is no percentage: a surprise must not crash the subscriber, nor
 * show up as a battery at 6400 %.
 */
fun parseSocReading(payload: String, descriptor: String): SocReading? = runCatching {
    val entry = Json.parseToJsonElement(payload).jsonObject["data"]?.jsonObject?.get(descriptor) ?: return null
    // The value may be a bare number or string, or an object with a "value" field.
    val fields = entry as? JsonObject
    val soc = (fields?.get("value") ?: entry).jsonPrimitive.doubleOrNull?.roundToInt()?.takeIf { it in 0..100 } ?: return null
    val measuredAt = runCatching { fields?.get("timestamp")?.jsonPrimitive?.content?.let { OffsetDateTime.parse(it).toInstant() } }.getOrNull()
    SocReading(soc, measuredAt)
}.getOrNull()
