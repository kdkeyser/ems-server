# Changing devices and settings while the server runs

The devices, the grid meter and the settings can come from `config.yaml` or from the database:

```yaml
configSource: file        # default: config.yaml decides, and everything is read-only in the web app
# configSource: database  # SQLite decides, and admins change it in the web app
```

In `database` mode, everything an admin saves on the web app's **Configuration** page (`/configuration`)
applies at once, without a restart. In `file` mode the page shows the same, but nothing can be changed.

`websocket`, `database`, `clickhouse`, `refreshThreads` and `configSource` itself always come from the
file, in both modes.

## Turning on editing

1. Be at home, with the car not charging. Set `configSource: database` in `deploy/config.yaml` and deploy.
   The first start copies the devices and settings from `config.yaml` to the database.
2. On the Configuration page, change something harmless, such as the name of a solar inverter. The log
   must show `Battery released to the inverter` and then `Devices reloaded: …`. Check on Home that the
   battery is steered again.
3. From now on, changing devices in `config.yaml` has no effect.

**Going back:** set `configSource: file` and deploy. `config.yaml` applies again as it is. What was
changed in the web app stays in the database, and is used again if you return to `database`: the file is
only copied when the database holds no configuration yet.

## What happens when something is saved

- The server checks the whole configuration first (`ConfigValidation.kt`). What it couldn't start or
  steer with is refused, with the field and the reason, and nothing changes.
- **A device or the grid meter changed:** between two control cycles, the battery is handed back to its
  inverter (register 40151 = 803), all device connections are closed, and new ones are opened. The next
  cycle steers again. If the new devices can't be created, the old ones stay in use and the log says why.
- **Only a setting changed** (strategy, poll interval, power to spare for a machine, OCPP options, the charging current's range):
  nothing is disconnected and the battery is not released. A new strategy starts without memory, so solar
  charging may take about a minute to start again. With `SimpleGridCompensation` ("Battery only") a car charges
  at a fixed current, not on solar. A new OCPP heartbeat interval reaches the charger the
  next time it starts up.
- **The car changed:** the connection to BMW is closed and opened again. A different car never shows the
  previous one's battery level.

## The approval BMW asks for

BMW sometimes wants someone to approve the connection. The Configuration page then shows the address to
open and the code to enter, also in `file` mode. If nobody does so in time, the server stops asking until
an admin presses **Try again**, or the server restarts.

## API

For admins, with a web session or HTTP Basic. Every change returns the full configuration with its
`source` and `version`. The `websocket` block and the ClickHouse password are never included.

| Request | Purpose |
|---|---|
| `GET /api/config` | the whole configuration |
| `GET /api/config/schema` | the fields of every kind of device, of the grid meter and of the settings |
| `PUT /api/config/grid` | the grid meter |
| `PUT /api/config/settings` | strategy, poll interval, power to spare for a machine (`spareFromWatts`; back to 1000 when left out), OCPP options |
| `POST /api/config/devices/{kind}` | add one; `kind` is `solar`, `charger`, `battery`, `heatPump` or `car` |
| `PUT` / `DELETE /api/config/devices/{kind}/{name}` | replace or remove one |
| `GET /api/config/car-state` | `off`, `connecting`, `approval_needed` (`url`, `code`, `expiresAt`), `connected` or `failed` (`reason`) |
| `POST /api/config/car-state/retry` | ask BMW again after `failed` |

Add `?version=` with the version you read to a change, and the server refuses it with
`409 {"error":"config_changed"}` when someone saved something else since. Without it, your change wins.

Refusals: `409 {"error":"config_read_only"}` in `file` mode; `422` with a list of `{field, message, code}`
for an invalid configuration; `422 {"error":"invalid_input"}` for JSON that doesn't fit;
`404 {"error":"device_not_found"}`.

## How it works

| Part | Role |
|---|---|
| `ConfigStore` | the configuration as one JSON document in SQLite (`ems_config`), with a revision number |
| `ConfigService` | the configuration in use; checks, saves and publishes changes on `configFlow` |
| `ConfigReloader` | applies a change to the devices, in the same lock as the control loop |
| `WorldHolder` | the devices in use; `DataCollector` and `EnergyManager` read them through it every cycle |
| `ConfiguredStrategy` | picks the strategy of the configuration every cycle |
| `CarDataService` | follows the car's own settings |
| `ConfigSchema` | derived from the `@Serializable` classes, so a new field or type appears on the page by itself; add a readable label in `web/src/pages/configuration/labels.ts` |

A new kind of device needs a case in `DeviceKind`; the compiler then shows the rest, on the server and in
the web app.
