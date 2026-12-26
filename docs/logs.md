# The log in the web app

Admins find what the server logged on the **Logs** page (`/logs`), with filters for the level, the period, the part
of the server and a text. "Follow live" adds new lines every 5 seconds. "Download" saves the lines that match the
filters as a text file: the last 50,000 at most.

## Where the lines are

| | |
|---|---|
| Stored in | ClickHouse, table `ems.logs`. The server makes it when it is not there, so an existing installation needs nothing |
| Kept | 30 days (`KEEP_LOG_DAYS` in `logs/LogSql.kt`; an existing table keeps its own limit) |
| Levels | DEBUG and higher. TRACE is left out: it repeats the readings that are in the history |
| Whose | Only the EMS server's own (`io.konektis`), not those of the tunnel, Grafana or ClickHouse |

Without ClickHouse (`clickhouse.enabled: false`) there is no log on the page.

`docker logs ems-server` still shows everything, TRACE too, and is where to look when the server doesn't start:
what is logged before the devices are set up only reaches the page if the start succeeds.

## Good to know

- Lines are sent every 2 seconds. While ClickHouse is away they wait in memory, 10,000 at most, and are added later.
  After a crash or a power cut the last seconds are missing; a normal stop sends them first.
- The log can hold charge card numbers and the addresses of devices, and so can a download. Only the permission
  `VIEW_LOGS` (admins) opens the page. Whoever can sign in to Grafana can read the table too.
- To log an error with its cause, give the exception first: `logger.error(e, "What failed")`. Behind the text it is lost.
