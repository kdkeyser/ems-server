package io.konektis.ems.ui.charger

import io.konektis.ems.data.model.ChargerChange
import io.konektis.ems.data.model.ChargerConnection

enum class ChargerUiState {
    NO_CAR, CONNECTED_IDLE,
    /** A session has just begun, and the car takes no power yet. */
    STARTING,
    CHARGING,
    /** The charger was asked to end the session, and hasn't yet. */
    STOPPING,
    /** It answers, but can't tell whether there is a car. */
    ONLINE,
    /** Nothing is known: it isn't connected, or hasn't reported since. */
    UNAVAILABLE,
}

/** Decides which Charger-tab layout to show. [chargerW]: null when the charger can't be read. */
fun chargerUiState(connection: ChargerConnection?, chargerW: Int?, change: ChargerChange? = null): ChargerUiState = when (change) {
    ChargerChange.STARTING -> ChargerUiState.STARTING
    ChargerChange.STOPPING -> ChargerUiState.STOPPING
    null -> when (connection) {
        ChargerConnection.NotConnected -> ChargerUiState.NO_CAR
        ChargerConnection.Connected -> ChargerUiState.CONNECTED_IDLE
        // At 0 W the session goes on, but the car takes nothing.
        ChargerConnection.Charging -> if (chargerW == 0) ChargerUiState.CONNECTED_IDLE else ChargerUiState.CHARGING
        ChargerConnection.Unknown, null -> if (chargerW != null) ChargerUiState.ONLINE else ChargerUiState.UNAVAILABLE
    }
}
