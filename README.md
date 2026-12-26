<div align="center">

<img src="web/public/icons/192.png" alt="Reprise app icon: a barbell on an orange square" width="96" height="96">

# Reprise

**An offline-first workout log for the gym floor: a web app (PWA), a native Android app, a REST
API, and an MCP server so AI assistants can work with your training data.**

[![CI](https://github.com/ysntrkc/reprise/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ysntrkc/reprise/actions/workflows/ci.yml)
[![Android release](https://img.shields.io/github/v/release/ysntrkc/reprise?style=flat-square&label=Android&filter=android-v*)](https://github.com/ysntrkc/reprise/releases/latest)
[![Licence: AGPL-3.0-or-later](https://img.shields.io/badge/licence-AGPL--3.0--or--later-blue?style=flat-square)](LICENSE)

[Website](https://reprise.fyi) ·
[Web app](https://app.reprise.fyi) ·
[Android APK](https://github.com/ysntrkc/reprise/releases/latest) ·
[Self-host](#self-hosting) · [Docs](docs/README.md)

</div>

Log sets, reps, weight and cardio with no signal; everything syncs when the connection comes back,
and when two devices changed the same thing, you choose which copy to keep. **Hosted accounts at
[app.reprise.fyi](https://app.reprise.fyi) are invite-only**; anyone can run their own instance.

## Latest Android release: 0.7.3

- **Updates show up on time.** The app looks for a new version whenever you come back to it, still
  at most once a day.
- **Check for updates yourself.** Tap the version line at the bottom of Settings.

New in 0.7.2:

- **Bottom sheets stay still.** A sheet almost as tall as the screen, such as a long routine's
  preview, no longer keeps bouncing after you swipe it up.

New in 0.7.1:

- **One icon everywhere.** The launcher shows the barbell on orange that the web app and the website
  use, with a themed icon.

New in 0.7.0:

- **Recovery map.** Train shows which muscles have recovered and what to train today; Stats ▸
  Recovery colours a front and back body map by state, worked out offline on the phone.
- **Import any CSV.** A file the importer does not recognise opens a column-map step, on Android
  and in the web app.
- **Background limits on Xiaomi phones.** When sync or a reminder runs late, Train offers to open
  the autostart and battery settings.

Earlier versions: [CHANGELOG.md](CHANGELOG.md). Every release is a signed APK on the
[Releases](https://github.com/ysntrkc/reprise/releases) page.

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/pwa-session.png" width="260" alt="The web app on a phone during a workout: the current exercise with its logged sets and the next set to log"></td>
    <td align="center"><img src="docs/screenshots/android-session.png" width="260" alt="The Android app during a workout: the current exercise, the plates to load and its sets"></td>
    <td align="center"><img src="docs/screenshots/android-stats.png" width="260" alt="The Android Stats tab: an exercise's estimated one-rep max over fourteen sessions"></td>
  </tr>
  <tr>
    <td align="center">Web app (PWA) · session</td>
    <td align="center">Android · session</td>
    <td align="center">Android · stats</td>
  </tr>
</table>

## Features

**Offline logging and sync**
- Sessions, sets, reps, weight, RIR/RPE, duration, distance and notes, written to the device first.
- A rest timer; on Android it runs on the lock screen with an exact alarm.
- An outbox that syncs on reconnect, and a conflict sheet ("Keep mine" / "Keep theirs") instead of
  silent overwrites. History, routine editing and the symptom diary work offline too.

**Routines and exercises**
- Reusable routines with per-set targets, supersets, rest and starting weights; start a session
  from a routine, or save a session as one.
- A local mirror of an exercise catalogue (free-exercise-db and a curated wger selection), plus
  your own custom exercises.
- Places and their racks, so suggested weights are ones you can actually load; kg or lb.
- Share a routine by email or link: the copy carries its structure, never your weights or history.

**Progress, body and health**
- History-derived progression suggestions with the reason shown, personal records, per-exercise
  progression charts and weekly muscle balance.
- A muscle recovery map with what to train today, estimated offline from your sessions.
- Body measurements with a trend.
- A private symptom diary; its free text is encrypted on the server.
- CSV, JSON and PDF export; import from Reprise, Strong, Hevy or any CSV through a column map, with
  a preview before anything is written; a full data archive and account deletion.

**AI assistants (MCP)**
- An MCP server over the same REST API, with scoped access: read tools, write tools that preview
  before they write, and symptom data only through a separate, off-by-default scope.

Server-backed screens (stats, measurements, exports, sharing, custom-exercise edits, assistants)
need a connection.

## Tech stack

**Backend** &nbsp;
![Java](https://img.shields.io/badge/-Java-007396?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/-Spring%20Boot-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/-PostgreSQL-4169E1?style=flat-square&logo=postgresql&logoColor=white)
![Flyway](https://img.shields.io/badge/-Flyway-CC0200?style=flat-square&logo=flyway&logoColor=white)

**Web** &nbsp;
![React](https://img.shields.io/badge/-React-61DAFB?style=flat-square&logo=react&logoColor=black)
![TypeScript](https://img.shields.io/badge/-TypeScript-3178C6?style=flat-square&logo=typescript&logoColor=white)
![Vite](https://img.shields.io/badge/-Vite-646CFF?style=flat-square&logo=vite&logoColor=white)
![Tailwind CSS](https://img.shields.io/badge/-Tailwind%20CSS-06B6D4?style=flat-square&logo=tailwindcss&logoColor=white)
![PWA](https://img.shields.io/badge/-PWA%20%C2%B7%20Workbox-5A0FC8?style=flat-square&logo=pwa&logoColor=white)

**Android** &nbsp;
![Kotlin](https://img.shields.io/badge/-Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/-Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)
![Android](https://img.shields.io/badge/-Android-3DDC84?style=flat-square&logo=android&logoColor=black)

**Infrastructure** &nbsp;
![Docker](https://img.shields.io/badge/-Docker-2496ED?style=flat-square&logo=docker&logoColor=white)
![Caddy](https://img.shields.io/badge/-Caddy-1F88C0?style=flat-square&logo=caddy&logoColor=white)
![GitHub Actions](https://img.shields.io/badge/-GitHub%20Actions-2088FF?style=flat-square&logo=githubactions&logoColor=white)

**AI** &nbsp;
![MCP](https://img.shields.io/badge/-Model%20Context%20Protocol-000000?style=flat-square&logo=modelcontextprotocol&logoColor=white)

Java 25 and Spring Boot 4.1, PostgreSQL 18, React 19, Kotlin with Compose and Material 3, Room and
WorkManager on Android, Dexie (IndexedDB) in the PWA. Exact versions live in the build files and in
[CLAUDE.md](CLAUDE.md#tech-stack).

```mermaid
flowchart LR
    PWA["PWA: Dexie mirror + outbox"] <-->|"HTTPS /api"| Caddy["Caddy"]
    Android["Android app: Room mirror + outbox"] <-->|"HTTPS /api"| Caddy
    Caddy <-->|"REST"| API["Spring Boot API"]
    API <--> Postgres["PostgreSQL 18"]
    Assistants["AI assistants"] -->|"HTTPS /mcp"| Caddy
    Caddy <-->|"Streamable HTTP"| MCP["MCP server"]
    MCP <-->|"scoped REST"| API
```

## Install the Android app

1. Download `reprise-<version>.apk` from the
   [latest release](https://github.com/ysntrkc/reprise/releases/latest). Android 12 or newer.
2. Open it and allow your browser or file manager to install apps when Android asks.
3. Sign in, or create an account with an invite code.

The app checks for a newer release when you open it, at most once a day, or at once when you tap the
version line at the bottom of Settings. It installs the release only when you tap, after
checking the APK against the SHA-256 in the release notes. **The official APK talks to
`app.reprise.fyi`**: the server address is compiled into the release build, so using the app with
your own instance means building it yourself (`mobile/android/`, see the
[Toolchain guide](docs/reprise-toolchain.md)).

## Self-hosting

**Run it locally** (JDK 25, Node 24, Docker with Compose v2):

```bash
cp .env.example .env
docker compose up -d                                    # postgres + mailpit
./mvnw -pl api spring-boot:run -Dspring-boot.run.profiles=dev
```

```bash
cd web && npm ci && npm run dev                         # http://localhost:5173
```

The API refuses to start without an explicit Spring profile. Registration is invite-only, so the
first account is created with the bootstrap code: `.env.example` sets
`BOOTSTRAP_INVITE_CODE=dev-bootstrap`, accepted only while the `users` table is empty, and that
account is the administrator who invites everyone else. Password-reset mail lands in Mailpit at
`http://localhost:8025`. More: [Environment — Local development
stack](docs/reprise-environment-config.md#local-development-stack).

**Run it in production** on one small Linux VM with Docker:

1. Prepare the host once with `deploy/bootstrap.sh` (swap, daily security updates, firewall,
   Docker), and point your domain's DNS record straight at it: Caddy gets the TLS certificate over
   ports 80 and 443.
2. Build the images. A fork's CI publishes `api`, `web` and `mcp` to `ghcr.io/<owner>/<repo>/…`
   on every push to `main`; point the three `image:` lines in `deploy/compose.prod.yml` at them.
3. Copy `deploy/compose.prod.yml` to `/opt/reprise/` and fill in `deploy/.env.prod.example` as
   `/opt/reprise/.env.prod` (mode `0600`): your domain, database password, JWT secret,
   field-encryption key, bootstrap code and SMTP relay. **Keep a copy of `FIELD_ENCRYPTION_KEY`
   outside the server** — without it, symptom text cannot be decrypted.
4. Start it in `/opt/reprise` with `docker compose -f compose.prod.yml --env-file .env.prod up -d`,
   then check it from a checkout with `deploy/smoke.sh <your-domain>`.

The repository's own `deploy` and `backup` workflows automate steps 3–4 from GitHub Actions,
take a verified, encrypted database backup before every deploy and every night, and need the
secrets listed in [CI/CD — Secret Management](docs/reprise-cicd.md#secret-management). Every
variable: [Environment — Production Variables](docs/reprise-environment-config.md#production-variables).

## Connect an AI assistant (MCP)

- **Hosted:** add `https://app.reprise.fyi/mcp` as a remote MCP server in your assistant and sign
  in; you approve which scopes it gets, and you can revoke it in Settings → Assistants.
- **Local (stdio):** build `mcp/` and run it with a personal API token:
  [MCP Server — Local setup](docs/reprise-mcp-server.md#local-setup--stdio).
- **Self-hosted:** your instance serves the same endpoint at `https://<your-domain>/mcp`.

Write tools preview first and are never retried. Symptom data is reachable only with a personal API
token that was given a symptom scope on purpose; an assistant signed in over OAuth never gets it.
Full reference: [MCP Server](docs/reprise-mcp-server.md).

## Documentation

The [docs index](docs/README.md) groups everything by task. Direct links:
**self-hosting** — [Environment](docs/reprise-environment-config.md),
[CI/CD](docs/reprise-cicd.md); **integrating** — [API Endpoints](docs/reprise-api-endpoints.md),
[OpenAPI](docs/openapi.json), [MCP Server](docs/reprise-mcp-server.md); **contributing** —
[CLAUDE.md](CLAUDE.md) (conventions, commands and test gates; read it before changing code),
[Specification](docs/reprise-specification.md), [Testing](docs/reprise-testing-strategy.md).

## Licence and third-party data

Reprise's own code is licensed under the [GNU Affero General Public License v3.0 or
later](LICENSE). If you run a modified Reprise as a service for other people, the AGPL asks you to
offer them its source. Releases up to and including `android-v0.6.0` were published under the
Apache License 2.0 and stay available under it. The exercise catalogue is not Reprise's: the
server imports it at runtime from [free-exercise-db](https://github.com/yuhonas/free-exercise-db)
(dataset released under the Unlicense) and from [wger](https://wger.de) (each entry under its own
Creative Commons licence, with its author credited in the app). **The origin and rights status of
the free-exercise-db pictures are unknown**, as their maintainer states; whoever hosts an instance
decides whether to mirror them. Fonts, libraries and the rest: [THIRD-PARTY.md](THIRD-PARTY.md).

## Security

Please report vulnerabilities privately, as described in [SECURITY.md](SECURITY.md), not in a
public issue, and never include real tokens or anyone's training or health data.

## Disclaimer

Reprise is not a medical device. It does not diagnose, treat, or prescribe exercise; it records what
you enter and shows what was recorded.
