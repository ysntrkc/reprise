# Reprise — Technical Specification

> **Reprise docs** · [README](../README.md) · [Requirements](reprise-requirements.md) · **Specification** · [Folder Structure](reprise-folder-structure.md) · [Database Schema](reprise-database-schema.md) · [API Endpoints](reprise-api-endpoints.md) · [MCP Server](reprise-mcp-server.md) · [Testing](reprise-testing-strategy.md) · [CI/CD](reprise-cicd.md) · [Environment](reprise-environment-config.md) · [Toolchain](reprise-toolchain.md) · [Docs index](README.md)

## At a glance

- Spring Boot controllers call feature services; repositories own database queries.
- The PWA owns offline drafts, mirrored reads and an outbox; the API is the sync target.
- The MCP server calls REST with scoped tokens and has no database access.
- Cross-feature reads use published ports such as SessionReader and RoutineTemplate.
- Optimistic versions, owner checks and retained tombstones protect training history.
- Symptom text is encrypted in a JPA converter; token writes have a separate kill switch.
- Caddy serves the PWA and media and routes API, MCP and discovery requests.

## Contents

- [1. System Architecture](#1-system-architecture)
- [2. SOLID in Practice](#2-solid-in-practice)
- [3. Data Model](#3-data-model)
- [4. API Specification](#4-api-specification)
- [5. Clean Code Guidelines](#5-clean-code-guidelines)
- [6. Security Specification](#6-security-specification)
- [7. Configuration Management](#7-configuration-management) · [8. Frontend modules](#8-frontend-modules) · [9. Android app](#9-android-app)

**Version** 1.0 · **Date** 10 August 2026
**Stack** Java 25 · Spring Boot 4.1 · PostgreSQL 18 · React 19
**Companion document** [Requirements v1.0](reprise-requirements.md)

This document defines *how* Reprise is built. For *what* it does, see the
[Requirements](reprise-requirements.md).

---

## 1. System Architecture

### 1.1 High-Level Architecture

```mermaid
flowchart TD
    PWA["React PWA: Dexie mirror + outbox"] <-->|"HTTPS /api, JWT"| Edge["Caddy: TLS, bundle, /media"]
    Assistants["AI assistants"] <-->|"/mcp, OAuth or personal token"| Edge
    Edge <-->|"/mcp"| MCP["MCP server"]
    MCP <-->|"scoped REST"| Filters["API security filters"]
    Edge <-->|"/api"| Filters
    Filters --> Controller --> Service --> Repository --> DB["PostgreSQL 18"]
    Service --> Mapper["MapStruct"]
    Service --> Metrics["Progression metrics / export composition"]
    Service --> Events["After-commit mail"]
    Jobs["Catalogue import, cleanup, account purge"] --> Service
```

*The MCP server is not a privileged component: it has no database access and connects to the API as
an ordinary client with a limited scope. See [MCP Server](reprise-mcp-server.md).*

### 1.2 Layer Responsibilities

| Layer | Responsible for | Does not |
|---|---|---|
| Controller | HTTP mapping, DTO validation, status-code selection, reading `If-Match` | Execute business rules, touch the database, return entities |
| Service | Business rules, transaction boundaries, event publication, DTO conversion | Know HTTP concepts, see `ServletRequest` |
| Repository | Data access, queries, Specifications | Hold business rules, produce DTOs |
| Mapper | Entity ↔ DTO conversion | Fetch data, compute |
| Security | Authentication, scope checks, field encryption | Know business rules |
| Event listener | Password-reset and account-deletion mail after commit | Perform scheduled purge, calculate records or block the main operation |

### 1.3 Package Structure

Package-by-feature layout. Each feature carries its own controller, service, repository, entity,
DTO and mapper classes. Keeping related classes together preserves package-private boundaries.

```
com.reprise
├── common/       BaseEntity, SyncableEntity, CursorPage, UUIDv7, cursor codec
├── config/       Security, JPA, OpenAPI, Cache, Async, Scheduling
├── security/     JWT, API-token filter, scope evaluator, field encryption
├── exception/    GlobalExceptionHandler, domain exceptions, ErrorCode
├── user/  auth/  exercise/  place/  routine/  session/
├── measurement/  symptom/   analytics/  export/  importer/
├── sync/  account/  apitoken/  oauth/  notification/
└── RepriseApplication.java
```

No package is created before it is needed. There are no general-purpose `strategy/`, `factory/` or
`util/` buckets; strategy and factory classes live under the feature they belong to. Full tree with
per-package justification: [Folder Structure](reprise-folder-structure.md).

### 1.4 Design Pattern Map

| Pattern | Where | Why it is needed |
|---|---|---|
| Repository | All data access (Spring Data JPA) | Separates query logic from services; testability |
| Strategy | `analytics.metric` — `TopSetWeightMetric`, `EstimatedOneRepMaxMetric`, `TotalVolumeMetric`, `DurationMetric`, `DistanceMetric` | Genuinely different algorithms for the same operation, and more will be added |
| Composition | `export.writer.CsvEncoder`, `SessionJsonRenderer` and `FlatJsonRenderer` (symptoms, measurements) | CSV generalises because each resource supplies a flat row shape and columns; JSON stays resource-specific because session JSON is hierarchical while measurement JSON is flat. Each export service uses an exhaustive `ExportFormat` switch, so adding an enum value fails compilation until every resource handles it. `CsvEncoder` is neither Strategy nor Template Method: it has no subclasses and owns no export lifecycle. |
| Factory | `ProgressionMetricFactory` | Resolves an enum to the right metric strategy. Spring injects `List<ProgressionMetric>` and the factory indexes it, validating the index is total — every `MetricType` covered — at construction, failing the context at startup rather than a request later |
| Builder | `SessionSearchCriteria` | Eight optional fields; constructor parameter lists become unreadable. `WorkoutSessionResponse` is a plain record constructed by MapStruct and carries no builder of its own. |
| Domain Event | `DeletionNotice` | Requesting or cancelling account deletion sends mail after commit; `AccountPurgeJob` runs the scheduled purge independently. Session completion publishes no record-calculation event: personal records are derived on read and analytics has no cache. |

Patterns deliberately absent: Decorator (no runtime wrapping), Chain of Responsibility
(Bean Validation covers validation), Visitor (no entity hierarchy traversal), and Singleton
(Spring manages bean lifecycles). Template Method adds no value to the resource-specific export
services: no shared pipeline repeats across multiple implementations. `CsvEncoder` is composition,
with no subclasses or export lifecycle. PDF reads progression; account archives fetch all account
resources directly.

## 2. SOLID in Practice

### 2.1 Single Responsibility (S)

Each service owns exactly one aggregate. `WorkoutSessionService` manages sessions, their exercises
and their sets — these live and die together. `com.reprise.analytics`'s progression and record services, `ProgressionService`
and `PersonalRecordService`, only read. `TrainingSummaryService` also derives its values on read.
Personal records are recomputed from `SessionReader#eligibleSets` on every call so they cannot drift.

The structure deliberately avoided: a single `TrainingService` that saves sessions, computes records
and generates reports. That class would change for three different reasons.

### 2.2 Open/Closed (O)

Adding a progression metric requires writing a class implementing `ProgressionMetric` and adding a
value to the `MetricType` enum. The factory, service and controller are untouched. Export formats
are intentionally different: each resource's exhaustive `ExportFormat` switch must be updated.
The metric interface and factory:

```java
public interface ProgressionMetric {
    MetricType type();
    Optional<BigDecimal> valueFor(List<SetEntry> sessionSets);
}

@Component
public class ProgressionMetricFactory {
    private final Map<MetricType, ProgressionMetric> byType = new EnumMap<>(MetricType.class);

    public ProgressionMetricFactory(List<ProgressionMetric> metrics) {
        metrics.forEach(metric -> byType.put(metric.type(), metric));
        List<MetricType> missing = Arrays.stream(MetricType.values())
                .filter(type -> !byType.containsKey(type))
                .toList();
        if (!missing.isEmpty()) {
            // A MetricType with no registered strategy is a wiring bug, not client input,
            // and is caught at context startup rather than at the first request for it.
            throw new IllegalStateException("No ProgressionMetric implementation for: " + missing);
        }
    }

    public ProgressionMetric forType(MetricType type) {
        return byType.get(type);
    }
}
```

`valueFor` takes one session's sets, not a whole exercise history — the caller (`ProgressionService`)
groups by session and folds each group. `forType` has no unreachable else-branch to test: the
constructor above has already made an incomplete index impossible.

### 2.3 Liskov Substitution (L)

Every `ProgressionMetric` implementation returns `Optional<BigDecimal>` for one session's sets, in
the same shape regardless of which exercise it is given, and none throws where another returns: a
metric that cannot be computed for the sets it was given answers `Optional.empty()`, so asking
`DURATION` of a barbell press yields an empty series, never a 400 and never a fabricated zero. An
implementation that threw "I am not suitable for this exercise" would force callers to know which
strategy was active, making substitution impossible.

### 2.4 Interface Segregation (I)

Session access is split into two interfaces:

```java
public interface SessionReader {
    WorkoutSessionResponse get(UUID userId, UUID sessionId);
    CursorPage<WorkoutSessionSummary> list(UUID userId, SessionSearchCriteria criteria);
}

interface SessionWriter {
    WorkoutSessionResponse create(UUID userId, CreateSessionRequest request);
    WorkoutSessionResponse replace(
        UUID userId, UUID sessionId, int ifMatch, ReplaceSessionRequest request);
    WorkoutSessionResponse patch(
        UUID userId, UUID sessionId, int ifMatch, PatchSessionRequest request);
    WorkoutSessionResponse complete(
        UUID userId, UUID sessionId, int ifMatch, CompleteSessionRequest request);
    WorkoutSessionResponse reopen(UUID userId, UUID sessionId, int ifMatch);
    void delete(UUID userId, UUID sessionId, int ifMatch);
}
```

`replace` and `patch` implement `PUT` and `PATCH`; `complete` and `reopen` implement the
session state transitions. The excerpt shows the aggregate read/write split; `SessionReader` also
publishes last values, ownership checks, eligible sets, summary rows and export rows.

`WorkoutSessionService` implements both interfaces. `SessionReader` is public and serves routines,
analytics, export, symptom reference validation and sync. `SessionWriter` remains package-private.
Consumers that read sessions do not need the write surface.

### 2.5 Dependency Inversion (D)

Services depend on interfaces, not concrete classes: repository interfaces, strategy interfaces,
`Clock`. The catalogue import job depends on an `ExerciseCatalogSource` interface rather than concrete
feed clients (`FreeExerciseDbClient`, `WgerClient`); each source runs in isolation, producing
normalised `CatalogEntry` records, and tests use file-backed implementations that never reach the network.

The same principle at the top level: the MCP server depends on the published REST contract, not on
internal structure.

## 3. Data Model

### 3.1 Entities and Common Columns

All primary keys are UUIDv7 and can be generated client-side, so a record created offline keeps its
identity after sync. Because UUIDv7 is time-ordered, it avoids the index-page fragmentation that
random UUIDs cause on the primary-key index.

| Column | Type | Where | Purpose |
|---|---|---|---|
| `id` | uuid | All tables except `api_token_scopes` and `oauth_grant_scopes` (composite keys) | UUIDv7 primary key |
| `created_at` / `updated_at` | timestamptz | All tables except `refresh_tokens` and `password_reset_tokens` (no `updated_at`) and both scope join tables (neither) | Audit trail, UTC |
| `version` | integer | Synced tables | Optimistic locking |
| `deleted_at` | timestamptz | Synced tables | Tombstone; kept until an age-based purge exists (planned at 90 days, no job yet) |
| `client_updated_at` | timestamptz | Synced aggregate roots only (`routines`, `workout_sessions`, `places`, `symptom_entries`, `symptom_issues`) | Client-side mutation time, used in conflict resolution; child rows sync with their aggregate. `body_measurements` maps `version`/`deleted_at` but has no client mutation time or change-feed membership. |
| `client_stamp_version` | integer | The same five roots | The row version that stored the current `client_updated_at` (V33); shows whether a later unstamped write has moved the row on |
| `client_mutation_id` | uuid | The same five roots | Nullable id of the write that stored the stamp (V34, no backfill); a stamped write without an id clears it. The version proves freshness, this id proves authorship |

### 3.2 Relationships

```
users ─┬─< refresh_tokens
       ├─< api_tokens ─< api_token_scopes
       ├─< oauth_grants ─┬─< oauth_grant_scopes
       │                └─< oauth_tokens
       ├─< places
       ├─< exercises              (owner_id NULL = global catalogue)
       ├─< routines ─< routine_exercises >─ exercises
       │      └─< routine_shares >─ users
       ├─< workout_sessions ─< session_exercises ─< exercise_sets
       ├─< body_measurements
       ├─< symptom_issues ─< symptom_entries ─ related_session_id / related_exercise_id (optional)
       ├─< push_subscriptions      reminders
       └─< invites
```

Column-level detail, indexes and migrations: [Database Schema](reprise-database-schema.md).

### 3.3 Schema Decisions

| Decision | Rationale |
|---|---|
| Catalogue and custom exercises share one table, separated by `owner_id` | Two tables would force a UNION on every query and split foreign keys in two; `exercises.source` (`FREE_EXERCISE_DB`, `WGER`, `USER`) and uniqueness on `(source, external_id)` isolate feeds |
| Attribution columns (`license_code`, `license_author`, `source_url`) | Public-domain and custom exercises keep nulls; per-row Creative Commons attribution is stored for wger |
| `primary_muscles` as `text[]` rather than a join table | Muscle groups are a small fixed set; a GIN index is fast enough and a join adds no value |
| `instructions` as `jsonb` | An ordered array of strings; normalising it buys no query capability |
| `reps` and `reps_label` as separate columns | Expressions like `8/leg` must not corrupt numeric metrics, so the numeric value is kept apart |
| `weight_kg` always in kilograms | Unit conversion is a presentation concern; one unit in the database means no ambiguity in calculations |
| `per_side` boolean | Total volume doubles the stored load for per-side sets (BR-14), including in the session headline. Top set weight and estimated 1RM use the stored weight without doubling. |
| No `ON DELETE CASCADE` | Deletion goes through an auditable purge pipeline; silent cascades are not wanted |
| Symptom description as `bytea`, encrypted at the application layer | Special-category data; only the free text is encrypted so structural fields stay queryable |

## 4. API Specification

### 4.1 General Rules

- Base path `/api/v1`. Versioning is in the path; header-based versioning complicates caching and
  debugging.
- Resource names plural and kebab-case: `/workout-sessions`, `/body-measurements`.
- List endpoints use cursor pagination; offset pagination is incompatible with incremental sync.
- `If-Match` is mandatory on mutable resources.
- Errors follow RFC 9457 Problem Details; every error response carries `code` and `traceId`.

### 4.2 Endpoint Inventory

The complete list lives in [API Endpoints](reprise-api-endpoints.md). Resource groups and
authorisation summary:

| Resource group | Endpoints | JWT | API token scope |
|---|---|---|---|
| `/auth` | 6 | Partial | — (DENIED) |
| `/invites` | 3 | Yes (`ADMIN`) | — (DENIED) |
| `/users` | 3 | Yes | — (DENIED) |
| `/places` | 3 | Yes | `places:read` on `GET /places` only; `POST` and `PATCH` DENIED |
| `/exercises` | 6 | Yes | `exercises:read`, `exercises:write` |
| `/routines` | 8 | Yes | `routines:read`, `routines:write` |
| `/routines/{id}/shares`, `/routine-shares` | 9 | Yes | — (DENIED) |
| `/workout-sessions` | 10 | Yes | `sessions:read`, `sessions:write` (`from-routine` included) |
| `/body-measurements` | 6 | Yes | `measurements:read`, `measurements:write` |
| `/symptoms`, `/symptom-issues` | 6 | Yes | Personal tokens only: `symptoms:read` for entry list/detail and the issue list, `symptoms:write` for entry `POST`/`PATCH`/`DELETE`; issue writes use JWT sync |
| `/analytics` | 3 | Yes | `analytics:read` |
| `/sync` | 3 | Yes | — (DENIED) |
| `/export`, `/import` | 7 | Yes | `sessions:read`, `sessions:write`, `measurements:read` (`/export/symptoms` and `/export/archive` DENIED) |
| `/account` | 2 | Yes | — (DENIED) |
| `/api-tokens` | 4 | Yes | `GET /current` accepts any authenticated token; management DENIED |
| `/oauth`, `/.well-known/oauth-authorization-server` | 8 | Partial | — (DENIED) |
| `/notifications` | 9 | Yes | — (DENIED) |

That API tokens cannot manage API tokens is deliberate: a compromised token cannot mint new
privileges for itself. Sync, share and account routes are denied to API tokens. Places allow only `GET /places`.

### 4.3 Error Response Format

```json
{
  "type": "https://reprise.io/errors/version-conflict",
  "title": "Version conflict",
  "status": 409,
  "detail": "Resource was modified by another client",
  "instance": "/api/v1/workout-sessions/018f5b10-…",
  "code": "VERSION_CONFLICT",
  "traceId": "6f1a2c9e4b7d",
  "serverVersion": 4,
  "serverState": { }
}
```

`serverVersion` is present on the `409` an `If-Match` check raises, and absent from the one a write
that lost a concurrent race raises — there both callers passed the check and the database refused
the loser afterwards, so nothing at that layer knows the winning version. **`serverState` is never
guaranteed.** Populating it requires the conflicting record, which only an endpoint owning that
aggregate can supply — the cross-cutting
`VersionConflictException` carries the version alone. Endpoints that return it say so explicitly;
everywhere else a client re-`GET`s the resource after a `409`. Sync is different: a version
mismatch there is a per-mutation conflict inside the push's `200`, carrying the server copy as
`serverPayload`, while the client keeps its own queued payload, so both versions of a training
record can be shown side by side ([Key Decision 2](../CLAUDE.md)). Not every conflict reason
carries a server copy. The example above shows the richest form, not the guaranteed one.

| Code | HTTP | Meaning |
|---|---|---|
| `VALIDATION_FAILED` | 400 | Bean Validation violation; the `errors` array carries per-field detail |
| `UNAUTHENTICATED` | 401 | Token missing, invalid or expired |
| `CURRENT_PASSWORD_INCORRECT` | 403 | Authenticated caller's current password re-check failed, for account deletion or a password change |
| `INSUFFICIENT_SCOPE` | 403 | The API token lacks the required scope |
| `FEATURE_DISABLED` | 403 | Feature flag is off |
| `RESOURCE_NOT_FOUND` | 404 | Resource does not exist or belongs to another user |
| `SHARE_NOT_AVAILABLE` | 404 | Share is unknown, unavailable or belongs to another addressee; source routine deleted |
| `VERSION_CONFLICT` | 409 | The `If-Match` version is stale |
| `DUPLICATE_RESOURCE` | 409 | Uniqueness violation (e.g. a second measurement on one date) |
| `BUSINESS_RULE_VIOLATION` | 422 | Business rule violated; `detail` names which one |
| `CANNOT_ACCEPT_OWN_SHARE` | 422 | Caller tried to accept their own share |
| `RATE_LIMITED` | 429 | Rate limit exceeded; `Retry-After` is sent |
| `INTERNAL_ERROR` | 500 | Unexpected failure; no detail to the client, logged with `traceId` |

Rules referenced by `BUSINESS_RULE_VIOLATION` are catalogued in
[Requirements §3.4](reprise-requirements.md#34-business-rules-and-validation).

### 4.4 Pagination and Filtering

The cursor is an opaque base64 value carrying the last record's sort key (date/id, name/id or
instant/id, depending on the list). Clients do not interpret it. Default page size is 50, maximum 200.

Filters arrive as query parameters and are translated into Specifications. An unrecognised filter
parameter is not silently ignored; it returns 400. Silent ignoring leads to clients displaying wrong
data without noticing.

## 5. Clean Code Guidelines

### 5.1 Naming

| Element | Rule | Example |
|---|---|---|
| Class | PascalCase with role suffix | `WorkoutSessionService` |
| Interface | Role name, no `I` prefix | `ProgressionMetric` |
| DTO | `*Request` / `*Response`, `record` | `CreateSessionRequest` |
| Method | Starts with a verb | `resolveExerciseNames()` |
| Boolean method | `is` / `has` / `can` | `isCompleted()`, `hasScope()` |
| Constant | UPPER_SNAKE | `MAX_MUTATIONS_PER_PUSH` |
| Test | `should_X_when_Y` | `should_return409_when_versionStale` |

Full table including database, frontend and MCP naming:
[Folder Structure — Naming Conventions](reprise-folder-structure.md#naming-conventions).

### 5.2 Method and Class Design

- Methods stay under 30 lines, classes under 300. A class that exceeds it is split; a method that
  exceeds it is extracted.
- Cyclomatic complexity at most 10, enforced by Checkstyle; exceeding it fails the build.
- At most 4 method parameters; beyond that they become a parameter object.
- Nesting depth at most 2; early return is preferred.
- Constructor injection is mandatory; `@Autowired` on fields is not used.
- Services never return `null`; they return `Optional` or throw a domain exception.
- Server business timestamps use an injected `Clock` so time can be frozen in tests. UUIDv7
  generation uses the system clock for identifiers.

### 5.3 Exception Handling

```
RuntimeException
└── RepriseException                  (abstract base, carries ErrorCode)
    ├── InvalidRequestException        → 400
    ├── ResourceNotFoundException      → 404
    ├── BusinessRuleException          → 422
    ├── VersionConflictException       → 409
    ├── DuplicateResourceException     → 409
    └── ForbiddenOperationException    → 403
```

`FEATURE_DISABLED` (403) has no exception: the security chain renders it before dispatch
(`SecurityProblemResponses`).

All exceptions are translated into Problem Details responses by a single `@RestControllerAdvice`.
Controllers contain no `try/catch`. Checked exceptions are caught at the outer boundary and wrapped
in a domain exception; they are never propagated up the call chain.

`ErrorCode` supplies the stable code, status and title. `GlobalExceptionHandler` chooses safe
detail text and `ProblemDetailsFactory` adds the instance and trace id. Error messages are not
localized; authentication and integrity failures hide sensitive cause details.

### 5.4 Logging Standards

| Level | Use | Example |
|---|---|---|
| ERROR | Unexpected, requires intervention | Catalogue import failed on all three attempts |
| WARN | Expected but noteworthy | Version conflict, failed login, rate limit |
| INFO | Significant business event | Account-deletion request received, scheduled job completed |
| DEBUG | `dev` profile only | Sync conflict-resolution decision |

Structured logging is used; parameterised calls rather than string concatenation. Never logged:
passwords, tokens, symptom descriptions, email addresses, whole request bodies.

## 6. Security Specification

### 6.1 Authentication Flow

Registration is invite-only: an `ADMIN` issues an invite, whose raw code is shown once and stored
only as a SHA-256 digest. The first account is bootstrapped from `app.auth.bootstrap-invite-code`,
which is accepted only while the `users` table is empty and creates an `ADMIN`.

```
POST /auth/login
  └─ bcrypt verification (cost 12)
     └─ access token  (JWT, HS512, 15 min)
        refresh token (random 256-bit, SHA-256 digest stored, 30 days)

POST /auth/refresh
  └─ digest match + expiry check + revocation check
     ├─ valid    → new pair issued, old one revoked (rotation)
     └─ a used token re-presented
        → the entire token family is revoked, logged at WARN

any authenticated request
  └─ signature + issuer + algorithm + expiry
     └─ the token's credentials_changed_at claim = users.credentials_changed_at
        ├─ equal     → the principal is admitted
        └─ otherwise → 401, in the same words as an expired token
```

A password change or a recovery stamps `users.credentials_changed_at` and sweeps every refresh
token, so both halves of a session end together: nothing can be renewed, and nothing already issued
is still accepted. The comparison is equality on a value that came from the row, not an ordering
against a clock, so it carries no skew and no boundary case. The lookup is cached in memory and
invalidated when the column is written; the deployment is a single instance (§4.1 of the
requirements), which is what makes an in-memory invalidation sufficient.

### 6.2 Authorisation

There are two identity types: an end-user session carrying a JWT, and an API token carrying scopes.
Both pass through the same `SecurityFilterChain` and resolve to `CurrentUser(userId, email, role)`.
An API token's authority set carries `SCOPE_<scope>` and never `ROLE_*`.

Resource ownership is enforced by filtering every query on the user id. An attempt to access another
user's record returns 404; returning 403 would leak the resource's existence.

Token authorization is evaluated fail-closed by `TokenRouteScopes` in the filter chain. The central
table maps `(HttpMethod, path pattern)` to the required scope or `DENIED` and is evaluated before
standard Spring Security rules (`permitAll`, `hasRole`, `authenticated`). Any unclassified route or
route marked `DENIED` returns `403 INSUFFICIENT_SCOPE`. Non-token requests (JWT or anonymous) proceed
through standard authorization rules. Token write requests under `*:write` scopes are additionally
gated by `app.features.mcp-write-tools`.

| Control | Where | How |
|---|---|---|
| Authentication | Filter chain | `ApiTokenAuthenticationFilter` (token) / `JwtAuthenticationFilter` (JWT) |
| Scope check | Filter chain | Central fail-closed `TokenRouteScopes` table evaluated before standard rules |
| Write kill switch | Filter chain / Security | `FeatureProperties.mcpWriteTools` gates token writes with `403 FEATURE_DISABLED` when off |
| Ownership | Repository query | `findByIdAndUserId(...)` pattern; cannot be skipped in the service layer |
| Version check | Service | `If-Match` value compared against the entity version |

Scope definitions and the MCP consequences: [MCP Server — Authentication and Authorisation](reprise-mcp-server.md#authentication-and-authorisation).

### 6.3 Data Protection

- Symptom free-text is encrypted with AES-256-GCM. Encryption happens inside a JPA
  `AttributeConverter`, so no service can accidentally persist plaintext.
- The converter has no row id or owner available as additional authenticated data. Someone with
  database write access but without the key can copy an existing valid ciphertext into another row,
  including another user’s row: a ciphertext transplant. They cannot forge new plaintext. This is an
  accepted residual risk for the current threat model, which centres on leaked dumps and lost
  backups. Binding ciphertext to `(id, user_id)` would require encryption outside the converter.
- Production receives `FIELD_ENCRYPTION_KEY` as an environment variable from the mode-`0600`
  `/opt/reprise/.env.prod` file through `deploy/compose.prod.yml`. The value must also be held
  outside GitHub and the host in the operator’s password manager; a database backup contains
  ciphertext, not its key.
- The envelope carries a key id so two keys can coexist. Rotation requires adding a new key,
  re-encrypting all affected rows, then removing the old key; the re-encryption job is not built.
  Replacing the only configured key in one step makes existing records unreadable. Procedure:
  [CI/CD — Secret Management](reprise-cicd.md#secret-management).
- Passwords use bcrypt cost 12. Password-reset tokens are single-use and valid for 30 minutes.
- The shared-routine object is a distinct DTO containing no weight, session, measurement or symptom
  fields. This is guaranteed by the type rather than by field-skipping during mapping, so a newly
  added field cannot leak automatically.

### 6.4 Input Validation

Validation is two-layered: Bean Validation at the DTO level (format, range, requiredness) and
business-rule validation in the service layer (state transitions, ownership, uniqueness). The first
checks syntax, the second checks meaning.

String bounds are field-specific: set notes are capped at 255 characters, rep labels at 20,
routine names at 120, symptom descriptions at 2000 and issue titles at 80. Routine descriptions
and routine/session exercise notes use unbounded text fields; they do not have a universal limit.

## 7. Configuration Management

### 7.1 Profiles

| Profile | Database | Logging | Swagger | Seed data |
|---|---|---|---|---|
| `dev` | Local Compose | DEBUG, text | On | Yes |
| `test` | Testcontainers | WARN | Off | Fixtures |
| `prod` | Compose + secrets | INFO, JSON | Off | No |

No default profile is defined; the application refuses to start without one. Accidentally reaching
production with `dev` settings is a silent and expensive failure.

### 7.2 Configuration Classes

Configuration binds to feature-owned types through `@ConfigurationProperties`. Validated types
reject missing or invalid values at startup; `BooleanPropertyGuard` checks security-sensitive
boolean spellings in production. For example, JWT settings use this record (its redacted
`toString` is omitted here):

```java
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
        @NotNull Duration accessTtl,
        @NotNull Duration refreshTtl,
        @NotBlank String issuer,
        @NotBlank String secret) { }
```

Complete property table: [Environment](reprise-environment-config.md#configuration-properties).

### 7.3 Secret Management

| Value type | Stored where | Read how |
|---|---|---|
| Hosts, ports, flags | `application-*.yml`, in the repository | Directly |
| Environment-varying, non-secret | Environment variable | `${VAR}` placeholder |
| Production passwords, keys, tokens | GitHub Environment secrets, copied to mode-0600 /opt/reprise/.env.prod | Environment variables passed by deploy/compose.prod.yml |
| CI requirements | GitHub Environment secrets | Only in the deploy job |

### 7.4 Feature Flags

There is no separate staging environment. The implemented switch is
`app.features.mcp-write-tools`, default `false`, bound to `FeatureProperties` and guarded by
`BooleanPropertyGuard` in production (literal true/false only). Production deployment sets it
`true`. It gates token writes, including OAuth-backed MCP calls, independently of JWT writes.

> [!IMPORTANT]
> A token with a `*:write` scope still receives `403 FEATURE_DISABLED` while the switch is off.
> Changing the switch requires an API restart. MCP scope discovery removes write tools after
> its cached discovery expires; a listed tool can therefore briefly receive that refusal.

Routine sharing and the symptom diary have no feature switch. Web Push requires configured VAPID keys.

---

## 8. Frontend modules

Moved here from `CLAUDE.md` on 2026-11-12, unchanged apart from link paths, so the brief every
session loads stays short. Each entry is the rule for one area of `web/src`.

- vite-plugin-pwa (Workbox) — service worker: precaches the offline shell, runtime-caches exercise
  images (`CacheFirst`, cache `exercise-images`, 200 only, 400 entries, 30 days; dev shows no
  images because Vite has no `/media` proxy), and answers every navigation request from the shell via
  a `NavigationRoute`: this is a single-page app, so precaching alone matches only the exact URLs in
  the manifest, and an offline navigation to `/routines` would match nothing and show the browser's
  own error page instead of the app — the app could not be reopened at any route without a network.
  `NavigationRoute` is not an exception to the no-`/api/`-caching rule below it: it matches only
  requests whose `mode` is `'navigate'`, which an API `fetch` call never is. Background Sync is
  deliberately not used: iOS Safari does not implement it, and iOS is the gym phone — a sync path that
  silently never runs on the primary device is worse than not having one.
- For the six types the change feed mirrors (routines, workout sessions, exercises, places,
  symptom entries, symptom issues), the read path is Dexie via `dexie-react-hooks`' `useLiveQuery`,
  not TanStack Query — a query cache and a Dexie table holding the same rows would be two caches of
  one truth, and every pulled page would then have to invalidate query keys to become visible.
  TanStack Query 5 carries reads that are genuinely server-only and never mirrored. The
  server-backed areas are analytics (`features/stats`) and body measurements
  (`features/measurement`); it was documented as serving authentication for three sub-projects,
  and it never had a caller at all.
- **Custom-exercise writes go straight to REST and never through the outbox.**
  `features/exercise/writes.ts` (create, edit, soft-delete) is a separate server-only write path.
  `SyncEntityType.EXERCISE` is `pushable = false`, so a mutation queued in the
  outbox would be refused `FORBIDDEN` and dead-lettered as 5a treats a permanent refusal. The path
  calls `ApiClient` directly, never the mirror and never the outbox. `writes.ts` itself calls no
  sync function; its two call sites (`routes/ExerciseEditorPage.tsx:150`,
  `routes/ExerciseDetailPage.tsx:62`) each
  await `pullAfterWrite` after a successful write, and `pullAfterWrite` (`db/sync.ts`) is what calls
  `runSync` — so the new row reaches the screen through the one `useLiveQuery` read path, but the
  trigger lives at the call sites, not inside `writes.ts`. `exercises` keeps exactly one writer: the
  pull in `db/sync.ts`.
- **`features/export/` is server-only in both directions.**
  Both panels live on `/settings/export`. The export side (`download.ts`, `ExportPanel.tsx`) reads
  the server's own copy of the history — mirroring it would be a second copy of what Dexie already
  holds — and PDF hides the profile control rather than sending a combination the API answers 400
  to. The import side (`importClient.ts`, `ImportPreview.tsx`) uploads a file, shows what it would
  do, and writes only when the user confirms; its rows are opaque to the client, because no preview
  is stored server-side and the confirm re-validates every row it is handed. A generic CSV the
  aliases cannot read (`needsColumnMap`), or one the user chooses to re-map (**Edit column map** on
  the preview), opens `ColumnMapStep` first: one picker per header with its samples, started from
  the server's own mapping (`columnMap.ts` holds the rules and the target list, which is the SUMMARY
  profile's columns). Preview stays off until a date, an exercise name and one measure are mapped,
  each column once; a duplicate marks both pickers and is never sent. Preview posts the same file
  again with `columnMap` as a JSON part (`importClient.preview`), and a server refusal shows through
  the ordinary problem path with the choices kept. Focus moves to the map's title when it opens and
  to the preview's summary when a mapped preview replaces it. A finished import is final, as on
  Android: foreign rows carry no session id, so **Import history** and **Edit column map** stay off
  once the result shows, and a new import starts from the file picker. Sessions ARE mirrored,
  so `ImportPreview` awaits `pullAfterWrite` after a successful confirm, exactly as the
  custom-exercise call sites do — the same division holds here: the client module calls no sync
  function, the call site does.
  Two mechanics are easy to undo by accident. `ApiClient` carries **`download` beside `request`**:
  `request` reads every response as text and `JSON.parse`s it, which a PDF does not survive and
  which drops `Content-Disposition`, while a hand-rolled `fetch` would bypass the single-flight
  token refresh and simply fail on a stale token. And `send` **must not set `Content-Type` for a
  `FormData` body** — the browser owns the multipart boundary, and a hand-set header has none, so
  `@RequestPart("file")` finds no part at all.
- **Analytics and body measurements are server-backed, non-mirrored areas.**
  `features/stats/` fetches `GET /analytics/progression` and `GET /analytics/personal-records`
  through TanStack Query: sub-project 9 put the arithmetic in Java so that one copy of it exists,
  and a chart is read after the fact rather than computed mid-set — unlike last values and weight
  inference, which do work with no network. What survives a lost connection is what was already
  loaded this launch, shown with an "as of" time; a chart never loaded says it needs a connection.
  Nothing in this feature writes to IndexedDB; it reads one thing from it, the outbox's
  unsynced-session count, and says so on screen because the server's numbers lag it.
  `features/measurement/` reads with TanStack Query and writes through `ApiClient` directly;
  measurement delete now asks first, inside the edit sheet. Offline writes are refused, and there is
  no Dexie table, outbox entry or `pullAfterWrite`.
  The query cache is one `QueryClient` per signed-in user (`api/QueryScope.tsx`), not a shared
  client that is cleared: a cache is not a Dexie table and `signOut`'s generic wipe does not reach
  it.
- **The symptom diary is an offline Dexie and outbox feature.** `features/symptom/` reads mirrored
  entries and issues through `useLiveQuery`, writes both sync types to the outbox, and keeps
  server-omitted null fields safe with `== null` guards. An unresolved session, exercise or issue
  reference waits visibly and retries after non-waiting mutations. The diary is at
  `/stats/symptoms`; its detail and new-entry routes precede `/stats/:exerciseId`.
  The reminder and chart read the offline Dexie mirror, so both work mid-set with no network: an
  exercise card reminds of a matching entry whose issue is open (any age), or of a standalone one
  from the 14 days up to the session day; a resolved issue never reminds. The chart plots the
  highest severity per day on a fixed 0–10 axis from local rows, with no analytics endpoint. Export
  runs server-side because only the server holds the field-encryption key and the PDF renderer; it
  reads decrypted rows through `SymptomReader`, builds the whole CSV, JSON or PDF before writing a
  byte, and sends `Cache-Control: no-store` on every response, errors included.
  A personal API token with `symptoms:read`/`symptoms:write` reaches the diary through
  `GET /api/v1/symptoms[/{id}]`, `GET /api/v1/symptom-issues` and entry `POST`, `PATCH` and
  `DELETE` on `/api/v1/symptoms` ([§4.2](#42-endpoint-inventory)); issue writes and sync stay
  closed to tokens.
- **`features/share/` (sub-project 47) is server-only:** REST through `ApiClient`, TanStack
  Query in the per-user `QueryScope`, never Dexie or the outbox. The two accept call sites,
  `SharedWithYou` on Train and `SharePage` at `/share/:token`, await `pullAfterWrite` and navigate
  to the copied routine even if the pull fails. `/share/:token` hides the tab bar; a signed-out
  visitor goes to `/login?share=<token>` and returns after sign-in (`LoginReturn`, R9; a valid
  `?consent=` wins). The raw link is shown once and held only in component state.
- **Sync retries** (`db/conflicts.ts`): a new payload gets a UUIDv7 (`mutationId`); retries keep it.
  On `VERSION_MISMATCH`, `ownEarlierPush` matches `stampMutationId` against `sentMutationIds`
  for the queued base. It requires `stampVersion` to equal `serverVersion` above the base, or
  exactly one version above the base (0 for a create) if no stamp version is known. Only a
  legacy-only send may fall back to matching `clientUpdatedAt` when the server has no id.
  A match drops the same payload or rebases a newer edit to `serverVersion`, clearing the attempt
  history; an id mismatch or a missing id after an id-bearing send is a conflict.
- `features/session` composes a workout session entirely client-side (`compose.ts`,
  orchestrated by `features/session/start.ts` and `useStartSession`; `/sessions/new` redirects
  to Today / `/routines`), because the PWA composes offline and cannot reach `POST
  /workout-sessions/from-routine/{routineId}` with no network — the composition rules therefore
  exist in both Java (`SessionDraftFactory`) and TypeScript. Per-set composition is pinned on both
  sides: `SessionDraftFactoryTest` reads `session-from-routine-per-set.json` from
  [`contract/`](../contract/README.md), as the web and Android ports do; the rest of the server's
  composition is kept in step by its own tests. Empty and routine starts set
  `performedOn` to the device's local date at the start instant and keep `startedAt` as a UTC
  timestamp. Session entries freeze `targetSetReps` (V30, sub-project 52), matching the routine's
  per-set plan. Set-weight precedence is
  prescription ?? last value (source) ?? the routine entry's `targetWeightKg`; the starting weight
  applies only to STRENGTH entries whose exercise has no eligible history (`compose.ts` on the client,
  `SessionDraftFactory` on the server, which has no F-21 prescription step).
  Unsourced dumbbell sets default to per hand. Copies keep the source flag. The set sheet's
  **Weight is** control selects **Per hand** or **Total** for dumbbell sets and sets already marked
  per side. In dumbbell Focus, **Total** leads with the logged total and shows half on each hand.
  `sessionTotals` applies BR-14 to the headline volume on Today, History and the finish summary.
  Because that write path bypasses the server, the client checks BR-03 (the 48-hour reopen window) itself via `canReopen`, and the
  server enforces the same window on every replace (`SessionStateMachine.requireReplaceAllowed`),
  judged at the client's `reopenedAt`; a refused push comes back `REOPEN_WINDOW_CLOSED` and
  `ConflictBanner` offers the server copy or the user's changes left completed.
- **Session additions (sub-project 53):** `features/session/records.ts` detects log-time personal
  records mirroring `PersonalRecordService` (guarded by
  `contract/personal-records.json`), `summary.ts` computes the finish
  summary (duration, working sets, volume, `MAX_VOLUME` and per-exercise change against the
  previous completed session of the same routine), `warmups.ts` (`warmupRungs`) builds bar ×10 and
  40%/60%/80% warm-up sets rounded down through the progression step tier, `restSound.ts` plays the
  Web Audio rest-end tone (`reprise.rest.sound`), and `components/session/SessionClock.tsx` ticks
  the elapsed workout clock while a draft session is in progress.
- **Save as routine** (sub-project 49) is the reverse direction, composed on the phone for the same
  reason: `features/routine/fromSession.ts` mirrors `RoutineDraftFactory` (non-warm-up sets,
  completed or not; reps as a common value, per-set `targetSetReps` when reps differ, a range or the modal label; modal rest; ties to the
  first; no weights or times; name from the note with Java's `strip`, else `Session of <date>`),
  then normalises like the create path, and the sheet on a completed session writes it with
  `createRoutine` (outbox, works offline) and opens the routine editor. Unlike session composition,
  this pair has a drift guard: `RoutineDraftFactoryContractTest` and `fromSession.test.ts` read one
  fixture, `contract/routine-from-session.json`.
  **Update <routine>** (sub-project 50, B2) writes a completed session back into the routine it came
  from: `features/routine/updateFromSession.ts` matches entries by exercise key and occurrence, takes
  the session's exercise list, order, supersets and working-set counts, and keeps the routine's reps,
  times, rest, starting weights and notes, because `targetReps`/`targetDurationSeconds` select the
  progression rule. Added exercises reuse the fixture-guarded `composeEntry`; the merge itself is
  TypeScript-only (no server route). The sheet snapshots the routine row and writes with
  `updateRoutine` at that version, so a stale copy surfaces through `ConflictBanner`; it also clears
  `reprise.routineDraft.<id>`, which the editor's version check could not see as stale.
- **Per-set routine targets** (sub-project 51): a strength entry can carry `targetSetReps` and
  `targetSetWeightsKg` (array length equals `targetSets`, 1..100; V29). Per-set reps are the plan,
  while per-set weights are starting weights only until eligible history exists; one form per
  column (scalar or array, never both); equal rows normalise and save as the uniform scalar form;
  numeric varied reps select `PYRAMID` progression (sub-project 52; non-numeric keeps `NONE`). On `PUT /routines/{id}`, omitting `perSetTargets: true` when target routine has arrays
  yields `422 PER_SET_TARGETS_UNSUPPORTED` so older clients cannot silently drop arrays. MCP carries
  arrays through `get_routine`/`update_routine` and `create_routine` and refuses incompatible edits on array entries.
  A shared copy keeps `targetSetReps` and clears `targetSetWeightsKg`, as it clears `targetWeightKg`.
- `features/equipment/` (sub-project 8b) turns a place's optional rack description and a session's
  own history into what the weight-entry screen offers — model/schema (`model.ts`), the ladder of
  reachable weights (`ladder.ts`), history-only inference below a three-session floor
  (`inference.ts`, `SESSION_FLOOR`), the per-place summary shown on the Places screen (`summary.ts`,
  deliberately its own module so a display aggregate can never become a chip source), in-session
  weight corrections (`corrections.ts`), the Dexie-touching hooks (`useRack.ts`), and `kinds.ts`.
  **`kinds.ts` is the one file where two equipment vocabularies meet, and they are not the same
  axis:** rack kinds (`RackEntryDto.kind`, validated `[A-Z_]{1,32}`) name *hardware* —
  `BARBELL`, `LOADABLE_DUMBBELL`, `FIXED_DUMBBELL`; catalogue equipment
  (`features/exercise/catalogue.ts`, from free-exercise-db; wger equipment is mapped into the same
  lowercase vocabulary, spec §5.2) is lowercase text naming what an
  *exercise uses* — `'barbell'`, `'dumbbell'`, `'cable'`. `'dumbbell'` alone never says
  loadable-versus-fixed, which is exactly the fact the rack needs and the catalogue never carries —
  do not unify the two vocabularies anywhere else. The server validates this shape
  (`RackEntryDto`, `places.mode`/`places.equipment`, migration V17) and never interprets it; every
  ladder, jump size and inference lives in this directory, in TypeScript, by design.
  **Native entries (sub-project 46b):** rack entries carry their own unit: legacy kg wire form
  (`baseKg`, plates `sizeKg`, no unit) or native form (`unit: 'kg'|'lb'`, `base`, plates `size`,
  `step/min/max`); new kg entries write legacy form, lb entries are native. Equipment numbers stay
  in their own unit; whole loads convert to kg once to 0.01 kg (integer grams or hundredths of a
  pound). Native limits: ≤12 plate sizes, counts 0..100, numbers ≤100000 on a 0.1 lb grid (0.05 lb
  plates). Plate decomposition is exact bounded reachable-sum search (unit-free). Generated session
  writes (chips, progression, calculator) respect the |w| ≤ 9999.99 kg session domain without
  clipping physical ladders or clamping typed input.
- `features/progression/` (sub-project 16, F-21) derives LINEAR, DOUBLE, TIME and PYRAMID (sub-project 52: holds every set if any misses, deloads all one step after three misses) prescriptions from offline mirrored completed sessions. Pure TypeScript modules select history, judge frozen targets, resolve rack/learned/default steps (rack steps follow the rack's unit; default step follows the account unit: 5 lb barbell, 5 lb per hand dumbbells for pound accounts; reason line indicates display-unit default), and return structured reasons; `usePrescriptionReason.ts` is its only Dexie-touching module. `compose.ts` freezes those values in a new session; the logging card recomputes the reason, warns on drift, and keeps the frozen values unchanged. The server's from-routine route keeps last-values composition.
- `features/balance/` (sub-project 22, F-22 first slice) computes per-muscle hard sets per week
  offline from the mirrored sessions and exercises — a pure `balance.ts`, one Dexie hook
  `useBalance.ts`, and the page at `/stats/balance` (declared before `/stats/:exerciseId`, linked from
  Stats). Not trained is judged against the 17 canonical muscles in `muscles.ts`, never the mirrored
  catalogue's names. No endpoint and no MCP tool.
- `features/recovery/` (sub-project 61c) uses the same mirror, eligible sets and 17 muscles as
  balance. The pure rule takes the device clock; `useRecovery.ts` reads the session, exercise and
  sync metadata tables together, with no endpoint or MCP tool, and re-reads the clock every minute
  so an open screen ages without a write, as Android's does.
  - Today shows up to four Recovered chips, the rule's suggestions with a "not trained lately"
    note where applicable, and a link to the map. It hides the card if no session was completed in
    the past 28 days. When the card is present, the first routine in Today's existing order is
    featured above it; the remaining routines follow below.
  - `/stats/recovery` sits beside Muscle balance. Both sides of the patterned body map and the
    alphabetical list share a selection. Activating a region by touch or keyboard scrolls to its
    list row and focuses it. State and selection are also conveyed by text and controls. Volume
    follows the user's weight unit on screen; the rule continues to use kg.
  - Per set, a primary gets share 1 and a secondary 0.5. Effort is 1 at RIR ≤ 1, 0.8 above 1
    and below 4, and 0.5 from 4 onwards. RIR takes precedence over `10 − RPE`, and effort defaults
    to 0.8 when both are missing.
  - For each muscle the session starts at `1 − exp(−sum(share × effort)/6)` and decays by
    `2^(−hours/half-life)`. Half-life is 48 h for chest, lats, middle back, lower back,
    quadriceps, hamstrings and glutes, and 36 h for the rest. Sum sessions from the past 7 × 24 h
    and cap at 1. Fatigue below 0.25 is Recovered, from 0.25 to below 0.6 is Recovering, and from
    0.6 is Fatigued.
  - Both mirrors carry the nullable `completedAt` instant in the workout payload. Recovery uses
    it as stored, including a completion time estimated by import. Without it, the fallback is
    the end of `performedOn` in the device's zone (age zero for a completed date-only session
    today). Future completions and malformed timestamps do not count.
  - Detail rows carry the age of the latest eligible set's session, even outside the 28-day
    window, and 7-day volume (`max(0, kg) × reps × per-side factor × share`). Up to three
    Recovered muscles are suggested: those without eligible sets in 28 × 24 h first, then fewest
    weighted hard sets in 7 × 24 h, then canonical order. Both rolling windows include their cutoff.
- `features/units/` converts on screen only (1 kg = 2.20462262 lb, shown to 0.1 lb, typed lb stored
  to 0.01 kg through integer grams, round-trip exact); every stored, synced, exported or MCP weight
  stays kilograms; the preference is the account's `users.unit_system` read from `GET /users/me`,
  copied on the device as `reprise.units`, changed only online with `PATCH /users/me`; equipment
  entries carry their own unit (legacy kg wire form or native kg/lb; sub-project 46b) and account unit
  never converts or rewrites equipment numbers; body lengths stay cm.
- Zustand is named here for future UI state but is **not installed**; per-screen UI state today is
  React state plus `localStorage` (e.g. the rest timer's end instant or paused remainder under
  `reprise.restTimer`, a running hold's start under `reprise.holdTimer`, so a locked or reloaded
  screen restores the correct time, `reprise.routineDraft.<id|new>` for unsaved routine edits with
  their based-on version, cleared on save, discard, delete and sign-out, and `reprise.welcome.done`)
  until something needs more.
- The navigation shell is a persistent bottom tab bar (`components/NavBar.tsx`) — Train, History,
  Exercises, Stats, Settings (`/routines`, `/sessions`, `/exercises`, `/stats`, `/settings`) —
  at the bottom edge because the gym phone is held one-handed. Stats links to the symptom diary at
  `/stats/symptoms`; it is not a sixth bottom tab. Settings has inner pages `/settings/export`,
  `/settings/data`, `/settings/tokens`, `/settings/password`, `/settings/invites`,
  `/settings/reminders` and `/settings/install` beside `/settings/places` and
  `/settings/assistants`. The tab bar also hides on `/routines/:id`, `/routines/new`, `/welcome`,
  the rack editor (`/settings/places/:placeId/equipment`), `/stats/symptoms/new`,
  `/stats/symptoms/:id`, `/exercises/new`, `/exercises/:id/edit`, `/oauth/consent`, `/share/:token`
  and `/reset-password`. Its
  one exception is `/sessions/{id}`, where the session footer ("Log set n", or `RestBar` during a
  rest) already occupies that edge. It is `sticky bottom-0`, not `fixed` — but a sticky element pins to the same viewport edge while its container is
  in view, so the `fixed` bar would sit on top of it: `isLoggingScreen` matches the id route with an
  **optional trailing slash**
  (react-router 8 ignores one when matching, so `/sessions/{id}/` renders the timer too) and
  excludes `new`. Transient states (`OfflineIndicator`, `DeadLetterNotice`, `ConflictBanner`) are
  not folded into the shell. `/forgot-password` and `/reset-password` exist; `/reset-password` renders
  signed in or out; the reset token is held by `features/auth/ResetTokenScope` above `QueryScope`, so
  `BrowserRouter` now sits outside `QueryScope`; auth calls use `ApiClient.publicRequest` (no bearer,
  no refresh, no retry) beside `request` and `download`.
- Tailwind CSS, react-hook-form + zod. **Recharts is not installed and never was**; the one chart
  in the app is hand-drawn SVG (`components/stats/ProgressionChart.tsx`), because a charting
  library would join the precached offline shell for a single form — one series over time — and
  then have to be argued out of its own touch handling and its own colours.
- **The look is Signal** (tokens, assets and component previews in `docs/design-system/`):
  five themes (Night default, Day, Contrast, Late, Okabe) in `src/theme/presets.ts`, Saira and Saira
  Condensed self-hosted from `src/assets/fonts/`, square surfaces and one orange `accent` per screen.
  The Tailwind utility names (`ground`, `ink`, `accent`, …) are phase 1's, rebound to Signal roles
  rather than renamed (sub-project 36, R1); phase-1 theme ids stored on a device map forward in both
  `resolvePresetId` and the pre-paint script. Places, the rack editor and the weight sheet are built
  in it (UI phase 2), and so is the session screen (UI phase 3, sub-project 38): Focus and List
  views over one state, `SetLedger`, `RestBar`/`RestScreen`, the detail and add/swap sheets,
  `LoadVisual`, and the pure edits in `features/session/edit.ts`. Today, History, Exercises, the
  routine editor and first run are built in Signal (UI phase 4, sub-project 39); phase 5 is built
  (sub-project 45): Stats, Balance, body measurements, the symptom diary and entry editor, Settings
  and its inner pages, AI assistants and consent, and the custom-exercise form; login and registration
  are built in Signal (phase 6, sub-project 48).
- `features/account/` provides the archive download and deferred-deletion request on
  `/settings/data` (Settings → Your data and account), the pending-deletion banner through the
  per-user server-backed query cache, and password change (`password.ts`) on `/settings/password`
  (Settings → Change password, calling `PUT /users/me/password` and signing back in so the device
  keeps its IndexedDB mirror and outbox).
- `features/apitoken/` (sub-project 18) manages personal API tokens on `/settings/tokens`
  (Settings → API tokens): server-only, per-user query cache, with the raw token shown once on creation
  and held only in component state.
- `features/invite/` (sub-project 53) manages administrator invites on `/settings/invites`
  (Settings → Invites; non-admins redirect to `/settings`): server-only, per-user query cache, with
  the raw code and `/register#code=<code>` link shown once on creation in component state
  (`RegisterPage` reads `#code=` from the URL fragment).
- `features/reminder/` (sub-project 53, F-16) manages Web Push training reminders on
  `/settings/reminders` (Settings → Reminders): server-only, per-user query cache for the account's
  one weekly reminder (`daysOfWeek`, `timeOfDay`, `timeZone`, `enabled`), while per-device opt-in
  ("Notify this phone") requests permission inside the tap, fetches the public key from `GET
  /notifications/vapid-key`, subscribes the browser with `pushManager.subscribe`, registers the
  subscription via `POST /notifications/subscriptions`, and stores this device's subscription id
  under `reprise.push.subscriptionId`. **Browsers that get reminders** lists the account's
  subscriptions with a label, added date, last sent date or **Never sent**, and **Remove**.
  Removing **This browser** uses the local opt-out path. Other rows are removed server-side.
  When a refreshed list omits the stored id, Reprise clears it, attempts to unsubscribe locally
  and turns off **Notify this phone**. The list is hidden offline, on a failed read, or when empty.
  The service worker (`sw.ts`, `swPush.ts`) shows incoming
  pushes and on tap focuses an existing same-origin window without changing its current route, or
  opens `/routines` when none is open; signing out (`SignOutControl.tsx`, `unsubscribeThisDevice`)
  best-effort deletes the server row and unsubscribes the browser push registration before
  `signOut(db)`.
- `features/assistants/` (sub-project 29) holds the OAuth consent page (`/oauth/consent`, full
  screen, a signed-out visitor returns to it after login) and Settings → AI assistants
  (`/settings/assistants`: connected assistants with revoke, and the connection guide). Server-only,
  per-user query cache; the consent page leaves through a full navigation to the assistant's
  redirect, never a router push.

## 9. Android app

A native Android app is the third client of the REST contract (`mobile/android/`). This section
keeps the rules it shares with the other clients and the behaviour of its screens; the shared rule
cases are mapped in [`contract/README.md`](../contract/README.md).

- **Same protocol, ported, not shared.** The app ports the PWA's outbox merge, conflict routing and
  problem parsing into `core` (Kotlin Multiplatform, JVM target today). Both ports run the same
  cases from `contract/`, so a rule changed in one client and not the other fails a test. The
  server is not changed for the app; Key Decision 4 holds for it as it does for MCP.
- **Same logging rules, ported the same way.** `core` also ports the rules the gym screens
  run: composition from a routine and the default place, last values, progression and its reason
  text, session edits and supersets, warm-ups, rest and hold timers, records and the end-of-session
  summary, history and the stats formats, exercise search and ranking, session validation and the
  mirror read, units, and equipment (racks, ladders, plates, inference, chips). Each has its case
  file; [`contract/README.md`](../contract/README.md) maps every file to its `web` module and its
  `core` port. Names sort by ICU's root collation, which `core` takes as a parameter.
- **Same identity rule.** Signing in as anyone other than the mirror's last user wipes every table
  first, as `web/src/features/auth/api.ts` does.
- **Same conflict channel.** `core`'s `ownEarlierPush` uses §8's mutation-id and version rules,
  including the legacy-only fallback. Room stores the current id and sent ids in the outbox;
  migration 2 → 3 preserves the old queue and its timestamp history.
  Conflicts requiring a decision land in the conflicts table, and a bottom sheet that neither
  back nor a swipe dismisses asks "Keep mine" or "Keep theirs", with the PWA's wording for each
  reason (Key Decision 2).
- **Tokens** are encrypted with an Android Keystore AES-GCM key and stored in DataStore. Sign-out
  calls `POST /auth/logout`, which the PWA does not.
- **Distribution** is a signed APK from GitHub Releases, verified against the release's SHA-256
  line before install ([CI/CD — Android Release](reprise-cicd.md#android-release)).
- **Bottom sheets** all go through `ui/RepriseBottomSheet.kt`, never Material's `ModalBottomSheet`
  directly. Material's own status-bar padding follows the sheet's position, so a sheet almost as
  tall as the screen bounces without end after an upward fling; the wrapper bounds the sheet below
  the status bar instead.

### 9.1 Gym logging

Five tabs: Train, History, Exercises, Stats and Settings. This part covers Train, History and the
logging parts of Settings.

- **Train** (`session/today`): Today lists the routines and the open session; a start sheet
  previews the routine with `core`'s prescriptions and their reason line, and a guard asks before
  a second session is started while one is open. Empty and routine starts use the device's local
  date for `performedOn` and a UTC timestamp for `startedAt`.
- **Train recovery** (`session/today`): When a completed session is in the last 28 days, Train
  shows a Recovery card below the first routine in its existing order ("Next routine"). The card
  shows up to four recovered muscles, up to three suggestions with a separate "not trained lately"
  line where applicable, and a shortcut to the Recovery map in Stats.
- **The session** (`session/screen`) has two views. **Focus**, where a session opens, logs one
  exercise at a time: the weight sheet with its plate loader, the set sheet, the warm-up preview,
  the live record line. **List** shows every block with the day, the place and the note, and
  Complete and Delete; its **Edit** mode reorders and removes exercises and sets, with a 6 s Undo
  that a pull voids. The exercise picker and the detail sheet serve swap and add. The screen stays
  on while a session is open. Unsourced dumbbell sets default to per hand, and copies keep the
  source flag. The set sheet offers **Weight is** (**Per hand** or **Total**) on dumbbell sets
  and sets already marked per side. In Focus, **Total** leads with the logged total and shows
  half on each drawn dumbbell.
- **Rest** (`session/rest`). The rest bar and the rest screen read the stored rest timer every
  tick. A low-importance ongoing notification (channel "Session in progress") follows the newest
  open session: the workout clock between rests, a countdown with +30 s and Skip during one. An
  exact alarm (`setExactAndAllowWhileIdle`, under `USE_EXACT_ALARM`, or `SCHEDULE_EXACT_ALARM` up
  to API 32) posts "Rest over" on a high-importance channel unless an activity is on screen; it is
  moved or cancelled with every rest change, and it is off while Settings' rest alert is off. No
  foreground service.
- **History** (`session/history`): weeks newest first with their totals, the open session pinned
  in its week, and filters by place, routine, exercise and date that live in the view model.
  Today, History and the finish summary use `core`'s BR-14 session totals for headline volume.
- **Places and the rack editor** (`place`), reached from Settings: add, archive and bring back a
  place, and describe its equipment.
- **Settings** (`settings`): the weight unit, the logging defaults (effort fields, rest between
  sets and between exercises, the rest alert), places, and 55a's sync and account rows.
- **App shortcuts** (`AppShortcuts`): the launcher's long-press offers "Resume …" while a session
  is open and "Empty session" always; they follow the mirror.

The rules these screens rely on:

- **Device preferences** live in a Room `prefs` table (`Preferences`, migration 1 → 2), the PWA's
  `localStorage` keys with its defaults: effort, rest defaults, the rest alert, the running rest
  and hold timers, "Not here today" weights per session, and whether notifications were asked
  for. Nothing in it syncs. Sign-out's `clearAllTables` wipes it with the mirror, and with it the
  running timer, so the notification and the alarm go too.
- **The account unit** is the one server read outside the feed: `Units.refresh` reads `GET
  /users/me` after every successful pull (the engine's `afterPull`, best effort) and stores it in
  `prefs`. Changing it is online only (`PATCH /users/me`); offline, Settings says "Needs a
  connection".
- **Sessions and places are written through the outbox** (`SessionWrites`, `PlaceWrites`), as the
  PWA writes them: the draft is validated first, then the mirror row (its version in
  `data.version`) and the outbox entry commit in one Room transaction, then a sync is requested. A
  draft the push would refuse is never queued.
- **A completed session is read only until Reopen.** `SessionWrites.update` refuses any edit over a
  completed row, and the screen shows its summary instead of the editors. Reopen is offered, and
  accepted, for 48 hours after `completedAt` (`canReopen`, BR-03); the server enforces the same
  window.

### 9.2 Routines and exercises

- **Train** gains routine management: "+ New routine", the start sheet's **Edit**, "Show archived
  (n)" with archived routines dimmed, "Shared with you" incoming preview cards, and "Paste a link"
  in the top bar.
- **The routine editor** (`routine`): name, place ("No place" allowed), description, and exercise
  entries. Each entry has its kind (Strength, Cardio, Hold), bodyweight toggle, sets, reps and
  weight per set (or uniform targets), rest duration and note. Reorders entries by holding one and
  dragging it (`BlockReorder.kt`, R8), by its drag handle, or by accessible ↑/↓ buttons. Supersets
  link neighbouring entries. The ⋯ menu holds Duplicate (offline copy with fresh entry ids and " (copy)"),
  Share, Archive or Unarchive, and Delete. Unsaved drafts survive leaving or killing the app via
  Room `prefs` (`routineDraft.<id>`).
- **Save as routine and Update routine** (`routine`): Save as routine turns a completed session
  into a new routine offline. Update routine merges a completed session's structure into its
  originating routine while preserving its planned targets; both write through the outbox.
- **Exercises tab and detail** (`exercise`): search, filters (Mine, equipment, muscle sheet, More
  sheet), and Recently used. Exercise detail displays catalogue pictures, fact tags, "Your last
  time", muscles, "Logged as" and instructions. The ⋯ menu on user-owned exercises offers Edit and Delete.
- **Custom exercises** (`exercise`): create, edit and delete user exercises (online only via REST).
- **Sharing** (`share`): send a routine by email, or create a share link (one-use or reusable; 1, 7
  or 30 days). The sheet lists active links with Revoke, and answered sends. Online only via REST.
  Incoming sends appear on Train with preview, Decline, and Add to my routines.

The rules these screens rely on:

- **Ported rules in `core`:** Ported from the PWA, pinned by shared cases in `contract/`:
  - `routine-from-session.json`: Save as routine (`routine/FromSession.kt`).
  - `routine-update-from-session.json`: Update routine from session and the changed-since check (`routine/UpdateFromSession.kt`).
  - `routine-editor.json`: routine sanitization, ordering, removal, superset links, duplicate field picking, pulled-draft parsing, per-set rows and draft equality (`routine/{Routine,RoutineParse,RoutineEditor,PerSet,SetRows,DraftSignature}.kt`, `session/Supersets.kt`).
  - `exercise-ranking.json`: library facets from local mirror rows (`exercise/Facets.kt`).
  - `exercise-images.json`: allowed picture paths (`exercise/Images.kt`).
  - `exercise-writes.json`: custom exercise bodies (`exercise/ExerciseBodies.kt`).
  - `share-link.json`: share token validation and link parsing (`share/ShareLink.kt`).
- **Routines write through the outbox** (`RoutineWrites`): validate, then commit the mirror row
  and outbox `UPSERT` with `perSetTargets: true` in one Room transaction, then request sync.
- **Custom exercises and sharing are REST-only:** `POST /exercises`, `PATCH /exercises/{id}`,
  `DELETE /exercises/{id}`; `POST /routines/{id}/shares`, `POST /routine-shares/{id}/accept`, etc.
  Offline, controls are disabled with connection notices.
- **Exercise pictures** load from `<origin>/media/exercises/<path>` through OkHttp with a 50 MB
  disk cache. Pictures cache on view: read from cache first, fetched only if missing, so viewed
  pictures work offline without network. Decoded with `BitmapFactory` on an IO thread; no image
  library added.
- **App Links:** `https://<domain>/share/<token>` is a verified Android App Link with
  `/.well-known/assetlinks.json` served directly by Caddy. Handled in `onCreate` and `onNewIntent`.
  If opened while signed out, the token is held in memory only until sign-in and is never written to disk.
- **Hold-then-drag reordering:** `ui/BlockReorder.kt` enables long-press with haptic feedback to lift
  an entry followed by drag-to-reorder (R8) in the routine editor and in 55b's session Edit.

### 9.3 Stats and body

- **The Stats tab** (`stats`): between Exercises and Settings in the navigation bar. Presents
  navigation rows to Muscle balance, Recovery, Body measurements and Symptom diary, the unsynced sessions
  notice ("1 session on this device isn't synced yet and isn't counted.", or "n sessions … aren't
  counted."), and the records board
  (`boardRows`, newest records first, with their two headline records). Each board row opens that
  exercise's stats. Empty, offline, error ("Couldn't refresh · as of …", Retry) and unreachable
  states.
- **Exercise stats** (`stats`): range selector (3M, 1Y, All, Custom), metric selector (only metrics
  with a record, shown when there are two or more), hero with selected value, date and delta/trend,
  the line chart, the sessions table (newest first, selected point highlighted; tapping a date
  opens 55b's History detail), and the records list (each row opens the session that set it). Range
  and metric live in `SavedStateHandle`, so they survive rotation and process death.
- **Custom range picker** (`stats`): Material 3 `DateRangePicker` in a dialog titled "Custom range"
  with confirm "Apply", disabled until both dates are chosen. Converts millisecond timestamps to ISO
  calendar days in UTC (so phones east of UTC do not shift days) and validates through
  `validateCustomRange`. The applied range is shown on its chip ("1 Sep – 30 Sep 2026").
- **The line chart** (`stats/LineChart.kt`): Compose `Canvas` line chart driven by `core` geometry
  (`layoutChart`, `nearestIndex` in dp; Compose only paints). Draws axes with nice ticks, padded
  domain, data points, selected point marker, and a dashed vertical guide during drag. Tap and
  horizontal drag select points (drag sets `consume()` so the page does not scroll under it).
  Accessible through TalkBack via `chartSummary` content description, selected state description, and
  "Previous point" / "Next point" custom actions. Haptic `TextHandleMove` feedback on index change
  during drag. Shared by exercise progression and body measurement trends.
- **Muscle balance** (`stats`): 7 days or 28 days segmented toggle (preference stored in Room `prefs`
  as `balanceWindow`, wiped on sign-out), hard sets per week per muscle as horizontal bars (highest
  trained muscle in primary colour), "Not trained n of 17", unattributed sets line, and sync stamp
  ("From this phone's data, last synced …" or "…, not yet synced"). Works completely offline,
  computing balance from mirrored `WORKOUT_SESSION` and `EXERCISE` rows in Room.
- **Recovery** (`recovery`): The front and back maps use solid, striped and dotted regions with
  labelled actions. Selecting a region scrolls to its row. All 17 muscles are listed alphabetically
  with their state, hours since last trained, and seven-day volume and hard sets. Both Train and Stats
  read Room only, including retired catalogue entries for historical attribution, and refresh as the
  mirror changes or the device clock advances while the screen is observed.
- **Body measurements** (`measurement`): trend view (field chips for the eight measurement fields,
  hero for ≥ 2 points, shared `LineChart`), measurement list (newest first, 50 per page, date badge,
  unit-converted weights, note, "Load older measurements" pagination). Reached from the Stats tab.
- **Add and edit measurement sheet** (`measurement`): full-height modal bottom sheet with date picker
  (today or earlier, judged in the device zone; the server accepts any date begun in UTC+14), input fields for the eight measurements (weight formatted in the
  Settings unit, others in cm or %), and note. Delete measurement with a confirmation dialog.
- **Exercise detail progress row** (`exercise`): the 55c exercise detail gains a "Progress" row under
  "Your last time" opening that exercise's stats. Shown on the full-screen detail only, not on 55b's
  session sheet.

The rules these screens rely on:

- **Ported rules in `core`:** Ported from the PWA, pinned by shared cases in `contract/`:
  - `stats-board.json`: records board rows, offered metrics, metric resolution, record ordering, labels (`stats/Metrics.kt`).
  - `stats-range.json`: custom range validation, parameter maps, query bounds, calendar date math and month-end clamping (`stats/Range.kt`).
  - `stats-format.json`: number and estimate formatting, percentages, trend wording, record descriptions, accessible chart summaries, unsynced messages (`stats/Format.kt`).
  - `chart-geometry.json`: tick generation, padded domains, chart layout, label positioning, nearest-point selection (`stats/Geometry.kt`).
  - `stats-view.json`: mapping fetch state, held data and connectivity to `StatsView` (`stats/StatsView.kt`).
  - `balance.json`: hard sets per week, trained and untrained muscle classification, 17 canonical muscles (`balance/{Balance,Muscles}.kt`).
  - `recovery.json`: recovery estimates, rolling windows, volume and suggestion order (`jvmMain/.../recovery/Recovery.kt`); reads the same mirrored workout and exercise documents as balance.
  - `measurement-writes.json`: draft schema validation, field ranges/steps, same-day merge (`typedOverExisting`), kept exact kilograms (`measurement/{Draft,Fields}.kt`).
- **Stats and measurements are REST with in-memory caching:** `GET /analytics/personal-records`,
  `GET /analytics/progression`, `GET /body-measurements`, `GET /body-measurements/series`. `StatsCache`
  in `AppContainer` holds query responses in memory keyed by endpoint query path (`stats/records/…`,
  `stats/progression/…`, `measurements/list/50`, `measurements/series/…`). Screens display held answers
  immediately and refresh behind them. When the workout session outbox drains to zero, `stats/` keys
  are dropped and refetched. After a measurement save or delete, `measurements/` keys are dropped.
  All cached answers drop on sign-out. Nothing is persisted to disk (spec R1).
- **Measurement writes are online only:** `POST /body-measurements`, `PUT /body-measurements/{id}`,
  `DELETE /body-measurements/{id}` with `If-Match: version`. Offline, Save and Delete are disabled
  ("Measurement changes need a connection"), and the list says "Measurements need a connection." Same-day create conflict (`duplicate-resource`) fetches the
  existing record, merges typed fields (`typedOverExisting`), displays "A measurement already
  existed for this date. You are editing it now." and awaits a second Save. Version conflict (409
  `version-conflict`) reloads the server row and shows "This measurement changed elsewhere. The
  server values are shown." A refusal shows the server's problem detail.
- **Muscle balance is offline from the mirror:** Reads sessions and exercises from Room DAOs.
  Recomputes whenever local mirror rows change. The 7 or 28 choice is kept in Room `prefs`
  (`balanceWindow`) and cleared on sign-out.

### 9.4 Diary and settings

- **The symptom diary** (`com.reprise.app.symptom`): Reached from the Stats tab's "Symptom diary" row
  ("Pain and niggles · private"). Presents open issues (Close issue and overflow menu with Delete issue),
  resolved issues folded under "Resolved issues (n)", and entries grouped by day newest first.
  Filter chips for region and issue open modal bottom sheet pickers; the region list presents all 29
  regions in the PWA's order. When filtered by a region: range chips (3M, 1Y, All, Custom) and the
  line chart over `severityPoints` (highest severity per day). Empty state ("No symptoms recorded yet.")
  and extended FAB "Add symptom".
- **Add and edit symptom** (`com.reprise.app.symptom`): Full screen from the diary, and a full-height
  modal bottom sheet titled "Record symptom" when opened from the session list action or the
  exercise detail in FocusView (prefilled with the session, its date, and the exercise). Fields: date
  picker (future days disabled), body region, severity (0–10 with −/+ buttons, "0 none" / "10 worst"),
  description (2000 characters), and optional links (session, exercise or free-text exercise name, and
  issue: None, an open issue, the linked issue, or New issue with its title and region). Save is "Save symptom".
  Edit loads the entry row; the entry menu offers Edit and Delete symptom (with confirmation dialog).
- **Waiting entries and broken links** (`com.reprise.app.symptom`): An entry whose push waits on a missing
  record shows "Waiting for linked record" with "Remove … link" and "Choose another …" for each broken
  link (`waitingOn = UNRESOLVED_REFERENCE` or dead letters). In FocusView, an exercise with a recent
  symptom shows the symptom note (`core/.../symptom/Reminder.kt`) with a warning icon.
- **Settings "More" section** (`com.reprise.app.settings`, `com.reprise.app.tools`, `com.reprise.app.reminder`):
  Settings gains the PWA's "More" section in order: Places and equipment (moved from 55b), Reminders,
  Export and import, Your data and account, API tokens, AI assistants, and Invites (administrators only,
  with pending count and Admin badge).
- **Reminders** (`com.reprise.app.reminder`): Weekly reminders toggle, day chips (`toggleDay`, at least
  one day selected), Material 3 time picker in the phone's 12- or 24-hour format, zone line (`placeOf`),
  "Notify this phone" toggle (requests `POST_NOTIFICATIONS`), and "Send a test notification" (local,
  body "Open Reprise to start your next session", posts immediately without server round-trip).
  States for notifications blocked ("Open notification settings"), disabled, or offline.
  **Browsers that also get reminders** lists the account's Web Push subscriptions with removal
  controls. With phone notifications on, the list explains how to stop duplicate delivery.
  The app reads browsers separately from the schedule. An empty or failed read or going offline
  hides the list while the alarm continues to follow its saved schedule.
  A **Background limits** row ("Autostart and battery settings") is always present and opens the
  phone's settings (see the HyperOS hint below).
- **API tokens** (`com.reprise.app.tools`): Token list with Revoke and confirmation dialog. Create token:
  name, expiry, per-resource scopes, and the symptom warning. The created token is shown once (R6) with
  Copy (marked sensitive on Android 13+ via `EXTRA_IS_SENSITIVE`) and Android share sheet.
- **AI assistants** (`com.reprise.app.tools`): Connected assistants list with last use and Revoke
  (confirmation dialog). Connect guide provides connector URL with Copy, and step-by-step instructions
  for Claude, ChatGPT and computer setup. OAuth consent stays in the browser (R8).
- **Invites** (`com.reprise.app.tools`): Administrator only. Create invite: optional email, expiry
  (1, 7, 30 days). The code is shown once with Copy code and Share link (`inviteLink`). List with
  Pending, Accepted and Expired statuses and Revoke dialog.
- **Export and import** (`com.reprise.app.tools`): Export sessions, measurements or symptoms as CSV, JSON
  or PDF (measurements have no PDF, sessions offer Summary or Full profile, optional date range).
  Files save through the Storage Access Framework (`CreateDocument`, R7). Session CSV and JSON templates
  download the same way. Import history selects CSV or JSON via SAF (`OpenDocument`). A generic CSV
  missing its date, exercise name or every measure opens **Map CSV columns** with sample values and the
  server's suggestions. The map takes the full screen without the app's tab bar. A generic CSV with a
  preview can also reopen the map before confirmation. **Preview** is enabled
  only when the minimum columns are present and no target is used twice; it reopens the same document
  and uploads it with the JSON `columnMap` part. Refusals keep the user's choices. The existing preview
  shows rows, mapped and ignored columns, problems, and Link/Create/Skip decisions for unresolved
  names. Only confirmation imports rows and triggers a sync pull.
- **Your data and account deletion** (`com.reprise.app.tools`): "Download all
  my data" downloads the full archive through SAF. "Delete my account" requires password and shows the
  30-day warning. When deletion is requested, the pending-deletion banner sits under the top bar of every
  tab with "Cancel deletion".

The rules these screens rely on:

- **Ported rules in `core`:** Ported from the PWA, pinned by shared cases in `contract/`:
  - `symptom-writes.json`: symptom entry and issue input validation, session prefill, link removal field mapping, outbox queuing order (`symptom/{Model,Prefill,Links,Ordering}.kt`).
  - `symptom-diary.json`: diary entry and issue ordering, range filter, day grouping, severity points, region labels and conflict summaries (`symptom/{Diary,Wording,Regions}.kt`).
  - `symptom-reminder.json`: FocusView exercise note candidate selection and wording (`symptom/Reminder.kt`).
  - `reminder-schedule.json`: reminder schedule description, day toggle, city from time zone (`reminder/Schedule.kt`).
  - `account-tools.json`: invite status and link, token scope groups and symptom warning, export path, formats and fallback filename (`tools/{Invites,Scopes,Export}.kt`).
  - `import-column-map.json`: allowed targets, initial suggestions, required columns, duplicate targets and request mapping (`tools/ImportColumnMap.kt`).
- **Symptom writes are offline through the outbox:** `SymptomWrites` validates the draft, then writes
  the mirror row and outbox mutation together in one Room transaction (`withTransaction`), ordering
  entries behind their new issues or unsent sessions via `symptomQueuedAt`. Deletion queues an outbox
  tombstone. Reads update reactively as Room changes.
- **The reminder design:** State is stored in Room `prefs` as `reminderSchedule` (last read `ReminderResponse`
  JSON) and `reminderNotify` ("true"). Sign-out clears both and cancels the alarm. Next occurrence is
  computed in the reminder's own `timeZone` (`core/.../reminder/NextOccurrence.kt`), not the device
  zone. An inexact alarm (`AlarmManager.setAndAllowWhileIdle(RTC_WAKEUP, …)`) fires at the occurrence,
  posting the notification on the "Reminders" channel (title "Time to train", body "Open Reprise to start
  your next session", tap opens Today) and scheduling the next alarm. A boot receiver
  (`RECEIVE_BOOT_COMPLETED`, package update, time zone change) reschedules the alarm.
- **The HyperOS hint** (`reminder/BackgroundLimits.kt`, Android only): Xiaomi, Redmi and POCO phones
  stop background work until the user allows Autostart and "No restrictions". Late work suggests
  this but does not prove it: a long stretch offline or in Doze delays sync too. Room `prefs` holds
  three device-only epoch-millis marks (every write skipped on other makers): the last periodic sync
  run (`SyncWorker` notes a run that carries no `KEY_FULL` input, even if it then fails), when the
  app last left the foreground and when the reminder alarm was set to fire; beside them sit a
  latched "throttled" flag and the dismissal flag. Coming to the front flags it when more than 3 × 15 min passed since the later of the
  first two (only while signed in: sign-out cancels sync); an alarm delivered more than 10 min after its
  time flags it too. While the flag is set and the hint is not dismissed, Train shows a card below
  Recovery: **Open settings** tries the MIUI autostart activity, then
  `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`, then the app details page, each only if
  `resolveActivity` finds it (the manifest `<queries>` name all three), and a step that resolves but
  refuses to start (`SecurityException` on some HyperOS builds) falls through to the next; **Not now**
  hides it for good (`background.hintDismissed`). Sign-out wipes these values with the rest of
  `prefs`. Robolectric tests cover manufacturer × lateness × dismissal and the fallback chain; no
  device check runs in CI.
- **SAF downloads with fallbackFilename and delete-on-failure:** Export and archive downloads stream in
  8 KiB chunks from `ApiClient.download` directly into the `Uri` returned by `CreateDocument`, without
  buffering the entire body in memory. The system picker opens before the network request, offering
  `fallbackFilename`. If a download throws or fails partway, `DocumentsContract.deleteDocument` removes
  the half-written document before showing the error ("The download did not complete: …" or "Nothing was saved.").
- **One-time secrets:** Created tokens and invite codes live only in view-model state. They never reach
  `SavedStateHandle`, persistent storage, or logs, so process death or navigation discards them (R6).
- **Android OS backup and device transfer exclude app data:** the diary itself syncs with the
  server like any other record, but Android's cloud backup and device-to-device transfer are disabled via
  `android:allowBackup="false"`, `res/xml/backup_rules.xml` (Android 11 and lower) and
  `res/xml/data_extraction_rules.xml` (Android 12 and later) excluding all domains (R2).
