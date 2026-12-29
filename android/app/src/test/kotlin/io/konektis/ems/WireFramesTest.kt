package io.konektis.ems

import io.konektis.ems.data.model.AmpRange
import io.konektis.ems.data.model.CarBattery
import io.konektis.ems.data.model.ChargerChange
import io.konektis.ems.data.model.ChargerConnection
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ChargerMode
import io.konektis.ems.data.model.ClientMessage
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DayPower
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.GridPeak
import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ItemEnergy
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.Message
import io.konektis.ems.data.model.Spare
import io.konektis.ems.data.model.SpareLevel
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.data.ws.WS_JSON
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The app against the fixtures in `wire/` at the top of the repository, which the server's tests read too. */
class WireFramesTest {
    private val wire = File("../../wire")
    private val control = ChargerControl(ChargerMode.FIXED, 10, charging = false)

    @Test
    fun `the app reads every message the server sends`() {
        val expected: List<Message> = listOf(
            Message.Authenticated("anna", canChangeMode = true, hasHistory = true, hasPeriods = true),
            Message.Authenticated("anna", canChangeMode = false),
            Message.Unauthorized("anna"),
            Message.ModeUpdate(ManagerMode.MANUAL),
            Message.ChargerControlUpdate(control, AmpRange(6, 16)),
            Message.ChargerControlUpdate(control),
            Message.CarStateUpdate(62, 1_700_000_000_000),
            Message.CarStateUpdate(null),
            Message.CarStateUpdate(62, 1_700_000_000_000, name = "BMW iX1", linkLost = true),
            Message.DayUpdate(DayItem.GRID, "2026-12-26", DayPower(1_798_239_600, 300, listOf(-1200, null, 400), 9_000, 1_000)),
            Message.DayUpdate(DayItem.HOUSE, "2026-12-26", DayPower(1_798_239_600, 300, listOf(null), null, null, missingMinutes = 20)),
            Message.DayUpdate(DayItem.HEAT_PUMP, "2026-12-26", null),
            Message.EnergyUpdate(DayItem.GRID, HistoryPeriod.YEAR, "2026-12-26", listOf(ItemEnergy("2026-01-01", 90_000, 1_000), ItemEnergy("2026-02-01", null))),
            Message.EnergyUpdate(DayItem.HOUSE, HistoryPeriod.WEEK, "2026-12-26", listOf(ItemEnergy("2026-12-21", 9_000, missingMinutes = 20))),
            Message.EnergyUpdate(DayItem.SOLAR, HistoryPeriod.MONTH, "2026-12-26", null),
        )
        assertEquals(expected, wire.resolve("ws-server.jsonl").readLines().map { WS_JSON.decodeFromString<Message>(it) })
    }

    @Test
    fun `the app sends exactly the agreed messages`() {
        val sent: List<ClientMessage> = listOf(
            ClientMessage.Authenticate("anna", "secret"),
            ClientMessage.SetCharging(control),
            ClientMessage.SetMode(ManagerMode.MANUAL),
            ClientMessage.GetDay(DayItem.HEAT_PUMP, "2026-12-26"),
            ClientMessage.GetEnergy(DayItem.HEAT_PUMP, HistoryPeriod.MONTH, "2026-12-26"),
        )
        assertEquals(wire.resolve("ws-phone.jsonl").readLines(), sent.map { WS_JSON.encodeToString(it) })
    }

    @Test
    fun `the app reads the status feed`() {
        val status = WS_JSON.decodeFromString<StatusState>(wire.resolve("status.json").readText())
        assertEquals(listOf("Grid meter", "Roof", "charger", "battery", "heatpump"), status.devices.map { it.name })
        assertEquals(DeviceCategory.entries.filter { it != DeviceCategory.UNKNOWN }.toSet(), status.devices.map { it.category }.toSet())
        assertEquals(DeviceHealth.Online(1, 300, "50% SoC", 50), status.devices[3].health)
        assertEquals(DeviceHealth.Offline(null, "error"), status.devices[4].health)
        assertEquals(listOf(900, -120, 300, 50, 0, null), status.run { listOf(totalSolarW, gridW, batteryW, batteryCharge, chargerW, heatpumpW) })
        assertEquals(ChargerConnection.Charging, status.chargerConnection)
        assertEquals(Spare.Known(2400, enough = true, SpareLevel.EXCESS), status.spare)
        assertEquals(GridPeak(5817, 1796757300000, 6200), status.peak)
        assertEquals(true, status.storingHeat)
        assertEquals(ChargerChange.STARTING, status.chargerChange)
    }
}
