package io.konektis.cardata

import io.konektis.config.Car
import kotlinx.serialization.Serializable

/**
 * BMW CarData integration config. The whole block is optional and disabled by default so existing
 * deployments load unchanged. When [enabled], [clientId], [vin] and [socDescriptor] must be non-blank.
 */
@Serializable
data class CarDataConfig(
    val enabled: Boolean = false,
    val clientId: String = "",
    val vin: String = "",
    val socDescriptor: String = "",
    val brokerHost: String = "customer.streaming-cardata.bmwgroup.com",
    val brokerPort: Int = 9000,
    /** What the household calls the car; blank when nobody gave it a name. */
    val name: String = "",
) {
    fun validated(): CarDataConfig {
        if (enabled) {
            require(clientId.isNotBlank()) { "cardata.clientId must be set when cardata.enabled" }
            require(vin.isNotBlank()) { "cardata.vin must be set when cardata.enabled" }
            require(socDescriptor.isNotBlank()) { "cardata.socDescriptor must be set when cardata.enabled" }
        }
        return this
    }
}

fun Car.toCarDataConfig() = CarDataConfig(
    enabled = enabled,
    clientId = clientId,
    vin = vin,
    socDescriptor = CarDataEndpoints.SOC_DESCRIPTOR,
    brokerHost = brokerHost,
    brokerPort = brokerPort,
    name = name.trim().takeIf { it != Car(type).name }.orEmpty(),
)
