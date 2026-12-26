# Dashboards users build themselves

Every user can make dashboards at `/dashboards`: a name, a period and up to 12 charts, each with its own
measurements, calculation, step and kind of chart. The design, with the reasons, is in
[superpowers/specs/2026-12-26-dashboards-design.md](superpowers/specs/2026-12-26-dashboards-design.md).

It is an experiment, kept apart so that it can be removed.

## How it works

| Part | Where |
|------|-------|
| What a dashboard is, and what is allowed | `src/main/kotlin/dashboards/Definition.kt`, `Periods.kt` |
| Choices → SQL; asking ClickHouse, three at a time | `QuerySql.kt`, `QueryRunner.kt` |
| Table `ems_dashboards`, `/api/dashboards` | `DashboardStore.kt`, `DashboardApi.kt` |
| Data → ECharts settings | `web/src/dashboards/options.ts` |
| What the form offers | `web/src/dashboards/rules.ts` |
| Zooming: drag → steps; steps → range | `EChart.tsx`; `selected` in `web/src/dashboards/rules.ts` |
| Pages and form | the `.tsx` files beside it; `EChart.tsx` alone touches ECharts |

A new measurement, calculation or step starts in `Definition.kt` or `Periods.kt`. The compiler, and `DefinitionTest`
for the web app's copy in `types.ts`, then show what else needs it. Saved dashboards contain these names, so never
rename one.

A bar that the period cuts off, or that isn't over yet, is lighter, and the tooltip and table call it incomplete.

It needs the ClickHouse history to be on; see [adding-clickhouse-history.md](adding-clickhouse-history.md).

## Removing it

1. Delete `web/src/dashboards/`, `src/main/kotlin/dashboards/`, `src/test/kotlin/dashboards/` and this file.
2. `web/src/App.tsx`: remove `DashboardsPage`, its menu entry and route, and `lazy` and `Suspense` from the import. The
   width below which the menu folds can go back from 900 to 750 px.
3. `src/main/kotlin/Application.kt`: remove `configureDashboards` and its import.
4. `src/main/kotlin/WebApp.kt`: remove `"/dashboards"` from `PAGES`.
5. The lists in `web/src/test/roles.test.tsx` and `src/test/kotlin/WebAppTest.kt`: remove `/dashboards`.
6. In `web/`: `npm uninstall echarts`.
7. `CLAUDE.md`: remove the three mentions.

The table `ems_dashboards` can stay: nothing reads it. To remove the saved dashboards as well, stop the server and run
`DROP TABLE ems_dashboards` on `ems.db` with any SQLite tool.
