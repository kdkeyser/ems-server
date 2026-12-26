package io.konektis.ems.ui.charger

import io.konektis.ems.data.model.ChargerConnection

enum class ChargerUiState {
    NO_CAR, CONNECTED_IDLE, CHARGING,
    /** It answers, but can't tell whether there is a car. */
    ONLINE,
    /** Nothing is known: it isn't connected, or hasn't reported since. */
    UNAVAILABLE,
}

/** Decides which Charger-tab layout to show. [chargerW]: null when the charger can't be read. */
fun chargerUiState(connection: ChargerConnection?, chargerW: Int?): ChargerUiState = when (connection) {
    ChargerConnection.NotConnected -> ChargerUiState.NO_CAR
    ChargerConnection.Connected -> ChargerUiState.CONNECTED_IDLE
    ChargerConnection.Charging -> ChargerUiState.CHARGING
    ChargerConnection.Unknown, null -> if (chargerW != null) ChargerUiState.ONLINE else ChargerUiState.UNAVAILABLE
}
