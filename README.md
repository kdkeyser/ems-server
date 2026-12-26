# EMS Server

A locally-running home energy management system that optimises power distribution
between solar panels, a home battery, a car charger, and a heat pump in real time.
It streams live power data to the companion Android app, persists history for charts
and Grafana dashboards, and can optionally display the connected car's charge level.

## Hardware

| Device | Model | Protocol |
|--------|-------|----------|
| Smart grid meter | HomeWizard P1 | HTTP GET `/api/v1/data` |
| Solar inverters (×2) | SMA Sunny Boy | Modbus TCP |
| Home battery | SMA Sunny Boy Storage | Modbus TCP |
| Car charger | Webasto Unite **or** any OCPP 1.6J charge point | Modbus TCP / WebSocket |
| Heat pump | Daikin Altherma 3 (HomeHub) | Modbus TCP |
| Car (optional, read-only) | BMW via CarData MQTT stream | MQTT |

## Prerequisites

- JDK 25+
- Node.js 24+ (build only: compiles the web app into the jar)
- Gradle (wrapper included)
- All Modbus/HTTP devices reachable on the local network (see `config.yaml` for IPs)

## Configuration

Edit `src/main/resources/config.yaml` (or mount an external file in a container — see
[Deployment](#deployment)). Key blocks:

```yaml
ocpp:                       # OCPP charge-point server (see docs/adding-an-ocpp-charger.md)
  enabled: true
  heartbeatInterval: 300
  connectionTimeout: 60

database:
  path: ems.db              # SQLite: OCPP allow-list, idTags, transactions, CarData token

clickhouse:
  enabled: false            # Power-history store (see docs/adding-clickhouse-history.md)

websocket:
  username: user            # the first admin account; used only while there are no accounts
  password: password        # ⚠ change this — a deployed server refuses to start on the default

grid:
  type: P1HomeWizard
  host: 192.168.x.x

devices:
  solar:
    - type: SMA_Sunny_Boy
      name: Sunny Boy 4
      host: 192.168.x.x
  battery:
    - type: SMA_Sunny_Boy_Storage
      name: Home Battery
      host: 192.168.x.x
  charger:
    # Modbus charger:
    - type: WebastoUnite
      name: Webasto Unite
      host: 192.168.x.x
      chargingCurrent:
        min: 6.0            # minimum amps before charger stops instead of running inefficiently
        max: 32.0
    # …or an OCPP charge point (it dials in to /ocpp/{chargePointId}):
    # - type: OCPP
    #   name: Garage
    #   chargePointId: CP01
    #   chargingCurrent: { min: 6.0, max: 32.0 }
  heatPump:
    - type: DaikinHomeHub
      name: Daikin Altherma 3
      host: 192.168.x.x
  car: []                   # optional BMW CarData (see docs/adding-bmw-cardata.md)
```

## Build & Run

```bash
./gradlew build     # compile and run tests
./gradlew run       # start the server on port 8080
./gradlew shadowJar # produce a fat jar in build/libs/
```

## API

| Endpoint | Auth | Description |
|----------|------|-------------|
| `WS /ws` | message-based | The phone app's control connection. Send `{"type":"Authenticate","username":"…","password":"…"}` first, then receive mode, charger, and `CarStateUpdate` messages. Power readings are on `/status-ws`. |
| `GET /` · `/charger` · `/configuration` · `/users` · `/account` | login page | Web app: live energy flow and charging, charger setup, devices and settings, user management, own password. |
| `/api/login` · `/api/me` · `/api/users` | web session | API of the web app. |
| `WS /status-ws` | none | Read-only live device status, for the phone app. |
| `WS /api/live` | Web session | Everything the web app's Home page shows, live. |
| `PUT /api/charging` · `PUT /api/mode` | Web session; mode needs admin | Start/stop charging, solar or fixed current; automatic/manual. |
| `GET /api/history` · `GET /api/history/power` | Web session | Energy per day, week, month or year, and power over a day, for the History page. Returns `503` when ClickHouse is disabled. See [docs/adding-clickhouse-history.md](docs/adding-clickhouse-history.md). |
| `/api/config/*` | Sign-in, admin | Device and settings configuration, and the state of the car connection. See [docs/runtime-config-api.md](docs/runtime-config-api.md). |
| `/api/chargers` · `/api/idtags` · `/api/sessions` | Web session, admin | Charger setup: allow-list, reset, charge cards, last sessions. |
| `WS /ocpp/{id}` · `WS /ocpp/1.6/{id}` | OCPP subprotocol | OCPP 1.6J endpoints that charge points dial into (subprotocol `ocpp1.6`). |

"Sign-in" means a web session (from the login page) or HTTP Basic, for scripts. Both use the accounts
described under [Users and web app](#users-and-web-app), as does the `/ws` authenticate message.

## Optimisation Strategy

The default `SurplusPriorityStrategy` allocates surplus solar power in this order:

1. **Heat pump** — unrestricted when surplus available; throttled on deficit
2. **Car charger** — receives remaining surplus, clamped to configured `[min, max]` amps
3. **Battery** — charges with any remaining surplus; discharges to cover deficit

## OCPP charger support

The server is itself an OCPP 1.6J central system: a charge point dials in over WebSocket
to `/ocpp/{chargePointId}`, the EMS reads its power from `MeterValues` and throttles it via
`SetChargingProfile` (Smart Charging profile required). The web app's `/charger` page manages the
charge-point allow-list, RFID idTags, and sessions; everyday charging
control is on its Home page. State (allow-list,
idTags, settings, transactions) is persisted in SQLite at `database.path`.

See [docs/adding-an-ocpp-charger.md](docs/adding-an-ocpp-charger.md) for connecting and
configuring a charge point.

## Power history (ClickHouse)

When `clickhouse.enabled: true`, every 5-second tick is written to ClickHouse (grid, solar,
charger, heat-pump, battery power and battery charge %). Raw rows expire; averages per minute are kept. The History page, the
dashboards and Grafana read them. See [docs/adding-clickhouse-history.md](docs/adding-clickhouse-history.md).

## Grafana dashboards

LAN-only Grafana OSS reads the ClickHouse history and ships three provisioned dashboards
(Power Flow, Energy Balance, Battery & Devices). It is read-only and intentionally **not**
exposed on the remote tunnel. See [docs/adding-grafana-dashboards.md](docs/adding-grafana-dashboards.md).

## Car charge level (BMW CarData)

Optionally, the app's main screen shows the BMW's battery percentage, streamed live from
**BMW CarData** over MQTT. This is **read-only** — the EMS only displays the value, it never
controls the car (AC charging has no State-of-Charge channel, so it comes from the car's own
cloud). Disabled by default; enable per-vehicle under `devices.car`. See
[docs/adding-bmw-cardata.md](docs/adding-bmw-cardata.md).

## Users and web app

`http://<server>:8080/` is a small web app (LAN only) where everyone signs in with their own account.
The same account works in the phone app.

- **Admins** add and remove users and set passwords at `/users`, and can change the setup:
  configuration, charger reset, and the charge-point and idTag lists. Only they can switch the EMS
  between automatic and manual; the EMS keeps that mode after a restart.
- **Normal users** can do everything else, including starting and stopping charging.

On the first start the server turns `websocket.username` / `websocket.password` from `config.yaml`
into the first admin. From then on accounts live in the database and that block is ignored. Removing
a user or changing a password signs them out everywhere at once.

If no admin can sign in, set a new password on the server (it asks for it) and restart:

```bash
docker exec -it ems-server java -jar /app/ems-server.jar reset-password <username>
docker restart ems-server
```

The source is in `web/` (TypeScript, React, MUI). Gradle compiles it into the jar, so building needs
Node; running does not. For live reload, run `npm run dev` in `web/` next to a running server.

## Remote access

The EMS is reachable from outside the LAN at `wss://ems.kenas.be` via a Cloudflare Tunnel,
scoped to the `/ws` and `/status-ws` WebSocket endpoints, with edge authentication on top of
the in-app credentials. See [docs/remote-access-getting-started.md](docs/remote-access-getting-started.md)
and [docs/remote-access-cloudflare-runbook.md](docs/remote-access-cloudflare-runbook.md).

## Deployment

The server runs as a container on the NAS via `docker-compose.yml` (EMS + optional ClickHouse
+ Grafana + Cloudflare tunnel). In a container the config is mounted at `/config/config.yaml`
(override with the `EMS_CONFIG` env var) so device IPs, credentials, and the DB path can change
without rebuilding the image. See `deploy/` and `deploy_to_nas.sh`.

### Backup and restore

`./backup_nas.sh [folder]` saves the users, devices, settings and charging sessions, together with `.env`,
`config.yaml` and `docker-compose.yml`, to this computer (default `~/ems-backups`). `ems-server` stops for a
few seconds meanwhile, so run it when the car isn't charging. The backup holds passwords: keep it private.
The power history (ClickHouse) and Grafana's own data are not included.

To restore, copy the backup to `/Volume1/ems` on the NAS and run there, with the car not charging:

```bash
cd /Volume1/ems && mkdir restore && tar -xzf ems-backup-<date>.tar.gz -C restore
docker stop ems-server
docker run --rm --user 0 --volumes-from ems-server -v "$PWD/restore/data:/restore:ro" --entrypoint sh \
  localhost/ems-server:latest -c 'rm -f /data/ems.db* && cp /restore/ems.db /data/ && chown -R ems:ems /data'
docker start ems-server
rm -r restore
```

On a new NAS, first put `restore/.env` in `/Volume1/ems` and run `./deploy_to_nas.sh`, then restore.

## Architecture

See [docs/architecture.md](docs/architecture.md) for the data-flow diagram and component
overview, and [CLAUDE.md](CLAUDE.md) for the project layout, device protocol details, and
hardware quirks.
</content>
</invoke>
