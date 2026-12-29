package io.konektis

import io.konektis.cardata.CarFailure
import io.konektis.cardata.CarState
import io.konektis.config.ConfigSource
import io.konektis.config.DeviceKind
import io.konektis.config.FieldType
import io.konektis.config.ValidationCode
import io.konektis.devices.charger.ChargerChange
import io.konektis.devices.charger.ChargerConnection
import io.konektis.ems.SpareLevel
import io.konektis.history.DayItem
import io.konektis.history.HistoryPeriod
import io.konektis.logs.LogLevel
import io.konektis.ocpp.ChargePointStatus
import io.konektis.users.Permission
import io.konektis.users.Role
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.elementNames
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The compiler can't see across the server, the web app and the phone app, so this compares their
 * lists. When it fails, add the new case there; the compiler of that app then shows what must handle it.
 */
class WireNamesTest {
    @OptIn(ExperimentalSerializationApi::class)
    private fun names(serializer: KSerializer<*>) =
        serializer.descriptor.let { d -> (0 until d.elementsCount).map(d::getElementName) }.toSet()

    private fun quoted(text: String, quote: Char) = Regex("$quote([\\w-]+)$quote").findAll(text).map { it.groupValues[1] }.toSet()

    private fun web(list: String): Set<String> {
        val source = File("web/src/wire.ts").readText()
        val body = assertNotNull(Regex("export const $list = \\[(.*?)] as const", RegexOption.DOT_MATCHES_ALL).find(source), list)
        return quoted(body.groupValues[1], '\'')
    }

    private fun phone(file: String, enum: String): String {
        val source = File("android/app/src/main/kotlin/io/konektis/ems/data/model/$file.kt").readText()
        val start = Regex("enum class $enum\\b[^{]*\\{").find(source)
        return source.substring(assertNotNull(start, enum).range.last + 1).substringBefore('}')
    }

    private fun phoneNames(file: String, enum: String) = Regex("\\b[A-Z]\\w*").findAll(phone(file, enum)).map { it.value }.toSet()

    @OptIn(ExperimentalSerializationApi::class)
    @Test fun `the web app knows every value the server sends`() {
        assertEquals(ApiError.entries.map { it.name }.toSet(), web("errorCodes"))
        assertEquals(names(ValidationCode.serializer()), web("validationCodes"))
        assertEquals(names(ConfigSource.serializer()), web("configSources"))
        assertEquals(names(DeviceKind.serializer()), web("deviceKinds"))
        assertEquals(names(FieldType.serializer()), web("fieldTypes"))
        assertEquals(names(Role.serializer()), web("roles"))
        assertEquals(names(Permission.serializer()), web("permissions"))
        assertEquals(LogLevel.entries.map { it.name }, web("logLevels").toList(), "in this order")
        assertEquals(names(ManagerMode.serializer()), web("managerModes"))
        assertEquals(HistoryPeriod.entries.map { it.param }.toSet(), web("historyPeriods"))
        assertEquals(names(HistoryPeriod.serializer()), web("historyPeriods"))
        assertEquals(names(ChargerMode.serializer()), web("chargerModes"))
        assertEquals(names(DeviceCategory.serializer()), web("deviceCategories"))
        assertEquals(names(ChargerConnection.serializer()), web("chargerConnections"))
        assertEquals(names(ChargerChange.serializer()), web("chargerChanges"))
        assertEquals(names(SpareLevel.serializer()), web("spareLevels"))
        assertEquals(ChargePointStatus.entries.map { it.name }.toSet(), web("connectorStatuses"))
        assertEquals(names(CarFailure.serializer()), web("carFailures"))
        assertEquals(CarState.serializer().descriptor.getElementDescriptor(1).elementNames.toSet(), web("carStates"))
    }

    @Test fun `the phone app knows every value the server sends`() {
        assertEquals(names(ManagerMode.serializer()), phoneNames("WsMessage", "ManagerMode"))
        assertEquals(names(ChargerMode.serializer()), phoneNames("WsMessage", "ChargerMode"))
        assertEquals(names(ChargerConnection.serializer()), phoneNames("ChargerConnection", "ChargerConnection"))
        assertEquals(names(SpareLevel.serializer()), quoted(phone("StatusState", "SpareLevel"), '"'))
        assertEquals(names(ChargerChange.serializer()), quoted(phone("StatusState", "ChargerChange"), '"'))
        assertEquals(names(DayItem.serializer()), quoted(phone("WsMessage", "DayItem"), '"'))
        assertEquals(names(HistoryPeriod.serializer()), quoted(phone("WsMessage", "HistoryPeriod"), '"'))
        assertEquals(names(DeviceCategory.serializer()) + "unknown", quoted(phone("DeviceCategory", "DeviceCategory"), '"'))
    }
}
