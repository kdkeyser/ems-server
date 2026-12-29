package io.konektis.ocpp

import io.konektis.config.OcppConfig
import io.konektis.devices.Watt
import io.konektis.devices.charger.ChargerChange
import io.konektis.devices.charger.ChargerConnection
import io.konektis.devices.charger.ChargerState
import io.konektis.devices.charger.OcppCharger
import io.konektis.ocpp.db.*
import io.ktor.websocket.*
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.Database
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class OcppServiceTest {

    private fun newService(acceptCp: Boolean = true, acceptTags: Boolean = true): OcppService =
        newServiceOn(freshTestDb(), acceptCp, acceptTags)

    private fun newServiceOn(db: Database, acceptCp: Boolean = true, acceptTags: Boolean = true): OcppService {
        val cfg = OcppConfig(heartbeatInterval = 300,
            callTimeoutSeconds = 1, acceptUnknownChargePoints = acceptCp, acceptUnknownIdTags = acceptTags,
            autoProbeOnBoot = false)
        return OcppService(ChargePointStore(db), IdTagStore(db), TransactionStore(db), cfg)
            .also { it.initStores() }
    }

    @Test
    fun bootAcceptsWhenAutoAcceptOn() = runTest {
        val svc = newService(acceptCp = true)
        svc.registerSession("CP01", mockk(relaxed = true))
        val resp = svc.handleBootNotification("CP01", BootNotificationRequest("Acme", "X1"))
        assertEquals(RegistrationStatus.Accepted, resp.status)
        assertEquals(300, resp.interval)
    }

    @Test
    fun bootPendingWhenAutoAcceptOff() = runTest {
        val svc = newService(acceptCp = false)
        svc.registerSession("CP02", mockk(relaxed = true))
        val resp = svc.handleBootNotification("CP02", BootNotificationRequest("Acme", "X1"))
        assertEquals(RegistrationStatus.Pending, resp.status)
    }

    @Test
    fun startTransactionPersistsOnStop() = runTest {
        val svc = newService()
        svc.registerSession("CP03", mockk(relaxed = true))
        val start = svc.handleStartTransaction("CP03",
            StartTransactionRequest(connectorId = 1, idTag = "TAG1", meterStart = 0))
        svc.handleStopTransaction("CP03",
            StopTransactionRequest(transactionId = start.transactionId, meterStop = 1000))
        val recent = svc.recentTransactions(10)
        assertEquals(1, recent.size)
        assertEquals(1000, recent.first().meterStop)
    }

    @Test
    fun statusNotificationUpdatesLiveState() = runTest {
        val svc = newService()
        svc.registerSession("CP04", mockk(relaxed = true))
        svc.handleStatusNotification("CP04",
            StatusNotificationRequest(connectorId = 1, status = ChargePointStatus.Available))
        val cp = svc.stateFlow.value.chargePoints.single { it.chargePointId == "CP04" }
        assertEquals(ChargePointStatus.Available, cp.connectors.single().status)
    }

    @Test
    fun transactionIdsContinueAcrossRestart() = runTest {
        val db = freshTestDb()
        val svc1 = newServiceOn(db)
        svc1.registerSession("CP1", mockk(relaxed = true))
        val first = svc1.handleStartTransaction("CP1",
            StartTransactionRequest(connectorId = 1, idTag = "TAG1", meterStart = 0))
        svc1.handleStopTransaction("CP1",
            StopTransactionRequest(transactionId = first.transactionId, meterStop = 500))

        // simulate restart: new service over the SAME db
        val svc2 = newServiceOn(db)
        svc2.registerSession("CP1", mockk(relaxed = true))
        val second = svc2.handleStartTransaction("CP1",
            StartTransactionRequest(connectorId = 1, idTag = "TAG1", meterStart = 0))
        assertTrue(second.transactionId > first.transactionId)
    }

    @Test
    fun meterValuesPowerExtractionFeedsLatestPowerW() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))

        // W passthrough
        svc.handleMeterValues("CP1", MeterValuesRequest(connectorId = 1, meterValue = listOf(
            MeterValue(listOf(SampledValue(value = "2300", measurand = Measurand.PowerActiveImport, unit = UnitOfMeasure.W))))))
        assertEquals(2300, svc.latestPowerReading("CP1", 1)?.watts)

        // kW -> W
        svc.handleMeterValues("CP1", MeterValuesRequest(connectorId = 1, meterValue = listOf(
            MeterValue(listOf(SampledValue(value = "3.5", measurand = Measurand.PowerActiveImport, unit = UnitOfMeasure.kW))))))
        assertEquals(3500, svc.latestPowerReading("CP1", 1)?.watts)
    }

    @Test
    fun meterValuesWithContextDeserializesAndExtractsPower() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val payload = """
            {"connectorId":1,"meterValue":[{"timestamp":"2026-01-01T00:00:00Z","sampledValue":[
              {"value":"2300","context":"Sample.Periodic","measurand":"Power.Active.Import","unit":"W"}
            ]}]}
        """.trimIndent()
        val req = json.decodeFromString<MeterValuesRequest>(payload)
        svc.handleMeterValues("CP1", req)
        assertEquals(2300, svc.latestPowerReading("CP1", 1)?.watts)
    }

    @Test
    fun meterValuesRecoverTransactionIdWhenStartWasMissed() = runTest {
        // A transaction already running when this server (re)started: no StartTransaction is replayed,
        // but MeterValues still carry the id. The live state must adopt it.
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        assertNull(svc.activeTransactionId("CP1", 1))

        svc.handleMeterValues("CP1", MeterValuesRequest(connectorId = 1, transactionId = 77, meterValue = listOf(
            MeterValue(listOf(SampledValue(value = "2300", measurand = Measurand.PowerActiveImport, unit = UnitOfMeasure.W))))))

        assertEquals(77, svc.activeTransactionId("CP1", 1))
    }

    @Test
    fun stopClearsRecoveredTransactionWithNoRecordedStart() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        svc.handleMeterValues("CP1", MeterValuesRequest(connectorId = 1, transactionId = 77, meterValue = emptyList()))
        assertEquals(77, svc.activeTransactionId("CP1", 1))

        svc.handleStopTransaction("CP1",
            StopTransactionRequest(transactionId = 77, meterStop = 1000))

        assertNull(svc.activeTransactionId("CP1", 1))
        // We never saw its start, so there is nothing to record in history.
        assertEquals(0, svc.recentTransactions(10).size)
    }

    @Test
    fun authorizeRejectsBlankIdTag() = runTest {
        val svc = newService(acceptTags = true)
        svc.registerSession("CP1", mockk(relaxed = true))
        val r = svc.handleAuthorize(AuthorizeRequest(idTag = ""))
        assertEquals(AuthorizationStatus.Invalid, r.idTagInfo.status)
    }

    @Test
    fun `initStores seeds the EMS idTag as Accepted`() = runTest {
        val db = freshTestDb()
        val svc = OcppService(
            ChargePointStore(db), IdTagStore(db), TransactionStore(db),
            OcppConfig(300, acceptUnknownChargePoints = true, autoProbeOnBoot = false),
        ).also { it.initStores() }
        val tag = svc.listIdTags().single { it.idTag == "EMS" }
        assertEquals(AuthorizationStatus.Accepted, tag.status)
    }

    @Test
    fun `recovered transaction id bumps the counter past it`() = runTest {
        val db = freshTestDb()
        val svc = OcppService(
            ChargePointStore(db), IdTagStore(db), TransactionStore(db),
            OcppConfig(300, acceptUnknownChargePoints = true, autoProbeOnBoot = false),
        ).also { it.initStores() }
        svc.registerSession("CP1", mockk(relaxed = true))
        // Charger reports an in-flight transaction the server never issued (recovered after restart).
        svc.handleMeterValues("CP1", MeterValuesRequest(connectorId = 1, transactionId = 500, meterValue = emptyList()))
        val resp = svc.handleStartTransaction(
            "CP1", StartTransactionRequest(connectorId = 1, idTag = "EMS", meterStart = 0),
        )
        assertTrue(resp.transactionId > 500, "expected id > 500, got ${resp.transactionId}")
    }

    @Test
    fun `meterValues power readings carry a timestamp`() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        svc.handleMeterValues("CP1", MeterValuesRequest(connectorId = 1, meterValue = listOf(
            MeterValue(listOf(SampledValue(value = "2300", measurand = Measurand.PowerActiveImport, unit = UnitOfMeasure.W))))))
        val reading = svc.latestPowerReading("CP1", 1)
        assertEquals(2300, reading?.watts)
        assertTrue(reading!!.at.elapsedNow() < 5.seconds)
    }

    @Test
    fun `rejected idTag does not open a live transaction`() = runTest {
        val svc = newService(acceptTags = false) // unknown tags are rejected
        svc.registerSession("CP1", mockk(relaxed = true))
        val resp = svc.handleStartTransaction("CP1",
            StartTransactionRequest(connectorId = 1, idTag = "UNKNOWN", meterStart = 0))
        assertEquals(AuthorizationStatus.Invalid, resp.idTagInfo.status)
        assertNull(svc.activeTransactionId("CP1", 1),
            "a rejected transaction must not be tracked as charging")
    }

    @Test
    fun `reconnect without BootNotification restores persisted capabilities`() = runTest {
        val db = freshTestDb()
        val svcA = newServiceOn(db)
        svcA.registerSession("CP1", mockk(relaxed = true))
        svcA.handleBootNotification("CP1", BootNotificationRequest("Acme", "X1"))
        svcA.applyCapabilityProbe("CP1", GetConfigurationResponse(
            configurationKey = listOf(ConfigurationKey("SupportedFeatureProfiles", "Core,SmartCharging"))))
        assertTrue(svcA.isPowerControlCapable("CP1"))

        // Server restart: the charger reconnects but sends no BootNotification
        // (OCPP 1.6 only requires one per charger reboot).
        val svcB = newServiceOn(db)
        svcB.registerSession("CP1", mockk(relaxed = true))
        assertTrue(svcB.isPowerControlCapable("CP1"),
            "SmartCharging capability must survive a reconnect without boot")
    }

    @Test
    fun `stale connection close does not evict a newer session`() = runTest {
        val svc = newService()
        val oldWs = mockk<DefaultWebSocketSession>(relaxed = true)
        val newWs = mockk<DefaultWebSocketSession>(relaxed = true)
        svc.registerSession("CP1", oldWs)
        svc.registerSession("CP1", newWs)   // charger reconnected while the old socket lingers
        svc.unregisterSession("CP1", oldWs) // the old connection finally times out
        assertEquals(listOf("CP1"), svc.stateFlow.value.chargePoints.map { it.chargePointId }, "live session must survive the stale close")
        svc.unregisterSession("CP1", newWs)
        assertEquals(emptyList(), svc.stateFlow.value.chargePoints)
    }

    @Test
    fun previouslyAcceptedChargePointStaysAcceptedWithAutoAcceptOff() = runTest {
        val db = freshTestDb()
        // First boot with auto-accept on: CPX gets accepted + persisted.
        val svcA = newServiceOn(db, acceptCp = true)
        svcA.registerSession("CPX", mockk(relaxed = true))
        assertEquals(RegistrationStatus.Accepted,
            svcA.handleBootNotification("CPX", BootNotificationRequest("Acme", "X1")).status)

        // Restart with auto-accept off: the persisted accepted record still wins.
        val svcB = newServiceOn(db, acceptCp = false)
        svcB.registerSession("CPX", mockk(relaxed = true))
        assertEquals(RegistrationStatus.Accepted,
            svcB.handleBootNotification("CPX", BootNotificationRequest("Acme", "X1")).status)
    }

    @Test
    fun `OCPP options apply to the next message`() = runTest {
        val db = freshTestDb()
        var options = OcppConfig(heartbeatInterval = 300,
            acceptUnknownChargePoints = true, acceptUnknownIdTags = true, autoProbeOnBoot = false)
        val svc = OcppService(ChargePointStore(db), IdTagStore(db), TransactionStore(db)) { options }.also { it.initStores() }
        svc.registerSession("CP", mockk(relaxed = true))
        assertEquals(300, svc.handleBootNotification("CP", BootNotificationRequest("Acme", "X1")).interval)
        assertEquals(AuthorizationStatus.Accepted, svc.handleAuthorize(AuthorizeRequest("STRANGER")).idTagInfo.status)

        options = options.copy(heartbeatInterval = 60, acceptUnknownIdTags = false)

        assertEquals(60, svc.handleBootNotification("CP", BootNotificationRequest("Acme", "X1")).interval)
        assertEquals(AuthorizationStatus.Invalid, svc.handleAuthorize(AuthorizeRequest("STRANGER")).idTagInfo.status)
        assertFalse(svc.acceptsUnknownIdTags)
    }

    private fun power(watts: Int, transactionId: Int?) = MeterValuesRequest(1, transactionId, listOf(
        MeterValue(listOf(SampledValue("$watts", Measurand.PowerActiveImport, unit = UnitOfMeasure.W)))))

    @Test fun `a late meter reading does not bring an ended session back`() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        val id = svc.handleStartTransaction("CP1", StartTransactionRequest(1, "T", 0)).transactionId
        svc.handleStopTransaction("CP1", StopTransactionRequest(id, 100))
        svc.handleMeterValues("CP1", power(0, id))
        assertNull(svc.activeTransactionId("CP1", 1))
        svc.handleMeterValues("CP1", power(2300, id + 5)) // another one, whose start was missed
        assertEquals(id + 5, svc.activeTransactionId("CP1", 1))
    }

    @Test fun `a free connector has no session, also when its stop never came`() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        svc.handleStartTransaction("CP1", StartTransactionRequest(1, "T", 0))
        svc.handleStatusNotification("CP1", StatusNotificationRequest(1, ChargePointStatus.Available))
        assertNull(svc.activeTransactionId("CP1", 1))
    }

    @Test fun `after a reconnect, a charging car is not taken for no car`() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        svc.handleMeterValues("CP1", power(2300, 77)) // before any status
        assertNull(svc.connectorStatus("CP1", 1))
        assertEquals(ChargerConnection.Unknown, OcppCharger("CP1", 1, svc).getState()?.update?.connection)
    }

    @Test fun `a stop does not hide that the car is still there`() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        val id = svc.handleStartTransaction("CP1", StartTransactionRequest(1, "T", 0)).transactionId
        svc.handleStatusNotification("CP1", StatusNotificationRequest(1, ChargePointStatus.Finishing))
        svc.handleStopTransaction("CP1", StopTransactionRequest(id, 100))
        assertEquals(ChargePointStatus.Finishing, svc.connectorStatus("CP1", 1))
    }

    @Test
    fun `a new session doesn't start with the reading of the one before, which is old`() = runTest {
        val svc = newService()
        svc.registerSession("CP1", mockk(relaxed = true))
        // Every reading is too old at once.
        val charger = OcppCharger("CP1", 1, svc, meterStaleAfter = Duration.ZERO)
        suspend fun start() = svc.handleStartTransaction("CP1", StartTransactionRequest(connectorId = 1, idTag = "TAG1", meterStart = 0)).transactionId

        val first = start()
        svc.handleMeterValues("CP1", power(7000, first))
        assertNull(charger.getState(), "it stopped reporting during the session")
        svc.handleStopTransaction("CP1", StopTransactionRequest(transactionId = first, meterStop = 500))
        start()
        assertEquals(ChargerState(Watt(0), ChargerConnection.Charging, ChargerChange.STARTING), charger.getState()?.update)
    }
}
