# Status, charger and configuration in the web app (part 2) — Design

**Date:** 2026-12-26
**Status:** Approved 2026-12-26

Follows [part 1](2026-12-25-user-accounts-web-app-design.md). Items marked **(call)** were filled in by
the author, not decided by Koen.

## Intent

Koen's family uses the EMS now. The status, charger and configuration pages are still the old
English-only pages, with the browser's password popup and technical terms. They move into the web app,
so everyone has one clear place to see the energy use and control charging.

## Goals

- One Home page for everyone: live energy flow, charging control, car battery level, EMS mode.
- **Every user can start and stop charging**, choose solar or fixed, and set the current.
- Admins manage chargers, idTags and all device settings in the browser.
- Dutch and English, light and dark, usable on a phone.
- It is always clear why something can't be done.

## Non-goals

- Power history charts (Grafana has them), reaching the web app from the internet, new permissions.
- Changes to the phone app, or to `/ws` and `/status-ws`, which it uses.
- More than one charger, battery or heat pump.
- Turning on editing on the NAS. The build includes it; Koen turns it on himself, later.

## Anti-goals

- A family member changing the setup or switching to manual.
- Any change to how the EMS steers the devices as a result of this deploy.
- A saved setting that seems applied but isn't.

## Approaches

For the configuration page:

| | Trade-off |
|---|---|
| A. View only | Least work and risk; settings change through `config.yaml` and a redeploy |
| **B. Editable, off until turned on (chosen)** | Changes in the browser without a redeploy. More work, and applying changes live is not yet proven on the real battery |

Koen chose B. For the pages themselves, status and charger are merged into Home, because the phone app
already works that way and charging is what the family opens it for.

## Pages

| Address | Page | Who |
|---|---|---|
| `/` | Home | everyone |
| `/charger` | Charger setup | `MANAGE_SETUP` |
| `/configuration` | Configuration | `MANAGE_SETUP` |

`/status`, `/ocpp-ui` and `/config-ui` redirect to `/`, `/` and `/configuration`. The old HTML pages are
deleted.

### Home

- **Energy flow:** solar, grid, battery with charge level, charger and heat pump around the house, with
  power, direction, and a clear mark on a device that is offline. Only configured devices are shown.
- **Charging:** what the car is doing, battery level with its age, solar or fixed with the current, and
  one Start or Stop button. The button shows progress until the server confirms. The current is limited
  to the charger's configured range. In manual mode, solar is unavailable, with the reason.
- **EMS mode:** shown to admins only. Switching to manual asks for confirmation. Others don't see it
  (changed after step 1), except as the reason why solar charging is unavailable.
- **Lost connection:** a clear message, old values greyed out, controls disabled, automatic reconnect.

Wording follows the phone app in both languages.

### Charger setup

- Chargers: status, model, what they support, accept or revoke.
- Reset and clear charging profiles, each with a confirmation that says what it does.
- idTags: list, add, remove.
- The last 50 sessions: when, how much energy, which idTag.

Everything a charger reports about itself is untrusted, and is only ever shown as text.

### Configuration

- One section per kind of device, plus Settings. Each device opens in a dialog with labelled fields.
- Fields come from the existing `/api/config/schema`, so a new device type needs no new form. Known
  fields get a readable Dutch and English label; an unknown one shows its technical name **(call)**.
- Errors from the server appear next to the field they are about.
- Removing a device asks for confirmation and names it.
- Every setting on the page applies as soon as it is saved; none needs a restart (see below).
- When BMW needs a new approval, the page shows the address and code that are now only in the log.
- While `configSource: file` is set, everything is visible but not editable, with an explanation.
- The raw JSON editor is dropped. `PUT /api/config` remains for scripts **(call)**.

## Server

Backend logic stays in Kotlin.

| Address | Purpose | Who |
|---|---|---|
| `/api/live` (WebSocket) | status, charging, mode, car battery, charger's current range; sends everything on connect, then changes | signed in on the web |
| `PUT /api/charging` | solar or fixed, current, charging on or off | signed in |
| `PUT /api/mode` | automatic or manual | `CHANGE_MODE` |
| `/api/chargers`, `/api/idtags`, `/api/sessions` | charger setup | `MANAGE_SETUP` |
| `/api/config/…` | unchanged | `MANAGE_SETUP` |

- `/api/live` checks the session **and** the `Origin` header: browsers let any page open a WebSocket. It
  closes when the user is removed, their password changes or their session ends.
- `PUT /api/charging` refuses a current outside the charger's range instead of adjusting it.
- `/ocpp-ui/ws`, the feed that needs no login, and `/ocpp-ui/api/…` are removed. Nothing in this
  repository uses them besides the old page **(call)**.
- `/status-ws` stays open and unchanged: the phone app needs it.

### Applying the remaining settings live

The car, the control strategy and the OCPP options are read once at startup today. In step 2 they follow
the saved configuration as well:

- **OCPP options:** read when they are used. A new heartbeat interval reaches the charger the next time
  it starts up and reports in.
- **Control strategy:** replaced between two control cycles. The new one starts without memory, so solar
  charging may take about a minute to start again.
- **Car:** the BMW connection closes and reopens, only when the car's own settings changed. The level of
  a different car is not shown as this one's.

## Turning on editing (later, by Koen)

1. Be at home, with the car not charging. Set `configSource: database` in `deploy/config.yaml` and
   deploy. The first start copies the settings from `config.yaml` to the database.
2. Change something harmless, such as the name of a solar inverter, and check in the log that the battery
   was released and is steered again.
3. From then on, `config.yaml` no longer sets the devices. To go back, set `configSource: file` and
   deploy.

The runbook for this goes in `docs/runtime-config-api.md`. A log line for each release and each reload
makes step 2 checkable.

## Testing

- Server: who may do what for every new address, refused origins, the live feed ending with access,
  current limits, redirects, and that `/ws` and `/status-ws` are unchanged.
- Web: Home as a normal user and as admin, offline devices, lost connection, manual mode, server errors
  next to fields, read-only configuration, hostile charger names, both languages.
- A browser run against the real container, with every device on `127.0.0.1`.

## Delivery

Two steps, each deployed on its own **(call)**:

1. **Home and Charger setup.** This is what the family needs.
2. **Configuration**, including applying the remaining settings live. The old page keeps working until then.
