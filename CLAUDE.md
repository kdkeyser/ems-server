# CLAUDE.md

Home Energy Management System server — Kotlin/Ktor service that reads power data from a
smart grid meter, solar inverters, a battery, a car charger, and a heat pump, then
optimises power distribution between them in real time.

## Project Layout

```
src/main/kotlin/
├── Application.kt          # Entry point: starts DataCollector loop + HTTP server
├── DataCollector.kt        # Polls all devices every 5s concurrently
├── ModbusTCPClient.kt      # Shared Modbus TCP wrapper with reconnect logic
├── Messages.kt             # WebSocket message protocol (sealed classes)
├── Security.kt             # Sign-in (session cookie / Basic), withPermission, cross-site check
├── LiveFeed.kt             # WebSocket /api/live — everything the web Home page shows
├── ControlApi.kt           # /api/charging (everyone), /api/mode (admins)
├── ApiErrors.kt            # Every error code of the API, with its HTTP status
├── WebApp.kt               # Serves the compiled web app (from web/) at /
├── Sockets.kt              # WebSocket /ws — the phone app's signed-in connection: commands, and the day of one item
├── StatusFeed.kt           # WebSocket /status-ws — open, read-only readings for the phone app (StatusState.kt)
├── ControlLoop.kt          # Repeats the control cycle; one that fails is logged and not the last
├── HandBack.kt             # Stopping: ends the control cycles, then releases battery and heat pump
├── config/
│   ├── Config.kt           # Hoplite config data classes; loaded from config.yaml
│   ├── ConfigService.kt    # The configuration in use: from the file, or from SQLite (configSource)
│   ├── ConfigReloader.kt   # Applies a saved change to the running devices, between two cycles
│   ├── ConfigValidation.kt # What may be saved, and what the server can start with
│   ├── ConfigSchema.kt     # Describes the fields, for the forms of the Configuration page
│   └── ConfigApi.kt        # /api/config (admins)
├── cardata/                # BMW battery level: login, MQTT connection, CarState for the web app
├── devices/
│   ├── Devices.kt          # Shared types: Watt, Volt, Ampere, DeviceUpdate<T>
│   ├── World.kt            # Holds all live device instances; built from Config
│   ├── battery/            # Battery interface + SMABattery (Modbus TCP)
│   ├── charger/            # Charger interface + OcppCharger (OCPP 1.6J)
│   ├── grid/               # Grid interface + P1Meter (HTTP JSON, HomeWizard)
│   ├── smartConsumer/      # SmartConsumer interface + DaikinHeatpump (Modbus TCP)
│   └── solar/              # Solar interface + SMASolar (Modbus TCP)
├── di/
│   ├── AppComponent.kt     # kotlin-inject @Component
│   └── AppModule.kt        # kotlin-inject @Provides factories
├── ems/
│   ├── EMSState.kt         # Snapshot of all device power values at one point in time
│   ├── EnergyManager.kt    # Reads World state, emits EMSState, applies ControlDecisions
│   ├── Strategy.kt         # Strategy interface + WorldSnapshot + ControlDecisions; balanceGrid() for the battery alone
│   ├── SurplusPriorityStrategy.kt  # Default: charger → battery
│   ├── Lasting.kt         # How long something goes on without a break, for every delay
│   ├── HeatStorage.kt      # Left-over sun, once the battery is full → hot water
│   ├── PeakWatch.kt        # Warns people of a new monthly peak; steers nothing
│   └── SparePower.kt       # Tells people whether there is sun to spare; steers nothing
├── dashboards/             # Dashboards users build themselves; isolated, see docs/dashboards.md
├── db/                     # openDatabase() and dbQuery(), for everything stored in SQLite
├── history/                # ClickHouse history: writer, /api/history (web page /energy), ItemDay.kt for the phone app
├── logs/                   # The server's own log in ClickHouse: writer, /api/logs (web page /logs, admins)
├── users/                  # Accounts, roles, sessions, /api/login + /api/users, reset-password command
└── ocpp/
    ├── OcppMessages.kt     # OCPP 1.6J message types (serialisable data classes)
    ├── OcppServer.kt       # WebSocket /ocpp/{chargePointId} endpoint (subprotocol ocpp1.6)
    ├── OcppService.kt      # DI singleton: live session state (StateFlow), inbound handlers,
    │                       #   request/response correlation, outbound commands, capability detection
    ├── ChargerSetupApi.kt  # /api/chargers, /api/idtags, /api/sessions (admins)
    └── db/                 # SQLite (Exposed): charge-point allow-list, idTags, settings, transactions
```

The web app is in `web/` (TypeScript, React, MUI; tests in `web/src/test`). Gradle compiles it into the
jar; Node is a build tool only and all backend logic stays in Kotlin.

See [docs/adding-an-ocpp-charger.md](docs/adding-an-ocpp-charger.md) for how to configure and connect an OCPP charger.
See [docs/runtime-config-api.md](docs/runtime-config-api.md) for changing devices and settings while the server runs.
See [docs/storing-solar-heat.md](docs/storing-solar-heat.md) for when the heat pump stores solar power as hot water.
See [docs/power-to-spare.md](docs/power-to-spare.md) for the color behind the drawing: is there solar power to spare for a machine?
See [docs/monthly-peak.md](docs/monthly-peak.md) for the highest quarter-hour of the month, and the warning for a new one.
See [docs/dashboards.md](docs/dashboards.md) for the dashboards users build themselves, and how to remove that feature.
See [docs/adding-clickhouse-history.md](docs/adding-clickhouse-history.md) for the ClickHouse power-history store.
See [docs/logs.md](docs/logs.md) for the log in the web app.
See [docs/adding-grafana-dashboards.md](docs/adding-grafana-dashboards.md) for the LAN-only Grafana dashboards over the ClickHouse history.

## Device Communication Protocols

| Device | Protocol | Notes |
|--------|----------|-------|
| P1Meter (HomeWizard) | HTTP GET /api/v1/data | JSON; `active_power_w` signed (negative=export) |
| SMA Solar (Sunny Boy) | Modbus TCP port 502, unit 3 | Register 30775 = total AC power (U32, W) |
| SMA Battery (Sunny Boy Storage) | Modbus TCP port 502, unit 3 | 30845=SoC%; 31393=charging W; 31395=discharging W; 40149=target power S32 (**inverted sign**: +=discharge, −=charge); 40151=control enable (802=on, 803=off) |
| Daikin HomeHub | Modbus TCP port 502, unit 1 | input 50=power (10 W units, ≥32765 = no value); holding 55=mode (0=normal, **1=FORCED OFF, never use**, 2=recommended on); 56=limit while storing heat (10 W units). See [docs/storing-solar-heat.md](docs/storing-solar-heat.md) |
| OCPP charger | WebSocket /ocpp/{id}, subprotocol ocpp1.6 | Charger dials in; power from MeterValues `Power.Active.Import`; throttle via SetChargingProfile (needs SmartCharging profile). See [docs/adding-an-ocpp-charger.md](docs/adding-an-ocpp-charger.md) |

## Power Sign Convention

Power is a `Watt`, current an `Ampere` (`devices/Devices.kt`; plain numbers in JSON and in the database). All of them use: **negative = producing/exporting, positive = consuming/importing**. Grid power from the P1 meter follows this directly.

**Exception — solar:** `solarPower` is reported as **positive watts while producing** (SMA register 30775 is an unsigned production value, and the apps render it as-is). The type doesn't show this: do not feed `solarPower` into control math expecting the negative-producing convention.

## Key Quirks

- **Accounts live in SQLite; `config.yaml` only seeds the first admin**: when the `ems_users` table is
  empty, `prepareAccounts()` creates an admin from `websocket.username`/`password`. After that the
  block is ignored, and editing it changes nothing. Lost every admin password? `docker exec -it
  ems-server java -jar /app/ems-server.jar reset-password <username>`, then restart.
- **Boot refuses default credentials**: `Config.websocket` *defaults* to `user`/`password`, so a missing
  or misindented `websocket:` block would create an admin anyone can guess. While there are no accounts
  and an external config file is mounted (`externalConfigFile()` non-null), a blank or default login
  logs `FATAL` and exits 1. Local runs use the bundled `src/main/resources/config.yaml`, which ships the
  dev login on purpose and only warns.
- **Access checks**: wrap routes in `signedIn { }` (session or Basic) or `signedInOnWeb { }` (session
  only, no browser popup), and setup in `withPermission(...)`. Check a `Permission`, never a `Role`:
  `Role.permissions()` is the only mapping. **Every user must be able to start and stop charging.**
  `/status-ws` is a deliberately open, read-only feed for the phone app; the web app uses `/api/live`,
  which needs a session and a page of our own (Origin check). A new WebSocket for the web needs both too. `RolesTest` pins the rest.
- **Cases are types, not strings**: use a sealed type where cases carry data and an enum where they don't,
  and a `when` without `else` (in TypeScript a union with a `switch` or `Record`), so that the compiler
  shows every place a new case touches. Convert text at the edge, where it comes in, and say there what
  an unknown value means. Names that cross to the web or phone app are compared by `WireNamesTest`; the
  JSON itself is pinned by `WireFormatTest`, because installed phone apps read it.
- **Configuration applies live** (`configSource: database`): never copy a setting at startup. Read it from
  `ConfigService` when it is used, or follow `configFlow`. A new validation rule belongs in `validate()`;
  one in `structuralErrors()` also runs at boot and can stop a server whose config worked before.
- **History**: solar is stored positive, like in `EMSState`. Days are Belgian days (`HOME_ZONE`), in the server,
  the web app and Grafana's queries; the containers run in UTC. The page is `/energy`; `/history` was an API that no longer exists.
- **Tests that need a container** (all SQL against ClickHouse) skip without one. Set `REQUIRE_DOCKER=1` to make
  them fail instead, as before a release. New ones use `withClickHouse` (`TestClickHouse.kt`).
- **Fixtures written by server tests**: `wire/` (phone app) and `web/src/test/historyWire.ts`, `schema.json`,
  `web/src/dashboards/test/wire.ts` (web app). A changed answer fails the server test; `UPDATE_FIXTURES=1` renews
  the web ones, and the other side's tests then show what breaks.
- **House usage is unknown while the solar or battery reading is missing**, instead of wrong. `houseSql()` decides it
  per minute, for the History page and the dashboards; a device counts from its first reading until a week after its last.
- **Dashboards are removable**: `web/src/dashboards/` and the package `io.konektis.dashboards` may use the rest, but
  nothing may use them, besides the few lines listed in docs/dashboards.md. A test on each side checks this.
- **Logging an exception**: `logger.error(e, "text")`, the exception first. After the text it is taken for a value and its cause is lost.
- **Web app pages**: a new route in `web/src/App.tsx` must also be listed in `PAGES` in `WebApp.kt`.
- **Password hashing** is slow on purpose and runs on two threads of its own, so a burst of logins can't
  delay the control loop. Don't move it to `Dispatchers.IO`.
- **SMASolar**: when the inverter is off (no sunlight), Modbus register 30775 returns `Int.MIN_VALUE`. Treat as 0W.
- **SMABattery**: write 802 to register 40151 to enable Modbus power control *before* writing
  target power to register 40149. Register 40149 uses the **opposite sign of our Watt convention**:
  on this inverter a positive setpoint *discharges* and a negative one *charges*, so
  `setChargingPower()` negates at the write boundary (confirmed on hardware — a discharge command
  was charging the battery before the flip). Write 803 to release control back to the inverter. The EMS
  holds control only while steering and releases (803) on MANUAL mode, on grid/battery data
  going blind for ~30s, and on graceful shutdown. The inverter's own watchdog is too slow
  (≥15 min) to rely on for crash recovery, so after a start the driver doesn't know who steers and
  its first release always writes 803. MANUAL asks for the release every cycle; the driver skips it
  once it succeeded. Stopping goes through `handBack()`, which first stops the control cycles for good.
- **The charger speaks first** (`OcppService.answered`): send nothing on a new connection before its first message is
  answered. A question before the BootNotification was settled came just before a Webasto Unite dropped the connection, over and over.
- **Chargers don't prove who they are** (known, accepted for now): `/ocpp/{id}` has an allow-list by ID
  but no password, and a second connection takes over an ID. It is reachable from the home network only.
  See docs/adding-an-ocpp-charger.md. Don't expose `/ocpp` through the tunnel.
- **`/status-ws` is readable by anyone**: put nothing in it that names the network. Why a device is
  offline goes to the log; the feed says only `no answer` or `error`.
- **The phone app must survive a newer server**: it skips messages it can't read (`decodeOrNull`).
  Installed apps are older than the server, so `ServerConnectionTest` runs against a real server.
- **DataCollector**: runs on a fixed-size thread pool (`config.refreshThreads`, default 50). Modbus calls are blocking; they run on `Dispatchers.IO`.
- **Delays in the control code are times, not cycles** (`Lasting`): a cycle takes longer when a device doesn't answer.
- **SQLite**: open the database with `openDatabase()` only. Its transactions wait for each other from the start; with
  the default, two that read before they write fail with "database is locked".
- **Order for solar power**: car, battery, heat. Follow what devices are measured to use, never their maximum or what
  they were told: a full battery or car takes less. `SimulatedHouseTest` runs the whole house in a loop; extend it for
  anything where devices react to each other.
- **In a control cycle the battery comes before the charger**, and the charger gets 5 s: OCPP answers can take long.
- **The solar total is unknown while one inverter doesn't answer**. Remove an inverter that is gone from the configuration.
- **Solar charging sessions**: `SurplusPriorityStrategy` gates session start/stop with hysteresis — start after ~60 s of surplus ≥ min current (6 A × 230 V), stop after ~5 min of sustained deficit (< half the min). A plugged-in car in SOLAR mode does not charge at the min floor all night.

## Build & Run

```bash
./gradlew build          # compile + test, server and web app (needs Node)
./gradlew run            # start server on port 8080 (requires local hardware)
./gradlew shadowJar      # produce fat jar in build/libs/
```

Config is loaded from `src/main/resources/config.yaml`. Device IPs and credentials live there.
