package io.konektis.ems.data.ws

import kotlinx.coroutines.flow.MutableStateFlow

/** Whether the app is on screen. Both connections to the server are closed while it is not. */
class AppVisibility {
    val visible = MutableStateFlow(true)
}
