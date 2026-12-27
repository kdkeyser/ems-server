# Power to spare Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Both apps show at once whether there is enough solar power to spare to start a machine, and the Android app gets a new first screen.

**Architecture:** The server averages the spare power in `EnergyManager.tick()` and adds it to the status that both apps receive. The web app and the Android app only show it. The Android device list and mode switch move to a new Devices tab.

**Tech Stack:** Kotlin/Ktor, kotlinx.serialization, React/MUI/TypeScript, Jetpack Compose with Robolectric screen tests.

**Spec:** `docs/superpowers/specs/2026-12-27-power-to-spare-design.md`

## Global Constraints
- To spare = battery + stored heat + car on solar - grid. A car on a fixed current counts as use.
- Average over 5 minutes; unknown in the first minute, and after 30 seconds without a grid, solar or battery reading.
  A missing charger or heat pump reading counts as 0. A house without a battery counts 0 for it.
- Limit `spareFromWatts`: default 1000, allowed 100 to 20000, applied live. "Enough" is average >= limit.
- The control of the devices doesn't change.
- Cases are types: `when` without `else`, `switch`/`Record` in TypeScript. Delays are times (`Lasting`).
- Texts, English / Dutch:
  - "Good time to start a machine" / "Goed moment om een toestel te starten"
  - "%s of solar power to spare" / "%s zonne-energie over"
  - "Not enough solar power to spare" / "Niet genoeg zonne-energie over"
  - "Unknown whether there is solar power to spare" / "Onbekend of er zonne-energie over is"
  - "Devices" / "Toestellen"
  - "The EMS is in manual mode" / "De EMS staat in handmatige modus"
- Never run the server with the bundled or real configuration; no adb, no ssh.
- Commit on `feature/power-to-spare`. Merge and push only when Koen asks.

## Review Focus
1. A cloud or kettle of one minute: the card must not flip (Task 1).
2. A reading that is gone and comes back: unknown, then no average with values from before the gap (Task 1).
3. New Android app with an older server, and the installed app with the new server: no card, no broken connection (Tasks 2, 4).
4. A house without solar, battery, charger or heat pump: no card, no empty box (Tasks 1, 5).
5. Large text or a small phone: the first screen scrolls, and texts in the boxes aren't cut off (Task 5).

---

### Task 1: The server works out what is to spare

**Files:** Create `src/main/kotlin/ems/SparePower.kt`; modify `ems/EnergyManager.kt`, `config/Config.kt`, `config/ConfigValidation.kt`; tests `src/test/kotlin/ems/SparePowerTest.kt`, `ems/SimulatedHouseTest.kt`, `config/ConfigTest.kt`.

**Interfaces — Produces:**
```kotlin
@Serializable sealed interface Spare {
    @Serializable @SerialName("known") data class Known(val watts: Watt, val enough: Boolean) : Spare
    @Serializable @SerialName("unknown") data object Unknown : Spare
}
class SparePower(time: TimeSource) { fun learn(now: Watt?, enoughFrom: Watt): Spare }   // now is null when unknown
val EnergyManager.spareFlow: StateFlow<Spare?>   // a member; null without solar panels
val Config.spareFromWatts: Int                   // a member, default 1_000
```

- [ ] **Step 1: Write `SparePowerTest`** with a `TestTimeSource` and a call every 5 s:
  - `unknown in the first minute`: 2000 W for 55 s is `Unknown`, at 60 s `Known(2000, true)`.
  - `a short cloud changes nothing`: 5 min of 2000, 1 min of 0 → still `enough`.
  - `the average covers five minutes`: 5 min of 2000, then 5 min of 0 → `Known(0, false)`.
  - `exactly the limit is enough`: 1000 with limit 1000 → `enough = true`; 999 → false.
  - `a changed limit counts at once`.
  - `a short gap keeps the answer`: null for 25 s → last answer; for 30 s → `Unknown`.
  - `nothing from before a gap counts`: after such a gap `Unknown` for a minute, then only the new values.
- [ ] **Step 2: Run** `st.sh --tests '*SparePowerTest'`. Expected: doesn't compile, `SparePower` is missing.
- [ ] **Step 3: Implement `SparePower`**: a queue of (time mark, watts), dropping what is older than 5 minutes, and `Lasting` for the gap.
- [ ] **Step 4: Run it again.** Expected: PASS.
- [ ] **Step 5: Extend `SimulatedHouse`** with one inverter that reports `sun`, and `val spare get() = ems.spareFlow.value`. Existing tests must stay green. Add tests, each after 10 minutes:
  - `what goes into the battery is to spare`: sun 4000, base 500, charge 50 → `Known(3500, true)`.
  - `so is a car on solar`: sun 5000, base 500, plugged → `Known(4500, true)`.
  - `a car on a fixed current is not`: the same with `setCharging(FIXED, 16 A)` → `Known(820, false)`.
  - `so is stored heat`: sun 4000, charge 100, base 0 → `Known(4000, true)`.
  - `a discharging battery is not`: sun 200, base 900 → `Known(-700, false)`.
  - `in manual mode too`, `null without solar`, `known without charger and heat pump readings`, `unknown without a solar reading`.
- [ ] **Step 6: Run** `st.sh --tests '*SimulatedHouseTest'`. Expected: FAIL, `spareFlow` is missing.
- [ ] **Step 7: Implement `spareFlow`** in `tick()`, before the devices are steered, so the readings and `storingHeatFlow` belong together. Reuse `batteryPower(state)` and the stored heat expression of `readings()`.
- [ ] **Step 8: Add `spareFromWatts`** to `Config` and its range to `validate()` (not to `structuralErrors()`). Tests: a stored configuration without the field loads with 1000; 99 and 20001 give `bad_range` on `spareFromWatts`.
- [ ] **Step 9: Run** all server tests. Expected: PASS. Commit `feat: work out how much solar power is to spare`.

### Task 2: Send it to the apps

**Files:** Modify `StatusState.kt`, `Application.kt`, `config/ConfigApi.kt`, `wire/status.json`, `web/src/test/schema.json`, `web/src/pages/configuration/labels.ts`, `web/src/pages/ConfigurationPage.tsx`, `web/src/api.ts`, `web/src/test/fakeServer.ts`; tests `WireFormatTest.kt`, `StatusFeedTest.kt`, `config/ConfigApiTest.kt`, `configuration.test.tsx`.

**Interfaces — Consumes:** `Spare`, `spareFlow`, `spareFromWatts`. **Produces:** `StatusState.spare: Spare? = null`, in JSON `"spare":{"type":"known","watts":2400,"enough":true}` or `{"type":"unknown"}`; left out of `/status-ws` when null. `fun withSpare(status: Flow<StatusState?>, spare: Flow<Spare?>): Flow<StatusState?>` in `StatusState.kt`.

- [ ] **Step 1: Write the tests**: `WireFormatTest` with `spare = Known(2400, true)` against `wire/status.json`; `StatusFeedTest`: a new spare value reaches a connected client, a null one is left out; `ConfigApiTest`: saving the settings stores `spareFromWatts`, and settings without it get 1000.
- [ ] **Step 2: Run them.** Expected: FAIL, no `spare`.
- [ ] **Step 3: Implement.** `Application.kt` passes `withSpare(...)` as a `StateFlow` (`stateIn`) to both feeds. `DataCollector` stays as it is.
- [ ] **Step 4: Settings form**: label "Enough solar power for a machine (W)" / "Genoeg zonne-energie voor een toestel (W)", help "From 100 to 20000; 1000 is recommended." / "Van 100 tot 20000; 1000 is aanbevolen." Renew `schema.json` with `UPDATE_FIXTURES=1`. Test: the field is shown and saved.
- [ ] **Step 5: Run** all server and web tests. Expected: PASS. Commit `feat: send the power to spare to the apps`.

### Task 3: The card in the web app

**Files:** Create `web/src/pages/home/SpareCard.tsx`; modify `HomePage.tsx`, `live.tsx`, `i18n.ts`, `test/fakeLive.ts`; test `home.test.tsx`.

**Interfaces — Consumes:** the JSON of Task 2. **Produces:** `type Spare = { type: 'known'; watts: number; enough: boolean } | { type: 'unknown' }`, `Status.spare?: Spare | null`.

- [ ] **Step 1: Write the tests**: enough shows the title and "2.4 kW of solar power to spare"; not enough shows its text without an amount; unknown shows its text; no card without `spare`; a normal user sees it; it comes before the drawing; Dutch.
- [ ] **Step 2: Run** `npx vitest run home`. Expected: FAIL.
- [ ] **Step 3: Implement `SpareCard({ spare })`**: an MUI `Alert`, `success` when enough, else grey, above `EnergyFlow` and within the box that fades when the connection is lost.
- [ ] **Step 4: Run** all web tests and `npx tsc --noEmit -p .`. Expected: PASS. Commit `feat: show in the web app whether there is power to spare`.

### Task 4: The card in the Android app

**Files:** Create `ui/overview/SpareCard.kt`; modify `data/model/StatusState.kt`, `ui/overview/OverviewScreen.kt`, both `strings.xml`; tests `WireFramesTest.kt`, `StatusStateTest.kt`, `screens/OverviewScreenTest.kt` (new).

**Interfaces — Consumes:** the JSON of Task 2. **Produces:** app-side `sealed class Spare { Known(watts: Int, enough: Boolean); Unknown }`, `StatusState.spare: Spare? = null`, `@Composable fun SpareCard(spare: Spare)`.

- [ ] **Step 1: Write the tests**: `wire/status.json` reads as `Known(2400, true)`; a status without `spare` reads as null; the three cases on the screen, no card for null, and Dutch.
- [ ] **Step 2: Run** the Android tests with Studio's JBR. Expected: FAIL.
- [ ] **Step 3: Implement**, the card first on the Overview, green from `LocalEmsColors.online`, with an icon.
- [ ] **Step 4: Run.** Expected: PASS. Commit `feat: show in the phone app whether there is power to spare`.

### Task 5: The new first screen of the Android app

**Files:** Create `ui/devices/DevicesScreen.kt`, `ui/dashboard/ModeCard.kt` (moved out of `DashboardScreen.kt`); modify `EnergyFlowDiagram.kt`, `OverviewScreen.kt`, `DashboardScreen.kt`, both `strings.xml`, `app/build.gradle.kts`; delete `ui/heatpump/HeatPumpScreen.kt` and the texts only it used; tests `screens/OverviewScreenTest.kt`, `screens/DevicesScreenTest.kt` (new), `screens/ModeSwitchScreenTest.kt`.

**Interfaces — Produces:**
```kotlin
enum class Tab { Overview, Charger, Devices }        // in DashboardScreen.kt
fun EnergyFlowDiagram(state: StatusState?, onOpen: (DeviceCategory) -> Unit, modifier: Modifier = Modifier)
fun OverviewScreen(state: StatusState?, manual: Boolean, onOpen: (Tab) -> Unit, modifier: Modifier = Modifier)
fun DevicesScreen(state: StatusState?, modeCard: (@Composable () -> Unit)?, modifier: Modifier = Modifier)
```

- [ ] **Step 1: Write the tests**
  - Overview: boxes for charger and heat pump with their totals; no box for a device the house doesn't have; no device list; "Offline" in a box whose devices are all offline; the name of one offline inverter in the solar box; tapping the charger opens Charger, each other device opens Devices.
  - Overview: with font scale 2 on `w320dp-h480dp`, the heat pump box can be scrolled to.
  - Devices: every device of the status with name, state and power; "Waiting for data…" without any.
  - Mode: the existing tests open Devices first; new: the Overview has no switch; an admin in manual mode sees the line, and tapping it opens Devices; a normal user doesn't see it.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.** Positions as fractions like now: solar above, the row in the middle, charger and heat pump at x 0.28 and 0.72 below. The arrows to them are always from the house. Home stays `houseLoadW`, but "—" when one of the sources the house has is unknown, as on the web page. The sign-in hint and the connection banner stay above all tabs.
- [ ] **Step 4: Look at it**: render the Overview on `w411dp-h891dp`, light and dark, to a PNG in the scratchpad and check overlap, cut texts and that it fits without scrolling.
- [ ] **Step 5: Version** 1.4.0, `versionCode` 12.
- [ ] **Step 6: Run** all Android tests. Expected: PASS. Commit `feat: a new first screen, with the devices on a tab of their own`.

### Task 6: Documents and final check

- [ ] **Step 1:** Add `docs/power-to-spare.md` (what counts, the average, the limit), a line in `CLAUDE.md`, and the setting in `docs/runtime-config-api.md` if that lists the settings.
- [ ] **Step 2:** Run the server tests with `REQUIRE_DOCKER=1`, the web tests with `tsc`, and the Android tests. Expected: all pass, none skipped.
- [ ] **Step 3:** Try the web page against a real server with a temporary database and device addresses on `127.0.0.1`.
- [ ] **Step 4:** Commit `docs: power to spare`. One fresh review of the whole branch, and fix what matters.
