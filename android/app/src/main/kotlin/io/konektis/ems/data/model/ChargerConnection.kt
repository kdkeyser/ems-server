package io.konektis.ems.data.model

import kotlinx.serialization.Serializable

/** App-facing car-connection state; mirrors the server's ChargerConnection enum names. */
@Serializable(with = ChargerConnectionSerializer::class)
enum class ChargerConnection { NotConnected, Connected, Charging, Unknown }

object ChargerConnectionSerializer : LenientEnumSerializer<ChargerConnection>(
    "ChargerConnection", ChargerConnection.entries, ChargerConnection.Unknown, ChargerConnection::name,
)
