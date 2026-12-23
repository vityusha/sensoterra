# AGENTS.md

## Layout

Two independent apps, no monorepo tooling — each has its own build:

- `server/` — Java 21, Micronaut 4, Gradle wrapper (8.14.5). Entry: `ru.sensoterra.server.Application`.
- `client/` — Vue 3 + Vite 6, plain JS (no TypeScript, no ESLint/Prettier config).

## Commands

```bash
docker compose up -d --build    # full stack: DB + server + client(nginx) on :3000 — from repo root
docker compose up -d timescaledb   # DB only, for host-side dev
./deploy/deploy.sh <sha>        # on the VPS: backup, pull GHCR images, up, healthcheck, rollback on failure
./deploy/backup.sh              # on the VPS: daily pg_dump -> restic (systemd timer, settings in .env.backup)
./deploy/restore.sh check|apply|env [snapshot|latest|file.dump]   # restore test / restore into prod / extract .env
sudo ./deploy/host/setup-firewall.sh [--apply]   # on the VPS: ufw (SSH, 80, 443); dry run without --apply
sudo ./deploy/host/setup-fail2ban.sh             # on the VPS: fail2ban jails sshd + sensoterra-auth
cd server && ./gradlew build    # build + all tests
cd server && ./gradlew run      # serves :8080
cd client && npm install && npm run dev   # :3000
cd client && npm run build      # static output in client/dist/
```

- Always use `./gradlew` (plain `gradle` may not match wrapper 8.14.5). `gradle.properties` caps the build JVM at 256m / 2 workers — don't raise it casually.
- Single test: `./gradlew test --tests 'GoogleOAuthTest'`.
- Host-side dev start order matters: `docker compose up -d timescaledb` → `./gradlew run` (Flyway runs at startup; server fails without DB) → `npm run dev`.
- No lint / typecheck / frontend-test scripts exist — don't invent them.
- Root `.env` (gitignored) supplies `POSTGRES_*`, `JWT_SECRET`, MQTT and OAuth vars to compose. In compose the server's `DB_URL/DB_USER/DB_PASSWORD` are derived from `POSTGRES_*`; the `.env` `DB_*` values only matter for `./gradlew run` on the host.
- `V2__retention.sql` runs non-transactionally (`.sql.conf`) and holds compression/retention policies plus continuous aggregates `sensor_telemetry_hourly`/`_daily` built on `sensor_telemetry` columns — dropping/altering those columns requires recreating the aggregates.
- CD: push to `main` → `.github/workflows/deploy.yml` (reuses `ci.yml` via `workflow_call`; `ci.yml` skips direct pushes to main) → images to GHCR tagged with the SHA → SSH to the VPS → `deploy/deploy.sh`. The prod overlay has `build: !reset null` — the VPS never builds, it only pulls `${IMAGE_PREFIX}-server|client:${IMAGE_TAG}`. Validate workflow edits with actionlint and the script with shellcheck.
- Docs: `README.md` holds only general info (local dev, build, tests, config). Everything about production — VPS setup, deploy, backups, operations — goes into `docs/INSTALL-prod.md`.
- Prod profile `application-prod.yml` (`MICRONAUT_ENVIRONMENTS=prod`) disables CORS; dev CORS list stays in `application.yml`.
- Log levels: set only via `SENSOTERRA_LOG_LEVEL` in `logback.xml` (default DEBUG, `INFO` in `docker-compose.prod.yml`); don't add `logger.levels` to `application*.yml`.
- Health: `micronaut-management` is on the classpath only for `GET /health` (DB, disk, MQTT via `health/MqttHealthIndicator`); `endpoints.all.enabled: false` keeps every other management endpoint off. MQTT lost = `DEGRADED` with HTTP 200 (must not fail docker healthcheck / deploy). Client nginx proxies `/health`; docker healthcheck and `deploy.sh` use it.
- Device access model (`DeviceAccessService`): account role is only `ADMIN`/`USER`; per-device `device_access.access_role` is `OWNER` (one per device, partial unique index from `V3__device_owner.sql`), `USER` (control) or `VIEWER` (read). Only the owner grants/revokes access and sends invites; the owner can't be removed or downgraded by guests. The first key claim (or the first `USER` grant on an ownerless device) makes the owner. On a device with an owner an admin only views: `canControl` and `requireManageAccess` refuse it (`requireAdminMayManage` / `adminMayManage`), so no control, settings, grants, role changes or revokes — unless the owner granted admins full access to all their devices (`app_user.admin_access`, V5; `PUT /api/auth/admin-access`, main-menu toggle, logged as `OWNER_ADMIN_ACCESS_ON/OFF` in `admin_audit`; devices carry `ownerAdminAccess`, the client highlights them via `adminTrustedDevice()`). Even then the owner's own row can't be changed or removed by the admin; the admin keeps the service operations — ownership transfer via `accessRole: OWNER` on `/api/admin/users/{id}/devices`, key, payment, reset registrations, delete, full sensor calibration. The client mirrors it with `adminLockedDevice()` (`store/auth.js`, fed by `ownerUsername` from `GET /api/devices/{id}`). Test fixtures that need guests on owned devices use the test-only `POST /api/test/admin/users/{id}/devices`. Check control with `canControlRole()` (server and `client/src/store/auth.js`), never `=== 'USER'`.
- Every authenticated request passes `security/DbAccountSecurityRule`: the account must exist and be enabled (else 401), an ADMIN account's token must carry the `mfa` claim (else 401), and `@Secured("ADMIN")` routes need ADMIN in the DB, not just in the JWT. HTTP Basic auth is disabled (`micronaut.security.basic-auth.enabled: false`); keep it off.
- Admins are created/promoted only by the server CLI `cli/AdminCli` (`sensoterra-server admin create|promote|demote|reset-password|reset-2fa|list`, dispatched from `Application.main`). It uses plain JDBC on purpose — never start a Micronaut context there (it would connect MQTT with the server's client id). There is no HTTP bootstrap, `POST /api/admin/users` is gone and `PUT /api/admin/users/{id}` refuses `role: ADMIN`. Tests create admins through the test-only `TestAdminController` (`POST /api/test/admin`).
- Admin 2FA (TOTP, `security/AdminMfaService`, `Totp`, `MfaChallengeStore`): after password/Google/Yandex an ADMIN gets `{mfaRequired|mfaSetupRequired, mfaToken}` (opaque, in-memory, 5 min, 5 attempts) instead of a JWT; `/api/auth/mfa/setup|enroll|verify` finish it. Every JWT comes from `security/SessionTokens` (also sets `auth_time`, and `mfa: true` for admins); admin tokens and sessions last up to 30 min. `sensoterra.security.admin-mfa` (`SENSOTERRA_ADMIN_MFA`) can turn the code step off for dev and tests (test `application.yml` has it off, `AdminMfaTest` on); the `prod` environment refuses to start with it off. `AdminAuditService` records sign-in events and selected actions in `admin_audit`. Firmware operations currently have no audit events.
- `Device.deviceKey` is `@JsonIgnore`: entities are returned as JSON directly, so a secret field on an entity leaks to everyone who can read it. Admins read keys via `GET /api/devices/{chipId}/key`.
- MQTT input is untrusted: `MqttMessageProcessor` drops decoded payloads longer than 16,384 UTF-16 code units, `Zone` outside UTC-12..+14 is ignored, `STATUS` is cut to 20 chars, and in-memory per-device maps are capped (`DeviceStateStore.MAX_TRACKED_DEVICES`, zone cache, `retainedSeen`, notification throttle) — any publisher can invent device ids.
- Credentials: every place that sets a username/password goes through `security/CredentialsPolicy` (username 3–50 chars of letters/digits/`._-@+`; password ≥ 8 chars, ≤ 72 bytes for BCrypt, not the username, not a common one). The client mirrors it in `client/src/utils/credentials.js` — change both together. Test fixtures must use policy-compliant passwords (`admin-pass-123`, `pw-123456`).
- `PARAM_*` and `Sleep_Send` commands use `;`-separated positional fields. `ParamCommandService.requireSafeName` rejects user-entered names containing `;` or control characters. Clean device-sourced names before echoing them back.
- Per-user data only: WebSocket sessions re-read the admin flag with the device list; there is no global "last device status" any more (`/api/status` is the server's MQTT link). Both nginx configs skip access-logging `/invite/`, `/api/invites/`, `/oauth/yandex` and `/api/firmware/download/` (secrets in the URL). Host nginx rate-limits `/api/auth/login` and `/api/auth/mfa/`; fail2ban `sensoterra-auth` watches both.
- Alarms (`service/AlarmService`, V6–V12, V19) have one open episode per chip and type (`ended_at IS NULL`). For a slot sensor, `device_id` is the block used for access checks. The header bell opens `/alarms`. Read and seen state are per account (`alarm_read`, `alarm_seen`). Deleting a finished alarm requires control.
  - The 60 s check evaluates `GAP` after MQTT has been connected for two minutes. It raises the alarm after 2 × send interval + 10 min, but duration starts at the last reading. Live sensor data closes the gap. Block `STATUS` drives `OFFLINE`. Both appear on the alarms page without toasts.
  - `LEVEL` mirrors `immersionWarning()` in `client/src/utils/moisture.js`. `THRESHOLD_V0` uses calibrated moisture percent. `THRESHOLD_V1`–`THRESHOLD_V3` use temperature, humidity and light respectively. Re-evaluate the last stored reading when a threshold changes.
  - `BATTERY` opens at or below the warning voltage. Save `battery_runtime_seconds` at episode start if the start of the sensor run is known. Changing the effective warning voltage clears the open alarm. The voltage drop under load does not trigger an alarm.
- List endpoints filter and page in the database (`/api/commands`: limit ≤ 200); unbounded scans are capped (`/telemetry/sensor/start`: 40 pages). Admin-only soil moisture ADC charts and CSV export live in `SensorStats.vue`. `TelemetryController.exportMoisture` rejects more than 100,000 raw rows per request.
- MQTT client ID must be unique per running server (`SENSOTERRA_MQTT_CLIENT_ID`), otherwise the broker keeps kicking both. The server sets no MQTT Last Will and publishes no presence topic (server health is `/health`); never put a Last Will on a device topic — the broker would publish `offline` on behalf of the device. `MqttClientService` still clears the retained leftover of the removed `sensoterra/server/status` topic on connect.
- Timescale image is pinned (`2.30.2-pg16`); never downgrade it — the extension version in the existing volume must be loadable.
- In compose, `client/nginx.conf` serves the SPA and proxies `/api` + `/ws` to `server:8080`, forwarding `Host` so Micronaut's CORS check passes.

## MQTT telemetry and firmware updates

- `MqttMessageProcessor` reads block versions from `SENSORS`, registered sensor versions from `EVENT_S<n>`, and standalone sensor versions from `VALUES` (`ver_main` and `ver_sub`, V17–V18). In `VALUES`, prefer `TYPE` over `Type` and `V0`–`V3` over the legacy fields `Moisture`/`ADC`, `Temperature`, `Humidity` and `Light`. Slot messages use `Type`.
- `FirmwareReleaseService` and `AdminFirmwareController` manage admin-only uploads (1 byte to 1 MiB), visibility, withdrawal and deletion (V20–V22). The version code is `X * 10000 + Y * 100 + Z` (unsigned 32-bit), unique per target and sensor type. A withdrawn release cannot be republished. `canDelete` is true for withdrawn releases and for private drafts with `dispatch_prepared = false`. V22 backfills this flag from pending downloads only. Even with `canDelete = true`, deletion returns HTTP 409 while any `firmware_download` row references the release.
- `FirmwareUpdateService` requires view access to check and control to queue. Only admins see private releases. Match the [target and sensor type](README.md#device-firmware-updates) against eligible installed versions. Bulk delivery additionally requires ownership and control of each peer of the same device type.
- Keep `FirmwareUpdateService.MIN_OTA_VERSION` and `supportsFirmwareUpdates()` in `client/src/utils/firmware.js` aligned at 30000 (3.0.0). Require installed `ver_main` ≥ 30000 for each block and sensor. An ineligible block excludes all its slots. Secondary ESP and STM targets additionally require their own `ver_sub` ≥ 30000. Apply the same rules to checks, dispatch and bulk peers. Upload validation accepts the full unsigned version range.
- Dispatch requires a device-reachable HTTPS origin in `SENSOTERRA_FIRMWARE_BASE_URL` and an MQTT connection. `FirmwareDispatchStore` prepares one pending package per device before publication. Retrying the same release IDs reuses the tokens. A different set conflicts. Withdrawal leaves issued links valid.
- Publish retained JSON on `<chipId>/FIRMWARE`. Keep payloads and tokenized anonymous download URLs out of logs. Only a live empty message on the exact topic triggers `complete` and revokes the links. See `FirmwareReleaseTest` and the [delivery procedure](docs/INSTALL-prod.md#device-firmware-updates).

## Server tests

- Self-contained: H2 in PostgreSQL mode, Flyway disabled, `hbm2ddl=create` (see `server/src/test/resources/application.yml`). No Docker, MQTT broker, or network needed.
- **Tests never run Flyway migrations** — a broken migration passes `./gradlew test`. Verify migration SQL against the real docker DB when touching `db/migration/`.
- `GoogleOAuthTest` and `PasswordChangeTest` start `FakeGoogle` on fixed port **18443**, `YandexOAuthTest` starts `FakeYandex` on **18444** — ports must be free; don't run two test JVMs at once.

## Schema changes

- Production uses `hbm2ddl: none` — entity edits alone do nothing. The current fresh-install baseline is `server/src/main/resources/db/migration/V1__init.sql`; add a new `V<N>__*.sql` after the highest version for each later schema change, and never edit an already-applied migration. The former V1–V30 history is not compatible with this consolidated baseline.

## Gotchas

- Vite dev proxies `/api` and `/ws` → `:8080` (`client/vite.config.js`); the client opens its WebSocket at same-origin `/ws/status`.
- WebSocket auth: browser can't send headers on WS, so the JWT goes as `?token=` query param; validated in `ws/DeviceStatusWebSocket.java`.
- Micronaut's built-in `/login` is disabled; login only via `POST /api/auth/login`.
- Sliding session: JWT lives up to 7 days (`SessionTokens.TOKEN_TTL_SECONDS`, admins 30 min) and carries `auth_time` (login time). While the user is active (API calls, visible tab) the client calls `POST /api/auth/refresh` once less than half of the token's lifetime is left (`refreshTokenIfNeeded` in `client/src/api/auth.js`); the server refuses after 30 days from login (`MAX_SESSION_SECONDS`, admins 30 min). An expired or rejected token (API 401 outside the login forms, WebSocket close 1008, refused refresh, expired `exp` in the router guard) ends the session: `sessionExpired()` → logout → `/login?expired=1` with "Сессия истекла, войдите снова". Issue tokens only through `SessionTokens`.
- Google OAuth is off by default: requires `GOOGLE_OAUTH_ENABLED=true` + `GOOGLE_CLIENT_ID` (button hidden otherwise, exposed through `/api/auth/status`).
- Yandex ID is off by default: `YANDEX_OAUTH_ENABLED=true` + `YANDEX_CLIENT_ID` + `YANDEX_CLIENT_SECRET`. Code flow with redirect: the SPA keeps state/PKCE/context in sessionStorage (`utils/yandexOAuth.js`), Yandex returns to the `/oauth/yandex` route, the server exchanges the code (`YandexOAuthClient`). External accounts of both providers are created in `ExternalAccountService`, outside the provider round trip.
- Placeholder defaults containing `:` (URLs, JDBC) must be backtick-quoted: ``${VAR:`https://...`}`` — otherwise Micronaut treats the part before `:` as another placeholder and silently drops it (this broke Google JWKS with a 503). Same for `@Value` defaults.
- Compose supplies `SENSOTERRA_MQTT_BROKER` and `SENSOTERRA_MQTT_CLIENT_ID` with defaults. It passes empty `SENSOTERRA_MQTT_USERNAME` and `SENSOTERRA_MQTT_PASSWORD` if omitted. Set both for authenticated brokers. Host runs must supply both placeholders in `application.yml`. Compose requires a nonempty `JWT_SECRET`.
- The service worker is hand-rolled (`client/public/sw.js` + `registerSW.js` loaded from `index.html`).
- CORS (allowed origins incl. private-LAN regex) lives in `server/src/main/resources/application.yml` — keep `http://localhost:3000` allowed.
- Write code/config comments in English (older code still has Russian comments; don't mass-translate them unless asked).
