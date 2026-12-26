package io.konektis.ems.data.model

import kotlinx.serialization.Serializable

/** The kinds of device in the status feed; mirrors the server's DeviceCategory. */
@Serializable(with = DeviceCategorySerializer::class)
enum class DeviceCategory(val wire: String) {
    GRID("grid"),
    SOLAR("solar"),
    CHARGER("charger"),
    BATTERY("battery"),
    HEAT_PUMP("heatpump"),
    /** Added to the server after this app was made. */
    UNKNOWN("unknown"),
}

object DeviceCategorySerializer : LenientEnumSerializer<DeviceCategory>(
    "DeviceCategory", DeviceCategory.entries, DeviceCategory.UNKNOWN, DeviceCategory::wire,
)
