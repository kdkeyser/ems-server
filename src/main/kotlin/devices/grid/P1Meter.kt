package io.konektis.devices.grid

import io.klogging.Klogging
import io.konektis.GlobalTimeSource
import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Volt
import io.konektis.devices.Watt
import io.konektis.history.HOME_ZONE
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

@Serializable
private data class P1MeterValues(
    val active_power_w: Float,
    /** Only meters that measure it send a voltage; nothing here uses the other phases. */
    val active_voltage_l1_v: Float? = null,
    val total_power_import_kwh: Double? = null,
    /** HomeWizard's spelling. Only Belgian meters send it. */
    val montly_power_peak_w: Float? = null,
    /** Any JSON: whatever it holds, it must not cost the reading of the power. */
    val montly_power_peak_timestamp: JsonElement? = null,
) {
    fun monthPeak(): MonthPeak? {
        val power = Watt((montly_power_peak_w ?: return null).toInt())
        // In a month without a peak yet, the time says nothing.
        return MonthPeak(power, if (power == Watt.ZERO) null else meterTime((montly_power_peak_timestamp as? JsonPrimitive)?.contentOrNull))
    }
}

private val METER_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss")

/** 261208201500 is 8 December 2026, 20:15 on the clock at home. Null for anything else. */
private fun meterTime(text: String?): Instant? = try {
    text?.let { LocalDateTime.parse(it, METER_TIME).atZone(HOME_ZONE).toInstant() }
} catch (_: DateTimeParseException) {
    null
}

class P1Meter(
    private val host: String,
    /** Makes the HTTP client; tests answer in the meter's place. */
    private val newClient: (HttpClientConfig<*>.() -> Unit) -> HttpClient = { HttpClient(CIO, it) },
) : Klogging, Grid {
    private var client = connect()
    private var internalState: DeviceUpdate<GridState>? = null
    private val mutex = Mutex()

    private fun connect() = newClient {
        install(ContentNegotiation) {
            json(Json {
                isLenient = true
                ignoreUnknownKeys = true
            })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 5_000
            connectTimeoutMillis = 3_000
        }
    }

    override fun close() = client.close()

    override suspend fun update() {
        mutex.withLock {
            internalState = read()
            logger.trace { "P1Meter: $internalState" }
        }
    }

    override suspend fun getState(): DeviceUpdate<GridState>? = mutex.withLock { internalState }

    /** Null when the meter refuses: the reading before it is not the grid of now. */
    private suspend fun read(): DeviceUpdate<GridState>? {
        val response = client.get("http://$host/api/v1/data")
        if (!response.status.isSuccess()) {
            client.close()
            client = connect()
            return null
        }
        val values: P1MeterValues = response.body()
        return DeviceUpdate(
            GlobalTimeSource.source.markNow(),
            GridState(
                Watt(values.active_power_w.toInt()), values.active_voltage_l1_v?.let { Volt(it.toUInt()) },
                values.total_power_import_kwh?.times(1_000), values.monthPeak(),
            ),
        )
    }
}
