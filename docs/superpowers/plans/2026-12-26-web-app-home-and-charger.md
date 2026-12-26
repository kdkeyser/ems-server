# Web app part 2, step 1: Home and Charger setup — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace `/status` and `/ocpp-ui` with a Home page for everyone and a Charger setup page for admins.

**Architecture:** One session-checked WebSocket, `/api/live`, pushes the whole Home state as one JSON object. Actions are plain HTTP calls under `/api`. React pages render the last pushed state; the server stays the authority.

**Tech Stack:** Kotlin/Ktor 3.4, Exposed; React 19, TypeScript, MUI 9, Vitest.

**Spec:** `docs/superpowers/specs/2026-12-26-web-app-pages-design.md` (step 1 of its Delivery section; Configuration and live-applied settings are step 2)

## Global Constraints

- Every user can start and stop charging, choose solar or fixed, and set the current. **Stopping is never refused.**
- `/ws` and `/status-ws` don't change. The phone app must notice nothing.
- `/config-ui` and `/api/config/…` keep working as they are.
- New `/api` addresses use `signedInOnWeb` (never a Basic challenge, which opens the browser's popup). Check a `Permission`, never a `Role`.
- Errors use `respondError(status, code)`; every new code gets a Dutch and an English text in `web/src/i18n.ts`.
- Text reported by a charger is only rendered as text.
- Wording follows `android/app/src/main/res/values*/strings.xml`.
- Never run the server with the bundled or real config: devices at `127.0.0.1`, temporary database.
- No new npm or Gradle dependencies.

## Review Focus

- A stored current of 0 A or outside the range (the old page could save it): Start sends a valid current, Stop works. → Task 2, Task 5
- A page on another site or port opening `/api/live` with the user's cookie: refused. → Task 1
- A half-open connection (laptop slept, server restarted): the page says so within 30 s and recovers by itself. → Task 4
- All devices offline, so the status never changes: must not look like a lost connection. → Task 1
- Two people using Home at once: a change by one shows on the other's page, without undoing a slider being dragged. → Task 5

---

### Task 1: Live feed

**Files:**
- Create: `src/main/kotlin/LiveFeed.kt`, `src/main/kotlin/users/EndListeners.kt`
- Modify: `users/UserService.kt` (use `EndListeners`), `users/SessionService.kt`, `ems/EnergyManager.kt`, `Security.kt`, `Application.kt`
- Test: `src/test/kotlin/LiveFeedTest.kt`

**Interfaces:**
- Produces:
  - `class EndListeners<K>`: `fun add(key: K, callback: () -> Unit): AutoCloseable`, `fun end(key: K)`; the existing `UserService.onAccessEnded` moves onto it unchanged.
  - `SessionService.onEnded(tokenHash: String, callback: () -> Unit): AutoCloseable`, run by `end(tokenHash)`.
  - `EnergyManager.chargerAmps: AmpRange?` from the configured `chargingCurrent` (min rounded up, max down), null without a charger; `@Serializable data class AmpRange(val min: Int, val max: Int)`.
  - `fun Application.configureLiveFeed(energyManager: EnergyManager, statusFlow: Flow<StatusState?>, users: UserService, sessions: SessionService, resendAfter: Duration = 10.seconds)`
  - Message: `{"status":StatusState|null,"charging":ChargerControl,"mode":"AUTO"|"MANUAL","car":{"soc":64,"updatedAt":ms}|null,"amps":{"min":6,"max":32}|null}`

- [ ] **Step 1: Write the failing tests**, each over a real test WebSocket with a session cookie:
  - `sends the whole state at once, then again on every change` (change mode, charging, status)
  - `repeats the state when nothing changes` (`resendAfter = 50.milliseconds`)
  - `needs a web session`: no cookie → 401; Basic login only → 401
  - `refuses another origin`: `Origin: http://nas:3000` → 403; missing `Origin` → 403
  - `closes when the user is removed, changes password, or signs out`: close code 1008; signing out one session leaves the user's other session open
  - `has no idTags or credentials`: the message has exactly the five keys above
- [ ] **Step 2:** `./gradlew test --tests '*LiveFeedTest'` → fails, `configureLiveFeed` unresolved
- [ ] **Step 3: Implement.** `combine` the flows, `conflate`, resend on timeout. Register both end-listeners **before** re-checking `users.isCurrent` and the session, as `Sockets.kt` does. Check `Origin` with `isSameSite` before the upgrade.
- [ ] **Step 4:** the same command → passes; `--tests '*UserServiceTest' --tests '*SocketsAuthTest'` → still pass
- [ ] **Step 5:** Commit `feat(web): live feed for signed-in web users`

### Task 2: Charging and mode

**Files:**
- Create: `src/main/kotlin/ControlApi.kt`
- Modify: `Application.kt`
- Test: `src/test/kotlin/ControlApiTest.kt`

**Interfaces:**
- Consumes: `EnergyManager.chargerAmps`
- Produces: `PUT /api/charging` with a `ChargerControl` body → 204; `PUT /api/mode` with `{"mode":"AUTO"}` → 204; `fun Application.configureControlApi(energyManager: EnergyManager)`

- [ ] **Step 1: Write the failing tests:**
  - `a normal user starts, stops and changes charging`
  - `starting outside the range is refused and changes nothing`: 5 A and 33 A with range 6–32 → 422 `current_out_of_range`; 6 and 32 → 204
  - `stopping always works`: `charging=false, fixedAmps=0` → 204, stored current becomes 6 (clamped)
  - `without a charger` → 409 `no_charger`
  - `only an admin changes the mode`: normal user → 403 and the mode is unchanged; admin → 204
  - `an unreadable body` → 400 `invalid_request`; not signed in → 401 without `WWW-Authenticate`
- [ ] **Step 2:** `./gradlew test --tests '*ControlApiTest'` → fails
- [ ] **Step 3: Implement**
- [ ] **Step 4:** the same command → passes
- [ ] **Step 5:** Commit `feat(web): charging and mode API`

### Task 3: Charger setup API, and the end of the old pages

**Files:**
- Create: `src/main/kotlin/ocpp/ChargerSetupApi.kt`
- Delete: `ocpp/OcppWebUi.kt`, `resources/ocpp.html`, `resources/status.html`, `src/test/kotlin/ocpp/OcppWebUiTest.kt`, `web/src/test/oldChargerPage.test.ts`
- Modify: `StatusPage.kt` (keeps only `/status-ws`), `WebApp.kt`, `Application.kt`
- Test: `src/test/kotlin/ocpp/ChargerSetupApiTest.kt`, `users/RolesTest.kt`, `WebAppTest.kt`, `StatusPageTest.kt`

**Interfaces:**
- Produces, all `MANAGE_SETUP`:
  - `GET /api/chargers` → `[{id, accepted, vendor, model, online, smartChargingSupported, powerReadable, connectors:[{connectorId,status,powerW}]}]`, known chargers joined with live state
  - `PUT /api/chargers/{id}/accepted` `{"accepted":bool}`; `POST /api/chargers/{id}/reset`; `POST /api/chargers/{id}/clear-profiles` → 204; unknown id → 404 `not_found`; no answer from the charger → 502 `charger_unreachable`
  - `GET /api/idtags` → `["TAG1"]`; `PUT /api/idtags/{idTag}`; `DELETE /api/idtags/{idTag}` → 204
  - `GET /api/sessions` → the last 50: `[{id, chargerId, idTag, startedAt, stoppedAt, energyWh}]`, energy null while running
  - `PAGES` gains `/charger`; `/status` and `/ocpp-ui` → 302 to `/`

- [ ] **Step 1: Write the failing tests:** each address above for admin; `RolesTest` rows replaced by the new addresses, with a normal user getting 403 and nothing changing; an idTag of 0 or over 20 characters → 422 `invalid_id_tag`; the EMS's own tag (`OcppService.EMS_ID_TAG`) isn't listed and can't be removed (409 `reserved_id_tag`), because the EMS starts charging with it; an idTag containing `/` and a space survives the round trip; `/ocpp-ui/ws` and `/ocpp-ui/api/state` → 404; `/status-ws` still sends without a login; port the still-relevant cases of `OcppWebUiTest`
- [ ] **Step 2:** `./gradlew test --tests '*ChargerSetupApiTest' --tests '*RolesTest' --tests '*WebAppTest' --tests '*StatusPageTest'` → fails
- [ ] **Step 3: Implement and delete the old files**
- [ ] **Step 4:** `./gradlew test` → passes
- [ ] **Step 5:** Commit `feat(web)!: charger setup API; remove the old status and charger pages`

### Task 4: Live state in the browser

**Files:**
- Create: `web/src/live.tsx`, `web/src/test/fakeLive.ts`
- Modify: `web/src/api.ts` (types and calls for Tasks 1–3), `web/vite.config.ts` (proxy WebSockets if it proxies `/api`)
- Test: `web/src/test/live.test.tsx`

**Interfaces:**
- Produces: `useLive(): { state?: LiveState; connected: boolean }`; `LiveState` mirrors Task 1's message; `fakeLive()` with `send(state)`, `drop()`, `connections` for page tests

- [ ] **Step 1: Write the failing tests** (fake timers): shows the last state; `connected` turns false on close and after 30 s without a message, and the socket is then replaced; retries after 1, 2, 4, 8 and at most 15 s; after a close it calls `GET /api/me`, and a 401 returns to the login page; leaving the page closes the socket and stops retrying
- [ ] **Step 2:** `npx vitest run live` → fails
- [ ] **Step 3: Implement**
- [ ] **Step 4:** the same command → passes
- [ ] **Step 5:** Commit `feat(web): live state with reconnect`

### Task 5: Home page

**Files:**
- Create: `web/src/pages/home/EnergyFlow.tsx`, `Charging.tsx`, `ModeCard.tsx`, `web/src/format.ts` (`formatWatts`, `ageText`)
- Modify: `web/src/pages/HomePage.tsx`, `App.tsx` (Configuration links to `/config-ui`; a menu button below 600 px), `i18n.ts`
- Test: `web/src/test/home.test.tsx`, `format.test.ts`

**Interfaces:**
- Consumes: `useLive`, `api.setCharging(control)`, `api.setMode(mode)`

- [ ] **Step 1: Write the failing tests:**
  - Energy flow: only configured devices; solar positive means producing, grid negative means exporting, battery negative means discharging, each stated in words as well as colour; an offline device is marked; 950 → `950 W`, 1400 → `1.4 kW` (`1,4 kW` in Dutch)
  - Charging, **as a normal user**: Start sends the chosen mode and current; the button shows progress until the feed confirms, and gives up after 30 s; a running session gets a new mode or current at once; a stored 0 A starts at the minimum and can be stopped
  - The current's range is the feed's `amps`; a change from someone else shows, except while the slider is being dragged
  - No car → no controls; no charger → no charging card; manual mode → solar unavailable, with the reason
  - Car battery with age, following `CarBatteryText.kt` (none under 5 minutes; minutes, hours, days)
  - Mode: disabled with "Only an admin can change this" for a normal user; an admin confirms manual, but not automatic
  - Lost connection: message, controls disabled; before the first state: a loading indicator
  - One full render in Dutch
- [ ] **Step 2:** `npx vitest run home format` → fails
- [ ] **Step 3: Implement.** Port the signs, wording and button states from `status.html` and the app's `ChargerScreen.kt` and `ChargerScene.kt`.
- [ ] **Step 4:** the same command, then `npx tsc --noEmit` → pass
- [ ] **Step 5:** Commit `feat(web): Home page with energy flow, charging and mode`

### Task 6: Charger setup page

**Files:**
- Create: `web/src/pages/ChargerPage.tsx`
- Modify: `App.tsx`, `i18n.ts`, `web/src/test/fakeServer.ts`
- Test: `web/src/test/charger.test.tsx`

- [ ] **Step 1: Write the failing tests:** a normal user has no link, and `/charger` returns to Home; accept and revoke; reset and clear profiles ask first and say what they do; `charger_unreachable` is explained in the dialog; add and remove idTags, once on a double click; sessions with date, kWh and idTag, "running" while open; empty lists say so; a charger named `<img src=x onerror=…>` appears as text
- [ ] **Step 2:** `npx vitest run charger` → fails
- [ ] **Step 3: Implement** with `FormDialog`, `useAction` and `ErrorAlert`; refresh every 10 s and after each action
- [ ] **Step 4:** `npx vitest run` and `npx tsc --noEmit` → pass
- [ ] **Step 5:** Commit `feat(web): charger setup page`

### Task 7: Documentation and full check

**Files:**
- Modify: `README.md`, `CLAUDE.md`, `docs/adding-an-ocpp-charger.md`, `docs/remote-access-*.md`, `docker-compose.yml` (comment)

- [ ] **Step 1:** Update every mention that `grep -rn 'ocpp-ui\|/status\b' README.md CLAUDE.md docs/*.md docker-compose.yml` finds. In the Cloudflare runbook, use `/api/live` as the address that must stay unreachable: a plain `ws` path rule no longer matches a second feed, but the anchored rules stay the advice.
- [ ] **Step 2:** `./gradlew build` → passes, web tests included
- [ ] **Step 3:** Build the image and run it on an isolated network, devices at `127.0.0.1`. In a real browser, as admin and as a normal user, at phone and desktop width, light and dark: sign in, start and stop charging, switch mode, old addresses redirect, restart the container and watch Home recover. Expected: no console errors, and screenshots that look right.
- [ ] **Step 4:** Connect to `/ws` and `/status-ws` as the phone app does and compare the messages with those from `main`. Expected: the same.
- [ ] **Step 5:** Commit `docs: new web pages`, then a final review of the whole branch by a fresh reviewer
