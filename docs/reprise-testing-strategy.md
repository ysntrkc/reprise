# Reprise — Testing Strategy

> **Reprise docs** · [README](../README.md) · [Requirements](reprise-requirements.md) · [Specification](reprise-specification.md) · [Folder Structure](reprise-folder-structure.md) · [Database Schema](reprise-database-schema.md) · [API Endpoints](reprise-api-endpoints.md) · [MCP Server](reprise-mcp-server.md) · **Testing** · [CI/CD](reprise-cicd.md) · [Environment](reprise-environment-config.md) · [Toolchain](reprise-toolchain.md) · [Docs index](README.md)

## At a glance

- Test pyramid distribution: Unit (~70%), Slice (~20%), Integration / End-to-End (~10%).
- Strict naming convention: Surefire runs `*Test.java` in `test` phase; Failsafe runs `*IT.java` in `verify` phase.
- Repository tests use `@SpringBootTest` + Testcontainers PostgreSQL with `@Transactional` rollback; `@DataJpaTest` and H2 are forbidden.
- Controller tests use `@WebMvcTest` with MockMvc and `@MockitoBean`.
- JaCoCo enforces line coverage in CI: 90% on `session`, `sync`, `analytics`; 85% on service packages; 80% overall.
- Frontend tests (Vitest) enforce 80% lines overall and 85% on 22 critical paths (DB, API, theme, equipment, stats, etc.).
- E2E tests (Playwright) verify the offline routine lifecycle and routine sharing across browser contexts.
- MCP tests run in-memory with fake `fetch` and SDK test harnesses, without network access or live API dependencies. Android tests run on the JVM (Robolectric) with an 80 % / 85 % Kover gate; its journeys run on the emulator.

## Contents

- [At a glance](#at-a-glance)
- [Test Pyramid](#test-pyramid)
- [Naming](#naming)
- [Unit Tests](#unit-tests)
- [Repository Tests](#repository-tests)
- [Controller Tests](#controller-tests)
- [Integration Tests](#integration-tests)
- [Test Data](#test-data)
- [Coverage Targets](#coverage-targets)
- [Frontend Tests](#frontend-tests)
- [MCP Server Tests](#mcp-server-tests) · [Android Tests](#android-tests)
- [CI Execution Order](#ci-execution-order)

## Test Pyramid


| Layer | Share | Tooling | Target runtime |
|---|---|---|---|
| Unit (services, metrics, conflict resolution) | ~70 % | JUnit 5 + Mockito + AssertJ | < 30 s |
| Slice (repository, controller) | ~20 % | `@WebMvcTest`; repositories via `@SpringBootTest` + Testcontainers (see below) | < 90 s |
| Integration / end-to-end | ~10 % | `@SpringBootTest` + Testcontainers, Playwright | < 5 min |

The base is kept wide because most of the risk in this project sits in business logic:
synchronisation conflict resolution, progression metrics, unit conversion and the `per_side` load
calculation. These can — and should — be tested without a database or HTTP.

## Naming

```java
should_returnConflict_when_baseVersionIsStale()
should_doubleWeight_when_setIsMarkedPerSide()
should_notIncludeSymptoms_when_shareIsCreated()
```

Pattern: `should_<expected behaviour>_when_<condition>`, with `// given`, `// when`, `// then`
comments in the body. One test verifies one behaviour; it may contain several assertions provided
they all describe the same behaviour.

---

## Unit Tests

The service layer is the main focus. Repositories and external clients are `@Mock`; `Clock` is
frozen — see [Specification §5.2](reprise-specification.md#52-method-and-class-design).

```java
@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {

    @Mock  private UserRepository userRepository;
    @Mock  private PasswordResetTokenRepository resetTokenRepository;
    @Mock  private ApplicationEventPublisher events;
    @Mock  private AuthProperties properties;
    @Spy   private final Clock clock = Clock.fixed(
            Instant.parse("2026-08-10T09:00:00Z"), ZoneOffset.UTC);
    @InjectMocks private PasswordResetService service;

    @Test
    void should_publishPasswordResetMailEvent_when_theAddressHasAnAccount() {
        // given
        var user = new User();
        user.setId(UuidV7.generate());
        user.setEmail("user@example.com");
        given(userRepository.findByEmail("user@example.com"))
                .willReturn(Optional.of(user));

        // when
        service.requestReset(new ForgotPasswordRequest("user@example.com"));

        // then
        then(events).should().publishEvent(any(PasswordResetMailEvent.class));
    }
}
```

`PasswordResetService` takes more collaborators than the four mocked here; `@InjectMocks` supplies
`null` for the rest, which is correct as long as the path under test does not reach them. A test
that does reach them fails loudly rather than silently, so the list grows only when a case needs it.

**Behaviours that must be covered by unit tests:**

- `ConflictResolver` — equal versions, stale version, deleted on the server, deleted on the client,
  modified on both sides; eight distinct scenarios. Protocol:
  [API Endpoints — Synchronisation](reprise-api-endpoints.md#synchronisation--apiv1sync).
- Every `ProgressionMetric` implementation — empty series, single point, `per_side` set, warm-up
  exclusion (BR-13), and a set carrying a null `reps` (no metric parses `reps_label`, by ruling —
  sub-project 9 / R4): such a set stays eligible for top set weight and drops out of total volume and
  estimated 1RM.
- The `per_side` load calculation (BR-14) — it lives inside `TotalVolumeMetric` only and applies to
  total volume alone; top set weight and estimated 1RM report the stored value (sub-project 9 / R3).
- Unit conversion — a kg ↔ lb round trip must lose no precision.
- `RoutineShareService` — an explicit test asserting the shared payload contains no weight, session,
  measurement or symptom fields. This is a privacy rule (BR-06); if it regresses, nothing else
  surfaces it.
- `SymptomService` — the encryption converter round trip, and that an undecryptable record fails
  with a meaningful error rather than crashing.

---

## Repository Tests

Repository tests extend `AbstractIntegrationTest` — the `@SpringBootTest` base that owns the
Testcontainers PostgreSQL — and carry `@Transactional` so each one rolls back.

> [!NOTE]
> Repositories must be tested via `@SpringBootTest` + Testcontainers, never `@DataJpaTest` or H2.
> `@DataJpaTest` excludes custom configuration classes like `JpaConfig`, breaking `@EnableJpaAuditing`
> and causing audit insert failures on `created_at`. H2 cannot emulate PostgreSQL-specific features
> like `text[]`, `jsonb`, `citext`, `bpchar(64)`, and GIN indexes.

```java
// One container for the whole suite. AbstractIntegrationTest is deliberately neither
// annotated @Testcontainers nor holding a @Container field: that extension stops the
// container in afterAll, while Spring's cached context keeps a DataSource pointing at it,
// so the second test class fails with "Connection refused". @ServiceConnection alone lets
// Spring Boot own the lifecycle.
@Transactional
class UserRepositoryIT extends AbstractIntegrationTest {

    @Autowired private UserRepository repository;

    @Test
    void should_findUserIgnoringCase_when_emailColumnIsCitext() { … }
}
```

Only repositories with custom queries are tested. Methods generated by Spring Data — `save`,
`findById` — are not.

## Controller Tests

`@WebMvcTest` with MockMvc; the service layer is `@MockitoBean`
(`org.springframework.test.context.bean.override.mockito.MockitoBean`). Not `@MockBean`, which was
deprecated from Boot 3.4 and is removed in Boot 4 — the two are interchangeable at the call site,
so this is a straight substitution wherever older material shows the old name.

`@WebMvcTest` and `@AutoConfigureMockMvc` come from `org.springframework.boot.webmvc.test.autoconfigure`
and need `spring-boot-starter-webmvc-test` on the test classpath. Boot 4 moved both out of
`spring-boot-test-autoconfigure`, and `spring-boot-starter-test` no longer carries them; older
material showing `org.springframework.boot.test.autoconfigure.web.servlet.*` predates that move.
What is verified:
status codes, validation errors, JSON serialisation, security (authentication and scope), and
`If-Match` behaviour.

```java
@WebMvcTest(WorkoutSessionController.class)
@Import(SecurityConfig.class)
class WorkoutSessionControllerTest {

    @Autowired    private MockMvc mockMvc;
    @MockitoBean  private SessionReader sessionReader;
    @MockitoBean  private SessionWriter sessionWriter;

    @Test
    @WithMockUser
    void should_return400WithFieldErrors_when_performedOnIsMissing() throws Exception {
        mockMvc.perform(post("/api/v1/workout-sessions")
                        .contentType(APPLICATION_JSON)
                        .content("{\"placeId\":\"018f4a7c-9e21-7c33-b5d0-2a17f4e6c081\"}"))
               .andExpect(status().isBadRequest())
               .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
               .andExpect(jsonPath("$.errors[*].field").value(hasItem("performedOn")));
    }

    @Test
    @WithMockUser
    void should_return403_when_tokenLacksSessionsWriteScope() throws Exception { … }
}
```

---

## Integration Tests

There is no separate integration-test source root: all tests live under `api/src/test/java`, and
Maven tells the two kinds apart by name. Surefire runs during the `test` phase and matches
`**/*Test.java`, excluding `**/*IT.java`; Failsafe runs during `integration-test`/`verify` and
matches only `**/*IT.java`. `./mvnw test` therefore runs unit and slice tests alone, while
`./mvnw verify` also runs the `*IT` classes, as a distinct CI step after the unit tests
([CI/CD](reprise-cicd.md#pipeline-stages)).

> [!IMPORTANT]
> The `*IT.java` naming convention is load-bearing: Surefire matches `**/*Test.java` (excluding
> `**/*IT.java`) during `./mvnw test`, while Failsafe matches only `**/*IT.java` during `./mvnw verify`.
> Misnaming an integration test as `*Test.java` runs it in the unit phase without Failsafe isolation;
> naming it without `IT` or `Test` excludes it from CI entirely.


Covered flows:

1. **Authentication flow** — register → authenticated request → refresh → log out → rejected
   request with the revoked token. This is also where re-use of a rotated token is asserted to
   revoke the whole family ([Specification §6.1](reprise-specification.md#61-authentication-flow)).
   Realised by `AuthFlowIT`, which additionally walks the invitation round trip, the bootstrap
   closing behind the first account, and password recovery ending both the old password and every
   session that predates it. Every request there is stamped with a per-test client address, because
   `/auth/login` and `/auth/password/*` share one in-memory limiter whose fifteen-minute window
   outlives the suite — see `AbstractIntegrationTest#asClient`.
2. **Sync round trip** — two simulated clients edit the same session offline, both push, the second
   receives a conflict, the user's choice is applied, and both clients converge on the same state.
   This is the single most important test in the project.
3. **Tombstone propagation** — a set deleted on device A disappears on device B's next pull, and a
   `full=true` pull still carries the tombstone. No job purges tombstones by age yet, so there is no
   purge to test; when one is added, its test must show that a client whose cursor predates the purge
   falls back to `full=true`.
4. **Export / import round trip and report accuracy** — a `FULL` CSV or JSON export, re-imported
   and re-exported, is byte-identical, covering a session with no exercises, an exercise with no
   sets, every nullable field null, and non-trivial `order_index`/`set_index` ordering — more
   columns is not the same as lossless, and only these cases tell the two apart. Separately, the
   PDF report's volume figure is asserted equal to `TotalVolumeMetric`'s result for the same range
   and user, which is the only test that catches the report re-implementing the per-side doubling
   rule itself.
5. **Import** — parsing a real CSV sample, exercise-matching suggestions, and verification that
   nothing is written without confirmation.
6. **Account deletion** — request, 30-day wait, and a table-by-table assertion that no rows belonging
   to the user remain after the purge job (BR-12,
   [Database Schema — Cleanup Jobs](reprise-database-schema.md#retention-and-cleanup-jobs)).
   `AccountPurgeIT` also seeds reusable links and acceptance rows: purging the sharer removes both,
   while purging the acceptor removes their acceptance and preserves the sharer's link.
7. **API token scopes** — a personal token without `symptoms:read` receives `403` on diary reads,
   and one without `symptoms:write` on entry writes. A write-only token may still edit and delete
   entries over REST, but the MCP server registers its edit and delete tools only with both scopes;
   a blanket "no read, no symptom route" test would turn that least-privilege write into a failure.
8. **Body measurements** — every API integration test for this resource extends
   `AbstractIntegrationTest`; run the full integration suite with `./mvnw verify`, or compile and
   execute it with `./mvnw -pl api test-compile failsafe:integration-test` (bare
   `failsafe:integration-test` can execute stale classes). The binding scenarios are:
   - a Testcontainers PostgreSQL duplicate date followed by soft-delete and successful date reuse;
     an unrelated foreign-key violation must not be reported as a duplicate;
   - two real users with same-date measurements proving owner scoping for list, get, create/update,
     delete, series and export; series also refuses unknown fields and misspelt parameters, skips
     null values and excludes tombstones;
   - `PUT` clears an omitted field and stale `If-Match` returns `VERSION_CONFLICT`; validation
     covers every boundary, a frozen-`Clock` future date, at-least-one-value, note length and
     excess scale;
   - `MeasurementMappingIT` reads eight distinct numeric values by JDBC column name;
   - the generated session template is detected as non-foreign `SUMMARY`, including a
     one-column-removal mutation check; the unchanged session export round trip remains
     byte-identical, and measurement CSV round-trips its scale;
   - the client refuses offline writes, preserves typed values while recovering a duplicate,
     takes the separate version-conflict path, keeps `/stats/measurements` ahead of the dynamic
     route, and renders no chart below two points.

9. **Routine sharing (sub-project 47)** — `RoutineShareIT` uses two real accounts plus a third
   to cover email/link round trips, indistinguishable email responses, invisible pending outgoing
   shares, addressee scoping, unauthenticated token preview and API-token denial. It checks recipient
   ownership, null place and starting weights, custom-exercise adoption, reusable accepts,
   expiry/deleted-source filtering, tied-timestamp pagination, per-link acceptance counts and two
   concurrent single-use accepts producing exactly one copy.
   `SharedExercisesIT` checks normalized-name reuse, metadata copying (kind, muscles, equipment,
   instructions), one adoption for repeated entries, deleted custom rows and live/retired catalogue
   ids. `RoutineMappingIT` reads `target_weight_kg` by JDBC column name; `RoutineShareMappingIT`
   checks V28's digest, reusable flag and self-FK. The payload shape is pinned by
   `SharedRoutinePayloadShapeTest`, so an added field cannot silently expose private data.

---

## Test Data

Fixture builders live in `src/test/java/com/reprise/fixture`. No shared mutable objects; each
builder produces a fresh instance.

```java
public final class SessionFixture {

    public static Builder draft() {
        return new Builder()
                .performedOn(LocalDate.of(2026, 8, 9))
                .status(SessionStatus.DRAFT)
                .placeId(PlaceFixture.GYM_ID);
    }

    public static Builder completedWith(int sets, double weightKg) { … }
}
```

Real historical data used for CSV import tests lives anonymised under
`src/test/resources/fixtures/`.

---

## Coverage Targets

| Package | Line coverage target |
|---|---|
| `session`, `sync`, `analytics` | ≥ 90 % |
| `routine`, `symptom`, `measurement`, `export`, `account` | ≥ 85 % |
| `auth`, `security`, `user` | ≥ 85 % |
| `exercise`, `exercise.catalog` | ≥ 85 % |
| Controller classes | ≥ 70 % |
| Project overall | ≥ 80 % |

JaCoCo reports are produced in CI; falling below the threshold in the service packages fails the
build. Coverage is a floor, not a goal — chase behaviour, not 100 %.

`api/pom.xml` is authoritative for what is actually gated: `session`, `sync` and `analytics` at
90 %; `routine`, `export`, `auth`, `security`, `user`, `exercise`, `exercise.catalog`, `measurement`,
`symptom`, and `account` at 85 %; and the whole bundle at 80 %. `account` (`com.reprise.account`) has
active code and is gated at 85%. `security/crypto` has its own 85 % exact-package include; `com.reprise.security`
alone does not cover a sub-package. The controller row is a convention rather than a gate: no rule keys
on controller classes.

> [!WARNING]
> JaCoCo `PACKAGE` rules match exact package names, never prefixes. For example, gating `com.reprise.exercise`
> does not gate `com.reprise.exercise.catalog`, and `com.reprise.security` does not gate
> `com.reprise.security.crypto`. Every sub-package requiring coverage must have its own explicit `<include>`
> rule in `api/pom.xml`.

**Not tested:** getters and setters, MapStruct-generated mappers, `@Configuration` classes,
Lombok-generated code, DTO records, `RepriseApplication.main`.

---

## Frontend Tests

| Type | Tooling | Coverage |
|---|---|---|
| Unit | Vitest | `lib/uuidv7`, `db/schema`, `db/outbox` merge rules, `db/conflicts` routing, `db/sync` push/pull, `api/client` single-flight refresh and its `download`/multipart handling, `api/problem` |
| Component | Testing Library | `RoutineEditorPage`, `RoutinesPage`, `OfflineIndicator`, `ConflictBanner` selection flow, `LoginPage`/`RegisterPage` deliberately left to Playwright |
| E2E | Playwright | offline journey: sign in → create a routine offline → close and reopen the tab, still offline → reconnect → sync drains → a second browser context sees the row → that same server copy downloads as a `SUMMARY` CSV, carrying its attachment name and the fourteen-column header |

`web`'s coverage gate is 80 % lines overall, 85 % on 22 critical paths in `web/vite.config.ts` (`src/db/**`,
`src/api/**`, `src/theme/**`, and `src/features/` subdirectories: `session`, `exercise`, `place`,
`routine`, `sync`, `equipment`, `units`, `progression`, `stats`, `balance`, `recovery`, `measurement`, `apitoken`,
`invite`, `reminder`, `assistants`, `auth`, `share`, `symptom`).
Running the journeys locally needs Postgres and the API on `:8080` with test-sized rate budgets and
the preview origin allowed: start the API with `APP_AUTH_CLIENT_ATTEMPTS=300`,
`APP_AUTH_ACCOUNT_ATTEMPTS=300` and `APP_CORS_ALLOWED_ORIGINS=http://localhost:4173`, then run
`cd web && npm run test:e2e` (the tests use the production preview server on port 4173; the `e2e-browser`
job in `.github/workflows/ci.yml` has the complete environment).

Every journey runs twice, on `chromium` and on `webkit-iphone` (WebKit, `devices['iPhone 15']`). Network loss is `context.setOffline(true)`; WebKit cannot navigate under it, so reopening uses `gotoOffline` (API cut only) there, and `offline-shell.spec.ts` kills its own preview server to prove the worker serves a never-visited URL on both engines. iOS checks: `ios-touch` (synthetic TouchEvents), `ios-layout` (CDP safe-area inset on Chromium; a 393×323 auth viewport on WebKit), `ios-emulation`.
The most critical scenario: mutations in the queue must survive the browser tab being closed and reopened while offline. Module layout:
[Folder Structure — web/](reprise-folder-structure.md#web--react-pwa).

The Stats journey (`web/e2e/stats.spec.ts`) opens Recovery for the first time after disconnecting.
It follows the Today card and checks that keyboard activation of a back-map region focuses and
selects its muscle row. Recovery needs the synced mirror, not a previously opened detail screen.

The routine-sharing journey (`web/e2e/routine-share.spec.ts`, sub-project 47) uses two accounts:
A syncs a routine and creates a reusable seven-day link; B opens it signed out in a separate browser
context, signs in through `?share=`, returns to preview, accepts, and sees their own copy in the
editor and on Train. Global setup (`web/e2e/global-setup.ts`) seeds the first bootstrap administrator,
then creates an admin invite through REST to register the second account; reruns first try that
account's login. No account is inserted directly into the database. It runs with the existing
`npm run test:e2e` live-stack command.

The update-routine journeys (`web/e2e/update-routine.spec.ts`, sub-project 50) seed a routine and a
completed session from it over REST, update the routine offline from the session and assert the
server copy after the drain (structure from the session, reps, rest and starting weight kept), and,
in a second test, rename the routine over REST while the phone is offline to assert the conflict
banner offers both copies.

The per-set routine targets journey (`web/e2e/per-set-targets.spec.ts`, sub-project 51) creates a
routine offline in the editor with 12/10/8 reps and 60/70/80 kg starting weights (fill-down tested
on each column's first commit), reconnects and awaits sync, asserts the API copy holds the arrays,
starts a session on Today, logs 62.5/72.5/80 kg, completes it, and starts a second session from the
routine to prove history weights (62.5/72.5/80) win while reps remain 12/10/8. Drift between the
TypeScript and Java session composition engines is guarded by the shared contract fixture
`contract/session-from-routine-per-set.json`, executed by both
`SessionDraftFactoryTest` and `compose.test.ts`.

The per-set finish and pyramid progression journey (`web/e2e/per-set-targets.spec.ts`, sub-project 52)
extends this: a 12/10/8 routine created offline at 60/65/70 kg starting weights; starts and asserts
the session header reads the frozen plan `12 / 10 / 8`; logs every set at its reps and completes;
verifies the Save as routine sheet shows `12 / 10 / 8`; starts a second session to assert pyramid
progression advances each set one step to 62.5 / 67.5 / 72.5 kg with the reason line `+2.5 kg each set`.
Unit suites across API, web, and MCP cover V30 session plan freezing, `judgePyramid` / `prescribe` /
deload mechanics, and Save as routine per-set rep preservation via the shared `routine-from-session.json`
contract fixture.

The logging-polish, accounts and reminders suite (sub-project 53) guards log-time personal record
detection against server drift through the shared contract fixture
`contract/personal-records.json`, read by both `PersonalRecordContractTest`
(`com.reprise.analytics`) and `web/src/features/session/records.test.ts` across `MAX_WEIGHT`,
`MAX_REPS`, `EST_1RM` (1–12 reps), `MAX_DURATION` and `MAX_DISTANCE`. Three Playwright journeys
cover the new end-to-end flows on `chromium` and `webkit-iphone`: `web/e2e/session-polish.spec.ts`
(quick-start session that starts a rest timer after each set, tags a warm-up, logs a personal record
against seeded history and renders the finish summary), `web/e2e/invites.spec.ts` (administrator
creates an invite on `/settings/invites` and a second browser context registers through
`/register#code=`), and `web/e2e/change-password.spec.ts` (submits a wrong current password for an
inline refusal without signing out, then changes the password and remains signed in).

Share Vitest tests cover email/link modes, one-time link display, incoming online/offline states,
accept/decline, signed-out return (with consent precedence), unavailable links and navigation after
a successful accept even if `pullAfterWrite` fails. Starting-weight tests cover lb-to-kg entry,
draft preservation and composition precedence; MCP tests cover validation and kept-entry retention.

## MCP Server Tests

The `mcp` module is tested with Vitest, in the Node environment, with coverage measured by v8 and a
gate of 85 % lines (`src/index.ts`, `src/testing/**`, the generated `src/api/types.ts` and test files
are excluded). The line-coverage number is a floor, not the argument: the tests below exist because
each pins a behaviour a model or an operator relies on.

> [!NOTE]
> MCP tests run strictly in-memory without network access or live API dependencies. `RepriseClient`
> takes `fetch` as a constructor argument, so client, startup, and tool tests inject a fake. Tool tests
> drive the real server through an in-memory client/server pair from the MCP SDK (`src/testing/harness.ts`),
> verifying schema rejection, JSON-RPC protocol flows, and tool responses in isolation without a running API.
> The REST contract is guarded on the other side by `api` integration tests and `check:types-current`.


- Zod schema validation per tool: invalid input must never reach the REST call.
- A call whose token lacks the scope turns `403` into a text error naming the scope; `401`, `404`,
  `429` (with `Retry-After`, never retried), `5xx` (one retry, reads only), network failure, refused
  redirects and unreadable bodies each have their own message, and none echoes raw JSON or the token.
- A tool whose scope is absent is **absent from the tool list** — not merely failing, but never
  offered ([MCP Server](reprise-mcp-server.md#authentication-and-authorisation)).
  `get_progression` accepts `exerciseName` only when the token also holds `exercises:read`.
- Startup: configuration errors, a single scope discovery call, each exit code, and redaction of the
  token from stderr; stdout is never written.
- Name resolution: exactly one exact match proceeds; ambiguity, no match and an unfinished five-page
  search return candidates as a normal result.
- Write tools: a preview performs no `POST` (the exceptions are the two server-composed previews,
  `create_session_from_routine` and `create_routine_from_session`, whose `dryRun=true` `POST` stores
  nothing); preview and write send the same payload and the write
  reuses the preview's id; an ambiguous or unmatched exercise or place name sends nothing; a by-name
  field is rejected with zero fetches when its scope is absent, and a tool is absent without its
  required scopes (`complete_workout_session` also needs `sessions:read`); a write is never retried
  after a `5xx`, a network error or a `429`; `409` duplicate and version-conflict wording, including
  the one diagnostic re-read; `403 FEATURE_DISABLED` wording; results are formatted from the response.
  On the `api` side `McpWriteFlowIT` proves owner scoping with a second user, the duplicate `409`
  and the switch. A real stdio run against a local HTTP stub (preview, write with the returned id,
  repeat) is a manual step before pushing, not part of the gate.

---

## Android Tests

The Android app (`mobile/android/`) follows the same TDD rule. The rules it shares with `web` are
pinned by the cases in [`contract/`](../contract/README.md).

| Layer | Tooling | What it pins |
|---|---|---|
| `core` | JUnit 5, plain JVM | Conflict routing, outbox merge and problem parsing, each run against the shared cases in `contract/` that `web`'s tests read too; the generated API models |
| `app`, JVM | JUnit 4, Robolectric (SDK 36, 412×915 dp), Compose UI test, MockWebServer, Turbine | Room DAOs and the identity rule, the sync engine (401 → refresh → retry, 409, 429, network loss mid-push), conflict resolution, every screen's copy, focus, IME actions (including a real Enter key) and failure lines, the update check and its checksum |
| `app`, device | AndroidJUnitRunner on the emulator | The Keystore cipher, the Room migration harness, and 17 journeys against a local API |

**Gate** (`./gradlew check koverVerify`, the command CI runs): Kover holds 80 % lines over
`core` and `app` together, 85 % on `core`, and 85 % on the spine variant (`com.reprise.app.data`,
`.auth`, `.conflict`, `.session`, `.place`, `.settings`, `.routine`, `.exercise`, `.share`,
`.stats`, `.recovery`, `.measurement`, `.reminder`, `.tools` and `.symptom`). Room's generated
`*_Impl` classes are excluded, and so is `KeystoreCipher`, which only a device can run and its own
device test covers. Android Lint runs with warnings
as errors; ktlint runs through Spotless with a 120-column limit. Robolectric waits use wall-clock
helpers (`AuthRig.await`, `awaitText`), for the same reason `web`'s tests wait for the outcome
rather than the click. Code that has to run under Robolectric avoids native-only AndroidX helpers:
`androidx.graphics.path`'s `PathHitTester` fails there with `UnsatisfiedLinkError`, so the recovery
map hit-tests through `android.graphics.Region` and its test runs under `GraphicsMode.NATIVE`.

**Journeys** (`app/src/androidTest/.../journey/`, not in CI):

- `SignInSyncJourney`: a fresh phone signs in with the keyboard's Enter key; the first sync brings
  the server's rows down.
- `OfflineReconnectJourney`: airplane mode on; a queued write waits, and the sign-out dialog names
  it; airplane mode off; the write reaches the server exactly once.
- `ConflictJourney`: a second client renames a place behind the phone's back. The sheet opens,
  ignores the system back key, and "Keep theirs" settles it on the server's copy.
- `LogOfflineJourney`: a routine created on the server syncs down; airplane mode on; the routine is
  started from Today, every set is logged (one with its reps changed) and the session completed;
  airplane mode off; the server holds the session COMPLETED, every set with its weight and reps.
- `RestLockedJourney`: a set logged under a 10-second rest, then the screen is put to sleep
  (`KEYCODE_SLEEP`). The exact alarm fires and "Rest over" is posted, naming the next set; read from
  `NotificationManager`'s active notifications.
- `SetConflictJourney`: another client changes a logged set's weight while the phone, offline, logs
  the next set. On reconnect the sheet shows the per-set row ("Bench press, set 1" with each copy's
  value), and "Keep theirs" settles it on the phone and on the server.
- `RoutineOfflineJourney`: create a routine offline, reconnect, and the server holds it with its
  per-set targets.
- `SaveAsRoutineJourney`: complete a session, save it as a routine offline, start a session from it.
- `SharedLinkJourney`: create a link on account A, send the `VIEW` intent on account B, preview,
  add; the copy is in the editor with its weights cleared.
- `ReorderJourney`: hold an entry and drag it, then save, and the order is kept after a pull.
- `StatsUnsyncedJourney`: log a session offline; the Stats tab counts the unsynced session and has no
  board row for it; airplane mode off; reconnect while Stats remains open, and the new record appears
  on the board and the unsynced notice disappears.
- `MeasurementJourney`: add a body measurement (weight and waist) and verify the list row and the
  weight trend chart; edit the weight; verify the updated trend description and list row.
- `BalanceOfflineJourney`: a completed session syncs to the server; airplane mode on; open Stats and
  navigate to Muscle balance; the phone computes and draws muscle bars (e.g. Chest, Shoulders,
  Triceps) offline from its local mirror.
- `SymptomOfflineJourney`: a bench session is open when signal is lost; an entry with a new issue is
  recorded from the exercise's Focus detail; airplane mode off; the issue syncs first, the entry after
  it, and no "Waiting for linked record" appears.
- `ReminderJourney`: reminders are turned on with a schedule two minutes ahead in the account's zone;
  the inexact alarm fires and posts the "Time to train" notification with body "Open Reprise to start
  your next session"; the local test notification posts immediately.
- `ExportImportJourney`: export completed sessions as CSV through Android's CreateDocument picker into
  Downloads, and import a Strong CSV file with an unresolved exercise name that is linked/created.
- `DeletionJourney`: request account deletion with password on Your data and account; verify the
  scheduled deletion banner is displayed across all five tabs; cancel deletion from Stats and verify the
  banner disappears and the server request is cleared.

Every journey signs in through the screen, which lands on Train; sync state is read on the Settings
tab. The session journeys first delete any open session the account holds on the server, so Today's
"still open" guard never stands in the way.

They need a real Postgres and a real API, on the dev profile:

```bash
docker run -d --rm --name reprise-journey-pg -e POSTGRES_DB=reprise -e POSTGRES_USER=reprise -e POSTGRES_PASSWORD=reprise -p 5433:5432 postgres:18-alpine
```

```bash
APP_AUTH_CLIENT_ATTEMPTS=1000 APP_AUTH_ACCOUNT_ATTEMPTS=1000 DB_URL=jdbc:postgresql://localhost:5433/reprise BOOTSTRAP_INVITE_CODE=journey-bootstrap ./mvnw -pl api spring-boot:run -Dspring-boot.run.profiles=dev
```

The two `APP_AUTH_*` variables raise `app.auth.client-attempts` and `app.auth.account-attempts` for
this local API only. Each journey signs in on the screen and the rig logs in for its own calls, and
the default of 5 per client address per 15 minutes refuses the rest of a full run with 429. Restart
the API to clear the counters.

The emulator is the AVD `reprise-api37` (check with `adb devices`; start it headless if needed):

```bash
$ANDROID_HOME/emulator/emulator -avd reprise-api37 -no-window -no-audio -no-snapshot-save -gpu swiftshader_indirect
```

```bash
cd mobile/android && ./gradlew :app:connectedDebugAndroidTest
```

Journeys only: add `-Pandroid.testInstrumentationRunnerArguments.package=com.reprise.app.journey`.

The first run registers `journey@reprise.test` with the bootstrap code. To use another account,
pass the instrumentation arguments `journeyEmail`, `journeyPassword` and `journeyInvite`
(`-Pandroid.testInstrumentationRunnerArguments.journeyEmail=…`). Read the results from
`app/build/outputs/androidTest-results/connected/debug/*.xml`: the Gradle summary is not enough on
its own.

Three platform rules shape the rig. Each one failed a run before it was handled:

- **The emulator's host, `10.0.2.2`, is a private address.** From API 37 reaching one takes the
  runtime permission `ACCESS_LOCAL_NETWORK`. The debug manifest declares it and the rig grants it.
  For a hand-run debug build, grant it once per install:
  `adb shell pm grant fyi.reprise.app android.permission.ACCESS_LOCAL_NETWORK`.
- **An app with nothing on screen has no network** from API 35 (`blocked=APP_BACKGROUND`), and that
  includes the instrumentation's own calls. The rig reaches the API only after the activity opens.
- **Compose UI test pulls Espresso 3.5, which crashes on API 37** (`InputManager.getInstance` is
  gone). `espresso-core` 3.7.0 is pinned for `androidTest`.

A real phone is tested by hand on a signed release APK, not with these journeys. They can still
run on a phone over USB debugging, with
`adb reverse tcp:8080 tcp:8080` and `-Preprise.apiBaseUrl=http://localhost:8080/api/v1`; localhost
needs no permission.

---

## CI Execution Order

```
1. ./mvnw spotless:check checkstyle:check   # fast feedback
2. ./mvnw test                              # unit + slice, Surefire (*Test.java)
3. ./mvnw verify                            # + integration tests, Failsafe (*IT.java)
4. cd web && npm run test:coverage          # Vitest, coverage enforced (independent of 1-3)
5. cd web && npm run test:e2e               # Playwright, needs 2 and 4 to have passed
6. cd mcp && npm run test:coverage          # Vitest, 85 % lines (independent of 1-5)
```

Steps 2 and 3 overlap deliberately: `./mvnw verify` re-runs Surefire before Failsafe, since Maven's
lifecycle is cumulative — there is no way to run only the `*IT` classes without also running the
phases before them. The `jacoco-maven-plugin` binds its `report` and `check` goals into `verify` as
well, so coverage is measured and the threshold enforced in the same step. Step 4 is not sequenced
after 1–3 in CI: the `web` job has no dependency on `api`, since `npm run test:coverage` alone does
not exercise the API, and running it in parallel is the whole reason it costs nothing extra.

All six run on pull requests, each only when its inputs changed; on `main` only step 6 re-runs
(the `mcp` job saves its npm cache there). The Android gate (`./gradlew check koverVerify`, the
`android` job) runs on pull requests that touch `mobile/android/`, `contract/` or
`docs/openapi.json` and not on `main`
([CI/CD — Path filters](reprise-cicd.md#path-filters-and-actions-minutes)). Step 5 additionally
needs a live Postgres and a real API on the dev profile, which is why it waits on 2 and 4. Full workflow definitions: [CI/CD](reprise-cicd.md).
