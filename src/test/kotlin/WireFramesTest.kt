package io.konektis

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** `/ws` against the fixtures in `wire/`, which the phone app's tests read too. See wire/README.md. */
class WireFramesTest {
    private val control = ChargerControl(ChargerMode.FIXED, 10, charging = false)

    @Test fun `the server sends exactly the agreed messages`() {
        val sent: List<Message> = listOf(
            Message.PowerUsageUpdate(listOf(Update(Devices.SOLAR, 900), Update(Devices.GRID, -120))),
            Message.Authenticated("anna"),
            Message.Authenticated("anna", canChangeMode = false),
            Message.Unauthorized("anna"),
            Message.ModeUpdate(ManagerMode.MANUAL),
            Message.ChargerControlUpdate(control),
            Message.CarStateUpdate(62, 1_700_000_000_000),
            Message.CarStateUpdate(null),
        )
        assertEquals(File("wire/ws-server.jsonl").readLines(), sent.map { Json.encodeToString(it) })
    }

    @Test fun `the server reads what the phone app sends`() {
        val expected: List<ClientMessage> = listOf(
            ClientMessage.Authenticate("anna", "secret"),
            ClientMessage.SetCharging(control),
            ClientMessage.SetMode(ManagerMode.MANUAL),
        )
        assertEquals(expected, File("wire/ws-phone.jsonl").readLines().map(::deserializeClientMessage))
    }

    @Test fun `every kind of message has a fixture`() {
        fun kinds(file: String) = File("wire/$file").readLines().map { Regex(""""type":"(\w+)"""").find(it)!!.groupValues[1] }.toSet()
        assertEquals(Message::class.sealedSubclasses.map { it.simpleName }.toSet(), kinds("ws-server.jsonl"))
        assertEquals(ClientMessage::class.sealedSubclasses.map { it.simpleName }.toSet(), kinds("ws-phone.jsonl"))
    }
}
