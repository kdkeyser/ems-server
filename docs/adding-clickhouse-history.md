# Power-history store (ClickHouse)

The EMS persists every 5-second tick to ClickHouse, enabling history charts and energy
totals in the app. Six power fields are stored per tick: grid, solar, charger, heat pump,
and battery power (Watts), plus battery charge (%). Sign convention is the same as the
rest of the EMS — **negative = producing/exporting, positive = consuming/importing**, except solar, which is positive while producing.

This integration is **read-only from the EMS's perspective** — it writes power data and
answers the History page and the dashboards; it never controls any device. It is **disabled by
default** and requires no extra hardware beyond the ClickHouse container.

## Enabling it

The `clickhouse` service is already declared in `docker-compose.yml`. It starts
automatically when you run `docker compose up -d` — no changes to the compose file are
needed.

Set the `clickhouse` block in `deploy/config.yaml` (the template already has this with
`enabled: true`):

```yaml
# Power-history store. Reached over the shared Docker bridge as http://clickhouse:8123.
clickhouse:
  enabled: true
  host: clickhouse
  port: 8123
  database: ems
  # user: default      # optional; defaults to the `default` user
  # password: ""        # optional; set only if `default` (or your user) has a password
```

When `enabled: false` (the default in `src/main/resources/config.yaml`) the writer is
dormant and `/api/history` answers `503` (`history_off`).

### Authentication

The writer and the queries both authenticate to ClickHouse over HTTP
Basic, using `clickhouse.user` / `clickhouse.password` (default: `default` with an empty
password). The bundled `docker-compose.yml` mounts
`deploy/clickhouse/users.d/default.xml`, which pins the `default` user to **passwordless,
bridge-reachable** so the writer connects without credentials — recent ClickHouse images
otherwise auto-generate a random `default` password, which makes every insert fail with
`AUTHENTICATION_FAILED` (516). If you set a password on `default` (or point at a dedicated
user), set `clickhouse.password` (and `clickhouse.user`) to match.

## Schema and retention

`deploy/clickhouse-init.sql` is mounted into `/docker-entrypoint-initdb.d/` and applied
automatically on the first ClickHouse start. It creates:

| Table | Engine | Retention |
|-------|--------|-----------|
| `ems.power_raw` | MergeTree | Raw 5-second rows, TTL 1 year then deleted |
| `ems.power_1m` | AggregatingMergeTree | 1-minute averages, retained indefinitely |

A materialized view (`ems.power_1m_mv`) feeds `power_1m` automatically as new rows
arrive in `power_raw` — no manual intervention needed on a fresh deploy.

### How much space it takes

Measured with a year of made-up readings: `power_raw` grows by about 0.2 MB a day and stays at about 75 MB, `power_1m`
grows by about 8 MB a year.

### ClickHouse's own logs

ClickHouse also writes about itself, in `system.*_log`. By default it keeps all of that forever: roughly 150 to 230 MB
a day at our pace, far more than the readings. `deploy/clickhouse/config.d/own-logs.xml` leaves only `query_log` and
`error_log`, for 7 days, and limits the log files in the container.

A log that is switched off keeps its old table, and one whose settings change is renamed (`query_log_0`). To remove
those once, after deploying that file (it doesn't touch the database `ems`):

```bash
docker exec clickhouse clickhouse-client -q "SELECT 'DROP TABLE system.' || name || ' SYNC SETTINGS max_table_size_to_drop = 0;' FROM system.tables WHERE database = 'system' AND engine LIKE '%MergeTree' AND name NOT IN ('query_log', 'error_log', 'crash_log')" | docker exec -i clickhouse clickhouse-client -n
```

To see what takes space:

```bash
docker exec clickhouse clickhouse-client -q "SELECT database, table, formatReadableSize(sum(bytes_on_disk)) AS size FROM system.parts WHERE active GROUP BY database, table ORDER BY sum(bytes_on_disk) DESC LIMIT 15"
```

## Writing

`HistoryWriter` collects the ticks and sends them every 30 seconds as one insert. When ClickHouse does not answer, it
keeps the newest 10 000 rows (about 14 hours) and tries again. A server that stops sends what it still holds first:
`HistoryWriter.close()`, with 5 seconds to do it.

## The API of the History page

The History page (`/energy`, every user) uses two addresses, with a web session. Days start at
midnight in Belgium; `date` is any day in the period.

| Address | Answer |
|---------|--------|
| `/api/history/energy?period=day\|week\|month\|year&date=2026-12-26` | `bars`: Wh per day, or per month for a year |
| `/api/history/power?date=2026-12-26` | `points`: average W per 5 minutes of that day |

`null` means there were no readings, or there is no such device. A refusal is `{"error": code}`: `history_off`
(503), `history_unavailable` (502: ClickHouse does not answer, or sent something that can't be read) or
`invalid_input` (422).

What the house used is only known while the grid, the solar panels and the battery all give a reading. `houseWh`
adds up the minutes in which it is known, and `houseMissingMinutes` says how many minutes with readings that leaves
out. Above 0 the house used more than `houseWh`; the page then says "at least" and draws a lighter bar.

There is no address for raw readings: for those, use Grafana ([adding-grafana-dashboards.md](adding-grafana-dashboards.md)).

## The History tab of the phone app

The tab shows one item during a day, week, month or year. A tap on an item on the app's Home opens its day there. The app asks for it on `/ws`, where it is signed in:
only `/ws` and `/status-ws` can be reached from outside the home.

- `Authenticated` has `hasHistory`: whether the server keeps history. The app doesn't ask a server that doesn't say so.
- `GetDay` names an `item` (`solar`, `grid`, `battery`, `house`, `charger` or `heatpump`) and a `date`. A new question
  replaces one that isn't answered yet.
- `DayUpdate` is the answer: the average W per 5 minutes and the Wh above and below zero, counted as on the History page
  (`ItemDay.kt`). `day` is `null` when ClickHouse can't be read.
- `GetEnergy` also has a `period` (`day`, `week`, `month` or `year`), around the `date`. `EnergyUpdate` is the answer:
  the Wh of the item per day, or per month of a year, taken from the same `EnergyBar`s as the History page's.
  `Authenticated` has `hasPeriods` when the server knows this question; without it the app only shows days.

## Developer note: the tests that need a real ClickHouse

All SQL — of the History page, the dashboards and Grafana's panels — is only tested against a real ClickHouse, which
Testcontainers starts (`withClickHouse` in `src/test/kotlin/history/TestClickHouse.kt`). That requires a container
socket. With rootless **podman**, enable it once:

```bash
systemctl --user enable --now podman.socket
export DOCKER_HOST="unix:///run/user/$(id -u)/podman/podman.sock"
export TESTCONTAINERS_RYUK_DISABLED=true
```

Then `./gradlew test` picks it up. Without a socket these tests are **skipped**, and the build still succeeds. Set
`REQUIRE_DOCKER=1` where that must not happen, such as the build of a release: then they fail instead.

The web app's tests answer with what the server really sends: `web/src/test/historyWire.ts` is written by
`HistoryApiTest`, and fails that test when it is out of date. `UPDATE_FIXTURES=1 ./gradlew test --tests '*HistoryApiTest*'`
renews it; `tsc` then checks it against the web app's types.

## Migration note: backfilling `power_1m` from existing data

The materialized view only aggregates new inserts. If you are migrating an instance that
already has data in `power_raw`, run the one-time backfill query that is included
(commented out) at the bottom of `deploy/clickhouse-init.sql`:

```sql
INSERT INTO ems.power_1m
SELECT toStartOfMinute(ts), avgState(grid_power), avgState(solar_power), avgState(charger_power),
       avgState(heatpump_power), avgState(battery_power), avgState(battery_charge)
FROM ems.power_raw GROUP BY toStartOfMinute(ts);
```

On a fresh deploy this is a no-op and can be ignored.
