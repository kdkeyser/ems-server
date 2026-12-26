# Dashboards people build themselves

## Why

Mainly to learn how hard a simplified Grafana, made for our own data, is to build. No user is asking for it
today. So the version is small but complete: every hard part is in it, nothing is mocked, and it can be
removed again without a trace. Afterwards there is a short report of what each part took.

**Goals**
- Any user makes dashboards with a name and several charts, saves them and opens them again later, on any device.
- Per chart: which measurements, which calculation, which time step, which kind of chart.
- Removing the feature is deleting two folders and a handful of lines, proven by doing it.

**Not in this version:** formulas, dragging and resizing, writing queries, alerts, exports, new measurements
(car battery history, single inverters, prices), dashboards in the phone app.

**It has failed if** it slows down the other pages or the control loop, lets a user reach the database with
text of their own, or ties itself into the rest of the code.

## Approaches

1. **Building blocks (chosen by Koen).** A chart is a set of choices; the server turns them into a query.
   Limit: no own formulas. Can grow into 2 without throwing work away.
2. Building blocks plus free layout and formulas. About twice the work, mostly in dragging on phones and a safe
   formula language.
3. SQL and ECharts settings typed by hand. Least work, but only for one user, and a second Grafana.

## What people see

A **Dashboards** page for every user, at `/dashboards`; an open dashboard is `/dashboards?id=3`.

- **The list:** my dashboards, then those others share. "New dashboard" asks for a name.
- **A dashboard:** its name, a period for the whole dashboard, and its charts. Charts are half or full width; on
  a phone always full. Changing the period while viewing is only for now and is not saved.
- **Editing** (owner only): rename, set the saved period, share, add, change, copy, remove and move charts up or
  down. Nothing is saved until Save; Cancel, or leaving the page, asks first when there are changes.
- **The chart form** shows the chart itself while choosing. It only offers combinations that work.
- **Sharing** lets everyone in the house view it. Only the owner changes or removes it. Anyone may make a copy.
- An empty period, a failed query or a history that is switched off is said inside that chart; the others go on.

### A chart

| Choice | Options |
|--------|---------|
| Kind | Over time; heatmap (hour of the day by day of the week) |
| Measurements | Solar, house, charger, heat pump, grid (net), grid import, grid export, battery (net), battery charged, battery discharged, battery level |
| Calculation | Average, lowest, highest, energy (kWh); one per chart |
| Step (over time) | Automatic, 5 minutes, 15 minutes, hour, day, week, month |
| Drawn as (over time) | Lines, area, bars; bars and area can be stacked |
| Period | That of the dashboard, or its own |
| Title, width | Free text, or a title made from the choices; half or full |

- A chart has **one unit**: kW, kWh or %. So battery level never shares a chart with power, and has no energy.
- A heatmap shows one measurement, and each cell is the average for that hour and weekday. With energy it is
  the average kWh per hour. Lowest and highest are over the whole period.
- Lowest and highest are of the averages per minute, not of the 5-second readings; the form says so.
- Net grid and net battery can be negative and can't be stacked.
- *House* is what the house used in total, charger and heat pump included, as on Home and History.
- A device has the same colour as on the History page.

### Periods

Today, yesterday, last 24 hours, last 7 days, last 30 days, last 12 months, this week, this month, this year, or
two dates. Relative periods move along with time. Days, weeks (from Monday) and months are Belgian ones. A page
that shows the present refreshes every 5 minutes.

## How it is built

### Server: package `io.konektis.dashboards`

- **Definition**: `Period` and `ChartContent` are sealed types and all other choices enums, so a new kind of chart
  shows the compiler where work is needed. Validation is one function, used when saving and when querying.
- **Query**: SQL is built only from enums, numbers and the configured database name. No text of a user goes
  in; titles and names never reach ClickHouse. It reads the averages per minute (`power_1m`).
- **Limits**: 2,000 time steps per chart, 8 measurements per chart, 12 charts per dashboard, 50 dashboards per user,
  names and titles up to 80 characters. At most 3 dashboard queries run at once, each at most 10 seconds,
  so that a heavy dashboard can't hold up the history writer or the control loop.
- **Storage**: a table of its own, `ems_dashboards` (id, owner, name, shared, version, content as JSON). Saving names
  the version it was based on; if someone saved in between, it is refused, as on the Configuration page.
- **A removed user**: their dashboards are no longer shown, and are deleted at the next start. The users package
  knows nothing about this.

| Address | |
|---------|---|
| `GET /api/dashboards` | Mine and shared ones, without charts |
| `POST /api/dashboards` | Make one |
| `GET`, `PUT`, `DELETE /api/dashboards/{id}` | Read; save (owner); remove (owner) |
| `POST /api/dashboards/query` | The data for one chart, saved or not: its content and a period |

All need a web session, with the same cross-site check as the rest. Someone else's dashboard that isn't shared
answers "not found", so that its existence stays private.

### Web: folder `web/src/dashboards/`

Everything is in it: page, form, texts in both languages, API calls and tests. ECharts is used directly through
one small component, with only the parts we need, and loads the first time the page opens.

### Isolation

Dependencies go one way: the feature may use shared code, and nothing may use the feature except:

| Place | What |
|-------|------|
| `web/src/App.tsx` | The menu entry and the page, loaded on demand |
| `web/src/api.ts` | `request` is exported |
| `web/package.json` | `echarts` |
| `src/main/kotlin/WebApp.kt` | `/dashboards` in the list of pages |
| `src/main/kotlin/Application.kt` | One line that starts it |

- The feature keeps its own error codes and texts out of the shared lists.
- A test on each side fails when another file imports from the feature.
- `docs/dashboards.md` gives the steps to remove it, table included. Before handing over, those steps are carried
  out on a copy, and everything must still build and pass.

### Zooming in (added after the first version)

While viewing (not while editing), dragging sideways across a chart over time zooms in to that range, in whole steps of
that chart. All charts over time follow, also those with a period of their own, because a peak in one is explained by
the others; heatmaps keep theirs. The data is asked again with the automatic step, down to 1 minute, so zooming shows
more detail. A bar above the charts shows the range, with Back (one step) and Reset; another period resets too.
A zoom is a period from one moment to another (`exact`), which can be asked for but not saved.

Not chosen: ECharts' own zoom, which only enlarges the points already there; and zooming one chart at a time.

## Checks

- Unit tests for periods (also around the clock change), validation and every refusal.
- Every measurement, calculation and step against a real ClickHouse, with totals equal to those of History.
- Access: another user's private, shared and removed dashboards.
- The page in a real browser, desktop and phone, light and dark, Dutch and English, with a year of data: build a
  dashboard with several charts, save, reload, change, share, copy, remove.
- The size and load time of the other pages stay as they are.

## Left to the builder

Look of the form and chart details; how "automatic" picks a step (about 100 to 400 per chart).
