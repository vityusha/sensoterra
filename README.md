# Sensoterra

Sensoterra is an IoT platform for managing devices, sensors, telemetry, calibration, relays, alarms, firmware updates, and user access. The two applications build independently.

- `server/` — Java 21, Micronaut 4, Gradle 8.14.5, PostgreSQL/TimescaleDB.
- `client/` — Vue 3, Vite 6, JavaScript.

## Requirements

- Java 21
- Node.js and npm
- Docker Compose (for the PostgreSQL/TimescaleDB database)

## Configure

Copy `.env.example` to `.env`, replace the placeholder JWT secret with a fresh random value, and provide the MQTT credentials for your broker:

```text
POSTGRES_DB=sensoterra
POSTGRES_USER=sensoterra
POSTGRES_PASSWORD=choose-a-local-database-password
POSTGRES_PORT=5432
DB_URL=jdbc:postgresql://localhost:5432/sensoterra
DB_USER=sensoterra
DB_PASSWORD=choose-a-local-database-password
JWT_SECRET=replace-with-a-random-base64-secret
SENSOTERRA_MQTT_USERNAME=
SENSOTERRA_MQTT_PASSWORD=
```

Docker Compose reads the root `.env` and passes settings to the containers. For a host-side Gradle run, export the variables from the repository root in the terminal where you will start the server.

PowerShell:

```powershell
Get-Content .env | Where-Object { $_ -match '^[A-Za-z_][A-Za-z0-9_]*=' } | ForEach-Object {
  $name, $value = $_ -split '=', 2
  Set-Item "Env:$name" $value
}
```

Bash:

```bash
set -a
. ./.env
set +a
```

Generate a JWT secret with `openssl rand -base64 32`. Keep `.env` private; it is excluded by `.gitignore`.

## Run with Docker Compose

`docker-compose.yml` runs the whole stack: TimescaleDB, the server, and the client (built and served by nginx, which also proxies `/api` and `/ws` to the server). With `.env` in place, from the repository root:

```bash
docker compose up -d --build
```

Create the first admin once the server is up (see [Admin accounts](#admin-accounts)):

```bash
docker compose exec server /app/bin/sensoterra-server admin create admin
```

The app is available at `http://localhost:3000` (change with `APP_PORT`). The compose file sets the server's database connection itself, so `DB_URL`/`DB_USER`/`DB_PASSWORD` in `.env` are only used when running the server on the host. The database port (`POSTGRES_PORT`) stays published for local development. Follow logs with `docker compose logs -f server`. `http://localhost:3000/health` reports the service status (`UP`, `DEGRADED` without MQTT, `DOWN` without the database); the Vite dev server proxies it too.

### Production

The production VPS runs prebuilt images from GHCR with the `docker-compose.prod.yml` overlay behind nginx on the host; every push to `main` is deployed by `.github/workflows/deploy.yml`, and the database is backed up daily off the VPS. Setup, deployment, backups and operations are described in [docs/INSTALL-prod.md](docs/INSTALL-prod.md).

## Run locally

Start only the database from the repository root:

```bash
docker compose up -d timescaledb
```

Start the server in a second terminal (the server runs Flyway migrations at startup):

```bash
cd server
./gradlew run          # macOS/Linux
gradlew.bat run        # Windows
```

Start the client in another terminal:

```bash
cd client
npm ci
npm run dev
```

The client is available at `http://localhost:3000`; the server listens on port `8080`. Vite proxies `/api` and the `/ws` WebSocket to the server.

Create an admin with the server's CLI (same environment variables as the server; under Gradle the password is read from stdin, twice):

```bash
cd server
./gradlew run --args="admin create admin"
```

## Admin accounts

There is no sign-up or web form for admins: they are managed only with the server CLI, which talks to the database directly (having a shell next to the server is the authority). Regular users register themselves.

```text
sensoterra-server admin create <username>          create an ADMIN (asks for the password)
sensoterra-server admin promote <username>         make an existing account ADMIN
sensoterra-server admin demote <username>          make an ADMIN a regular USER
sensoterra-server admin reset-password <username>  set a new password
sensoterra-server admin reset-2fa <username>       forget the authenticator; set up again on next sign-in
sensoterra-server admin list                       list admins and their 2FA state
```

Run it as `docker compose exec server /app/bin/sensoterra-server admin ...` or `./gradlew run --args="admin ..."`. The database schema must exist (start the server once so Flyway runs).

Every admin signs in with a second factor (TOTP). On the first sign-in the login page shows a QR code for an authenticator app (Google Authenticator, Yandex Key, Aegis, 1Password, ...) and then ten one-time recovery codes. Google/Yandex sign-in of an admin asks for the code too. The users page shows sign-in events and selected administrative actions. The journal excludes firmware operations.

Admin tokens and sessions expire within 30 minutes of sign-in, even while active. Regular users receive a token valid for up to 7 days. The client refreshes it during activity, up to 30 days from sign-in.

For local development the second factor can be switched off with `SENSOTERRA_ADMIN_MFA=false`; the `prod` profile ignores it and refuses to start if 2FA is disabled any other way.

## Build

```bash
cd server && ./gradlew build
cd client && npm ci && npm run build
```

On Windows, use `gradlew.bat build` in `server`. The client production bundle is written to `client/dist/`.

## Tests

Server tests use H2 in PostgreSQL mode and do not need Docker or a live MQTT broker:

```bash
cd server
./gradlew test
```

`GoogleOAuthTest` and `PasswordChangeTest` use fixed port 18443 (fake Google), `YandexOAuthTest` uses 18444 (fake Yandex); do not run two test JVMs concurrently. Tests disable Flyway, so migration SQL still needs verification against a real PostgreSQL database when migrations change.

## Database migrations

Flyway applies [the versioned migrations](server/src/main/resources/db/migration/) in order on startup. Fresh databases start with the consolidated `V1__init.sql` baseline. Databases with the former V1–V30 history must be recreated or manually rebased before starting this version. Add schema changes in a new migration after the highest existing version. Never edit a migration that has already run.

| Versions | Changes after the baseline |
|---|---|
| V2 | TimescaleDB retention, compression and continuous aggregates |
| V3–V5 | Device ownership, admin MFA and audit log, owner consent for admin access |
| V6–V12 | Alarm history and read state, sensor batteries, V0–V3 thresholds, alarm modes and threshold sides |
| V13–V16 | Preserve command history on sensor deletion, update the Li-ion warning threshold, store device locations and deduplicate numbered relay events |
| V17–V19 | Block and sensor firmware information, battery runtime at the start of a low-battery alarm |
| V20–V22 | Firmware releases and binaries, pending packages and download tokens, withdrawal and deletion rules |

`V2__retention.sql` adds TimescaleDB data lifecycle policies:

| Data | Compressed after | Deleted after |
|---|---|---|
| `sensor_telemetry`, `block_telemetry`, `relay_event` | 7 days | 1 year |
| `automation_event` | 30 days | 1 year |
| `device_status_log` | 7 days | 90 days (the last status is kept in `device.last_status`) |
| `command_log` | — | 1 year (daily background job) |
| `sensor_telemetry_hourly` (continuous aggregate) | 7 days | 3 years |
| `sensor_telemetry_daily` (continuous aggregate) | — | kept |

Retention drops whole 7-day chunks, so the oldest raw data is up to a week older than the limit. To change a limit, add a migration that calls `remove_retention_policy` / `add_retention_policy`; keep each aggregate's refresh window shorter than the raw retention. `V2` runs outside a transaction (`V2__retention.sql.conf`) because continuous aggregates cannot be created inside one; it is idempotent, so after a failure run `flyway repair` and start the server again.

## Configuration

Database settings use `DB_URL`, `DB_USER`, and `DB_PASSWORD`. `SENSOTERRA_ADMIN_MFA=false` disables the admin second factor for local development (see [Admin accounts](#admin-accounts)); never in production. MQTT settings can be overridden with `SENSOTERRA_MQTT_BROKER`, `SENSOTERRA_MQTT_CLIENT_ID`, `SENSOTERRA_MQTT_USERNAME`, and `SENSOTERRA_MQTT_PASSWORD`. Each running server needs its own `SENSOTERRA_MQTT_CLIENT_ID`; two clients with the same ID keep disconnecting each other on the broker.

Google sign-in is disabled by default. Enable it with `GOOGLE_OAUTH_ENABLED=true` and set `GOOGLE_CLIENT_ID`.

Yandex ID sign-in is disabled by default too. Create an app at [oauth.yandex.ru](https://oauth.yandex.ru/) (platform "Web services"), grant it access to the login and the email address, and add `<site origin>/oauth/yandex` as a Redirect URI (e.g. `http://localhost:3000/oauth/yandex` for local development). Then set `YANDEX_OAUTH_ENABLED=true`, `YANDEX_CLIENT_ID` and `YANDEX_CLIENT_SECRET`. The server exchanges the code itself, so the secret stays on the server.

## Device firmware updates

Set `SENSOTERRA_FIRMWARE_BASE_URL` to an HTTPS origin reachable by the devices (for example, `https://devices.example.org`). The origin must serve `/api/firmware/download/` and contain no credentials, path, query or fragment. You can upload releases and check for updates without this setting. Sending a package requires both a valid origin and a connected MQTT broker.

1. As an admin, open **Прошивки** (`/admin/firmware`). Select the target, enter the version as `X.Y.Z` (Y and Z from 0 to 99), add release notes and upload a file of 1 to 1,048,576 bytes (1 MiB). The version must be unique for the target and sensor type.
2. A new release is visible only to admins. Enable **Доступна всем** to offer it to regular users with compatible devices. See [release and delivery procedures](docs/INSTALL-prod.md#device-firmware-updates) for retries, deletion and withdrawal.
3. Open **Проверить обновления** on the block or standalone sensor page. The menu item appears when the device reports an installed main ESP version of **3.0.0 or later**. Viewing offers requires read access. Sending a package requires control. The optional bulk action also sends matching updates to other compatible devices of the same kind that you own and can control.

| Device | `ver_main` target | `ver_sub` target | Required sensor type |
|---|---|---|---|
| Block | `ESP_MAIN` | `ESP_SUB` | Leave empty |
| Standalone sensor | `ESP_SENSORA` | `STM_SENSORA` | Exact match, 0–32767 |
| Sensor registered to a block | `ESP_SENSORB` | `STM_SENSORB` | Exact match, 0–32767 |

The **3.0.0** minimum applies to installed firmware. Uploading a newer release cannot enable OTA on an older device.

- A missing or older `ver_main` excludes the entire device. For a block, this also excludes all its registered sensors. Each registered sensor must independently report `ver_main` ≥ 3.0.0.
- The secondary component (block ESP or sensor STM) also needs its own `ver_sub` ≥ 3.0.0. An older or missing `ver_sub` leaves the main ESP eligible.

For each target and sensor type, the server offers the latest visible release that upgrades at least one eligible component without downgrading another.

## Soil moisture chart and CSV export

On the soil moisture (`V0`) statistics page, admins can view the raw ADC chart and choose **Скачать CSV**. Enter the export range in the time zone shown next to the fields. The range is independent of the chart selection.

`GET /api/telemetry/sensor/moisture.csv` accepts `deviceId`, `sensorChipId`, `since` and `to`. Both endpoints of the time range are inclusive. The semicolon-delimited UTF-8 file contains UTC timestamps, raw ADC readings, moisture percentages calculated with the current calibration or defaults, and air temperature in °C. If the range exceeds 100,000 rows, the server rejects the request. Split the export into shorter periods.

## Local Copernicus archive

To test the weather overlay, download a NetCDF point time series from [ERA5-Land in the Climate Data Store](https://cds.climate.copernicus.eu/datasets/reanalysis-era5-land-timeseries?tab=download). Use **Location selection**, select **2m temperature** and **2m dewpoint temperature**, and choose dates covered by the saved device location. CDS requires signing in and accepting the dataset licence. Recent days can be missing because the dataset is published with a delay.

Extract the NetCDF file if the download is an archive. Set `SENSOTERRA_ERA5_LAND_DIRECTORY` in the server environment to the directory containing the file and restart the server. Name each file `<latitude>_<longitude>.nc`, using the nearest 0.1° grid point and one decimal place (for example, `59.9_30.3.nc`). Devices in the same grid cell share the file. Use a single file covering the desired period for each grid point.

On a sensor's air temperature or air humidity statistics page, enable **Показать данные Copernicus**. For each hour the overlay uses the location that was effective at that time. Samples before the first saved location are excluded.

For automatic updates, sign in to CDS, accept the ERA5-Land licence and set `SENSOTERRA_CDS_API_KEY` in the server environment (or in the ignored local `.env`). Use the personal API token from [CDS API setup](https://cds.climate.copernicus.eu/how-to-api). Leave the key empty to use the archive without automatic downloads. Docker Compose stores downloads in its `era5-land` volume. For host-side Gradle, also set `SENSOTERRA_ERA5_LAND_DIRECTORY` to a writable directory outside the build output.

The downloader sends rounded 0.1° grid coordinates and date ranges to CDS, sharing one monthly file among devices in the same cell. It checks for updates hourly and after a location change. While requests are active it checks their status approximately once a minute. It requests data through six days before the current UTC date and fills up to a year of history covered by saved locations. NetCDF downloads appear on the graph after the CDS job completes.

## Repository layout

```text
.
├── .github/workflows/      # ci.yml, deploy.yml (CD to the VPS)
├── client/                 # Vue application
├── server/                 # Micronaut application and database migrations
├── deploy/                 # VPS scripts: deploy, backup, restore, systemd units, host nginx
├── docs/INSTALL-prod.md    # Production setup and operations
├── .env.example            # Safe configuration template
├── docker-compose.yml      # TimescaleDB + server + client
├── docker-compose.prod.yml # Production overlay (VPS behind host nginx)
└── README.md
```
