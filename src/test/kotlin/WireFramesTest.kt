package io.konektis

import io.konektis.devices.Ampere
import io.konektis.ems.AmpRange
import io.konektis.history.DayItem
import io.konektis.history.DayPower
import io.konektis.history.HistoryPeriod
import io.konektis.history.ItemEnergy
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** `/ws` against the fixtures in `wire/`, which the phone app's tests read too. See wire/README.md. */
class WireFramesTest {
    private val control = ChargerControl(ChargerMode.FIXED, Ampere(10), charging = false)

    @Test fun `the server sends exactly the agreed messages`() {
        val sent: List<Message> = listOf(
            Message.Authenticated("anna", canChangeMode = true, hasHistory = true, hasPeriods = true),
            Message.Authenticated("anna", canChangeMode = false, hasHistory = false, hasPeriods = false),
            Message.Unauthorized("anna"),
            Message.ModeUpdate(ManagerMode.MANUAL),
            Message.ChargerControlUpdate(control, AmpRange(Ampere(6), Ampere(16))),
            Message.ChargerControlUpdate(control),
            Message.CarStateUpdate(62, 1_700_000_000_000),
            Message.CarStateUpdate(null),
            Message.CarStateUpdate(62, 1_700_000_000_000, name = "BMW iX1", linkLost = true),
            Message.DayUpdate(DayItem.GRID, "2026-12-26", DayPower(1_798_239_600, 300, listOf(-1200, null, 400), 9_000, 1_000)),
            Message.DayUpdate(DayItem.HOUSE, "2026-12-26", DayPower(1_798_239_600, 300, listOf(null), null, null, missingMinutes = 20)),
            Message.DayUpdate(DayItem.HEAT_PUMP, "2026-12-26", null),
            Message.EnergyUpdate(DayItem.GRID, HistoryPeriod.YEAR, "2026-12-26", listOf(ItemEnergy("2026-01-01", 90_000, 1_000), ItemEnergy("2026-02-01", null, null))),
            Message.EnergyUpdate(DayItem.HOUSE, HistoryPeriod.WEEK, "2026-12-26", listOf(ItemEnergy("2026-12-21", 9_000, missingMinutes = 20))),
            Message.EnergyUpdate(DayItem.SOLAR, HistoryPeriod.MONTH, "2026-12-26", null),
        )
        assertEquals(File("wire/ws-server.jsonl").readLines(), sent.map { Json.encodeToString(it) })
    }

    @Test fun `the server reads what the phone app sends`() {
        val expected: List<ClientMessage> = listOf(
            ClientMessage.Authenticate("anna", "secret"),
            ClientMessage.SetCharging(control),
            ClientMessage.SetMode(ManagerMode.MANUAL),
            ClientMessage.GetDay(DayItem.HEAT_PUMP, "2026-12-26"),
            ClientMessage.GetEnergy(DayItem.HEAT_PUMP, HistoryPeriod.MONTH, "2026-12-26"),
        )
        assertEquals(expected, File("wire/ws-phone.jsonl").readLines().map(::deserializeClientMessage))
    }

    @Test fun `every kind of message has a fixture`() {
        fun kinds(file: String) = File("wire/$file").readLines().map { Regex(""""type":"(\w+)"""").find(it)!!.groupValues[1] }.toSet()
        assertEquals(Message::class.sealedSubclasses.map { it.simpleName }.toSet(), kinds("ws-server.jsonl"))
        assertEquals(ClientMessage::class.sealedSubclasses.map { it.simpleName }.toSet(), kinds("ws-phone.jsonl"))
    }
}
