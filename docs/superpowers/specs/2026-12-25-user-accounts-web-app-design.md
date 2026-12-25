# User accounts and web app (part 1) — Design

**Date:** 2026-12-25
**Status:** Approved 2026-12-25

Items marked **(call)** were filled in by the author, not decided by Koen.

## Intent

The EMS is now stable enough for Koen's family to use it. Today everyone would share one login from
`config.yaml`. Each person should have their own account, managed from a web page on the home network.

The work is split in two, each with its own design:

1. **This document:** accounts, roles, and a new web app with login, Users and My account pages.
2. **Later:** move the existing status, charger and configuration pages into that web app.

## Goals

- Several users, each with their own username and password, valid in the phone app and on the web.
- Two roles, admin and normal user.
- Admins add and remove users from a web page.
- Removing a user ends their access immediately, including an open phone app connection.
- **Every user can start and stop car charging**, in the app and on the web.
- Roles built so that fine-grained permissions can be added later.

## Non-goals

- Rebuilding `/status`, `/ocpp-ui` and `/config-ui` (part 2). They keep working as they are.
- Fine-grained permissions, self-registration, email, password reset by email, two-factor login.
- Reaching the web app from the internet.
- User management inside the Android app.
- Changes to Grafana's login or to charger idTags.

## Anti-goals

- Koen being locked out after the upgrade.
- A family member being able to become admin or change the setup, by accident or otherwise.
- Login traffic slowing down the 5-second control loop.
- Node.js, or any extra process, running on the NAS.

## Constraints

- Kotlin/Ktor server, SQLite through Exposed (`/data/ems.db`), one container on the NAS, port 8080.
- The LAN uses plain HTTP, so passwords cross the home network unencrypted, as they do today.
- The `/ws` message format is unchanged, so installed phone apps keep working.
- `/status-ws` stays without login: the phone app connects to it without credentials.
- `/ocpp-ui/ws`, the charger page's read-only live feed, also stays without login until part 2
  **(call)**. The old page builds its start/stop controls from it, and a browser signed in with Basic
  auth can't authenticate that connection. It carries charger status, but no idTags or credentials.

## Approaches

| | Summary | Trade-off |
|---|---|---|
| **1. Web app inside the EMS server (chosen)** | MUI/TypeScript site built with the server, served by Ktor on 8080; login page with server-side sessions | One container and one deploy; the build machine needs Node |
| 2. Separate web container | Own small web server that forwards to EMS | Can be updated separately, but adds a container, port and image, and versions can drift |
| 3. In the server, with the browser's password popup | Keeps Basic auth only | Least work, but no real logout and awkward on shared devices |

Koen chose 1, on the basis that Node is only a build tool and all backend logic stays in Kotlin.

## Roles

| | Normal user | Admin |
|---|---|---|
| Phone app, except the mode switch | yes | yes |
| Switch between automatic and manual (added after deployment, at Koen's request) | no | yes |
| Status page, power history | yes | yes |
| **Start / stop charging** | **yes** | yes |
| Solar/fixed mode and charging current | yes | yes |
| Change own password | yes | yes |
| View charge points and recent sessions | yes | yes |
| Reset charger, clear charging profiles | no | yes |
| Change the charge-point allow-list; view or change idTags | no | yes |
| View or change configuration | no | yes |
| Add/remove users, set another user's password | no | yes |

The recent-sessions list includes the idTag used for each session. For normal users the server leaves
that field out **(call)**; the existing page already copes with a missing value.

Endpoints check a **permission**, never a role name. Part 1 has two, `MANAGE_USERS` and
`MANAGE_SETUP`; admin has both and a normal user has neither. A single function maps role to
permissions, and later fine-grained control replaces that function.

The server enforces every "no" above with `403`. Hiding links in the web app is only a convenience.

## Accounts

New package `io.konektis.users`, with two tables in the existing database:

- **`ems_users`** (older databases still hold an unrelated `users` table): id, username, password hash, role, created-at. Usernames are trimmed, 1–64 characters
  and unique ignoring case **(call)**. IDs are never reused, so an old session can't match a new user.
- **`ems_user_sessions`**: SHA-256 of the session token, user id, created-at, last-used-at.

**Passwords (call):** PBKDF2-HMAC-SHA256 from the JDK (no new dependency), 600,000 iterations and a
random salt per user. The algorithm and iteration count are stored with the hash so they can be
raised later. Minimum 8 characters for passwords set through the web app.

**Protecting the control loop (call):** hashing is deliberately slow, so at most two checks run at
once, away from the control loop's threads. Failed logins keep the existing 1-second delay, applied
after the hashing slot is released. An unknown username does the same amount of work as a wrong password.

### First admin

When the `ems_users` table is empty at boot, the server creates one admin from `websocket.username` and
`websocket.password` in `config.yaml`. From then on the database is authoritative and those two
settings are ignored; changing them has no effect. The log says so.

The existing refusal to boot with a default or blank password applies only while the table is empty,
because that is the only time the value is used **(call)**. Local development still gets
`user`/`password` from the bundled config.

### Lockout protection

- The last admin can't be removed. The check and the delete happen in one transaction.
- Nobody can remove their own account **(call)**.
- If every admin password is forgotten, a command on the NAS sets a new one **(call)**:

  ```bash
  docker exec -it ems-server java -jar /app/ems-server.jar reset-password <username>
  docker restart ems-server
  ```

  It prompts for the password, never takes it as an argument, ends that user's sessions, and exits
  without contacting any device. The restart closes phone connections that were already open.

Changing a user's role isn't offered in part 1 **(call)**: remove the user and add them again.

## Signing in

**Phone app (`/ws`):** same `Authenticate` message, checked against the accounts. When a user is
removed or their password is changed, the server sends `Unauthorized` and closes their open
connections. The app already responds to that by showing "not authenticated" and not retrying. A
removal that lands while a login is in progress must also end that connection.

**Web app:** a login page creates a session. The cookie holds a random 256-bit token and is
`HttpOnly` and `SameSite=Strict`. It can't be `Secure` while the LAN uses HTTP. Sessions last 30 days
from last use **(call)**.

**Existing pages and APIs:** `/status`, `/history`, `/ocpp-ui`, `/config-ui` and their APIs accept
either a web session or Basic auth, both against the accounts. Existing scripts therefore keep
working, and someone signed in to the web app isn't asked again.

**When sessions end:** logout ends that session. Removing a user ends all of theirs. A password
change ends all of theirs, except the session making the change to its own password.

**Requests from other sites:** `SameSite` ignores the port, so a page from another service on the NAS
counts as the same site. Any request that changes something is therefore refused with `403` if it has
an `Origin` header that doesn't match the server's own host and port. Requests without `Origin`, such
as from scripts, are allowed.

## API

JSON throughout. Errors carry a stable code, which the web app translates.

| Method and path | Who | Purpose |
|---|---|---|
| `POST /api/login` | anyone | Username and password; sets the cookie and returns the user |
| `POST /api/logout` | signed in | Ends this session |
| `GET /api/me` | signed in | Username, role, permissions |
| `PUT /api/me/password` | signed in | Current and new password |
| `GET /api/users` | `MANAGE_USERS` | List; never includes hashes |
| `POST /api/users` | `MANAGE_USERS` | Username, password, role |
| `DELETE /api/users/{id}` | `MANAGE_USERS` | Remove |
| `PUT /api/users/{id}/password` | `MANAGE_USERS` | Set a new password |

`401` means not signed in, `403` not allowed, `409` username taken or last admin, `422` invalid input.
The `/api/login` and `/api/me` routes never trigger the browser's password popup.

**Configuration API fix:** `GET /api/config` currently returns the `config.yaml` login password in
plain text. All `/api/config` responses will leave out the `websocket` block and the ClickHouse
password. Saving is unaffected, because the server already ignores those fields in updates.

Adding or removing users, password changes and failed logins are logged, never with a password.

## Web app

Source in `web/`: React, TypeScript, MUI, built with Vite. Fonts and icons are bundled, so it needs
no internet. It follows the browser's light/dark preference and works on phones. Dutch or English
follows the browser language, like the Android app, with English as fallback **(call)**.

```
Sign in                      Users (admin only)                  [+ Add user]
┌──────────────────────┐     ┌──────────────────────────────────────────────┐
│ Username [         ] │     │ Koen      Admin   (you)      Set password    │
│ Password [         ] │     │ Anna      User               Set password  🗑 │
│          [ Sign in ] │     │ Tom       User               Set password  🗑 │
└──────────────────────┘     └──────────────────────────────────────────────┘
```

(Anna and Tom are example names.)

- **Home:** links to Status and Charger for everyone, and Configuration for admins. These open the
  existing pages until part 2.
- **Users:** list, add (username, password, role), set password, and remove with a confirmation that
  names the user.
- **My account:** change own password, sign out.

If a session ends, the next request returns the user to the login page.

The web app is served at `/`. Its page addresses fall back to the app's `index.html`, while unknown
`/api` addresses and other missing files still return `404`.

**Until part 2:** the old charger page still shows admin-only buttons to normal users. The server
refuses them, and the page may not explain why. Its start, stop and current controls work.

## Build and deploy

- Gradle builds the web app and packs it into the jar, and skips that step when `web/` is unchanged.
  `./gradlew build` also runs the web app's type check and tests.
- `deploy/build-podman.sh` needs Node on the build machine. For `--in-container`, a build stage in
  `Dockerfile` provides Node; the final image contains only Java and the jar.
- `web/node_modules` and build output are ignored by git and Docker.
- Koen runs the NAS deploy himself. New tables are created at boot; no manual migration.
- **Cloudflare:** the tunnel's path rules may be regular expressions that match anywhere in the
  address, so `ws` could also match other paths containing "ws". Check Cloudflare's documentation, and
  anchor them (`^/ws$`, `^/status-ws$`) if so. The edge key protects the hostname either way.

Update `CLAUDE.md`, `README.md`, the config template and the remote-access docs to match.

## Testing

- **Accounts:** hashing, case-insensitive usernames, first admin created once, last-admin and
  self-removal rules, including two admins removing each other at the same time.
- **Access:** every row of the roles table, for both roles and for no login (except the two
  open live feeds under Constraints). In particular, a normal
  user **can** start and stop charging.
- **Sessions:** expiry, logout, and the endings listed above; mismatched `Origin` refused.
- **Phone connection:** existing auth tests moved to accounts; an open connection closes on removal
  and on password change, including during login.
- **Configuration API:** no password in any response; saving a fetched configuration still works.
- **Web app:** login, admin-only navigation, add and remove user.
- **By hand after deploy:** Koen's current login works in the app and on the web; a new normal user
  can start and stop charging; removing that user disconnects their phone.

## Left to the builder

Class and file layout, web libraries beyond React and MUI, exact wording and visual details, test
tooling, and how open phone connections are tracked.
