# Reprise — Folder Structure and Naming

> **Reprise docs** · [README](../README.md) · [Requirements](reprise-requirements.md) · [Specification](reprise-specification.md) · **Folder Structure** · [Database Schema](reprise-database-schema.md) · [API Endpoints](reprise-api-endpoints.md) · [MCP Server](reprise-mcp-server.md) · [Testing](reprise-testing-strategy.md) · [CI/CD](reprise-cicd.md) · [Environment](reprise-environment-config.md) · [Toolchain](reprise-toolchain.md) · [Docs index](README.md)

## At a glance

- One checkout contains the api, web, mcp and Android projects; only api is in the Maven reactor.
- Java features keep their core classes flat, with DTO sub-packages where needed.
- Published ports carry cross-feature reads; writers stay inside the owning feature.
- React routes bind data and layout; feature modules own behavior and Dexie hooks.
- Dexie mirrors six types; server-only features use the per-user query cache.
- MCP tools and formatters are separate; tests sit beside TypeScript source.
- Deployment configuration lives in deploy/compose.prod.yml and web/Caddyfile.

## Contents

- [api/ — Spring Boot](#api--spring-boot)
- [web/ — React PWA](#web--react-pwa)
- [mcp/ — MCP Server](#mcp--mcp-server) · [mobile/android/ — Android app](#mobileandroid--android-app)
- [Naming Conventions](#naming-conventions)

One repository: `api` (Spring Boot), `web` (React PWA), `mcp` (MCP server), `mobile/android` (Gradle).
They live together so the API contract, its clients and its MCP wrapper move as one. `api` and `mcp`
ship as containers (`mcp` in HTTP mode; stdio still runs from a checkout); `web` is served as static
files by Caddy; the Android app ships as a signed APK on GitHub Releases.

```
reprise/
├── api/                        # Spring Boot application
├── web/                        # React + TypeScript PWA
├── mcp/                        # MCP server (TypeScript)
├── docs/                       # these documents
├── compose.yml                 # local development stack
├── deploy/compose.prod.yml     # production stack
├── web/Caddyfile               # edge configuration
├── .github/workflows/          # CI/CD — see reprise-cicd.md
├── .github/scripts/            # image pruning for the cleanup workflow, and its test
├── mobile/android/             # Android app (Gradle, outside the Maven reactor)
├── contract/                   # shared rule cases that web and Android test against
├── .env.example
├── LICENSE, THIRD-PARTY.md, SECURITY.md, CHANGELOG.md
└── README.md, CLAUDE.md, AGENTS.md  # AGENTS.md is a symlink to CLAUDE.md
```

---

## api/ — Spring Boot

Package-by-feature layout. Controllers, services, repositories, entities and mappers sit flat
in each feature package. DTO sub-packages appear where needed; symptom, account and API-token
DTOs sit beside their services. Keeping related classes together preserves package-private access.
Rationale in [Specification §1.3](reprise-specification.md#13-package-structure).

```
api/
├── pom.xml
├── src/
│   ├── main/
│   │   ├── java/com/reprise/
│   │   │   ├── RepriseApplication.java
│   │   │   │
│   │   │   ├── common/
│   │   │   │   ├── entity/BaseEntity.java          # id, createdAt, updatedAt
│   │   │   │   ├── entity/SyncableEntity.java      # + version, deletedAt
│   │   │   │   ├── entity/ClientStamped.java       # Client stamp contract for offline-mutated roots
│   │   │   │   ├── repository/ClientStampedRepository.java  # Records the version that wrote a stamp
│   │   │   │   ├── dto/CursorPage.java
│   │   │   │   ├── dto/CursorRequest.java
│   │   │   │   ├── util/UuidV7.java
│   │   │   │   └── util/CursorCodec.java
│   │   │   │
│   │   │   ├── config/
│   │   │   │   ├── SecurityConfig.java
│   │   │   │   ├── JpaConfig.java                  # auditing, Clock bean
│   │   │   │   ├── OpenApiConfig.java
│   │   │   │   ├── CacheConfig.java
│   │   │   │   ├── AsyncConfig.java
│   │   │   │   ├── SchedulingConfig.java
│   │   │   │   └── WebConfig.java                  # CORS, argument resolvers
│   │   │   │
│   │   │   ├── security/
│   │   │   │   ├── JwtService.java
│   │   │   │   ├── JwtAuthenticationFilter.java
│   │   │   │   ├── ApiTokenAuthenticationFilter.java
│   │   │   │   ├── CurrentUser.java                # @AuthenticationPrincipal wrapper
│   │   │   │   ├── TokenRouteScopes.java          # API token scope checks
│   │   │   │   └── crypto/EncryptedStringConverter.java
│   │   │   │
│   │   │   ├── exception/
│   │   │   │   ├── GlobalExceptionHandler.java     # @RestControllerAdvice
│   │   │   │   ├── ResourceNotFoundException.java
│   │   │   │   ├── BusinessRuleException.java
│   │   │   │   ├── VersionConflictException.java
│   │   │   │   ├── ForbiddenOperationException.java
│   │   │   │   └── ErrorCode.java                  # enum, stable error codes
│   │   │   │
│   │   │   ├── user/
│   │   │   │   ├── UserController.java
│   │   │   │   ├── UserService.java
│   │   │   │   ├── UserRepository.java
│   │   │   │   ├── User.java
│   │   │   │   ├── UserMapper.java
│   │   │   │   └── dto/{request,response}/
│   │   │   │
│   │   │   ├── auth/
│   │   │   │   ├── AuthController.java
│   │   │   │   ├── AuthService.java
│   │   │   │   ├── RefreshToken.java
│   │   │   │   ├── RefreshTokenRepository.java
│   │   │   │   ├── AuthTokenCleanupJob.java        # daily @Scheduled
│   │   │   │   └── dto/{request,response}/
│   │   │   │
│   │   │   ├── exercise/
│   │   │   │   ├── ExerciseController.java
│   │   │   │   ├── ExerciseCatalogService.java
│   │   │   │   ├── ExerciseRepository.java
│   │   │   │   ├── Exercise.java
│   │   │   │   ├── ExerciseMapper.java
│   │   │   │   ├── catalog/
│   │   │   │   │   ├── ExerciseCatalogSource.java  # interface — see Specification §2.5
│   │   │   │   │   ├── FreeExerciseDbClient.java
│   │   │   │   │   ├── WgerClient.java             # curated wger feed client
│   │   │   │   │   ├── WgerSelection.java          # validates catalog/wger-selection.json
│   │   │   │   │   ├── WgerMapping.java            # muscles, equipment, licence mapping
│   │   │   │   │   ├── MarkdownText.java           # description_source to plain paragraphs
│   │   │   │   │   ├── CatalogEntry.java           # normalised entry for all feeds
│   │   │   │   │   ├── CatalogImportJob.java       # weekly @Scheduled
│   │   │   │   │   └── CatalogRecord.java
│   │   │   │   └── dto/{request,response}/
│   │   │   │
│   │   │   ├── place/
│   │   │   │   ├── PlaceController.java
│   │   │   │   ├── PlaceService.java
│   │   │   │   ├── PlaceRepository.java
│   │   │   │   ├── Place.java
│   │   │   │   ├── PlaceSeeder.java                # Gym/Home/Outdoor for each new user
│   │   │   │   ├── PlaceSyncHandler.java           # PLACE joins the change feed (V16)
│   │   │   │   ├── PlaceMapper.java
│   │   │   │   └── dto/                          # RackEntryDto, NativeRackLimits; request/response sub-packages
│   │   │   │
│   │   │   ├── routine/
│   │   │   │   ├── RoutineController.java
│   │   │   │   ├── RoutineService.java
│   │   │   │   ├── RoutineShareController.java
│   │   │   │   ├── RoutineShareAcceptor.java
│   │   │   │   ├── SharedRoutineReader.java
│   │   │   │   ├── RoutineShareService.java
│   │   │   │   ├── RoutineRepository.java
│   │   │   │   ├── RoutineShareRepository.java
│   │   │   │   ├── Routine.java
│   │   │   │   ├── RoutineExercise.java
│   │   │   │   ├── RoutineShare.java
│   │   │   │   ├── RoutineMapper.java
│   │   │   │   └── dto/{request,response}/
│   │   │   │
│   │   │   ├── session/
│   │   │   │   ├── WorkoutSessionController.java
│   │   │   │   ├── SessionReader.java              # ISP: read interface; exportRows → ExportRowRepository
│   │   │   │   ├── SessionWriter.java              # ISP: write interface
│   │   │   │   ├── WorkoutSessionService.java     # implements both
│   │   │   │   ├── WorkoutSessionRepository.java
│   │   │   │   ├── ExportRowRepository.java        # exists: native query returns flattened SessionExportRow records
│   │   │   │   ├── SessionExerciseRepository.java
│   │   │   │   ├── ExerciseSetRepository.java
│   │   │   │   ├── WorkoutSession.java
│   │   │   │   ├── SessionExercise.java
│   │   │   │   ├── ExerciseSet.java
│   │   │   │   ├── SessionStatus.java              # enum: DRAFT, COMPLETED
│   │   │   │   ├── SessionMapper.java
│   │   │   │   ├── SessionSearchCriteria.java     # Builder
│   │   │   │   ├── SessionSpecifications.java
│   │   │   │   └── dto/{request,response}/         # response includes SessionExportRow, read by export
│   │   │   │
│   │   │   ├── measurement/
│   │   │   │   ├── BodyMeasurementController.java
│   │   │   │   ├── BodyMeasurementService.java
│   │   │   │   ├── BodyMeasurementRepository.java
│   │   │   │   ├── BodyMeasurement.java
│   │   │   │   ├── BodyMeasurementMapper.java
│   │   │   │   └── dto/{request,response}/
│   │   │   │
│   │   │   ├── symptom/
│   │   │   │   ├── SymptomController.java
│   │   │   │   ├── SymptomIssue.java
│   │   │   │   ├── SymptomIssueRepository.java
│   │   │   │   ├── SymptomReader.java
│   │   │   │   ├── SymptomEntrySyncHandler.java
│   │   │   │   ├── SymptomIssueSyncHandler.java
│   │   │   │   ├── SymptomService.java
│   │   │   │   ├── SymptomEntryRepository.java
│   │   │   │   ├── SymptomEntry.java               # description field encrypted
│   │   │   │   ├── SymptomMapper.java
│   │   │   │   └── *Payload.java, *Response.java   # flat symptom DTOs
│   │   │   │
│   │   │   ├── analytics/                          # no entity or repository; derives on read
│   │   │   │   ├── AnalyticsController.java
│   │   │   │   ├── ProgressionService.java
│   │   │   │   ├── ProgressionCriteria.java         # query-param binding, mirrors LastValuesCriteria
│   │   │   │   ├── TrainingSummaryService.java
│   │   │   │   ├── PersonalRecordService.java
│   │   │   │   ├── MetricType.java                  # enum: the five progression metrics
│   │   │   │   ├── RecordType.java                  # enum: the six personal-record types
│   │   │   │   ├── metric/
│   │   │   │   │   ├── ProgressionMetric.java       # Strategy interface
│   │   │   │   │   ├── ProgressionMetricFactory.java
│   │   │   │   │   ├── SetEligibility.java          # the one eligibility rule every metric shares
│   │   │   │   │   ├── TopSetWeightMetric.java
│   │   │   │   │   ├── EstimatedOneRepMaxMetric.java
│   │   │   │   │   ├── TotalVolumeMetric.java
│   │   │   │   │   └── {DurationMetric,DistanceMetric}.java
│   │   │   │   └── dto/response/                    # ProgressionResponse, PersonalRecordResponse, …
│   │   │   │
│   │   │   ├── export/                            # session, measurement, symptom and archive export
│   │   │   │   ├── ExportController.java           # sessions, measurements, symptoms, archive, template
│   │   │   │   ├── ArchiveService.java
│   │   │   │   ├── SymptomExportService.java
│   │   │   │   ├── SessionExportService.java       # CSV/JSON via composition; PDF report path
│   │   │   │   ├── MeasurementExportService.java   # CSV/JSON only
│   │   │   │   ├── SessionTemplateService.java     # generated SUMMARY template
│   │   │   │   ├── ExportProfile.java, ExportColumn.java, MeasurementColumn.java
│   │   │   │   ├── ColumnDefinition.java           # flat CSV columns
│   │   │   │   ├── ExportFormat.java               # CSV, JSON, PDF
│   │   │   │   ├── writer/CsvEncoder.java
│   │   │   │   ├── writer/SessionJsonRenderer.java
│   │   │   │   ├── writer/FlatJsonRenderer.java  # symptom and measurement flat JSON
│   │   │   │   ├── writer/ExportJson.java  # shared always-include writer
│   │   │   │   ├── report/SessionReportGeneratorService.java
│   │   │   │   └── dto/response/                   # session and measurement envelopes
│   │   │   │
│   │   │   ├── importer/                          # session import preview and confirmation
│   │   │   │   ├── ImportController.java           # POST /import/sessions, POST /import/sessions/confirm
│   │   │   │   ├── ImportService.java              # preview and confirm
│   │   │   │   ├── ProfileDetector.java            # header set / envelope → ExportProfile or foreign
│   │   │   │   ├── CsvSessionParser.java
│   │   │   │   ├── JsonSessionParser.java
│   │   │   │   ├── ImportOwnershipGuard.java       # verifies every uploaded id; confirm fails whole on refusal
│   │   │   │   └── dto/{request,response}/
│   │   │   │
│   │   │   ├── sync/
│   │   │   │   ├── SyncController.java
│   │   │   │   ├── SyncHandlerFactory.java
│   │   │   │   ├── PullAssembler.java
│   │   │   │   ├── MutationApplier.java
│   │   │   │   ├── SyncService.java
│   │   │   │   └── dto/{request,response}/
│   │   │   │
│   │   │   ├── account/
│   │   │   │   ├── AccountController.java          # deletion request and cancellation
│   │   │   │   ├── AccountDeletionService.java
│   │   │   │   ├── AccountPurgeService.java
│   │   │   │   ├── AccountPurgeJob.java
│   │   │   │   ├── AccountPurger.java
│   │   │   │   ├── DeletionNotice.java
│   │   │   │   ├── DeletionNoticeListener.java
│   │   │   │   └── DeletionRequest.java, DeletionScheduleResponse.java
│   │   │   │
│   │   │   ├── apitoken/
│   │   │   │   ├── ApiTokenController.java
│   │   │   │   ├── ApiTokenService.java
│   │   │   │   ├── ApiTokenRepository.java
│   │   │   │   ├── ApiToken.java
│   │   │   │   ├── ApiScope.java                 # enum
│   │   │   │   └── *Request.java, *Response.java   # flat API-token DTOs
│   │   │   │
│   │   │   ├── oauth/
│   │   │   │   ├── AuthorizeController.java
│   │   │   │   ├── TokenController.java
│   │   │   │   ├── ConsentController.java
│   │   │   │   ├── GrantController.java
│   │   │   │   ├── AuthorizationServerMetadataController.java
│   │   │   │   ├── TokenService.java
│   │   │   │   ├── ConsentService.java
│   │   │   │   ├── GrantService.java
│   │   │   │   ├── OAuthCleanupJob.java
│   │   │   │   ├── OAuthAccountPurger.java
│   │   │   │   └── dto/
│   │   │   │
│   │   │   └── notification/
│   │   │       ├── EmailSender.java
│   │   │       ├── SmtpEmailSender.java
│   │   │       ├── NotificationAccountPurger.java
│   │   │       └── NotificationPurgeRepository.java
│   │   │
│   │   └── resources/
│   │       ├── application.yml
│   │       ├── application-dev.yml
│   │       ├── application-prod.yml
│   │       ├── catalog/wger-selection.json          # curated wger exercises
│   │       ├── db/migration/                       # see reprise-database-schema.md
│   │       │   ├── V1__create_users_and_auth.sql
│   │       │   ├── V2__create_exercises.sql
│   │       │   ├── V3__create_routines.sql
│   │       │   ├── V4__create_sessions.sql
│   │       │   ├── V5__create_measurements_and_symptoms.sql
│   │       │   ├── V6__create_analytics.sql
│   │       │   ├── V7__create_api_tokens.sql
│   │       │   ├── V8__create_notifications.sql
│   │       │   ├── V9__align_version_defaults_with_hibernate.sql
│   │       │   ├── V10__index_foreign_key_columns.sql
│   │       │   ├── V11__create_invites.sql
│   │       │   ├── V12__create_password_reset_tokens.sql
│   │       │   ├── V13__add_credentials_changed_at_to_users.sql
│   │       │   ├── V14__add_exercise_search_indexes.sql
│   │       │   ├── V15__add_training_model_columns.sql
│   │       │   ├── V16__create_places.sql
│   │       │   ├── V17__add_equipment_to_places.sql
│   │       │   ├── V18__drop_personal_records.sql
│   │       │   ├── V19__create_symptom_issues_and_link_symptoms.sql
│   │       │   ├── V20__drop_data_export_requests.sql
│   │       │   ├── V21__add_exercise_default_kind_and_routine_target_duration.sql
│   │       │   ├── V22__add_wger_catalogue_source.sql
│   │       │   ├── V23__add_places_read_scope.sql
│   │       │   ├── V24__resend_exercises_with_images.sql
│   │       │   ├── V25__add_non_negative_checks.sql
│   │       │   ├── V26__create_oauth_grants.sql
│   │       │   ├── V27__drop_null_exercise_muscles.sql
│   │       │   └── V28__routine_sharing_and_starting_weight.sql
│   │       └── templates/report/                   # PDF report template
│   │
│   └── test/java/com/reprise/
│       ├── fixture/                                # test data builders
│       ├── user/UserServiceTest.java
│       ├── session/WorkoutSessionControllerTest.java
│       ├── session/WorkoutSessionServiceCreateTest.java
│       ├── analytics/metric/*Test.java
│       ├── AbstractIntegrationTest.java            # Testcontainers base class, shared by *IT tests
│       ├── AuthFlowIT.java
│       ├── SyncRoundTripIT.java
│       ├── export/RoundTripIT.java
│       ├── sync/SyncServiceTest.java
│       └── ...
```

Test layout and how unit tests are told apart from integration tests: [Testing Strategy](reprise-testing-strategy.md).

**Why each cross-cutting package exists:**

| Package | Reason for existing |
|---|---|
| `common` | Base classes and pagination types shared by more than one feature |
| `security/crypto` | Field-level encryption of symptom descriptions (KVKK/GDPR) |
| `account` | Deletion mail uses an after-commit listener; `AccountPurgeJob` schedules permanent deletion through `AccountPurger` ports. Personal records are derived on read; analytics has no cache |
| `analytics/metric` | Strategy — metric variety is a real requirement |
| `export/writer` | `CsvEncoder` composes flat CSV rows with resource-specific columns; session and measurement JSON renderers remain separate because their output shapes differ. PDF uses the session report path because it needs `ProgressionService`. |
| `sync` | The offline-first core; it belongs to no other feature |
| `apitoken` | MCP authentication; a lifecycle and scope model separate from JWT |
| `oauth` | Authorization server for remote MCP assistants (RFC 6749/8414); mints and rotates `rpr_oat_…` tokens, a lifecycle separate from personal API tokens |

No package is created before it is used. Strategy classes live under their feature. Shared UUID,
cursor, digest and ordering helpers live in `common/util`; there are no generic pattern packages.

---

## web/ — React PWA

```
web/
├── index.html
├── vite.config.ts                  # vite-plugin-pwa configuration
├── package.json
├── public/
│   └── icons/                      # 192, 512, maskable
└── src/
    ├── main.tsx
    ├── App.tsx
    ├── routes/                     # page components
    │   ├── WelcomePage.tsx          # /welcome — first-run onboarding
    │   ├── RoutinesPage.tsx         # /routines — Today (Train tab)
    │   ├── RoutineEditorPage.tsx    # /routines/:id, /routines/new
    │   ├── SessionsPage.tsx         # /sessions — History tab
    │   ├── SessionPage.tsx          # /sessions/:id — logging / detail (/sessions/new redirects to /routines)
    │   ├── ExercisesPage.tsx        # /exercises — Exercise library tab
    │   ├── ExerciseDetailPage.tsx   # /exercises/:id — instructions, Your last time
    │   ├── ExerciseEditorPage.tsx   # /exercises/new, /exercises/:id/edit
    │   ├── PlacesPage.tsx           # /settings/places
    │   ├── RackEditorPage.tsx       # /settings/places/:placeId/equipment
    │   ├── StatsPage.tsx            # /stats — the records board
    │   ├── StatsExercisePage.tsx    # /stats/:exerciseId — chart, sessions, records
    │   ├── MeasurementsPage.tsx     # /stats/measurements
    │   ├── SymptomDiaryPage.tsx     # /stats/symptoms
    │   ├── SymptomEditorPage.tsx    # /stats/symptoms/new, /stats/symptoms/:id
    │   ├── SettingsPage.tsx
    │   ├── SettingsExportPage.tsx   # /settings/export
    │   ├── SettingsDataPage.tsx     # /settings/data
    │   ├── SettingsTokensPage.tsx   # /settings/tokens
    │   └── auth/{LoginPage,RegisterPage}.tsx
    ├── features/                   # per-feature logic and components
    │   ├── session/
    │   │   ├── hooks/{useSessionDetail,useSessionHistory,useRestTimer}.ts
    │   │   ├── compose.ts, edit.ts
    │   │   ├── start.ts, useStartSession.ts
    │   │   └── writes.ts
    │   ├── routine/                # writes.ts, draft.ts (unsaved edit storage), useRoutines
    │   ├── exercise/               # catalogue, facets, filter, usage.ts, writes
    │   ├── place/                  # usePlaces, writes (removal protocol, marker), PlacePicker
    │   ├── equipment/              # model (legacy/native), ladder, inference, summary, corrections, chips, draft, useRack
    │   ├── units/                  # units.ts, api.ts, UnitProvider.tsx (on-screen kg/lb conversion)
    │   ├── stats/                  # analytics reads: schema, queries, range, metrics, geometry
    │   ├── measurement/
    │   ├── progression/             # offline prescriptions
    │   ├── balance/                # BalancePage.tsx (/stats/balance), offline hard-set balance
    │   ├── recovery/               # /stats/recovery and Today card; offline fatigue and suggestions
    │   ├── export/                  # server-only download and import
    │   ├── account/                 # archive and deferred deletion
    │   ├── apitoken/                # personal token management
    │   ├── share/                  # SharePage.tsx (/share/:token), server-only; accept then pullAfterWrite
    │   ├── symptom/
    │   └── assistants/             # ConsentPage, AssistantsPage; grants, revoke, connection guide
    ├── db/
    │   ├── schema.ts               # Dexie table definitions
    │   ├── outbox.ts               # pending mutation queue, one entry per entity
    │   ├── conflicts.ts            # routes each push refusal to ask-user/drop/dead-letter/retry
    │   └── sync.ts                 # push/pull loop
    ├── api/
    │   ├── client.ts               # fetch wrapper, token refresh
    │   ├── problem.ts              # RFC 9457 error parsing
    │   ├── QueryScope.tsx           # one query cache per signed-in user
    │   └── types.ts                # generated from OpenAPI
    ├── components/                 # shared UI
    │   ├── ui/                     # Button, Field, NumericField, BottomSheet, Skeleton
    │   ├── exercise/               # Attribution.tsx, LibraryFilterSheets.tsx
    │   ├── routine/                # StartSheet.tsx
    │   ├── session/                # HistoryFilterSheet.tsx, SetLedger, etc.
    │   ├── ConflictBanner.tsx
    │   └── OfflineIndicator.tsx
    ├── theme/                      # five Signal presets and provider
    ├── assets/fonts/               # self-hosted Saira and Saira Condensed
    ├── lib/
    │   ├── uuidv7.ts
    │   ├── plates.ts               # bounded reachable-sum plate calculator, unit-free
    │   └── usePointerReorder.ts    # pointer drag-reorder hook (session list, routine editor)
    ├── swNavigation.ts             # navigation denylist (/mcp, /.well-known/)
    └── sw.ts                       # custom service worker logic
```

Rule: `routes/` handles layout and data binding only; business logic lives in
`features/*`, with Dexie reads isolated in hooks. A component used by two features moves to `components/`.

`db/conflicts.ts` routes push refusals to ask-user, drop, dead-letter or retry and applies the
chosen resolution inside a Dexie transaction. Eight reasons and the mutation's UPSERT/DELETE
operation determine the outcome. `sync.ts` owns the mutex, batching and pagination; conflict
routing stays independently testable.

**A change the client cannot read stalls the feed; it is never dropped.** `pull` distinguishes two
failures that look alike and are not. A change carrying **no** `entityType` that also matches no
shape rule is dead-lettered and stepped over — only a server predating the tag omits it, and there
is nothing further to wait for. A change whose `entityType` the bundle simply does not know is the
opposite: a stale client, which the next service-worker update fixes by itself. That one throws
`StaleBundleError` *before* `writeCursor`, so the feed position does not move and the change is
re-offered once the bundle understands it.

> [!IMPORTANT]
> An unknown type stalls the whole feed until an updated bundle can read it. The service worker's
> `autoUpdate` registration lets a reload obtain that bundle. Sync does not advance past it.

**Dexie tables** (`db/schema.ts`):

| Table | Key | Holds |
|---|---|---|
| `routines` | `id` | mirrored aggregate, exercises embedded, plus `version`, `updatedAt`, `deletedAt`, `clientUpdatedAt` |
| `workoutSessions` | `id` | session aggregate; local writes and pulls, rendered in logging and History |
| `exercises` | `id` | the catalogue, flat, pull-only |
| `places` | `id` | mirrored and pushed; schema v2 adds the store without rewriting existing rows |
| `symptomEntries` | `id` | mirrored and pushed; schema v3, indexed by occurred date and issue |
| `symptomIssues` | `id` | mirrored and pushed; schema v3 |
| `outbox` | `[entityType+entityId]` | at most one pending mutation per entity |
| `conflicts` | `[entityType+entityId]` | reason, operation, `serverVersion`, `serverPayload`, the local payload, raised-at |
| `deadLetters` | `++id` | permanently refused **pushes**, and pulled changes that matched no known shape; kept for display and never retried. Both directions live here, so `DeadLetterNotice` renders them as two sections — one heading cannot be true of both |
| `meta` | fixed key | the pull cursor, last-pulled instant, server-time offset, the device's minted `clientId` |
| `session` | fixed key | the user record and both tokens |

`outbox` and `conflicts` are keyed on the entity, not on an autoincrement, because both hold at most
one row per entity by construction; a compound key makes that an invariant the database enforces
rather than one the code remembers.

---

## mcp/ — MCP Server

Tool inventory and scope model: [MCP Server](reprise-mcp-server.md).

```
mcp/
├── Dockerfile                      # production multi-stage image (Node 24 Alpine, HTTP mode)
├── Dockerfile.dockerignore
├── package.json                    # private; ESM; Node >= 24; @modelcontextprotocol/server, zod
├── package-lock.json
├── tsconfig.json                   # app + tests, typecheck only
├── tsconfig.build.json             # emits dist/, excludes *.test.ts
├── eslint.config.js
├── vitest.config.ts                # 85 % line coverage gate
└── src/
    ├── index.ts                    # stdio entry point; wiring only, no logic
    ├── http.ts                     # Streamable HTTP entry point (npm run start:http)
    ├── startup.ts                  # validate config, discover scopes, connect; exit codes
    ├── config.ts                   # REPRISE_API_TOKEN and MCP_API_BASE_URL validation
    ├── server.ts                   # scope-gated tool registration
    ├── prompts.ts                  # plan_next_session, log_from_notes, review_training_period
    ├── uuidv7.ts                   # client-side ids for the write tools' previews
    ├── http/
    │   ├── config.ts               # HTTP-mode environment parsing and URL validation
    │   ├── guards.ts               # bearer token, Host, Origin, and Content-Type request guards
    │   ├── handler.ts              # stateless per-request Streamable HTTP request handler
    │   ├── limits.ts               # in-flight concurrency limiter and per-token rate limiter
    │   ├── node.ts                 # Node http ⇄ Web Request/Response adapter with timeouts
    │   └── scopeCache.ts           # token-digest to scopes cache (60 s TTL, 1024 cap)
    ├── api/
    │   └── types.ts                # generated from docs/openapi.json; drift-checked in CI
    ├── client/
    │   ├── RepriseClient.ts        # REST client, injected fetch; GET retries a 5xx once, POST never retries
    │   └── errors.ts               # ApiError and the error text shown to a model
    ├── tools/
    │   ├── exercises.ts            # search_exercises, get_exercise
    │   ├── sessions.ts             # list_workout_sessions, get_workout_session, get_last_values
    │   ├── routines.ts             # list_routines, get_routine
    │   ├── measurements.ts         # list_body_measurements
    │   ├── analytics.ts            # get_progression, get_personal_records, get_training_summary
    │   ├── writeSessions.ts        # create_workout_session, create_session_from_routine, complete_workout_session
    │   ├── editSessions.ts         # update_workout_session, delete_workout_session
    │   ├── editSets.ts             # edit_session_sets
    │   ├── writeRoutines.ts        # create_routine, create_routine_from_session
    │   ├── editRoutines.ts         # update_routine, delete_routine
    │   ├── symptoms.ts             # list_symptoms (personal tokens only)
    │   ├── logSymptom.ts           # log_symptom (personal tokens only)
    │   ├── createExercise.ts       # create_custom_exercise
    │   ├── editExercise.ts         # update_custom_exercise, delete_custom_exercise
    │   ├── confirm.ts              # preview-confirm version checks
    │   ├── writeMeasurements.ts    # log_body_measurement
    │   ├── writeSchemas.ts         # scope-variant zod input schemas for the write tools
    │   ├── resolve.ts              # exact-name resolvers for exercises and places
    │   ├── schemas.ts              # shared zod input fields
    │   └── results.ts              # text result and error result helpers
    ├── format/                     # response to compact text, one file per resource
    │   └── analytics.ts, exercises.ts, measurements.ts, pagination.ts, routines.ts,
    │       sessions.ts, text.ts, writes.ts (previews and write results)
    └── testing/
        └── harness.ts              # in-memory MCP client and server over a fake fetch
```

Tests sit beside the code as `*.test.ts`. The server registers twelve read tools, fifteen
preview-first write tools and three prompts. HTTP mode accepts personal or OAuth access tokens;
OAuth issuance and refresh live in the API's `oauth` package. The MCP server has no database access.

---

## mobile/android/ — Android app

A Gradle build outside the Maven reactor (architecture:
[Specification §9](reprise-specification.md#9-android-app); shared rule cases:
[`contract/`](../contract/README.md)). Two modules, not more.

```
mobile/android/
├── settings.gradle.kts, build.gradle.kts   # root Kover gate: 80 % over core + app
├── gradle/libs.versions.toml               # every dependency version
├── scripts/check-api-models-current.sh     # generated models match docs/openapi.json
├── core/                                   # Kotlin Multiplatform, JVM target only; no Android
│   ├── src/jvmMain/kotlin/com/reprise/core/recovery/ # fatigue rule with local time-zone fallback
│   └── src/commonMain/kotlin/com/reprise/core/
│       ├── api/model/                      # generated from docs/openapi.json, committed
│       ├── api/                            # problem-details parsing
│       ├── sync/                           # outbox merge, conflict routing (contract/ cases)
│       ├── session/, exercise/, place/     # composition, edits, records, summary, history, ranking
│       ├── routine/, share/                # editor rules, from/update session, per-set targets, share links
│       ├── equipment/, progression/        # racks, ladders, loader, warm-ups, progression steps
│       ├── units/, stats/                  # kg/lb, wording, chart geometry, metrics, range, stats views
│       ├── balance/, measurement/          # hard sets per week, canonical muscles; measurement draft rules
│       └── symptom/, reminder/, tools/     # diary order, wording, regions, reminder note, next occurrence, tools
└── app/
    ├── schemas/                            # exported Room schemas, committed
    └── src/
        ├── main/kotlin/com/reprise/app/
        │   ├── AppContainer.kt             # the one hand-written wiring point (no Hilt)
        │   ├── RepriseApplication.kt, MainActivity.kt, RepriseRoot.kt
        │   ├── data/api/                   # ApiClient (refresh single-flight), token store, Keystore cipher
        │   ├── data/db/                    # Room: mirror, outbox, conflicts, dead letters, meta
        │   ├── data/sync/                  # SyncEngine (pull, push), WorkManager worker, connectivity
        │   ├── auth/                       # sign in, register, forgot password, AuthRepository
        │   ├── account/                    # change password, sign-out dialog
        │   ├── session/                    # mirror reads and writes, Today, the session screen,
        │   │                               #   rest timer and notifications, History
        │   ├── routine/                    # routine writes, draft store, editor, Save/Update from session
        │   ├── exercise/                   # Exercises tab, detail, custom exercise editor and API, cached pictures
        │   ├── place/                      # places list, rack editor, place writes
        │   ├── settings/                   # Settings, device preferences (Room prefs), account units
        │   ├── share/                      # share sheet, links and sends API, incoming share reception
        │   ├── stats/                      # Stats tab, records board, exercise stats, LineChart, balance
        │   ├── recovery/                   # Room-backed recovery map and list; the Train card lives in session/today
        │   ├── measurement/                # measurements list and trend, add/edit/delete sheet, API client
        │   ├── symptom/                    # symptom diary, add/edit screen/sheet, reads/writes, pickers
        │   ├── reminder/                   # reminders screen, scheduler, receiver, notifications, API
        │   ├── tools/                      # tokens, assistants, invites, export/import, your data, deletion and its banner, APIs
        │   ├── conflict/                   # resolution, wording, the conflict sheet, the dead-letter notice
        │   ├── update/                     # update check, download, PackageInstaller
        │   ├── ui/BlockReorder.kt          # hold-then-drag reordering (routine editor, session Edit)
        │   ├── ui/RepriseBottomSheet.kt    # the modal bottom sheet every screen uses
        │   └── ui/theme/                   # Material 3 theme, dynamic colour
        ├── debug/                          # cleartext to the local API, ACCESS_LOCAL_NETWORK
        ├── test/                           # Robolectric, MockWebServer (the JVM gate)
        └── androidTest/                    # Keystore, migration, journeys against a local API
```

Rule: a package is a feature, as in `web/src/features`. The spine — the package filter of the
`spine` Kover variant in `mobile/android/app/build.gradle.kts`, the authoritative list — is held to
85 % coverage as one combined figure. `core` holds no Android type, so a Wear OS or iOS client can reuse it.

---

## Naming Conventions

| Element | Rule | Example |
|---|---|---|
| Java package | lowercase, single word | `com.reprise.session` |
| Java class | PascalCase with role suffix | `WorkoutSessionService` |
| Java interface | Role name, no `I` prefix | `ProgressionMetric` |
| Enum constant | UPPER_SNAKE | `SessionStatus.COMPLETED` |
| DTO | `*Request` / `*Response`, `record` | `CreateSessionRequest` |
| Test method | `should_X_when_Y` | `should_return409_when_versionStale` |
| Flyway file | `V{n}__{snake_case}.sql` | `V4__create_sessions.sql` |
| Table | plural snake_case | `exercise_sets` |
| Column | snake_case | `performed_on` |
| Index | `idx_{table}_{columns}` | `idx_sessions_user_performed` |
| Foreign key | `fk_{table}_{target}` | `fk_sets_session_exercise` |
| React component | PascalCase file | `SetRow.tsx` |
| React hook | `use` prefix | `useRestTimer.ts` |
| TypeScript type | PascalCase | `WorkoutSessionDto` |
| MCP tool | snake_case verb phrase | `create_workout_session` |
| Git branch | `feat/`, `fix/`, `chore/` | `feat/offline-sync` |
