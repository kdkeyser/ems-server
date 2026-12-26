# Architecture

One Kotlin process reads the devices, decides, steers them, and serves the web app, the phone app and
the charger. [CLAUDE.md](../CLAUDE.md) has the file layout and the quirks of each device.

## One cycle

```
          every pollIntervalMs (5 s), under one mutex
 ┌──────────────────────────────────────────────────────────────┐
 │ DataCollector.refresh()     reads every device at once        │
 │        │                    → StatusState (device health)     │
 │        ▼                                                      │
 │ EnergyManager.tick()        builds EMSState from the readings │
 │        │                    picks what it can steer with them │
 │        ▼                                                      │
 │ Strategy.decide()           pure: readings in, commands out   │
 │        │                                                      │
 │        ▼                                                      │
 │ battery / charger / heat pump drivers                         │
 └──────────────────────────────────────────────────────────────┘
```

- **One loop.** Reading and steering are one cycle in `Application.kt`, so a decision is never made on
  readings of an earlier cycle. A cycle takes longer when a device doesn't answer, which is why every
  delay in the control code is a time (`Lasting`), not a number of cycles.
- **What can be steered depends on what could be read** (`Readings` in `EnergyManager`): everything,
  the battery only, or nothing. With no grid or battery reading for about 30 s the battery goes back to
  its inverter.
- **MANUAL** stops steering: the battery is released, the charger does only what a user asks, the heat
  pump returns to normal.
- **Stopping** goes through `handBack()`: it first ends the cycles for good, then releases the battery
  and the heat pump.

## Devices

`World` holds the driver of each device: one grid meter, any number of solar inverters, and at most one
battery, charger and heat pump. `WorldHolder` holds the current `World`. When the configuration changes,
`ConfigReloader` builds a new one and swaps it in between two cycles, under the same mutex; the old
drivers hand their devices back and close.

| Interface | Steered with | Driver |
|---|---|---|
| `Grid` | read only | `P1Meter` (HTTP) |
| `Solar` | read only | `SMASolar` (Modbus) |
| `Battery` | `setChargingPower`, `releaseToInverter` | `SMABattery` (Modbus) |
| `Charger` | `apply(ChargerCommand)` | `Webasto` (Modbus), `OcppCharger` (OCPP 1.6J) |
| `SmartConsumer` | `setConsumeMode` | `DaikinHeatpump` (Modbus) |

An OCPP charger dials in to `/ocpp/{id}`. `OcppService` keeps what it reports and sends it commands;
`OcppCharger` is the `Charger` the control loop sees.

## Configuration

`config.yaml` is read once. With `configSource: database` the configuration then lives in SQLite and
is changed from the web app while the server runs: `ConfigService` holds the one in use, and code reads
a setting when it uses it, never a copy made at startup. See [runtime-config-api.md](runtime-config-api.md).

## Who talks to the server

| Client | Path | Access |
|---|---|---|
| Web app | `/api/...`, WebSocket `/api/live` | session cookie; setup needs a `Permission` |
| Phone app | WebSocket `/ws` (control) | username and password in its first message |
| Phone app | WebSocket `/status-ws` (readings) | open, read-only |
| Charger | WebSocket `/ocpp/{id}` | allow-list by ID, no password (see [adding-an-ocpp-charger.md](adding-an-ocpp-charger.md)) |
| Grafana | ClickHouse directly | its own read-only database user |

Only `/ws` and `/status-ws` are reachable from the internet, through the Cloudflare tunnel. The JSON of
those two is fixed by the fixtures in [`wire/`](../wire/README.md), because installed apps read it.

## Storage

- **SQLite** (`openDatabase()`): accounts and sessions, the configuration, charger allow-list, idTags and
  charging sessions, the mode and charging choice, the BMW login, dashboards.
- **ClickHouse**: a reading every cycle, and averages per minute. Read by the History page, the
  dashboards users build, and Grafana. See [adding-clickhouse-history.md](adding-clickhouse-history.md).

## Threads

- The cycle runs in the main coroutine scope. Devices are polled on a pool of `refreshThreads` threads;
  blocking Modbus calls run on `Dispatchers.IO`.
- Password hashing has two threads of its own, so that logins can't delay a cycle.
