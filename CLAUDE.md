# Reprise

> **Reprise docs** · [README](README.md) · [Requirements](docs/reprise-requirements.md) · [Specification](docs/reprise-specification.md) · [Folder Structure](docs/reprise-folder-structure.md) · [Database Schema](docs/reprise-database-schema.md) · [API Endpoints](docs/reprise-api-endpoints.md) · [MCP Server](docs/reprise-mcp-server.md) · [Testing](docs/reprise-testing-strategy.md) · [CI/CD](docs/reprise-cicd.md) · [Environment](docs/reprise-environment-config.md) · [Toolchain](docs/reprise-toolchain.md) · [Docs index](docs/README.md)

## Overview

Reprise is an offline-first workout logging application. Users record training sessions
(exercises, sets, reps, weight, cardio), build reusable routines, browse an exercise
catalogue, track body measurements, keep a symptom diary, and analyse progression over time. The
primary surface is a mobile-first PWA used in the gym, frequently without a network connection;
the backend is a Spring Boot REST API. A separate MCP server exposes the same API to AI
assistants. A native Android app (`mobile/android/`) is a third client of the same REST contract
and offline protocol, and covers the same screens as the PWA: sign-in and password recovery, the
mirror, outbox, sync and conflicts; Today, the session, rest, History, places and racks; routines,
exercises and sharing; the Stats tab, muscle balance, muscle recovery and body measurements; the
symptom diary, reminders, API tokens, assistants, invites, export and import, your data and account
deletion. Only Android adds the Background limits row under Reminders and the HyperOS hint on
Train, both about the phone's own settings. It ships as a signed APK from GitHub Releases.

Small, invite-only user base. Correctness, data durability and offline behaviour matter far more
than throughput.

Full scope and business rules: [Requirements](docs/reprise-requirements.md).

## Assistant context

This file is the shared project brief for maintainers and AI assistants; `AGENTS.md` is a symlink
to it, so edit `CLAUDE.md`. Local, untracked assistant notes may exist in a checkout; nothing in
the repository depends on them.

## Tech Stack

**Backend**
- Java 25 (LTS), Spring Boot 4.1.x
- Spring WebMVC, Spring Data JPA, Spring Security 7, Spring Validation, Spring Cache
- Hibernate 7, PostgreSQL 18, Flyway 12 for migrations
- Jackson 3 (`tools.jackson`, **not** `com.fasterxml.jackson` — only `jackson-annotations` kept the
  old package). Jackson 2 is still on the runtime classpath for `jjwt-jackson`, which has not moved;
  both generations are BOM-managed by the Boot parent.
- MapStruct 1.6 (entity ↔ DTO), Lombok
- springdoc-openapi 3.x (OpenAPI 3.1 + Swagger UI)
- JUnit 5, Mockito, AssertJ, Testcontainers 2, MockMvc
- Maven 3.9 (multi-module reactor), Java 25

Boot 4 modularized the starters, so a dependency's absence shows up as a missing auto-configuration
rather than a compile error. What each declared starter is for, and what the upgrade cost:
[Toolchain](docs/reprise-toolchain.md).

**Frontend**
- React 19 + TypeScript 6.0.3, Vite 8, Tailwind 4, react-router 8, Vitest 4, Node 24 LTS
- Dexie 4 (IndexedDB) — local mirror + outbox queue
- How each `web/src` area reads and writes (mirrored or server-only, outbox or REST), the
  service worker, the navigation shell, the Signal look and every feature module:
  [Specification §8](docs/reprise-specification.md#8-frontend-modules). Read the part for the
  area before changing it.

**MCP server**
- TypeScript on Node 24, the v2 SDK (`@modelcontextprotocol/server`, `registerTool`) and zod 4
- Calls the REST API only, never the database. Every write tool previews first (`dryRun` defaults
  to `true`), and writes are never retried. Transport, authentication, the tool inventory and how
  each write is confirmed: [MCP Server](docs/reprise-mcp-server.md), and its
  [Implementation notes](docs/reprise-mcp-server.md#implementation-notes).

**Android app** (`mobile/android/`, a Gradle build outside the Maven reactor)
- Kotlin 2.4 (built into AGP 9.5), Gradle 9.9, JDK 21 toolchain; minSdk 31, target and compile SDK 37
- Two modules: `core` (Kotlin Multiplatform, JVM target only: sync rules, conflict routing, outbox
  merge, problem parsing and the API models generated from `docs/openapi.json`) and `app`
  (Compose + Material 3, Room mirror and outbox, OkHttp, WorkManager sync, Keystore-encrypted
  tokens in DataStore). One hand-written `AppContainer`, no Hilt. No Play Services or Firebase.
- The rules both clients port are pinned by shared cases in `contract/`, read by `web` and `core`
  tests alike. To change one, change its cases first and watch both Vitest and `:core:jvmTest`
  fail before fixing both ports; the [index](contract/README.md) maps each file to its readers.
- Muscle recovery is computed on the device from the mirror and its clock
  (`web/src/features/recovery/`, `core`'s `jvmMain` `recovery/`, `com.reprise.app.recovery`); no
  endpoint or MCP tool serves it.
- Distributed as a signed APK from GitHub Releases (`android-v*` tags), not the Play Store; the
  app checks `releases/latest` at most daily and installs through `PackageInstaller` only on the
  user's tap. Architecture and the rules shared with the PWA:
  [Specification §9](docs/reprise-specification.md#9-android-app).

**Infrastructure**
- Docker Compose on a single small VM: `api`,
  `postgres`, `caddy`, `mcp` — `caddy` terminates TLS, serves the built PWA bundle, reverse-proxies
  `/api/*` to `api` and `/mcp` to `mcp` (OAuth discovery under `/.well-known` goes to whichever owns
  it, and an `rpr_oat_` bearer on `/api/*` is refused at the edge), and serves exercise images at `/media/exercises/*` from the
  `exercise_media` named volume (mounted read-write in `api` at `/app/data/media` and read-only in `caddy` at
  `/srv/media`). `deploy/bootstrap.sh` prepares the host once (swap, the daily security-update
  timer, trimmed daemons, iptables, Docker); every subsequent deploy runs from GitHub Actions, not
  by hand on the box, and takes a verified database backup before it restarts anything.
- GitHub Actions for CI/CD — see [CI/CD](docs/reprise-cicd.md)

## Architecture

Layered, package-by-feature inside a single Maven multi-module reactor build. Full diagram and layer
responsibilities: [Specification §1](docs/reprise-specification.md#1-system-architecture).

```
HTTP / MCP
    │
Controller  ── validates DTOs, no business logic, returns ResponseEntity
    │
Service     ── business rules, transactions, publishes domain events
    │
Repository  ── Spring Data JPA, JPQL/Specification only
    │
PostgreSQL
```

Cross-cutting: `mapper` (MapStruct), `exception` (global handler), `security` (JWT filter,
API-token filter), `event` (application events + listeners), `sync` (change feed).

```
com.reprise
├── common/            # shared: entity/{BaseEntity, SyncableEntity, ClientStamped},
│                      #   repository/ClientStampedRepository, CursorPage, CursorRequest,
│                      #   CursorCodec, UuidV7, HexDigest, web/{TraceIdFilter,
│                      #   QueryParameterValidation}
├── config/            # SecurityConfig, JpaConfig (also supplies the Clock), OpenApiConfig,
│                      #   AsyncConfig, SchedulingConfig, WebConfig, ProfileGuard (refuses to
│                      #   start without an explicit profile), CacheConfig (Caffeine; it is given
│                      #   its cache names up front, so a cache nobody declared fails loudly)
├── security/          # JwtService, JwtAuthenticationFilter, ApiTokenAuthenticationFilter,
│                      #   TokenRouteScopes, CurrentUser, AuthRateLimiter, FixedWindowCounter,
│                      #   JwtProperties, AuthProperties
├── user/              # entity, repository, service, controller, dto, mapper
├── auth/              # register, login, refresh rotation, logout, password recovery,
│                      #   invitations (Invite, InviteService, InviteController) and the
│                      #   bootstrap that admits the first administrator
├── exercise/          # catalogue (global) + user-owned custom exercises, trigram search
│   └── catalog/       #   the free-exercise-db and wger feeds: source interface, HTTP clients,
│                      #   committed selection, weekly import job, properties, startup seed,
│                      #   and exercise image mirror
├── place/             # user-owned, renameable places where training happens (V16 replaced the closed
│                      #   `place` enum on routines/sessions with this); its own Settings screen
├── routine/           # routines, routine exercises, duplication, drafting a routine from a
│                      #   session; publishes RoutineTemplate; sharing: RoutineShareService,
│                      #   RoutineShareAcceptor, SharedRoutineReader, RoutineShareController
├── session/           # workout sessions, session exercises, sets, last values, drafting a
│                      #   session from a routine; publishes SessionReader
├── measurement/       # server-backed body-measurement CRUD, field series and export rows
├── symptom/           # symptom diary (field-level encrypted)
├── analytics/         # progression metrics, personal records (derived on read) and training
│                      #   summary (volume and consistency are folded into the summary)
├── export/            # CSV / JSON / PDF generation and full data archive
├── importer/          # session import: preview (writes nothing), then confirm; profile and dialect
│                      #   detection (Reprise, Strong, Hevy, fitness sheet, generic CSV + columnMap)
├── sync/              # change feed, push endpoint, conflict resolution
├── account/           # deletion request/cancel, purge service/job and AccountPurger port
├── apitoken/          # personal API tokens: management, digest-only storage; published ports
│                      #   ApiTokenAuthenticator/ApiTokenRevoker
├── oauth/             # authorization server for remote MCP: authorize, token, consent, grants
├── notification/      # outbound mail (EmailSender), Web Push subscriptions, VAPID and
│                      #   RFC 8291 encryption, reminders and ReminderJob
└── RepriseApplication.java
```

Each feature package contains `controller`, `service` (+ `impl` when an interface exists),
`repository`, `entity`, `dto/request`, `dto/response`, `mapper`. Do not create a package until the
feature needs it. Complete tree with per-package justification:
[Folder Structure](docs/reprise-folder-structure.md).

## Design Patterns in Use

Only patterns with a real driver in this project. Full map with rationale:
[Specification §1.4](docs/reprise-specification.md#14-design-pattern-map).

- **Repository** — all data access via Spring Data JPA interfaces. Custom queries as `@Query` or
  Specifications; never raw JDBC in services.
- **Strategy** — `ProgressionMetric` has several interchangeable implementations
  (`TopSetWeightMetric`, `EstimatedOneRepMaxMetric`, `TotalVolumeMetric`, `DurationMetric`,
  `DistanceMetric`). `TotalVolumeMetric` and both clients' session totals apply BR-14 per set: a
  zero or negative load (bodyweight, assistance) adds zero, and the set still counts as a working
  set — never clamp the sum, never drop the set.
  Export uses a generic `CsvEncoder`, resource-specific JSON renderers and exhaustive
  `ExportFormat` switches instead: CSV shares its flat shape, while session JSON is hierarchical
  and measurement JSON is flat.
- **Factory** — `ProgressionMetricFactory` resolves the right metric strategy from an enum. Spring
  injects `List<ProgressionMetric>`; the factory indexes by type.
- **Builder** — `SessionSearchCriteria`, eight optional fields wide; the builder keeps call sites
  readable where a positional constructor of that width would not. `WorkoutSessionResponse` is a
  hand-written record; MapStruct generates its construction, so it carries no hand-written
  builder — a builder with no caller would be dead surface.
- **Domain events (Observer)** — `DeletionNotice` sends account-deletion email after commit through
  `@TransactionalEventListener(AFTER_COMMIT)`; `AccountPurgeJob` performs the scheduled purge at
  03:30 UTC through `app.account.purge-cron`. `SessionCompletedEvent` is not implemented: both
  reasons once planned for it — personal-record recalculation and analytics cache eviction — no
  longer apply. Personal records are derived on read from `SessionReader`, and `analytics` has
  no cache to evict.

Explicitly **not** used: Decorator, Chain of Responsibility, Singleton (Spring beans), Visitor.
**Template Method** was designed for export — one class fixing `authorise → fetch → transform →
write` for every format, subclasses supplying only the last two steps — and deliberately excluded:
there would be exactly one implementation of that pipeline, which is the same dead-surface reasoning
`WorkoutSessionResponse`'s missing builder above already carries, and no other pipeline in this
codebase repeats across more than one concrete implementation.
`CsvEncoder` is ordinary composition, not that lifecycle: it has no subclasses and its callers
orchestrate their own reads and rendering. Do not add any of them.

## SOLID in Practice

Worked examples with code: [Specification §2](docs/reprise-specification.md#2-solid-in-practice).

- **S** — one service per aggregate root (`WorkoutSessionService` owns sessions, exercises and
  sets; `ExerciseCatalogService` owns catalogue lookups). Analytics never writes.
- **O** — new progression metrics arrive as new strategy classes; export formats are handled by
  explicit exhaustive switches at each resource boundary.
- **L** — every `ProgressionMetric` returns the same series shape for any exercise, including
  empty series; no implementation throws where another returns.
- **I** — `SessionReader` and `SessionWriter` are separate interfaces, declared ahead of any second
  implementation so a read-only caller has only `SessionReader` to depend on and mock;
  `WorkoutSessionService` is the only implementation of either today, but `com.reprise.routine`'s
  `RoutineService` was already such a caller, and `com.reprise.analytics`'s `ProgressionService` and
  `PersonalRecordService` (through `SessionReader#eligibleSets`) have now joined it;
  the sync feed remains a future caller of the same kind.
- **D** — services depend on repository interfaces and strategy interfaces, never on
  implementations. The MCP server depends on the public REST contract, not on internals.

## Coding Conventions

- Packages lowercase, no underscores. Classes `PascalCase`, methods/fields `camelCase`, constants
  `UPPER_SNAKE`.
- Suffixes: `*Controller`, `*Service`, `*ServiceImpl`, `*Repository`, `*Request`, `*Response`,
  `*Mapper`, `*Exception`, `*Config`.
- Constructor injection only. No `@Autowired` on fields. Use Lombok `@RequiredArgsConstructor`.
- DTOs are Java `record`s. Entities are classes with `@Entity`.
- **Never expose entities from controllers.** Map to DTOs in the service layer.
- Checkstyle fails a Java file over 300 lines (comments and blank lines count), a method over 30
  non-blank lines and cyclomatic complexity above 10. Split by responsibility; never delete
  rationale comments to get under the file limit.
- No `null` returns from services — use `Optional` or throw a domain exception.
- All timestamps are `Instant` in UTC. Dates without time are `LocalDate`. Never `java.util.Date`.
- Inject `Clock`; never call `Instant.now()` directly, so tests can freeze time.
- Package-private by default; widen only when needed.
- `web/` has no Prettier setup: never run Prettier there — it reformats whole files, and the hand
  formatting cannot be reproduced.

Full naming table: [Folder Structure — Naming Conventions](docs/reprise-folder-structure.md#naming-conventions).

## API Conventions

Complete inventory with examples: [API Endpoints](docs/reprise-api-endpoints.md).

- Base path `/api/v1`. Resource nouns, plural, kebab-case: `/api/v1/workout-sessions`,
  `/api/v1/body-measurements`.
- `GET` list, `GET /{id}` single, `POST` create, `PUT` full replace, `PATCH` partial,
  `DELETE` soft delete.
- Status codes: 200 OK, 201 Created (+ `Location`), 204 No Content, 400 validation,
  401 unauthenticated, 403 unauthorised, 404 not found, 409 conflict (stale version),
  422 business-rule violation, 429 rate limit.
- Errors follow **RFC 9457 Problem Details** with an added `errors` array for field violations and
  a `traceId`. One `@RestControllerAdvice` handles all of them.
- List endpoints use **cursor pagination**: `?cursor=<opaque>&limit=50`, response carries `items`,
  `nextCursor`, `hasMore`. Offset pagination is not used — the client syncs incrementally.
- Client-generated **UUIDv7** primary keys arrive in the request body; the server accepts them so
  offline-created records keep their identity after sync.
- Every mutable resource carries `version` (integer) and `updatedAt`. Writes send
  `If-Match: <version>`; a stale one returns 409 carrying `serverVersion` and not the server's copy
  of the record, and a write that loses a race after the check returns 409 with no version at all.
  Either way the client re-`GET`s, which it must do anyway to obtain the fields it did not send.
  **Sync is different:** `POST /sync/push` carries a `baseVersion` per mutation and answers `200`;
  a mismatch is a `VERSION_MISMATCH` entry in `conflicts[]` with the server copy as
  `serverPayload`, shown beside the payload the client kept.

## Database

Full schema, indexes and state machines: [Database Schema](docs/reprise-database-schema.md).

- PostgreSQL 18, Flyway migrations in `src/main/resources/db/migration`, named
  `V{n}__{snake_case_description}.sql`. Migrations are append-only; never edit a released one.
  Each new migration also bumps the literal applied-migration count in `SchemaMigrationIT` and adds
  an assertion there for its schema change; Flyway applying cleanly does not pass that test.
- Tables and columns `snake_case`, tables plural (`workout_sessions`, `exercise_sets`).
- Primary keys `UUID` (v7, generated client-side or by the service, never by the DB).
- Every table with a surrogate `id uuid` primary key has `created_at` and `updated_at`
  (`timestamptz`). The composite-keyed scope join tables (`api_token_scopes`, `oauth_grant_scopes`)
  have neither and can never be `BaseEntity` subclasses. Tables the client syncs additionally carry
  `deleted_at` (soft-delete tombstone) and `version` — but per-table listings in the schema document
  are authoritative over its "Common Columns" summary, so check before assuming.
  `id`/`created_at`/`updated_at` live on `BaseEntity`; `version` and `deleted_at` on `SyncableEntity`.
  **The client stamp belongs to the five roots the client mutates offline:** `routines`,
  `workout_sessions`, `places`, `symptom_entries` and `symptom_issues` each declare
  `client_updated_at` (the client's own mutation time), `client_stamp_version` (V33) and the
  nullable `client_mutation_id` (V34). `SyncableEntity` never does — mapped there, they fail schema
  validation on the other five. `SyncableEntity` has ten subclasses (`Routine`, `WorkoutSession`,
  `Place`, `Exercise`, `RoutineExercise`, `SessionExercise`, `ExerciseSet`, `BodyMeasurement`,
  `SymptomEntry`, `SymptomIssue`); five map these columns and five do not (`exercises`,
  `routine_exercises`, `session_exercises`, `exercise_sets`, `body_measurements`). The inherited
  `version` and `deleted_at` mapping does not make body measurements a feed type.
  A write that records a stamp sets its version and mutation id together through
  `ClientStampedRepository#recordClientStamp`, and a stamp without an id **clears** the old id: kept
  (a `COALESCE`), it would make another write look like this device's lost push. An unstamped PATCH
  leaves the old stamp in place while the version moves on, which is what the stamp version detects.
- **`refresh_tokens` and `password_reset_tokens` have an `id` and `created_at` but no
  `updated_at`** — both hold a row that is written once and then spent, never edited. `BaseEntity`
  maps `updatedAt` as `nullable = false`, so extending it fails `ddl-auto: validate` at startup;
  map such an entity directly instead. It must then **implement `Persistable<UUID>` itself** —
  `BaseEntity` supplies that to its subclasses, and without it Spring Data sees a non-null
  client-assigned id, calls `merge` instead of `persist`, and every save costs a needless SELECT
  and can re-insert a row that has since been deleted. Both auth entities are mapped that way.
- **A `citext` column must be mapped with `@Column(columnDefinition = "citext")`.** JDBC reports
  `citext` as `Types#OTHER`, so a plain `String` mapping fails `ddl-auto: validate` at context
  startup. This affects `users.email` and every entity that maps it.
- **`ddl-auto: validate` checks that each named column exists with a compatible type, not that the
  right field points at it.** Swap the `@Column(name = …)` of two same-typed columns and validation
  passes, because both names exist; the setter writes the wrong column and the getter reads it back
  from that same wrong column, so every assertion made through the entity passes too. An entity with
  adjacent same-typed columns therefore needs at least one test that reads them **by name through
  `jdbc`** — `ExerciseMappingIT` and `RoutineMappingIT` (`order_index`, `target_sets`,
  `target_rest_seconds`, all `smallint`) are the worked examples. `session_exercises`
  (`order_index`, `target_sets`, `target_reps`, `target_rest_seconds`) and `exercise_sets` are both
  now guarded the same way by `SessionMappingIT`, which joins `ExerciseMappingIT` and
  `RoutineMappingIT` as a worked example. **`exercise_sets` needs two guards, not one**, because
  V15 split its same-typed columns into two groups: the `smallint`s (`set_index`, `reps`, `rpm`,
  `rest_seconds`) and the `numeric(3,1)` effort pair (`rir`, `rpe`) it created by widening `rir`
  out of the first group and adding `rpe` beside it. A migration that moves a column out of one
  same-typed group and into a new one has not removed the trap, it has made a second instance of
  it — both groups carry their own by-name test in `SessionMappingIT`. The effort pair's guard
  writes values inside 6–10, the overlap of `chk_sets_rir` and `chk_sets_rpe`, so a swap is caught
  by the assertion rather than incidentally by whichever CHECK the value happened to violate.
- Foreign keys named `fk_{table}_{referenced}`; indexes `idx_{table}_{columns}`. Long table names
  are abbreviated consistently in both (`sessions`, `sets`, `measurements`, `symptoms`); the
  schema document's per-table listings are authoritative for the exact names. (`pr` was this
  convention's only other user, for the table `V18__drop_personal_records.sql` removed — personal
  records are now derived on read.)
- No `ON DELETE CASCADE` on user data; deletion runs through the purge pipeline so it is auditable.
  `AccountPurgeIT` is the mandatory guard every new user-owned table must pass.
- Symptom free-text is encrypted at the application layer before it reaches the database
  (see Key Decisions).

## Testing

Full strategy, scenarios and coverage targets: [Testing Strategy](docs/reprise-testing-strategy.md).

**Test-driven development is mandatory.** Every feature and every bugfix starts with a failing
test. The cycle is RED (write the test, run it, watch it fail for the right reason) → GREEN (write
the minimum code that passes) → REFACTOR (clean up with the test still green). Never write
implementation code before a test that demands it exists, and never write a test you have not seen
fail. This applies to `api`, `web` and `mcp` alike. The only exemptions are the things listed below
as "do not test" — for those, no test means no production code either way.

- `should_expectedBehaviour_when_condition()` naming. Given/When/Then comments inside.
- Unit tests (Mockito) for services — the bulk of the suite. Target ≥ 85 % line coverage in
  `service`, `analytics` and `sync`.
- Repository tests for custom queries run against Testcontainers PostgreSQL and extend
  `AbstractIntegrationTest`, **not** `@DataJpaTest`: that slice excludes `@Configuration` classes,
  so `JpaConfig` and its auditing never load and the `NOT NULL` audit columns fail on insert. H2 is
  not used.
- `@WebMvcTest` + MockMvc for controllers: status codes, validation, serialisation, security.
  Collaborators are `@MockitoBean` — `@MockBean` is deprecated from Boot 3.4.
- `@SpringBootTest` + Testcontainers for critical integration paths: auth flow, sync round-trip
  with conflict, export.
- Test data via builders in `src/test/java/.../fixture` — never share mutable fixtures.
- Do **not** test: getters/setters, MapStruct-generated mappers, Spring configuration classes.
- Frontend: Vitest + Testing Library for components and the offline queue; Playwright for the
  offline → reconnect → sync journeys, every one on Chromium **and** on WebKit with an iPhone 15
  profile (`webkit-iphone` — this automated WebKit run is the project's iOS Safari check).
  Playwright WebKit cannot navigate under `setOffline`, so offline reopens go through
  `e2e/helpers.ts#gotoOffline` and `offline-shell.spec.ts` proves network-less startup by killing
  its own preview server. Touch is synthetic `TouchEvent`s (`swipe`); FocusView ignores horizontal
  swipes starting within 24 px of a screen edge (Safari's back/forward gesture). Gesture feel and
  other things only hardware shows still need a real device. `web`'s coverage gate is 80 % lines overall, 85 % on
  `src/db/**`, `src/api/**`, the outbox-writer features (`src/features/{session,exercise,place,
  routine,sync}/**`), `src/theme/**` (a broken theme breaks every screen at once),
  `src/features/equipment/**` (wrong weight arithmetic is silent and prescribes a physical load),
  `src/features/units/**` (a wrong conversion prescribes a physical load),
  `src/features/progression/**` (a wrong step prescribes a physical load),
  `src/features/balance/**`, `src/features/stats/**`, `src/features/recovery/**`,
  `src/features/measurement/**`,
  `src/features/apitoken/**` (credential reveal and revoke flow),
  `src/features/invite/**` (admin invite creation and revoke flow),
  `src/features/reminder/**` (Web Push subscription and schedule),
  `src/features/share/**` (sharing and accept-as-copy),
  `src/features/assistants/**` (consent and revoke),
  `src/features/auth/**` (credential and recovery flow) and
  `src/features/symptom/**` — 22 paths in `web/vite.config.ts` — a wrong unit, rounding or chart value is silent, and looks
  like data —
  the spine is held to the same bar as `api`'s `service` packages,
  the rest to the project floor.
- Android: JUnit 5 on the plain JVM in `core` (every ported rule runs its `contract/` cases);
  JUnit 4 + Robolectric + Compose UI tests and MockWebServer in `app`. Kover gates 80 % lines
  overall, 85 % on `core` and 85 % on the spine as one combined figure (`com.reprise.app.data`, `.auth`, `.conflict`, `.session`, `.place`,
  `.settings`, `.routine`, `.exercise`, `.share`, `.stats`, `.recovery`, `.measurement`, `.reminder`, `.tools`, `.symptom`).
  Android Lint runs with warnings as errors, ktlint through Spotless. The sign-in, offline →
  reconnect → sync and conflict journeys are instrumented tests against a local API on the
  emulator, not in CI, like `npm run test:e2e`; how to run them:
  [Testing Strategy — Android](docs/reprise-testing-strategy.md#android-tests).

## Build & Run

```bash
./mvnw test                     # unit + slice tests only (Surefire, *Test.java)
./mvnw verify                   # the full gate: + Failsafe *IT.java, checkstyle, spotless, coverage
./mvnw -pl api spring-boot:run -Dspring-boot.run.profiles=dev
./mvnw spotless:apply           # fix formatting
./mvnw spotless:check checkstyle:check

docker compose up -d            # local stack: postgres + mailpit (the api runs via spring-boot:run)

cd web && npm run dev           # Vite dev server on :5173
cd web && npm run lint          # eslint
cd web && npm run typecheck     # tsc --noEmit ×3: app, sw.ts under its worker lib, e2e project
cd web && npm run test          # vitest run, no coverage — use test:coverage for the real gate
cd web && npm run test:coverage # the gate CI enforces: 80 % lines overall, 85 % on each path listed under Testing
cd web && npm run build         # production PWA bundle
cd web && npm run test:e2e      # Playwright, Chromium + WebKit iPhone; needs a live Postgres + api on :8080, not run by default

cd mcp && npm ci && npm run build      # MCP server (stdio), built to mcp/dist/index.js
cd mcp && npm run build && npm run start:http   # HTTP mode; needs MCP_API_BASE_URL and MCP_PUBLIC_URL
cd mcp && npm run test:coverage        # Vitest, 85 % lines; also lint, typecheck, check:types-current

cd mobile/android && ./gradlew check koverVerify   # the Android gate CI runs (needs ANDROID_HOME)
cd mobile/android && ./gradlew assembleDebug       # debug APK, API at http://10.0.2.2:8080/api/v1
cd mobile/android && ./gradlew :app:connectedDebugAndroidTest   # device tests + journeys; needs an emulator and a local API
cd mobile/android && scripts/check-api-models-current.sh        # the generated API models match docs/openapi.json
```

A change to `docs/openapi.json` regenerates all three clients in the same commit — CI checks each
for drift: `npm run generate:types --prefix web`, `npm run generate:types --prefix mcp`, and
`./gradlew :core:openApiGenerate` in `mobile/android` (which `check-api-models-current.sh` runs).

`OpenApiSnapshotIT` rewrites a stale `docs/openapi.json` and then fails: review the diff (an
unrelated `operationId` renumbering included) before rerunning. The drift checks compare against
git — `check:types-current` with `git diff`, `check-api-models-current.sh` with `git status`,
staged and untracked files included — so run them on a committed tree.

## Environment Variables

Full table with descriptions and defaults: [Environment](docs/reprise-environment-config.md#environment-variables).

| Variable | Description | Example |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | Active profile | `dev` / `prod` |
| `DB_URL` | JDBC URL | `jdbc:postgresql://postgres:5432/reprise` |
| `DB_USERNAME` | Database user | `reprise` |
| `DB_PASSWORD` | Database password | *(secret)* |
| `JWT_SECRET` | HMAC key, ≥ 512 bits, base64 | *(secret)* |
| `BOOTSTRAP_INVITE_CODE` | Admits the first administrator; accepted only while `users` is empty | *(secret)* |
| `MAIL_HOST` / `MAIL_PORT` | SMTP relay for password-recovery mail. **No default in `prod`** — the context fails to start without a host | `smtp.example.com` / `587` |
| `APP_RESET_URL` | Page the emailed reset link points at. **No default in `prod`**, and a placeholder that stays unresolved is rejected at bind time | `https://app.reprise.fyi/reset-password` |
| `FIELD_ENCRYPTION_KEY` | AES-256 key for symptom text, base64 | *(secret)* |
| `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` / `VAPID_SUBJECT` | Web Push VAPID key pair (base64url P-256 point and 32-byte scalar) and `https:`/`mailto:` subject (`VapidProperties`, `app.push.*`). `deploy/compose.prod.yml` sets `VAPID_SUBJECT: https://${REPRISE_DOMAIN}`; leaving both keys blank disables Web Push reminders (`403 FEATURE_DISABLED` on the push routes; the Android app's local reminder still works) | *(secret)* / `https://app.reprise.fyi` |
| `CORS_ALLOWED_ORIGINS` | Comma-separated origins | `https://app.reprise.fyi` |
| `EXERCISE_CATALOGUE_URL` | free-exercise-db JSON source | `https://raw.githubusercontent.com/...` |
| `WGER_CATALOGUE_URL` | wger JSON source | `https://wger.de/api/v2/exerciseinfo/?limit=100` |
| `EXERCISE_CATALOGUE_REFRESH_CRON` | Catalogue refresh schedule | `0 0 4 * * SUN` |
| `MCP_API_BASE_URL` | REST base URL used by the MCP server | `https://app.reprise.fyi/api/v1` |
| `MCP_PUBLIC_URL` | Public endpoint URL for MCP HTTP mode | `https://app.reprise.fyi/mcp` |
| `MCP_HTTP_PORT` | HTTP port for MCP server | `8090` |
| `REPRISE_API_TOKEN` | Personal API token for the MCP server (stdio only) | *(secret)* |
| `MCP_AUTHORIZATION_SERVER` | OAuth issuer origin the MCP server advertises (HTTP mode) | `https://app.reprise.fyi` |
| `APP_OAUTH_ISSUER` | OAuth issuer, https origin. **No default in `prod`** | `https://app.reprise.fyi` |
| `APP_OAUTH_RESOURCE` | The MCP resource tokens are bound to; must equal `MCP_PUBLIC_URL`. **No default in `prod`** | `https://app.reprise.fyi/mcp` |

Token lifetimes are deliberately absent from this table: `app.jwt.access-ttl` and
`app.jwt.refresh-ttl` are set in `application.yml`, and no `JWT_ACCESS_TTL` or `JWT_REFRESH_TTL`
variable is read — an earlier version of this table named both, and nothing bound either. They are
not immutable, though: `JwtProperties` binds through `@ConfigurationProperties`, so
`APP_JWT_ACCESS_TTL` in the environment outranks the file by relaxed binding. It is not the only
spelling that reaches the property — `APP_JWT_ACCESSTTL`, a `-D` argument and `SPRING_APPLICATION_JSON`
all bind too — but every one of them names `app.jwt.access-ttl` itself, and that is the point: how
long a stolen token stays usable is a product decision, so widening it stays a deliberate act
against the property rather than a short knob set in passing.

Never commit secrets. Local development reads `.env` (git-ignored); production secrets arrive
through `/opt/reprise/.env.prod` (mode `0600`), written over SSH by `.github/workflows/deploy.yml`
from GitHub Environment secrets and passed via `--env-file` to `deploy/compose.prod.yml` (not
Docker secret files).

## Key Decisions

1. **Offline-first with client-generated UUIDv7 keys.** The gym is the primary environment and
   connectivity there is unreliable. The client writes to IndexedDB first and queues mutations in
   an outbox; the server is a synchronisation target, not the source of truth during a session.
   UUIDv7 keeps ids stable across the boundary and remains index-friendly because it is
   time-ordered.

2. **Optimistic concurrency, last-write-wins with an explicit conflict channel.** Entities carry
   `version`. A conflicting write is refused rather than applied — a REST write with 409, a sync
   push with a conflict entry carrying both copies — so the client can show the user each version
   and let them choose.
   Silent overwrites are unacceptable for training history. A retry keeps its `mutationId`; a new
   edit gets a new one. A device recognises its own lost push only on `VERSION_MISMATCH`, when
   `serverVersion` is above the queued base and equals `stampVersion` (exactly one past the base
   when `stampVersion` is absent) and `stampMutationId` is one this queue entry sent on that base.
   `clientUpdatedAt` stands in only when the server has no id and no send on that base carried
   one. An exact match is dropped as already applied; a match on an earlier edit rebases the newer
   edit onto `serverVersion`. Protocol:
   [API Endpoints — Synchronisation](docs/reprise-api-endpoints.md#synchronisation--apiv1sync).

3. **Soft deletes with tombstones.** A delete performed offline must propagate; a hard delete would
   resurrect the row on the next sync from another device. The plan is to keep tombstones 90 days,
   but no job purges them by age yet, so today every tombstone is kept (`SyncService`'s
   `tombstoneHorizon` javadoc; [Database Schema — Cleanup
   Jobs](docs/reprise-database-schema.md#retention-and-cleanup-jobs)).

4. **The MCP server calls the REST API, not the database.** Business rules, validation and
   authorisation live in one place. An AI assistant is just another client with a scoped token.

5. **Symptom free-text is encrypted at the application layer** (AES-256-GCM via a `@Convert` JPA
   converter) rather than relying only on disk encryption. Symptom and pain records are
   special-category personal data under KVKK/GDPR, and an instance stores data for people other
   than the one who runs it. Structured fields (region, severity, date) stay plaintext so they remain
   queryable.

6. **Symptom access is a separate API-token scope, disabled by default.** Sending health records to
   a third-party model must be a deliberate act, not a side effect of connecting an assistant.
   `symptoms:read` and `symptoms:write` exist on personal tokens only — OAuth never grants them
   (`chk_oauth_grant_scopes_scope`) — and the MCP server registers its symptom edit and delete
   tools only with both, because their previews read the entry ([MCP Server](docs/reprise-mcp-server.md)).

7. **Shared routines carry structure only.** A shared routine transfers exercises, order and target
   sets/reps, times, rest and notes, plus the routine's name and description — never weights,
   place, session history, measurements or symptoms. A shared copy's starting weights are cleared.
   Another person's loads are not advice for you.

8. **Exercise catalogue is mirrored locally, not proxied.** Two feeds — `free-exercise-db` (public
   domain) and a committed curated selection from `wger` (Creative Commons) — are imported into
   `exercises` on a weekly job, each run in isolation so an upstream failure or empty feed in one
   never touches the other's rows. This keeps search fast, works offline, and removes runtime
   dependencies on external services. The free-exercise-db dataset is public domain, but the origin
   of its pictures is unknown; licences and provenance: [THIRD-PARTY.md](THIRD-PARTY.md).

9. **No weight-limit enforcement in the domain.** Person-specific health restrictions (such as a
   free-weight upper limit) are never business rules: they are user-specific, change over time, and
   do not belong in a general-purpose product. If needed later it fits as an optional
   `weight_limit_kg` profile field plus a soft warning — additive, not structural. See
   [Requirements §6.3](docs/reprise-requirements.md#63-out-of-scope).

10. **Maven multi-module, single deployable.** `api`, `web`, `mcp` and `mobile/android` live in one
    repository so the API contract, its clients and its MCP wrapper move together, but only `api`
    ships as the Spring Boot container. The Android app is a Gradle build outside the reactor and
    ships as a signed APK through GitHub Releases, never through the deploy.

11. **`session` and `routine` read each other, and only through published interfaces.** Composing
    a session from a routine and a routine from a session puts a dependency in both directions, so
    the two packages form a deliberate cycle: `com.reprise.session` reads a routine through
    `RoutineTemplate`, `com.reprise.routine` reads a session through `SessionReader`. Each route
    stays in the package that owns the row it creates, and nothing else crosses — the writers
    (`SessionWriter`, `RoutineService`'s own surface) stay package-private. Both alternatives cost
    more: putting both routes in `session` would write routines outside the routine aggregate
    (against "one service per aggregate root"), and a separate composition package would move two
    routes out of the feature a reader would look in.

<!-- claude-reflect: learned rules (saved from the band; edit freely) -->
## Learned rules
- Prefer fewer, larger PRs over many small ones to reduce CI minutes.
<!-- end claude-reflect -->
