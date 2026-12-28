package io.konektis.ems

import io.konektis.devices.sumOrNull
import io.klogging.Klogging
import io.konektis.cardata.CarBattery
import io.konektis.cardata.CarDataService
import io.konektis.cardata.CarView
import io.konektis.ChargerControl
import io.konektis.ChargerMode
import io.konektis.GlobalTimeSource
import io.konektis.ManagerMode
import io.konektis.config.Config
import io.konektis.devices.Ampere
import io.konektis.devices.Watt
import io.konektis.devices.World
import io.konektis.devices.WorldHolder
import io.konektis.devices.charger.ChargerCommand
import io.konektis.devices.charger.ChargerConnection
import io.konektis.devices.grid.Grid
import io.konektis.devices.grid.GridState
import io.konektis.devices.smartConsumers.ConsumeMode
import io.konektis.ocpp.db.ControlStore
import io.konektis.devices.DeviceUpdate
import io.konektis.history.TimestampedEmsState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Whole amps, both ends included. */
@Serializable
data class AmpRange(val min: Ampere, val max: Ampere)

class EnergyManager(
    private val worldHolder: WorldHolder,
    private val configProvider: () -> Config,
    private val strategy: Strategy,
    private val controlStore: ControlStore,
    private val carDataService: CarDataService? = null,
    private val heatStorage: HeatStorage = HeatStorage(),
    time: TimeSource = GlobalTimeSource.source,
    clock: () -> Instant = Instant::now,
) : Klogging {

    /** Fixed-graph convenience (tests and any caller without hot-reload): static world + config. */
    constructor(
        world: World, config: Config, strategy: Strategy,
        controlStore: ControlStore, carDataService: CarDataService? = null, heatStorage: HeatStorage = HeatStorage(),
        time: TimeSource = GlobalTimeSource.source,
        clock: () -> Instant = Instant::now,
    ) : this(WorldHolder(world), { config }, strategy, controlStore, carDataService, heatStorage, time, clock)

    // The live device graph and config, re-read on every access so a saved change is picked up.
    private val world: World get() = worldHolder.current
    private val config: Config get() = configProvider()

    /** The grid or battery reading is missing. */
    private val blind = Lasting(time)
    /** The solar surplus for the charger is unknown. */
    private val surplusUnknown = Lasting(time)
    private val batteryDemand = BatteryDemand(time)

    val emsStateFlow = MutableStateFlow(EMSState(null, null, null, null, null, null, null))
    val modeFlow = MutableStateFlow(ManagerMode.AUTO)

    private val _storingHeatFlow = MutableStateFlow(false)
    /** Whether the heat pump was asked to store heat. */
    val storingHeatFlow: StateFlow<Boolean> = _storingHeatFlow.asStateFlow()

    private val sparePower = SparePower(time)
    private val _spareFlow = MutableStateFlow<Spare?>(null)
    /** Whether there is solar power to spare, for people who want to start a machine. Null without solar panels. */
    val spareFlow: StateFlow<Spare?> = _spareFlow.asStateFlow()

    private val peakWatch = PeakWatch(time, clock)
    private var watchedMeter: Grid? = null
    private val _peakFlow = MutableStateFlow<GridPeak?>(null)
    /** The highest quarter-hour of the month, and whether a new one is coming. Null when the meter doesn't keep it. */
    val peakFlow: StateFlow<GridPeak?> = _peakFlow.asStateFlow()

    /**
     * Non-conflating tap of every tick for the history collector. Unlike [emsStateFlow] (a StateFlow
     * that drops values equal to the previous one), this emits on every tick so identical consecutive
     * states during quiet periods are still recorded. DROP_OLDEST keeps tick() non-blocking if no
     * collector is attached or it falls behind.
     */
    private val _emsHistoryFlow = MutableSharedFlow<TimestampedEmsState>(
        extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val emsHistoryFlow: SharedFlow<TimestampedEmsState> = _emsHistoryFlow.asSharedFlow()

    /** Latest car battery level for the socket to push; a constant null flow when CarData is disabled. */
    val carBatteryFlow: StateFlow<CarBattery?> = carDataService?.batteryFlow ?: MutableStateFlow<CarBattery?>(null)

    /** The car with its name and the state of its link, for the phone app. */
    val carFlow: Flow<CarView> get() = carDataService?.viewFlow ?: flowOf(CarView())

    private val chargerKey: String?
        get() = config.devices.charger.firstOrNull()?.chargePointId

    /**
     * The whole amps the configured charger may be set to, or null without a charger. The only place that
     * rounds the configured limits: a minimum of 6.5 A is 7 A, a maximum of 15.5 A is 15 A.
     */
    val chargerAmps: AmpRange?
        get() = config.devices.charger.firstOrNull()?.chargingCurrent?.let {
            val min = ceil(it.min).toInt()
            AmpRange(Ampere(min), Ampere(maxOf(min, floor(it.max).toInt())))
        }

    private fun defaultControl() =
        ChargerControl(ChargerMode.SOLAR, chargerAmps?.max ?: Ampere(16), true)

    private val _chargerControlFlow = MutableStateFlow(defaultControl())
    val chargerControlFlow: StateFlow<ChargerControl> = _chargerControlFlow.asStateFlow()
    private val chargerControl: ChargerControl get() = _chargerControlFlow.value

    /** The charger the current choice is stored for. */
    private var storedKey: String? = chargerKey

    /** The choice is stored by the charger's name or ID, so a renamed charger needs it stored again. */
    private suspend fun keepChoiceForChangedCharger() {
        val key = chargerKey ?: return
        if (key == storedKey) return
        storedKey = key
        setCharging(chargerControl)
    }

    /** Load what users chose before the restart. Call it before the first [tick], which already acts on the mode. */
    suspend fun loadControl() {
        controlStore.init()
        controlStore.getMode()?.let { modeFlow.value = it }
        val key = chargerKey ?: return
        val rec = controlStore.get(key) ?: return
        _chargerControlFlow.value = ChargerControl(
            mode = rec.mode,
            fixedAmps = Ampere(rec.fixedAmps),
            charging = rec.charging,
        )
    }

    /** The nearest current the charger may have. */
    fun allowed(current: Ampere): Ampere = chargerAmps?.let { current.coerceIn(it.min, it.max) } ?: current

    /** A current the charger may not have becomes the nearest one it may. */
    suspend fun setCharging(wanted: ChargerControl) {
        val control = wanted.copy(fixedAmps = allowed(wanted.fixedAmps))
        _chargerControlFlow.value = control
        val key = chargerKey ?: return
        runCatchingLog("persist charger control") {
            controlStore.put(key, control.mode, control.fixedAmps.value, control.charging)
        }
    }

    suspend fun setMode(newMode: ManagerMode) {
        modeFlow.value = newMode
        runCatchingLog("persist mode") { controlStore.putMode(newMode) }
    }

    /** One control cycle. Called directly from the merged poll+control loop in Application. */
    suspend fun tick() {
        val meter = world.grid
        val grid = fresh(meter.getState())
        val emsState = buildEMSState(grid)
        emsStateFlow.value = emsState
        _emsHistoryFlow.tryEmit(TimestampedEmsState(Instant.now(), emsState))

        keepChoiceForChangedCharger()

        val mode = modeFlow.value

        // No car connected -> force the charger off regardless of intent (don't push surplus to an
        // empty charger; keeps the battery's deadbeat projection exact). Connected/Charging/Unknown
        // (incl. non-OCPP chargers that report Unknown) -> use the intent-driven override.
        val connected = emsState.chargerConnection != ChargerConnection.NotConnected
        val override = configMaxAmps()?.let { effectiveChargerCommand(it, connected) }

        // Before anything is steered: it is about the moment of the readings.
        _spareFlow.value = if (world.solar.isEmpty()) null.also { sparePower.reset() }
            else sparePower.learn(spareNow(emsState, carOnSolar = override == null), Watt(config.spareFromWatts))

        if (meter !== watchedMeter) peakWatch.reset()
        watchedMeter = meter
        _peakFlow.value = peakWatch.learn(grid, Watt(config.peakFromWatts))

        when (mode) {
            ManagerMode.MANUAL -> {
                // Every cycle: the driver writes only while the inverter may not be steering yet, so a
                // write that failed is repeated, and what a crashed server left behind is undone.
                releaseAll()
                blind.reset()
                surplusUnknown.reset()
                applyChargerCommand(override ?: ChargerCommand.Stop)
            }
            ManagerMode.AUTO -> steer(readings(emsState), override)
        }
        steerHeatPump(emsState, mode)
    }

    /**
     * Asks for normal whenever no heat is to be stored; the driver skips what it already asked. That also
     * undoes what was left behind by a crash, or by versions that used Daikin's "forced off".
     */
    private suspend fun steerHeatPump(state: EMSState, mode: ManagerMode) {
        val heatPump = world.heatPump
        val using = state.heatpumpPower
        if (heatPump == null) {
            heatStorage.reset()
            _storingHeatFlow.value = false
            return
        }
        if (using == null) {
            heatStorage.reset()
            // It may have no reading and still follow orders, so while it stores heat it is asked to stop.
            // Otherwise it is left alone: every attempt at a device that doesn't answer delays the next cycle.
            if (_storingHeatFlow.value) runCatchingLog("return the heat pump to normal") {
                heatPump.setConsumeMode(ConsumeMode.Normal)
                _storingHeatFlow.value = false
                logger.info("Heat pump: normal again, as its power can't be read")
            }
            return
        }
        val settings = config.devices.heatPump.firstOrNull()
        val wanted = if (settings?.storeSolarHeat == true && mode == ManagerMode.AUTO && strategy.usesSolarSurplus) {
            val leftOver = state.gridPower?.let { grid ->
                batteryPower(state)?.let { battery -> using + battery - grid - batteryDemand.learn(grid, battery) }
            }
            // Without a battery, there is none to fill first.
            val batteryCharge = if (world.battery == null) 100 else state.batteryCharge
            heatStorage.decide(leftOver, batteryCharge, Watt(settings.storeFromWatts))
        } else {
            heatStorage.reset()
            ConsumeMode.Normal
        }
        runCatchingLog("set the heat pump to $wanted") {
            heatPump.setConsumeMode(wanted)
            val storing = wanted is ConsumeMode.StoreHeat
            if (storing != _storingHeatFlow.value) logger.info("Heat pump: $wanted")
            _storingHeatFlow.value = storing
        }
    }

    /** What can be steered with the readings of this cycle. */
    private sealed interface Readings {
        /** Tier 1: enough for the whole surplus cascade. The heat pump may be missing. */
        data class Full(val snapshot: WorldSnapshot) : Readings
        /** Tier 2, degraded: grid and battery only. */
        data class BatteryOnly(val gridPower: Watt, val batteryPower: Watt) : Readings
        /** Tier 3: the grid or battery reading is missing. */
        data object Blind : Readings
    }

    /**
     * Solar power minus what the house uses, without what can give way: the battery, stored heat, and a car on
     * solar. Null when unknown. A charger or heat pump that can't be read counts as use.
     */
    private fun spareNow(state: EMSState, carOnSolar: Boolean): Watt? {
        if (state.solarPower == null) return null
        val grid = state.gridPower ?: return null
        val battery = batteryPower(state) ?: return null
        val car = state.chargerPower?.takeIf { carOnSolar } ?: Watt.ZERO
        return battery + storedHeatPower(state) + car - grid
    }

    private fun storedHeatPower(state: EMSState): Watt = state.heatpumpPower?.takeIf { _storingHeatFlow.value } ?: Watt.ZERO

    /** Null when it can't be read. A house without a battery has nothing to read: its battery does nothing. */
    private fun batteryPower(state: EMSState): Watt? = if (world.battery == null) Watt.ZERO else state.batteryPower

    private fun readings(state: EMSState): Readings {
        val grid = state.gridPower ?: return Readings.Blind
        val battery = batteryPower(state) ?: return Readings.Blind
        val batteryOnly = Readings.BatteryOnly(grid, battery)
        val charger = state.chargerPower ?: return batteryOnly
        // Missing only for the moment between saving a configuration without charger and applying it.
        val limits = chargerAmps ?: return batteryOnly
        return Readings.Full(
            WorldSnapshot(
                gridPower = grid,
                batteryPower = battery,
                chargerPower = charger,
                storedHeatPower = storedHeatPower(state),
                chargerMinAmps = limits.min,
                chargerMaxAmps = limits.max,
            )
        )
    }

    private suspend fun steer(readings: Readings, override: ChargerCommand?) {
        when (readings) {
            // Fail toward the inverter.
            Readings.Blind -> {
                if (blind.lasts(UNKNOWN_FOR)) {
                    world.battery?.let { battery ->
                        runCatchingLog("release battery") {
                            if (battery.releaseToInverter()) logger.warn("No grid or battery reading for $UNKNOWN_FOR: the inverter steers the battery again")
                        }
                    }
                }
                commandChargerWithoutSurplus(override)
            }
            // Run the surplus cascade with the charger override folded in.
            is Readings.Full -> {
                blind.reset()
                surplusUnknown.reset()
                val snapshot = readings.snapshot
                val decisions = strategy.decide(snapshot.copy(chargerOverride = override))
                logger.debug(
                    "control: grid=${snapshot.gridPower} battery=${snapshot.batteryPower} " +
                        "charger=$override -> target=${decisions.batteryPower} (>0 = charge, <0 = discharge)"
                )
                // The battery first: it follows the readings, which a slow charger would make outdated.
                setBatteryPower(decisions.batteryPower)
                applyChargerCommand(decisions.chargerCommand)
            }
            // Steer the battery only.
            is Readings.BatteryOnly -> {
                blind.reset()
                val target = balanceGrid(readings.gridPower, readings.batteryPower)
                logger.debug(
                    "control(degraded): grid=${readings.gridPower} battery=${readings.batteryPower} " +
                        "-> target=$target (>0 = charge, <0 = discharge)"
                )
                setBatteryPower(target)
                commandChargerWithoutSurplus(override)
            }
        }
    }

    /**
     * Stop and fixed current ([override]) need no surplus. A car charging on solar would keep its last
     * current for as long as the surplus is unknown, so after a short gap it is stopped.
     */
    private suspend fun commandChargerWithoutSurplus(override: ChargerCommand?) {
        val unknown = surplusUnknown.lasts(UNKNOWN_FOR)
        val command = override ?: ChargerCommand.Stop.takeIf { unknown }
        command?.let { applyChargerCommand(it) }
    }

    private suspend fun releaseAll() {
        world.battery?.let { battery ->
            runCatchingLog("release battery") { battery.releaseToInverter() }
        }
    }

    /** The reading, unless it is older than [STALE_AFTER] — then null, same as no reading at all. */
    private fun <T> fresh(u: DeviceUpdate<T>?): T? =
        u?.takeIf { it.collectedAt.elapsedNow() <= STALE_AFTER }?.update

    suspend fun buildEMSState(): EMSState = buildEMSState(fresh(world.grid.getState()))

    private suspend fun buildEMSState(gridState: GridState?): EMSState {
        // Unknown while one inverter is missing: the others alone would make the house seem to use less.
        val solarPower = world.solar.values.map { fresh(it.getState())?.power }.sumOrNull()
        val batteryState = fresh(world.battery?.getState())
        val chargerState = fresh(world.charger?.getState())
        val heatpumpState = fresh(world.heatPump?.getState())

        return EMSState(
            gridPower = gridState?.power,
            gridVoltage = gridState?.voltage,
            chargerPower = chargerState?.currentPower,
            heatpumpPower = heatpumpState?.power,
            solarPower = solarPower,
            batteryPower = batteryState?.power,
            batteryCharge = batteryState?.charge?.toInt(),
            chargerConnection = chargerState?.connection,
            carCharge = carDataService?.batteryFlow?.value?.soc,
        )
    }

    /** Max charger amps from config, or null if no charger is configured. */
    private fun configMaxAmps(): Ampere? =
        if (world.charger != null) chargerAmps?.max else null

    /**
     * Effective forced charger command, or null to let the strategy compute the solar surplus.
     * No car or stopped -> Stop. Solar surplus only applies in AUTO; MANUAL auto-reverts to Fixed.
     */
    private fun effectiveChargerCommand(maxAmps: Ampere, connected: Boolean): ChargerCommand? {
        val c = chargerControl
        if (!connected || !c.charging) return ChargerCommand.Stop
        val chargerMode = if (modeFlow.value == ManagerMode.AUTO) c.mode else ChargerMode.FIXED
        return when (chargerMode) {
            ChargerMode.FIXED -> {
                val amps = c.fixedAmps.coerceIn(Ampere.ZERO, maxAmps)
                if (amps == Ampere.ZERO) ChargerCommand.Stop else ChargerCommand.Charge(amps)
            }
            ChargerMode.SOLAR -> if (strategy.usesSolarSurplus) null else ChargerCommand.Stop
        }
    }

    private suspend fun applyChargerCommand(cmd: ChargerCommand) {
        world.charger?.let { charger ->
            runCatchingLog("set charger power") {
                withTimeoutOrNull(CHARGER_ANSWERS_WITHIN) { charger.apply(cmd) }
                    ?: logger.warn("The charger took more than $CHARGER_ANSWERS_WITHIN to answer; going on without it")
            }
        }
    }

    private suspend fun setBatteryPower(target: Watt) {
        world.battery?.let { battery ->
            runCatchingLog("set battery") { battery.setChargingPower(target) }
        }
    }

    /** Why each command that keeps failing does, as last logged. The web app gives commands next to the control cycle. */
    private val loggedFailures = ConcurrentHashMap<String, String>()

    /** Most commands are repeated every cycle, so a failure is only logged when it starts or its reason changes. */
    private suspend fun runCatchingLog(what: String, block: suspend () -> Unit) {
        try {
            block()
            loggedFailures.remove(what)
        } catch (e: Exception) {
            if (loggedFailures.put(what, e.toString()) != e.toString()) logger.error(e, "Failed to $what")
        }
    }

    companion object {
        /** The other devices wait for it. */
        private val CHARGER_ANSWERS_WITHIN = 5.seconds
        /** Shorter gaps in the readings change nothing. The SMA's own watchdog takes at least 15 minutes. */
        val UNKNOWN_FOR = 30.seconds
        /** Device readings older than this are treated as missing (a device's getState() retains the
         *  last value forever after its update() starts throwing — without this cap the blind-release
         *  failsafe would never fire when a device drops off the network). 3 missed 5 s polls. */
        val STALE_AFTER = 15.seconds
    }
}
