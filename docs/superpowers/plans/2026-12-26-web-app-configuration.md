# Web app part 2, step 2: Configuration — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace `/config-ui` with a Configuration page for admins, where every saved setting applies without a restart.

**Architecture:** `ConfigService` stays the only source of truth. Everything that copies settings at startup reads them from it, or follows `configFlow`. The page builds its forms from `/api/config/schema`.

**Tech Stack:** Kotlin/Ktor 3.4, kotlin-inject; React 19, TypeScript, MUI 9, Vitest.

**Spec:** `docs/superpowers/specs/2026-12-26-web-app-pages-design.md` (Configuration, "Applying the remaining settings live", Delivery step 2)

## Global Constraints

- `configSource: file` (the NAS today) behaves exactly as now: everything visible, nothing editable, writes give 409. This plan doesn't change `deploy/config.yaml`.
- A saved configuration must always boot. Whatever the server can't start with is refused on saving.
- The battery is handed back (803) before its driver is replaced, and only when a device or the grid meter changed.
- `/api/config/…` keeps its addresses and Basic login; response fields are only added.
- Only `MANAGE_SETUP`. No passwords in any response.
- Node is a build tool only. No new dependencies.
- Never run against real devices or BMW: `127.0.0.1` and fakes only.

## Review Focus

- An enabled car without client ID or VIN: saved today, and the server then can't start. → Task 1
- A poll interval above 15 s makes every reading "too old", so the EMS never steers again. → Task 1
- Two admins saving different things at once: both changes survive. → Task 1
- Changing an OCPP option or the poll interval while the battery is steered: the battery is not released. → Task 2
- Replacing or removing a Webasto: the old driver stops its keepalive and closes its connection. → Task 2
- Saving car settings while BMW is renewing the login: the renewed login is not lost. → Task 3

---

### Task 1: Saving is safe

**Files:**
- Modify: `config/ConfigValidation.kt`, `config/ConfigService.kt`, `config/ConfigApi.kt`, `config/ConfigSchema.kt`
- Test: `config/ConfigServiceTest.kt`, `ConfigApiTest.kt`, `ConfigSchemaTest.kt`

**Interfaces:**
- Produces:
  - `ValidationError(field, message, code)`; codes `required`, `only_one`, `duplicate_name`, `bad_range`
  - `ConfigService.update(change: (Config) -> Config): Config`, one at a time; `update(candidate)` stays
  - The 409 body gains `"error":"config_read_only"`; an unreadable body gives 422 `invalid_input`
  - Schema: a `settings` object (`strategy`, `pollIntervalMs`, `ocpp`)

- [ ] **Step 1: Write the failing tests**
  - `an enabled car needs a client ID and VIN`: `devices.car[0].clientId` and `.vin`, code `required`; a disabled car needs neither; two cars → `only_one`
  - `the poll interval stays between 250 ms and 10 s`; `call timeout and heartbeat are at least 1 s`; `a charging current above 63 A is refused`
  - `every accepted config can be built`: `World.fromConfig` and `CarDataConfig.validated()` succeed for each valid example
  - `simultaneous changes both survive`: 20 parallel device additions → 20 devices, version +20
  - `file mode still refuses every write` and the stored document is unchanged
  - `the bundled config.yaml and the deploy template are valid`
- [ ] **Step 2:** `./gradlew test --tests '*.config.*'` → fails
- [ ] **Step 3: Implement**
- [ ] **Step 4:** the same command → passes
- [ ] **Step 5:** Commit `fix(config): refuse settings the server can't start or steer with`

### Task 2: Devices, strategy and OCPP options follow the saved settings

**Files:**
- Create: `config/ConfigReloader.kt` (from the reload block in `Application.kt`)
- Modify: `Application.kt`, `di/AppModule.kt`, `devices/World.kt`, the device interfaces and drivers (`close()`), `ModbusTCPClient.kt`, `ems/EnergyManager.kt`, `ocpp/OcppService.kt`
- Test: `config/ConfigReloaderTest.kt`, `ems/WorldHotReloadTest.kt`, `ocpp/OcppServiceTest.kt`

**Interfaces:**
- Produces:
  - `class ConfigReloader(worldHolder, build: (Config) -> World, tickLock: Mutex)`: `suspend fun apply(old: Config, new: Config)`
  - `fun close()` on each device interface, empty by default; `World.shutdown()` releases the battery, then closes every driver
  - `EnergyManager` takes `strategy: () -> Strategy`; a new instance only when the type changed
  - `OcppService` takes `config: () -> OcppConfig`

- [ ] **Step 1: Write the failing tests**
  - `changing a device releases the battery before the new graph steers it` (recorded order: 803, close, first command of the new driver)
  - `changing only settings leaves the devices alone`: no release, same `World` instance
  - `a failing release is logged and doesn't stop the swap`; `a graph that can't be built keeps the old one steering`
  - `a replaced Webasto stops its keepalive and closes its connection` (fake Modbus device; no write in the next 11 s of virtual time)
  - `a new strategy is used in the next cycle`; `saving the same strategy keeps its memory`
  - `OCPP options apply to the next message`: `acceptUnknownIdTags` off → the next `Authorize` is refused; a new heartbeat is in the next boot answer
  - Log lines: battery released, devices reloaded with the revision, strategy changed
- [ ] **Step 2:** `./gradlew test --tests '*ConfigReloaderTest' --tests '*WorldHotReloadTest' --tests '*OcppServiceTest'` → fails
- [ ] **Step 3: Implement**
- [ ] **Step 4:** `./gradlew test` → passes
- [ ] **Step 5:** Commit `feat(config): apply devices, strategy and OCPP options without a restart`

### Task 3: The car follows the saved settings, and its approval is visible

**Files:**
- Modify: `cardata/CarDataService.kt`, `CarDataAuth.kt`, `di/AppModule.kt`, `config/ConfigApi.kt`
- Test: `cardata/CarDataServiceTest.kt`, `CarDataAuthTest.kt`, `config/ConfigApiTest.kt`

**Interfaces:**
- Produces:
  - `CarDataService(car: Flow<Car?>, connect: (CarDataConfig) -> CarConnection, …)`; `batteryFlow` stays the same object
  - `CarDataService.stateFlow: StateFlow<CarState>`: `off`, `connecting`, `approval_needed(url, code, expiresAt)`, `connected`, `failed`
  - `GET /api/config/car-state`; `POST /api/config/car-state/retry` → 204, asks BMW for a new approval after one expired

- [ ] **Step 1: Write the failing tests**
  - `changing the car reconnects; changing anything else doesn't`; `disabling it disconnects and clears the level`
  - `another VIN never shows the previous car's level`; the same VIN shows its stored level at once
  - `a renewed login is stored even when the connection is closed meanwhile`
  - `an approval shows its address and code until it is given or expires`; `retry asks for a new one`
  - `only an https address is offered as a link`
  - `a failing car never stops the control loop`
  - A normal user gets 403 on both addresses
- [ ] **Step 2:** `./gradlew test --tests '*.cardata.*' --tests '*ConfigApiTest'` → fails
- [ ] **Step 3: Implement.** Follow the car with `collectLatest`; exchange and store a login inside `withContext(NonCancellable)`.
- [ ] **Step 4:** `./gradlew test` → passes
- [ ] **Step 5:** Commit `feat(car): follow the saved settings and show the BMW approval`

### Task 4: Configuration page

**Files:**
- Create: `web/src/pages/ConfigurationPage.tsx`, `web/src/pages/configuration/SchemaForm.tsx`, `labels.ts`
- Modify: `api.ts` (`ApiError.fields`), `App.tsx`, `i18n.ts`, `ChargerPage.tsx` (link to the idTag option), `test/fakeServer.ts`
- Test: `web/src/test/configuration.test.tsx`, `schemaForm.test.tsx`

**Interfaces:**
- Consumes: schema, 422 codes, `config_read_only`, car state
- Produces: `<SchemaForm fields value errors disabled onChange />`; `fieldLabel(path: string): string`

- [ ] **Step 1: Write the failing tests**
  - Forms: text, number, switch, choice and nested fields; an optional field left empty is not sent, so the server's default applies; an unknown field shows its technical name; every field of today's schema has a Dutch and English label
  - A server error appears at its field, in both languages, and what was typed stays; an error without a field appears above the form
  - Add, change, rename (also with `/` in the name) and remove a device; removing asks first, names it, and for the charger says the EMS stops controlling it
  - A second charger, battery, heat pump or car can't be added while there is one
  - Read-only mode: every value visible, no save, add or remove button, and an explanation
  - Settings: `enabled` and `connectionTimeout` of `ocpp` are not shown, because nothing uses them, and they are sent back unchanged
  - The car: approval address as a link with its code, "connected", and "ask again" after it expired
  - A normal user has no link, and `/configuration` returns to Home; one full render in Dutch
- [ ] **Step 2:** `npx vitest run configuration schemaForm` → fails
- [ ] **Step 3: Implement** with `FormDialog`, `useAction` and `ErrorAlert`
- [ ] **Step 4:** `npx tsc --noEmit` and `npx vitest run` → pass
- [ ] **Step 5:** Commit `feat(web): Configuration page`

### Task 5: Remove the old page, document, and check it all

**Files:**
- Delete: `src/main/resources/config.html`
- Modify: `ConfigApi.kt`, `WebApp.kt` (`/configuration`; `/config-ui` redirects to it), `RolesTest.kt`, `WebAppTest.kt`, `README.md`, `CLAUDE.md`, `docs/runtime-config-api.md` (current behaviour, and the runbook "Turning on editing" from the design), `docs/adding-an-ocpp-charger.md`, `docs/remote-access-cloudflare-runbook.md`, `docker-compose.yml` (comment)

- [ ] **Step 1:** Change the two tests first → they fail; then delete and redirect → they pass
- [ ] **Step 2:** `./gradlew build` → passes
- [ ] **Step 3:** The container on an isolated network with fake Modbus devices, in a real browser:
  - `file` mode: everything visible, nothing editable
  - `database` mode: rename an inverter while the fake battery is steered. Expected on the wire: 803, then 802 and a target from the new driver, within two cycles
  - Change the strategy, an OCPP option and the poll interval. Expected: no 803
  - Restart. Expected: the saved settings are used, and the server starts
  - Back to `file` mode. Expected: `config.yaml` applies again
- [ ] **Step 4:** A final review of the whole branch by a fresh reviewer; fix what matters, test first
- [ ] **Step 5:** Commit `docs: configuration in the web app`; build the deploy bundle
