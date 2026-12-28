# Reprise — Database Schema

> **Reprise docs** · [README](../README.md) · [Requirements](reprise-requirements.md) · [Specification](reprise-specification.md) · [Folder Structure](reprise-folder-structure.md) · **Database Schema** · [API Endpoints](reprise-api-endpoints.md) · [MCP Server](reprise-mcp-server.md) · [Testing](reprise-testing-strategy.md) · [CI/CD](reprise-cicd.md) · [Environment](reprise-environment-config.md) · [Toolchain](reprise-toolchain.md) · [Docs index](README.md)

## At a glance

- PostgreSQL stores UUID keys; Flyway migrations are append-only and currently run through V35.
- Syncable rows carry versions and tombstones; only six offline-mutated roots carry `client_updated_at`, `client_stamp_version` and `client_mutation_id`.
- Seven root types appear in the change feed; exercises are pull-only.
- Routine and session exercises belong to their aggregates; sets belong to session exercises.
- Place and exercise references can be nullable; catalogue exercises have no owner.
- Symptom descriptions, custom exercise names and issue titles are encrypted at rest.
- Routine shares store link-token digests and copy structure without the sender's private training data.
- Tombstones are kept: no job purges them by age yet; auth-token retention runs from expiry.

## Contents

- [At a glance](#at-a-glance)
- [Common Columns](#common-columns)
- [Entity Relationships](#entity-relationships)
- [Table Definitions](#table-definitions)
- [State Machines](#state-machines)
- [Initial Migration (V1)](#initial-migration-v1)
- [Retention and Cleanup Jobs](#retention-and-cleanup-jobs)

PostgreSQL 18 with Flyway-versioned migrations. Surrogate primary keys are UUIDv7 and can be generated
client-side, so a record created offline keeps its identity after synchronisation. Scope join tables
use composite keys, as listed below.

Entity definitions in business terms: [Requirements §3.3](reprise-requirements.md#33-entity-definitions).
Design rationale for the choices below: [Specification §3.3](reprise-specification.md#33-schema-decisions).

## Common Columns

Tables with a surrogate UUID key carry `created_at` and `updated_at` (`timestamptz`, UTC).
The per-table exceptions are: `refresh_tokens` and `password_reset_tokens` have no `updated_at`, and the composite-keyed
`api_token_scopes` and `oauth_grant_scopes` have neither. Change-feed tables additionally carry:

| Column | Type | Where | Purpose |
|---|---|---|---|
| `version` | `integer NOT NULL DEFAULT 0` | All synced tables | Optimistic locking; incremented on a persisted change. Hibernate seeds `@Version` at 0, matching the SQL default |
| `deleted_at` | `timestamptz NULL` | All synced tables | Soft-delete tombstone; kept indefinitely today — an age-based purge (90 days) is planned, with no cleanup job yet |
| `client_updated_at` | `timestamptz NULL` | Offline-mutated roots: `routines`, `workout_sessions`, `places`, `symptom_entries`, `symptom_issues`, `body_measurements` | Mutation time on the client; child rows sync with their aggregate, so only the roots carry the client clock |
| `client_stamp_version` | `integer NULL` | The same six offline-mutated roots | Version after the write that stored the current client timestamp. NULL when unknown or cleared |
| `client_mutation_id` | `uuid NULL` | The same six offline-mutated roots | UUIDv7 of the write that stored the current client timestamp, when supplied |

Change-feed entity types: `workout_sessions`, `routines`, `places`, `exercises` (global catalogue and caller-owned rows), `symptom_entries`, `symptom_issues` and `body_measurements`. `exercises` is pull-only; the other six types are
pushable.
Sync protocol: [API Endpoints — Synchronisation](reprise-api-endpoints.md#synchronisation--apiv1sync).

---

## Entity Relationships

```mermaid
erDiagram
    users ||..o{ routines : fk_routines_owner
    routines |o..o{ routines : fk_routines_origin
    users ||..o{ places : fk_places_owner
    places |o..o{ routines : fk_routines_place
    users |o..o{ exercises : fk_exercises_owner
    routines ||..o{ routine_exercises : fk_routine_exercises_routine
    exercises |o..o{ routine_exercises : fk_routine_exercises_exercise
    users ||..o{ workout_sessions : fk_sessions_user
    routines |o..o{ workout_sessions : fk_sessions_routine
    places |o..o{ workout_sessions : fk_sessions_place
    workout_sessions ||..o{ session_exercises : fk_session_exercises_session
    exercises |o..o{ session_exercises : fk_session_exercises_exercise
    session_exercises ||..o{ exercise_sets : fk_sets_session_exercise
    users ||..o{ body_measurements : fk_body_measurements_user
    users ||..o{ symptom_entries : fk_symptom_entries_user
    users ||..o{ symptom_issues : fk_symptom_issues_user
    workout_sessions |o..o{ symptom_entries : fk_symptom_entries_session
    exercises |o..o{ symptom_entries : fk_symptoms_exercise
    symptom_issues |o..o{ symptom_entries : fk_symptoms_issue
    routines ||..o{ routine_shares : fk_routine_shares_routine
    users ||..o{ routine_shares : fk_routine_shares_shared_by
    users |o..o{ routine_shares : fk_routine_shares_shared_with
    routine_shares |o..o{ routine_shares : fk_routine_shares_link
```

Labels are SQL foreign-key constraint names. Optional parents reflect nullable FK columns.
Exercises with no owner are global catalogue rows. Auth, OAuth and notification tables are listed
below; the diagram focuses on training and health data. Users also own refresh/reset tokens,
API tokens, OAuth grants, push subscriptions and reminders; invites reference their creator and
acceptor. Scope rows belong to their token or grant, and OAuth tokens belong to their grant.

Cardinalities:

- `users 1—N workout_sessions` · `workout_sessions 1—N session_exercises` ·
  `session_exercises 1—N exercise_sets`
- `exercises 1—N session_exercises` (optional; free-text exercise names are also supported)
- `routines 1—N routine_exercises` · `routine_exercises N—1 exercises` (optional; free-text names are supported)
- `routines N—M users` (via `routine_shares`)
- `users 1—N symptom_entries` and `users 1—N symptom_issues` · `symptom_entries N—1 workout_sessions`, `exercises` or `symptom_issues` (each link optional)
- `users 1—N places` · `routines N—1 places` (optional) · `workout_sessions N—1 places` (optional)
- `users 1—N oauth_grants` · `oauth_grants 1—N oauth_grant_scopes` · `oauth_grants 1—N oauth_tokens`

---

## Table Definitions

### users

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `email` | `citext` | NOT NULL, UNIQUE |
| `password_hash` | `text` | NOT NULL (bcrypt, cost 12) |
| `credentials_changed_at` | `timestamptz` | NOT NULL DEFAULT `now()` — when `password_hash` was last set |
| `display_name` | `varchar(80)` | NOT NULL |
| `locale` | `varchar(10)` | NOT NULL DEFAULT `'en-GB'` |
| `unit_system` | `varchar(10)` | NOT NULL DEFAULT `'METRIC'`, CHECK IN (`METRIC`,`IMPERIAL`) |
| `timezone` | `varchar(64)` | NOT NULL DEFAULT `'Europe/Istanbul'` |
| `role` | `varchar(20)` | NOT NULL DEFAULT `'USER'`, CHECK IN (`USER`,`ADMIN`) |
| `email_verified_at` | `timestamptz` | NULL |
| `deletion_requested_at` | `timestamptz` | NULL |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Index: `idx_users_email` (UNIQUE, `email`).

`credentials_changed_at` (V13) is what makes "a password change ends every session" cover the
access token as well as the refresh token. Registration, `PUT /users/me/password` and
`/auth/password/reset` stamp it; every access token carries the same value as a claim; the JWT
filter compares the two for equality and answers the ordinary 401 on any divergence. It is written
by exactly the transactions that write `password_hash`, and always with it — a row on which the two
disagree does not exist. Existing rows were backfilled from `created_at`, which is when the
credential on an account that has never changed its password was in fact set; the default covers
rows inserted outside the application, and cannot mask an application that forgets the column
because Hibernate names every mapped column on an insert.

### refresh_tokens

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `token_hash` | `char(64)` | NOT NULL, UNIQUE (SHA-256) |
| `family_id` | `uuid` | NOT NULL — rotation chain |
| `expires_at` | `timestamptz` | NOT NULL |
| `revoked_at` | `timestamptz` | NULL |
| `user_agent` | `varchar(255)` | NULL |
| `created_at` | `timestamptz` | NOT NULL |

Indexes: `idx_refresh_tokens_user` (`user_id`), `idx_refresh_tokens_family` (`family_id`).
The raw token is never stored. Re-presenting a rotated token revokes the entire family — see
[Specification §6.1](reprise-specification.md#61-authentication-flow).

### api_tokens

Authentication for the MCP server and other programmatic clients.

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `name` | `varchar(80)` | NOT NULL — e.g. "Claude Desktop" |
| `token_hash` | `char(64)` | NOT NULL, UNIQUE |
| `token_prefix` | `char(8)` | NOT NULL — for display in lists |
| `expires_at` | `timestamptz` | NULL |
| `last_used_at` | `timestamptz` | NULL |
| `revoked_at` | `timestamptz` | NULL |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

### api_token_scopes

| Column | Type | Constraints |
|---|---|---|
| `token_id` | `uuid` | NOT NULL, FK → `api_tokens(id)` |
| `scope` | `varchar(40)` | NOT NULL |

PK: (`token_id`, `scope`). `chk_api_token_scopes_scope` accepts twelve values: `exercises:read`, `exercises:write`, `sessions:read`,
`sessions:write`, `routines:read`, `routines:write`, `measurements:read`, `measurements:write`,
`symptoms:read`, `symptoms:write`, `analytics:read` and `places:read` (widened by V23). Scope-to-tool mapping:
[MCP Server](reprise-mcp-server.md#authentication-and-authorisation).

### invites

Registration is invite-only ([Requirements §6.1](reprise-requirements.md#61-assumptions)). Invites
are created by an `ADMIN` and the raw code is shown once, never stored.

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `code_hash` | `char(64)` | NOT NULL, UNIQUE (SHA-256 of the raw code) |
| `created_by` | `uuid` | NOT NULL, FK -> `users(id)` |
| `email` | `citext` | NULL — when set, only that address may redeem the invite |
| `expires_at` | `timestamptz` | NULL |
| `accepted_at` | `timestamptz` | NULL |
| `accepted_by` | `uuid` | NULL, FK -> `users(id)` |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Indexes: `idx_invites_code` UNIQUE (`code_hash`), `idx_invites_created_by` (`created_by`),
`idx_invites_accepted_by` (`accepted_by`).

The very first account cannot be invited by anyone. A configured
`app.auth.bootstrap-invite-code` is accepted only while `users` is empty and creates an `ADMIN`;
once one user exists it is refused permanently.

### password_reset_tokens

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK -> `users(id)` |
| `token_hash` | `char(64)` | NOT NULL, UNIQUE (SHA-256) |
| `expires_at` | `timestamptz` | NOT NULL |
| `used_at` | `timestamptz` | NULL — single use |
| `created_at` | `timestamptz` | NOT NULL |

Indexes: `idx_password_reset_tokens_hash` UNIQUE (`token_hash`),
`idx_password_reset_tokens_user` (`user_id`).

Like `refresh_tokens`, this table has an `id` and `created_at` but **no** `updated_at`: the row is
created once and marked used once. Both entities are therefore mapped without `BaseEntity`.

### exercises

Holds both the global catalogue (`owner_id IS NULL`, imported from free-exercise-db or wger) and
user-owned custom exercises.

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `owner_id` | `uuid` | NULL, FK → `users(id)` — NULL means global catalogue |
| `external_id` | `varchar(120)` | NULL — upstream identifier (free-exercise-db id, or wger UUID) |
| `name` | `varchar(160)` | NOT NULL |
| `name_normalized` | `varchar(160)` | NOT NULL — used for search |
| `force` | `varchar(20)` | NULL (`push`, `pull`, `static`) |
| `level` | `varchar(20)` | NULL (`beginner`, `intermediate`, `expert`) |
| `mechanic` | `varchar(20)` | NULL (`compound`, `isolation`) |
| `equipment` | `varchar(40)` | NULL |
| `category` | `varchar(30)` | NULL (`strength`, `cardio`, `stretching`, …) |
| `default_kind` | `varchar(20)` | NOT NULL DEFAULT `'STRENGTH'`, `chk_exercises_default_kind` CHECK IN (`'STRENGTH'`,`'CARDIO'`,`'HOLD'`) — V21. Normal measure type for the exercise, seeding new routine and session entries; backfilled from `category` on catalogue rows (`stretching` → `HOLD`, `cardio` → `CARDIO`) with `updated_at = now()` |
| `primary_muscles` | `text[]` | NOT NULL DEFAULT `'{}'`, `chk_exercises_primary_muscles` CHECK (`array_position(primary_muscles, NULL) IS NULL`) — V27 |
| `secondary_muscles` | `text[]` | NOT NULL DEFAULT `'{}'`, `chk_exercises_secondary_muscles` CHECK (`array_position(secondary_muscles, NULL) IS NULL`) — V27 |
| `instructions` | `jsonb` | NULL — ordered array of steps |
| `image_paths` | `text[]` | NOT NULL DEFAULT `'{}'` |
| `source` | `varchar(30)` | NOT NULL DEFAULT `'FREE_EXERCISE_DB'`, CHECK IN (`FREE_EXERCISE_DB`,`WGER`,`USER`) — V22 added `WGER` |
| `license_code` | `varchar(20)` | NULL, `chk_exercises_license_code` CHECK (`license_code IS NULL OR license_code IN ('CC-BY-SA-3.0','CC-BY-SA-4.0','CC0-1.0')`) — V22. Creative Commons licence code for licensed (wger) catalogue entries; absent for free-exercise-db and user-owned rows. Its absence says only that no Creative Commons code applies — it is not a statement about the rights in the pictures (see `THIRD-PARTY.md`) |
| `license_author` | `text` | NULL — V22. Upstream author attribution for licensed catalogue entries; null when upstream names nobody, never invented |
| `source_url` | `varchar(200)` | NULL — V22. Upstream source URL (`https://wger.de/exercise/{id}/view/`) for attribution; null for free-exercise-db and user-owned rows |
| `version`, `deleted_at` | | sync columns for both global catalogue and caller-owned rows |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Indexes:
- `idx_exercises_source_external` UNIQUE (`source`, `external_id`) WHERE `external_id IS NOT NULL` — V22 replaced `idx_exercises_external` so two feeds may share an external id; uniqueness is scoped per source
- `idx_exercises_owner` (`owner_id`)
- `idx_exercises_name_trgm` GIN (`name_normalized gin_trgm_ops`) — trigram search, V14
- `idx_exercises_owner_name` UNIQUE (`owner_id`, `name_normalized`) WHERE `owner_id IS NOT NULL AND deleted_at IS NULL` — V14
- `idx_exercises_muscles` GIN (`primary_muscles`)
- `idx_exercises_equipment` (`equipment`)

### places

A renameable place owned by a user. Gym, Home and Outdoor are seeded by V16 for existing users
and by `PlaceSeeder` at registration; both paths use the same names.

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `owner_id` | `uuid` | NOT NULL, FK → `users(id)` (`fk_places_owner`) |
| `name` | `varchar(60)` | NOT NULL |
| `is_archived` | `boolean` | NOT NULL DEFAULT false — removal is archiving, never deletion: a session logged two years ago still has to be able to say where it happened |
| `mode` | `varchar(10)` | NOT NULL DEFAULT `'INFERRED'`, `chk_places_mode` CHECK IN (`'INFERRED'`, `'DESCRIBED'`) — V17 |
| `equipment` | `jsonb` | NULL — V17; a JSON array of `RackEntryDto`, one per described implement |
| `version`, `deleted_at`, `client_updated_at` | | sync columns — the place root carries its own client clock: a new gym is exactly the thing named while standing in it with no signal |
| `client_stamp_version` | `integer` | NULL; row version that stored the current client stamp (V33) |
| `client_mutation_id` | `uuid` | NULL; mutation id that stored the current client stamp (V34) |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Index: `idx_places_owner` (`owner_id`, `is_archived`).

**`mode`/`equipment` (V17).** `mode` is stored rather than derived from `equipment
IS NOT NULL` because the rack editor and Places screen render three states, not two: nothing
entered (inferred lines only), described with an edit link, and a described place whose entries
happen to be empty — the third is not reachable from a nullness check. A `CHECK` on `mode`, where
`name` has none, is deliberate: mode is a closed set the client switches on and an unknown value
would send the UI down neither branch; `equipment` carries no CHECK because `RackEntryDto`'s own
`kind`/`mode` fields are validated as regex patterns rather than closed enums (a bundle newer than
the server may describe an equipment kind this server has never heard of — see
`RackEntryDto`'s javadoc), and the server never interprets the
contents, only validates and stores them.

`version DEFAULT 0` matches Hibernate's initial `@Version`, including inserts outside the
application.

> [!IMPORTANT]
> **Deliberately no unique index on `(owner_id, name)`.** A unique index on a syncable table turns an
> offline duplicate into a dead-lettered push, and two devices independently naming the same gym
> while offline is the exact scenario this application exists for. The client (`PlacesPage`) warns on
> a name that already exists; the database does not refuse it.

No path in the application sets `deleted_at` today — there is no `DELETE /api/v1/places/{id}`, and
removal is archiving, the `is_archived` flag above. The column exists because the change feed needs
somewhere to carry a tombstone the day a delete path is added; until then it is latent rather than
reachable.

### routines

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `owner_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `name` | `varchar(120)` | NOT NULL |
| `description` | `text` | NULL |
| `place` | `varchar(30)` | NULL; legacy column retained after V16. No application path reads or writes it; new rows leave it NULL. There is no remaining place CHECK |
| `place_id` | `uuid` | NULL, FK → `places(id)` (`fk_routines_place`) |
| `is_archived` | `boolean` | NOT NULL DEFAULT false |
| `origin_routine_id` | `uuid` | NULL, FK → `routines(id)` — set when a routine is copied: today by `POST /routines/{id}/duplicate`, and later also by an accepted share |
| `version`, `deleted_at`, `client_updated_at` | | sync columns |
| `client_stamp_version` | `integer` | NULL; row version that stored the current client stamp (V33) |
| `client_mutation_id` | `uuid` | NULL; mutation id that stored the current client stamp (V34) |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Indexes: `idx_routines_owner` (`owner_id`, `is_archived`), `idx_routines_origin`
(`origin_routine_id`), `idx_routines_place` (`place_id`).

### routine_exercises

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `routine_id` | `uuid` | NOT NULL, FK → `routines(id)` |
| `exercise_id` | `uuid` | NULL, FK → `exercises(id)` |
| `custom_name` | `varchar(160)` | NULL — exercise absent from the catalogue |
| `order_index` | `smallint` | NOT NULL |
| `kind` | `varchar(20)` | NOT NULL DEFAULT `'STRENGTH'`, CHECK IN (`STRENGTH`,`CARDIO`,`HOLD`) |
| `is_bodyweight` | `boolean` | NOT NULL DEFAULT false — V15. Seeded from the catalogue's `equipment` value at write time when the entry omits it (`'body only'` seeds `true`), overridable per entry; see the note under `exercise_sets` below for what the flag means at read time |
| `superset_group` | `uuid` | NULL — V15. Adjacent entries (by `order_index`) sharing a value form one superset. **No index**: `idx_routine_exercises_routine` below already loads a routine's children in `order_index` order, so grouping adjacent rows is a pass over a list already in memory and no query would use an index on this column. Not globally unique — it is scoped to one parent, and duplication copies it verbatim, so two routines may hold the same value |
| `target_sets` | `smallint` | NULL, `chk_routine_exercises_target_sets` CHECK (`target_sets IS NULL OR target_sets >= 0`) — V25 |
| `target_reps` | `varchar(20)` | NULL — `"12"`, `"8/leg"`, `"40 s"` |
| `target_rest_seconds` | `smallint` | NULL, `chk_routine_exercises_target_rest` CHECK (`target_rest_seconds IS NULL OR target_rest_seconds >= 0`) — V25 |
| `target_duration_seconds` | `integer` | NULL, `chk_routine_exercises_target_duration` CHECK (`target_duration_seconds IS NULL OR target_duration_seconds > 0`) — V21. Target time in seconds for `CARDIO` or `HOLD` entries, mirroring `session_exercises.target_duration_seconds` |
| `target_weight_kg` | `numeric(6,2)` | NULL, `chk_routine_exercises_target_weight` CHECK (`target_weight_kg IS NULL OR target_weight_kg >= 0`) — V28. Starting weight used only without eligible history; shared copies clear it |
| `target_set_reps` | `varchar(20)[]` | NULL, `chk_routine_exercises_set_reps` CHECK (`target_set_reps IS NULL OR (target_reps IS NULL AND kind = 'STRENGTH' AND target_sets IS NOT NULL AND cardinality(target_set_reps) BETWEEN 1 AND 100 AND cardinality(target_set_reps) = target_sets)`) — V29 |
| `target_set_weights_kg` | `numeric(6,2)[]` | NULL, `chk_routine_exercises_set_weights` CHECK (`target_set_weights_kg IS NULL OR (target_weight_kg IS NULL AND kind = 'STRENGTH' AND target_sets IS NOT NULL AND cardinality(target_set_weights_kg) BETWEEN 1 AND 100 AND cardinality(target_set_weights_kg) = target_sets)`) — V29 |
| `note` | `text` | NULL |
| `version`, `deleted_at` | | sync columns |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Constraint: `CHECK (exercise_id IS NOT NULL OR custom_name IS NOT NULL)` — this is BR-01 in
[Requirements §3.4](reprise-requirements.md#34-business-rules-and-validation).
Indexes: `idx_routine_exercises_routine` (`routine_id`, `order_index`),
`idx_routine_exercises_exercise` (`exercise_id`).

### routine_shares

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `routine_id` | `uuid` | NOT NULL, FK → `routines(id)` |
| `shared_by_user_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `shared_with_user_id` | `uuid` | NULL, FK → `users(id)` — recipient; single-use links set it on acceptance |
| `share_token` | `char(64)` | NULL, unique when non-null — SHA-256 digest for link shares, never the raw token (V28) |
| `reusable` | `boolean` | NOT NULL DEFAULT false — V28 |
| `link_share_id` | `uuid` | NULL, `fk_routine_shares_link` FK → `routine_shares(id)` — reusable-link acceptance parent (V28) |
| `status` | `varchar(20)` | NOT NULL, CHECK IN (`PENDING`,`ACCEPTED`,`DECLINED`,`REVOKED`) |
| `expires_at` | `timestamptz` | NULL |
| `responded_at` | `timestamptz` | NULL |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Indexes: `idx_routine_shares_token` UNIQUE (`share_token`) WHERE `share_token IS NOT NULL`,
`idx_routine_shares_recipient` (`shared_with_user_id`, `status`), `idx_routine_shares_routine`
(`routine_id`), `idx_routine_shares_shared_by` (`shared_by_user_id`),
`idx_routine_shares_link` (`link_share_id`, V28).
Foreign keys: `fk_routine_shares_routine`, `fk_routine_shares_shared_by`,
`fk_routine_shares_shared_with`, and `fk_routine_shares_link`; the status check is
`chk_routine_shares_status`.

`RoutineShare` extends `BaseEntity`, not `SyncableEntity`: shares have no mirror or outbox.

| Kind | `shared_with_user_id` | `share_token` | `link_share_id` | `reusable` | Status life |
|---|---|---|---|---|---|
| Email share | recipient | NULL | NULL | false | PENDING → ACCEPTED / DECLINED; expired = PENDING past `expires_at` |
| Single-use link | NULL until accepted, then the acceptor | digest | NULL | false | PENDING → ACCEPTED / REVOKED; expired = PENDING past `expires_at` |
| Reusable link | NULL | digest | NULL | true | PENDING → REVOKED; expired = PENDING past `expires_at` |
| Acceptance of a reusable link | acceptor | NULL | the link row | false | created ACCEPTED |

Email shares expire in 30 days; links in 1, 7 or 30 days. Expiry is judged on read against the
injected `Clock` (`expires_at <= now` is unavailable); `EXPIRED` is a view-only status, never
stored or rewritten by a job. Although the schema permits a null expiry, preview and accept
refuse it; reusable-link acceptance rows have no expiry.

The shared payload carries routine structure only: name, description, exercises, order, target
sets/reps, times, rest and entry notes. Starting weights, place, weight history, session records,
measurements and symptoms are excluded (BR-06).

### workout_sessions

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `routine_id` | `uuid` | NULL, FK → `routines(id)` — the routine this session was composed from, write-once (see below) |
| `performed_on` | `date` | NOT NULL |
| `place` | `varchar(30)` | NULL; legacy column retained after V16. No application path reads or writes it; unmatched legacy values remain stored with `place_id` NULL |
| `place_id` | `uuid` | NULL, FK → `places(id)` (`fk_sessions_place`) |
| `status` | `varchar(20)` | NOT NULL DEFAULT `'DRAFT'`, CHECK IN (`DRAFT`,`COMPLETED`) |
| `started_at` | `timestamptz` | NULL |
| `completed_at` | `timestamptz` | NULL |
| `duration_seconds` | `integer` | NULL, `chk_sessions_duration` CHECK (`duration_seconds IS NULL OR duration_seconds >= 0`) — V25 |
| `perceived_effort` | `smallint` | NULL, CHECK BETWEEN 1 AND 10 |
| `note` | `text` | NULL |
| `version`, `deleted_at`, `client_updated_at` | | sync columns |
| `client_stamp_version` | `integer` | NULL; row version that stored the current client stamp (V33) |
| `client_mutation_id` | `uuid` | NULL; mutation id that stored the current client stamp (V34) |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Indexes:
- `idx_sessions_user_performed` (`user_id`, `performed_on` DESC)
- `idx_sessions_sync` (`user_id`, `updated_at`) — change feed
- `idx_sessions_status` (`user_id`, `status`) WHERE `status = 'DRAFT'`
- `idx_sessions_routine` (`routine_id`)
- `idx_sessions_place` (`place_id`)

Constraint: `CHECK (status <> 'COMPLETED' OR completed_at IS NOT NULL)` — BR-02.

`routine_id` is write-once provenance. Both `POST /workout-sessions` and
`POST /workout-sessions/from-routine/{routineId}` can set it. `PUT /workout-sessions/{id}` cannot
change or clear it. See [API Endpoints — Workout Sessions](reprise-api-endpoints.md#workout-sessions--apiv1workout-sessions)
for the validation rule.

### session_exercises

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `session_id` | `uuid` | NOT NULL, FK → `workout_sessions(id)` |
| `exercise_id` | `uuid` | NULL, FK → `exercises(id)` |
| `custom_name` | `varchar(160)` | NULL |
| `order_index` | `smallint` | NOT NULL |
| `kind` | `varchar(20)` | NOT NULL, CHECK IN (`STRENGTH`,`CARDIO`,`HOLD`) |
| `is_bodyweight` | `boolean` | NOT NULL DEFAULT false — V15. Same meaning and seeding as `routine_exercises.is_bodyweight` above; a session composed from a routine carries the routine entry's value across, a session created directly seeds `false` unless the client states otherwise |
| `superset_group` | `uuid` | NULL — V15. Same rule as `routine_exercises.superset_group` above. **No index**, for the identical reason: `idx_session_exercises_session` below already loads a session's children in `order_index` order |
| `target_sets` | `smallint` | NULL, `chk_session_exercises_target_sets` CHECK (`target_sets IS NULL OR target_sets >= 0`) — V25. The session's own prescription, written once when the session is composed and never re-read from the routine afterwards (a routine is editable after the fact; judging a logged session against today's routine would judge it against a reference it was never trained under) |
| `target_reps` | `smallint` | NULL, `chk_session_exercises_target_reps` CHECK (`target_reps IS NULL OR target_reps >= 0`) — V25. Numeric only. A routine's `target_reps` is `varchar(20)` and can carry a label (`"8-12"`, `"8/leg"`); a label that does not parse as a strictly positive `smallint` resolves to `NULL` here, not to a parsed bound — the label itself still reaches the set's own `reps_label` |
| `target_set_reps` | `varchar(20)[]` | NULL, `chk_session_exercises_set_reps` CHECK (`target_set_reps IS NULL OR (kind = 'STRENGTH' AND cardinality(target_set_reps) BETWEEN 1 AND 100)`) — V30. The session's frozen per-set rep targets, copied verbatim from `routine_exercises.target_set_reps` on composition. Present only for `STRENGTH` entries; not tied to the session's set count |
| `target_weight_kg` | `numeric(6,2)` | NULL — matches `exercise_sets.weight_kg`'s range; target and actual loads stay signed for assisted movements |
| `target_duration_seconds` | `integer` | NULL, `chk_session_exercises_target_duration` CHECK (`target_duration_seconds IS NULL OR target_duration_seconds >= 0`) — V25. Matches `exercise_sets.duration_seconds`'s range |
| `target_rest_seconds` | `smallint` | NULL, `chk_session_exercises_target_rest` CHECK (`target_rest_seconds IS NULL OR target_rest_seconds >= 0`) — V25 |
| `note` | `text` | NULL |
| `version`, `deleted_at` | | sync columns |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Constraint: `CHECK (exercise_id IS NOT NULL OR custom_name IS NOT NULL)`.
Indexes: `idx_session_exercises_session` (`session_id`, `order_index`),
`idx_session_exercises_exercise` (`exercise_id`) — supports progression queries.

**A `NULL` `target_*` value means the session carried no prescription — logged freehand, or composed
before V15 — not that the prescription was missed.** A stall count or deload rule must skip a null
target rather than read its absence as a miss.

`routine_exercises.target_reps` and `session_exercises.target_reps` share a name and not a meaning:
the routine's is a template's label, the session's is what was asked for on one day, always a single
number or absent.

### exercise_sets

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `session_exercise_id` | `uuid` | NOT NULL, FK → `session_exercises(id)` |
| `set_index` | `smallint` | NOT NULL |
| `set_type` | `varchar(20)` | NOT NULL DEFAULT `'WORKING'`, CHECK IN (`WARMUP`,`WORKING`,`DROP`,`FAILURE`) |
| `reps` | `smallint` | NULL, `chk_sets_reps` CHECK (`reps IS NULL OR reps >= 0`) — V25 |
| `reps_label` | `varchar(20)` | NULL — non-numeric expression such as `"8/leg"` |
| `weight_kg` | `numeric(6,2)` | NULL — deliberately unbounded below, signed load for assisted movements |
| `per_side` | `boolean` | NOT NULL DEFAULT false — load carried per hand/side |
| `duration_seconds` | `integer` | NULL, `chk_sets_duration` CHECK (`duration_seconds IS NULL OR duration_seconds >= 0`) — V25 |
| `distance_km` | `numeric(6,3)` | NULL, `chk_sets_distance` CHECK (`distance_km IS NULL OR distance_km >= 0`) — V25 |
| `rpm` | `smallint` | NULL, `chk_sets_rpm` CHECK (`rpm IS NULL OR rpm >= 0`) — V25 |
| `rir` | `numeric(3,1)` | NULL, CHECK BETWEEN 0 AND 10 (`chk_sets_rir`) — widened from `smallint` in V15 so a half-point rating (`2.5`) is expressible, matching `rpe`'s resolution |
| `rpe` | `numeric(3,1)` | NULL, CHECK BETWEEN 6 AND 10 (`chk_sets_rpe`) — V15. The floor of 6 is a convention about which sets are worth rating at all, not a mirror of `rir`'s range |
| `rest_seconds` | `smallint` | NULL, `chk_sets_rest` CHECK (`rest_seconds IS NULL OR rest_seconds >= 0`) — V25 |
| `is_completed` | `boolean` | NOT NULL DEFAULT true |
| `note` | `varchar(255)` | NULL |
| `version`, `deleted_at` | | sync columns |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Index: `idx_sets_session_exercise` (`session_exercise_id`, `set_index`).
Constraint: `chk_sets_effort_scale CHECK (rir IS NULL OR rpe IS NULL)` — V15, at most one of the two
scales per row. A set keeps the scale it was logged in and is never rewritten into the other; a
history that mixes both scales across rows is normal. `0` means opposite things on the two scales:
RIR `0` is a set taken to failure, the most informative value the column holds, while RPE has no `0`
at all — a source or importer writing `0` for "not rated" must write it as absent instead, or the
record is corrupted in the direction that most distorts a progression reading.

`weight_kg` is always stored in kilograms; imperial display is converted on the client. When
`per_side` is true the total load is `weight_kg × 2` (BR-14) — this rule is implemented inside
`TotalVolumeMetric` and applies to total volume only; top set weight and estimated 1RM report the
stored value unchanged, because a lifter who pressed the 40s recognises 40 (progression design R3).

**When the owning exercise's `is_bodyweight` is true, `weight_kg` means added load — a dip belt, a
weight vest — not the total moved**, and `NULL` is not the same claim as `0.00` under that flag. The
trigger a progression rule must read is **the load actually logged, not the flag alone**: a
bodyweight set logged with no added load progresses in reps, and past a rep ceiling in sets; one
logged with added load has a load to progress and follows the ordinary weight-based rules; a barbell
lift logged at `0` has nothing to add to and progresses in neither. Keying the decision off the flag
alone gets a belted dip wrong; keying it off the logged weight alone gets an unloaded push-up wrong.
Both inputs are required.

### body_measurements

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK `fk_body_measurements_user` → `users(id)` |
| `measured_on` | `date` | NOT NULL |
| `weight_kg` | `numeric(5,2)` | NULL |
| `body_fat_percent` | `numeric(4,1)` | NULL |
| `waist_cm` | `numeric(5,1)` | NULL |
| `chest_cm` | `numeric(5,1)` | NULL |
| `hip_cm` | `numeric(5,1)` | NULL |
| `arm_cm` | `numeric(5,1)` | NULL |
| `thigh_cm` | `numeric(5,1)` | NULL |
| `neck_cm` | `numeric(5,1)` | NULL |
| `note` | `text` | NULL |
| `client_updated_at` | `timestamptz` | NULL; client mutation time (V35) |
| `client_stamp_version` | `integer` | NULL; row version that stored the current client stamp (V35) |
| `client_mutation_id` | `uuid` | NULL; mutation id that stored the current client stamp (V35) |
| `version` | `integer` | NOT NULL DEFAULT 0 (V9; V5 created it with default 1) |
| `deleted_at` | `timestamptz` | NULL |
| `created_at` | `timestamptz` | NOT NULL |
| `updated_at` | `timestamptz` | NOT NULL |

The BR-04 index is:

```sql
CREATE UNIQUE INDEX idx_measurements_user_date
ON body_measurements (user_id, measured_on)
WHERE deleted_at IS NULL;
```

`idx_measurements_user` (`user_id`, V10) and `idx_measurements_sync` (`user_id`, `updated_at`, V35,
for the change feed) also serve tombstoned rows, unlike the partial unique index above. A pushed row
that would be a second live row for a date is answered with the `DATE_TAKEN` conflict before this
index is reached.

### symptom_entries

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `occurred_on` | `date` | NOT NULL |
| `body_region` | `varchar(40)` | NOT NULL — `NECK`, `SHOULDER_RIGHT`, `LOWER_BACK`, … |
| `severity` | `smallint` | NOT NULL, CHECK BETWEEN 0 AND 10 |
| `description_encrypted` | `bytea` | NULL — AES-256-GCM, applied at the application layer |
| `tags` | `text[]` | NOT NULL DEFAULT `'{}'`; not in the 12b sync contract |
| `related_session_id` | `uuid` | NULL, FK → `workout_sessions(id)` |
| `related_exercise_id` | `uuid` | NULL, FK → `exercises(id)` |
| `custom_exercise_name_encrypted` | `bytea` | NULL; encrypted snapshot; mutually exclusive with `related_exercise_id` by `chk_symptoms_exercise_identity` |
| `issue_id` | `uuid` | NULL, FK → `symptom_issues(id)` |
| `client_updated_at` | `timestamptz` | NULL; client mutation time |
| `client_stamp_version` | `integer` | NULL; row version that stored the current client stamp (V33) |
| `client_mutation_id` | `uuid` | NULL; mutation id that stored the current client stamp (V34) |
| `version`, `deleted_at` | | sync columns |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Indexes: `idx_symptoms_user_date` (`user_id`, `occurred_on` DESC), `idx_symptoms_session`
(`related_session_id`), `idx_symptoms_exercise` (`related_exercise_id`) and `idx_symptoms_issue`
(`issue_id`).

Structural fields (region, severity, date) stay in plaintext so they remain queryable; only the free
text is encrypted. Encryption happens inside a JPA `AttributeConverter` so no service can persist
plaintext by accident — [Specification §6.3](reprise-specification.md#63-data-protection).

### symptom_issues

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `title_encrypted` | `bytea` | NOT NULL; AES-256-GCM |
| `body_region` | `varchar(40)` | NULL |
| `opened_on` | `date` | NOT NULL |
| `resolved_on` | `date` | NULL; `chk_symptom_issues_resolved` requires it not precede `opened_on` |
| `version`, `deleted_at`, `client_updated_at` | | sync columns |
| `client_stamp_version` | `integer` | NULL; row version that stored the current client stamp (V33) |
| `client_mutation_id` | `uuid` | NULL; mutation id that stored the current client stamp (V34) |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Index: `idx_symptom_issues_user` (`user_id`). V19 creates this table before adding `symptom_entries.issue_id`; neither relationship cascades on delete.

### Personal records — derived on read, not a table (V18)

Personal records are computed at request time from session history. No personal-record table
exists after V18 (`V18__drop_personal_records.sql`). See
[API Endpoints — Analytics](reprise-api-endpoints.md#analytics--apiv1analytics).

### push_subscriptions

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `endpoint` | `text` | NOT NULL, UNIQUE |
| `p256dh_key` | `text` | NOT NULL |
| `auth_key` | `text` | NOT NULL |
| `user_agent` | `varchar(255)` | NULL |
| `last_success_at`, `last_failure_at` | `timestamptz` | NULL |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

### reminders

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)`, UNIQUE (`idx_reminders_user_id`, V31) |
| `days_of_week` | `smallint[]` | NOT NULL, CHECK `chk_reminders_days_of_week` (`cardinality(days_of_week) BETWEEN 1 AND 7 AND days_of_week <@ '{1,2,3,4,5,6,7}'::smallint[]`, V31) — 1 = Monday … 7 = Sunday |
| `time_of_day` | `time` | NOT NULL |
| `timezone` | `varchar(64)` | NOT NULL |
| `message` | `varchar(160)` | NULL |
| `is_enabled` | `boolean` | NOT NULL DEFAULT true |
| `last_sent_at` | `timestamptz` | NULL |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

### oauth_grants

OAuth authorization grants (V26) for remote assistants connecting via RFC 6749.

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)` |
| `client_id` | `text` | NOT NULL — verified CIMD URL (e.g. `https://chatgpt.com/oauth/client.json`) |
| `client_name` | `varchar(80)` | NOT NULL — configured display name |
| `redirect_uri` | `text` | NOT NULL — verified redirect URI |
| `resource` | `text` | NOT NULL — target MCP endpoint URL (`https://app.reprise.fyi/mcp`) |
| `last_used_at` | `timestamptz` | NULL — approximate last use, throttled to 5 minutes |
| `revoked_at` | `timestamptz` | NULL — set immediately when user revokes grant or token reuse detected |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Index: `idx_oauth_grants_user` (`user_id`).

### oauth_grant_scopes

Scopes granted by the user to an assistant (V26).

| Column | Type | Constraints |
|---|---|---|
| `grant_id` | `uuid` | NOT NULL, FK → `oauth_grants(id)` |
| `scope` | `varchar(40)` | NOT NULL |

PK: (`grant_id`, `scope`). `chk_oauth_grant_scopes_scope` accepts ten values: `exercises:read`,
`exercises:write`, `sessions:read`, `sessions:write`, `routines:read`, `routines:write`,
`measurements:read`, `measurements:write`, `analytics:read`, `places:read`. Symptom scopes
(`symptoms:read`, `symptoms:write`) are deliberately omitted: health records reach a third-party
model only through an explicitly created personal token, never through OAuth sign-in (Key Decision 6).

### oauth_tokens

Access and refresh tokens issued under an OAuth grant (V26).

| Column | Type | Constraints |
|---|---|---|
| `id` | `uuid` | PK |
| `grant_id` | `uuid` | NOT NULL, FK → `oauth_grants(id)` |
| `kind` | `varchar(8)` | NOT NULL, CHECK IN (`ACCESS`, `REFRESH`) |
| `token_hash` | `char(64)` | NOT NULL, UNIQUE (SHA-256 of raw `rpr_oat_…` or `rpr_ort_…`) |
| `expires_at` | `timestamptz` | NOT NULL |
| `spent_at` | `timestamptz` | NULL — set upon refresh rotation; re-presenting revokes the grant |
| `created_at`, `updated_at` | `timestamptz` | NOT NULL |

Indexes: `idx_oauth_tokens_hash` UNIQUE (`token_hash`), `idx_oauth_tokens_grant` (`grant_id`).

## State Machines

Business-level description: [Requirements §3.5](reprise-requirements.md#35-state-machines).

**Workout session**

```mermaid
stateDiagram-v2
    DRAFT --> COMPLETED: complete()
    COMPLETED --> DRAFT: reopen() within 48 hours
    DRAFT --> Tombstone: delete()
    COMPLETED --> Tombstone: delete()
    note right of Tombstone
        deleted_at set; 90-day cleanup is planned
    end note
```

Completing a session publishes no `SessionCompletedEvent`: personal records are derived on read
and analytics has no cache.

**Routine share**

```mermaid
stateDiagram-v2
    PENDING --> ACCEPTED: accept email or single-use link
    PENDING --> DECLINED: decline email (recipient)
    PENDING --> REVOKED: revoke link (sharer)
    PENDING --> PENDING: accept reusable link
    note right of ACCEPTED
        Creates recipient routine with origin_routine_id
        Reusable acceptance creates a separate ACCEPTED row
    end note
```

Expiry is checked on read; it is not a stored transition. A reusable link remains PENDING on
acceptance. Revoking a link does not delete routines already copied.

## Initial Migration (V1)

```sql
CREATE EXTENSION IF NOT EXISTS citext;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE users (
    id                     uuid         PRIMARY KEY,
    email                  citext       NOT NULL,
    password_hash          text         NOT NULL,
    display_name           varchar(80)  NOT NULL,
    locale                 varchar(10)  NOT NULL DEFAULT 'en-GB',
    unit_system            varchar(10)  NOT NULL DEFAULT 'METRIC',
    timezone               varchar(64)  NOT NULL DEFAULT 'Europe/Istanbul',
    role                   varchar(20)  NOT NULL DEFAULT 'USER',
    email_verified_at      timestamptz,
    deletion_requested_at  timestamptz,
    created_at             timestamptz  NOT NULL DEFAULT now(),
    updated_at             timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT chk_users_unit_system CHECK (unit_system IN ('METRIC','IMPERIAL')),
    CONSTRAINT chk_users_role        CHECK (role IN ('USER','ADMIN'))
);
CREATE UNIQUE INDEX idx_users_email ON users (email);

CREATE TABLE refresh_tokens (
    id           uuid         PRIMARY KEY,
    user_id      uuid         NOT NULL,
    token_hash   char(64)     NOT NULL,
    family_id    uuid         NOT NULL,
    expires_at   timestamptz  NOT NULL,
    revoked_at   timestamptz,
    user_agent   varchar(255),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE UNIQUE INDEX idx_refresh_tokens_hash   ON refresh_tokens (token_hash);
CREATE INDEX        idx_refresh_tokens_user   ON refresh_tokens (user_id);
CREATE INDEX        idx_refresh_tokens_family ON refresh_tokens (family_id);
```

The schema uses `citext`, `pgcrypto` and `pg_trgm`. V9 aligns version defaults with Hibernate;
V10 indexes foreign-key child columns; V11 and V12 define invites and password-reset tokens.
V14 defines trigram exercise search and per-owner name uniqueness. Released migrations are
append-only.

`V20__drop_data_export_requests.sql` drops the unused asynchronous-export table. The delivered
archive is generated directly in memory and does not persist a file or request row.

`V21__add_exercise_default_kind_and_routine_target_duration.sql` adds `exercises.default_kind`
(with `chk_exercises_default_kind`), backfilling catalogue rows from category (`stretching` →
`HOLD`, `cardio` → `CARDIO`) with `updated_at = now()` and `version = version + 1`, and adds
`routine_exercises.target_duration_seconds` (with `chk_routine_exercises_target_duration`).

`V22__add_wger_catalogue_source.sql` widens `chk_exercises_source` to admit `'WGER'`, replaces
`idx_exercises_external` with `idx_exercises_source_external` on `(source, external_id)` so two feeds
may share an upstream key, and adds `license_code` (with `chk_exercises_license_code`),
`license_author` and `source_url` for per-row Creative Commons attribution.

`V23__add_places_read_scope.sql` widens `chk_api_token_scopes_scope` to admit `'places:read'`.

`V24__resend_exercises_with_images.sql` bumps `updated_at = now()` and `version = version + 1` on
live free-exercise-db rows with images (`image_paths <> '{}'`), so existing phones mirroring the
catalogue re-pull them through the change feed and receive `imagePaths`.

`V25__add_non_negative_checks.sql` adds twelve CHECK constraints enforcing non-negative floors
(`CHECK (col IS NULL OR col >= 0)`): `chk_sessions_duration` on `workout_sessions(duration_seconds)`;
`chk_sets_reps`, `chk_sets_duration`, `chk_sets_distance`, `chk_sets_rpm`, and `chk_sets_rest` on
`exercise_sets(reps, duration_seconds, distance_km, rpm, rest_seconds)`;
`chk_session_exercises_target_sets`, `chk_session_exercises_target_reps`,
`chk_session_exercises_target_duration`, and `chk_session_exercises_target_rest` on
`session_exercises(target_sets, target_reps, target_duration_seconds, target_rest_seconds)`; and
`chk_routine_exercises_target_sets` and `chk_routine_exercises_target_rest` on
`routine_exercises(target_sets, target_rest_seconds)`. Each constraint is added `NOT VALID`, so
deploying does not scan or fail on legacy data. A `DO` block then inspects each table: if no rows
hold a negative value (including soft-deleted tombstones), it validates the constraint; otherwise it
leaves the constraint `NOT VALID` and raises a `WARNING 'Constraint % remains NOT VALID: % violating rows'`.
On a clean database, all twelve constraints end validated. On a dirty database, existing rows remain
untouched and nothing rewrites history; however, PostgreSQL enforces `NOT VALID` constraints on later
updates, so any update or tombstone of an existing violating row will fail with a constraint violation
(surfacing as 500 `INTERNAL_ERROR` or sync `APPLY_FAILED`) until corrected in the same write.
Routine `target_duration_seconds` (`chk_routine_exercises_target_duration`, V21) remains strictly
positive (`> 0`). `exercise_sets.weight_kg` and `session_exercises.target_weight_kg` remain signed.
`routine_exercises.target_weight_kg` is non-negative under V28.

`V27__drop_null_exercise_muscles.sql` removes only NULL members from both exercise muscle arrays,
preserving order and valid names. Only affected live rows move `updated_at` and increment `version`,
so existing mirrors re-pull the cleaned lists; affected tombstones are cleaned but keep both. It adds `chk_exercises_primary_muscles` and
`chk_exercises_secondary_muscles` to prevent NULL members on later writes.

`V28__routine_sharing_and_starting_weight.sql` adds nullable
`routine_exercises.target_weight_kg numeric(6,2)` with `chk_routine_exercises_target_weight`,
widens `routine_shares.share_token` to `char(64)`, and adds `reusable`, `link_share_id`,
`fk_routine_shares_link` and `idx_routine_shares_link` as listed above. It changes no existing
status constraint; `EXPIRED` is never a stored value.

`V29__routine_per_set_targets.sql` adds nullable `routine_exercises.target_set_reps varchar(20)[]`
and `routine_exercises.target_set_weights_kg numeric(6,2)[]` with `chk_routine_exercises_set_reps`
and `chk_routine_exercises_set_weights`. Each array column must be NULL, or else the corresponding
scalar target (`target_reps` or `target_weight_kg`) must be NULL, `kind` must be `'STRENGTH'`,
`target_sets` must not be NULL, and the array cardinality must equal `target_sets` (between 1 and 100).

`V30__session_per_set_reps.sql` adds nullable `session_exercises.target_set_reps varchar(20)[]`
with `chk_session_exercises_set_reps`. The array must be NULL, or `kind` must be `'STRENGTH'`
and cardinality between 1 and 100.

`V31__reminder_days_check.sql` adds `chk_reminders_days_of_week CHECK (cardinality(days_of_week)
BETWEEN 1 AND 7 AND days_of_week <@ '{1,2,3,4,5,6,7}'::smallint[])` and `CREATE UNIQUE INDEX
idx_reminders_user_id ON reminders (user_id)`, enforcing at least one valid ISO weekday (`1..7`)
and at most one reminder row per account.

`V32__dumbbell_sets_per_hand.sql` sets `per_side = true` on every live set on an exercise with
`equipment = 'dumbbell'` whose flag was false, including any explicitly stored false. It advances
both `version` and `updated_at` on the changed sets and once on each owning session so the
incremental pull feed delivers the change.

`V33__client_stamp_version.sql` adds a nullable integer to `workout_sessions`, `routines`,
`places`, `symptom_entries` and `symptom_issues`. Existing values stay NULL. A stamped write
records the row's final version after the flush in the same transaction, without another version
increment. Writes preserving `client_updated_at` also preserve its version, and a direct PUT
omitting the stamp clears both columns.

`V34__client_mutation_id.sql` adds nullable `client_mutation_id uuid` to the same five tables.
Existing rows are not backfilled. Stamped writes record it in the same statement as the stamp
version. A stamped write with no id clears it, as does an unstamped replacement that clears the
stamp. An unstamped PATCH does not alter the stamp metadata. The id is only returned with a
version mismatch in sync push, not on pull.

`V35__measurement_client_stamp.sql` adds nullable `client_updated_at`, `client_stamp_version` and
`client_mutation_id` to `body_measurements`, which becomes the sixth offline-mutated root, and
`idx_measurements_sync (user_id, updated_at)` for its change feed. Existing rows keep NULL stamps.
A REST write to a measurement is an unstamped replacement and clears all three.

Because migrations are not reversible, schema changes are made
backward-compatibly in three steps — see [CI/CD — Database Backup](reprise-cicd.md#database-backup).

---

## Retention and Cleanup Jobs

| Job | Frequency | Action |
|---|---|---|
| `TombstoneCleanupJob` (planned) | Planned daily 03:00 | Permanently removes rows whose `deleted_at` is older than 90 days |
| `AuthTokenCleanupJob` | Daily 03:15 UTC | Deletes `refresh_tokens` and `password_reset_tokens` whose `expires_at` is older than the table's retention window. Revocation and use are **not** deletion triggers |
| `OAuthCleanupJob` | Daily 03:15 UTC | Deletes ACCESS tokens > 7 days past expiry, REFRESH tokens > 30 days past expiry, grants revoked > 30 days ago, and grants created > 30 days ago with no refresh token expiring within the last 30 days. Runs under `app.auth.token-cleanup-cron` |
| `CatalogImportJob` | Weekly Sunday 04:00 UTC | Fetches catalogue feeds (free-exercise-db, wger), upserts every entry into `exercises` and **tombstones** the catalogue rows the feed no longer carries, scoped per source. Also runs once at `ApplicationReadyEvent` when a catalogue source is empty **and** `app.catalog.seed-on-startup` is true — it is `false` in the `test` profile |
| `AccountPurgeJob` | Daily 03:30 UTC | Permanently deletes accounts 30 days past `deletion_requested_at` |
| `ReminderJob` | Every minute (`0 * * * * *` UTC) | Evaluates enabled `reminders` of accounts without `deletion_requested_at`, claims due occurrences with a conditional `UPDATE` on `last_sent_at`, and sends Web Push notifications (`PushSender`; deletes `push_subscriptions` rows on `404`/`410`) |

`AuthTokenCleanupJob`, `OAuthCleanupJob`, `CatalogImportJob`, `AccountPurgeJob`, and `ReminderJob` exist today. The purge schedule
is `app.account.purge-cron`; its work is one transaction per eligible user, so a failed account is
retried on the next nightly run without blocking later accounts. `TombstoneCleanupJob` remains
planned.

`RoutineSharePurgeRepository` covers `routine_shares` in one DELETE statement: rows sent by or
addressed to the user, or referencing one of their routines, including reusable-link acceptance
rows. This handles the self-FK within the statement; `AccountPurgeIT` checks purging either side.

The purge order is symptom (1), session (2), routine (3), measurement (4), exercise (5), place
(6), notification (7), auth (8), oauth (9), then `users` last. `OAuthAccountPurger` runs at order 9,
deleting `oauth_tokens`, then `oauth_grant_scopes`, then `oauth_grants` for the user before the user record is removed.
> [!WARNING]
> No foreign key requires a referenced
> session, routine, exercise, or place to belong to the same user. The purge clears foreign users'
> routine origin and place pointers before deleting the referenced rows, preserving their other data.
> Cross-user exercise references can still make the purge fail and retry nightly: although
> `routine_exercises.exercise_id`, `session_exercises.exercise_id`, and
> `symptom_entries.related_exercise_id` are nullable, the purge does not clear them.

`CatalogImportJob` is the odd one in this table: the cleanup and purge jobs remove data that has aged
out or been released, while it removes none — a catalogue entry the feed drops is tombstoned, because
`routine_exercises` and `session_exercises` hold foreign keys into `exercises` and an entry upstream
retired is still part of somebody's training history. A retired row therefore keeps every reference
to it, and the change feed delivers it to clients as a tombstone (`ExerciseSyncHandler` sends no
payload for a row with `deleted_at` set).

### Auth token retention

Auth-token cleanup retains revoked refresh tokens as reuse-detection evidence and sweeps both
refresh and password-reset tokens only after their expiry retention windows.

- **Revoked is not deletable.** Reuse detection in `RefreshRotationService.refresh` works by recognising a
  digest it has already seen: a replayed generation is found, observed to be revoked, and takes its
  whole family down with it. Deleting rows on revocation deletes exactly that evidence — the replay
  then looks like a guess, earns a bare 401, and the successor the thief may also be holding
  survives its full thirty days. The revoked row is the mechanism, so it outlives the credential.
- **Expiry is the only safe predicate**, and it protects both ends. An unexpired unrevoked row *is*
  somebody's live session; an unexpired unused reset token *is* a link sitting in somebody's inbox.
  Neither may be swept. A row past `expires_at` can do neither thing, whatever its `revoked_at` or
  `used_at` says, so one predicate serves both floors and the sweep needs no notion of what a token
  was used for.
Password-reset tokens use the same expiry-based cleanup predicate.

Each table then keeps its rows for a window measured **from expiry**, not from creation:

| Table | Property | Default | Why that long |
|---|---|---|---|
| `refresh_tokens` | `app.auth.refresh-token-retention` | `P30D` | A further 30 days past expiry — the same span as today's `app.jwt.refresh-ttl`, chosen to match it but **not derived from it and not asserted against it**, so changing that TTL leaves this default alone. Long enough that a copy taken at any point in a chain's life is still met by the row that ends the family rather than by an anonymous 401 |
| `password_reset_tokens` | `app.auth.reset-token-retention` | `P7D` | Nothing detects anything by finding this row — an unknown link, an expired one and a redeemed one are answered identically — so the row buys only a short "this account was recovered, and when" trail |

The two tables are swept in **separate transactions**, which is a lock-ordering requirement rather
than tidiness: `PasswordResetService.reset` holds a `password_reset_tokens` row while it updates
`refresh_tokens`, so a sweep that held refresh rows while waiting for reset rows would close a
deadlock cycle against it. Two transactions have no order to invert. Neither statement is batched:
at single-digit users a day's residue is single-digit rows.
