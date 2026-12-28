# Reprise — API Endpoints

> **Reprise docs** · [README](../README.md) · [Requirements](reprise-requirements.md) · [Specification](reprise-specification.md) · [Folder Structure](reprise-folder-structure.md) · [Database Schema](reprise-database-schema.md) · **API Endpoints** · [MCP Server](reprise-mcp-server.md) · [Testing](reprise-testing-strategy.md) · [CI/CD](reprise-cicd.md) · [Environment](reprise-environment-config.md) · [Toolchain](reprise-toolchain.md) · [Docs index](README.md)

## At a glance

- REST resources use `/api/v1`; OAuth discovery and static media sit outside that prefix.
- JWT sessions and scoped personal API tokens use bearer authentication; sync is JWT-only.
- Validation errors use RFC 9457 Problem Details with `code`, `traceId` and field violations.
- Mutable resource writes use the documented `If-Match` checks; stale versions return HTTP 409.
- Sync pushes whole aggregates first, then pulls a cursor feed; per-mutation conflicts use HTTP 200.
- Sync accepts up to 500 mutations; pull pages default to 50 rows and allow at most 200.
- Routine sharing is server-only and copies structure without starting weights or private history.

## Contents

- [At a glance](#at-a-glance)
- [Shared Contracts](#shared-contracts)
- [Auth — `/api/v1/auth`](#auth--apiv1auth)
- [Invites — `/api/v1/invites`](#invites--apiv1invites)
- [Users — `/api/v1/users`](#users--apiv1users)
- [Exercise Catalogue — `/api/v1/exercises`](#exercise-catalogue--apiv1exercises)
- [Places — `/api/v1/places`](#places--apiv1places)
- [Routines — `/api/v1/routines`](#routines--apiv1routines)
- [Routine Sharing — `/api/v1/routine-shares`](#routine-sharing--apiv1routine-shares)
- [Workout Sessions — `/api/v1/workout-sessions`](#workout-sessions--apiv1workout-sessions)
- [Body Measurements — `/api/v1/body-measurements`](#body-measurements--apiv1body-measurements)
- [Symptom Diary — `/api/v1/symptoms` and `/api/v1/symptom-issues`](#symptom-diary--apiv1symptoms-and-apiv1symptom-issues)
- [Analytics — `/api/v1/analytics`](#analytics--apiv1analytics)
- [Synchronisation — `/api/v1/sync`](#synchronisation--apiv1sync)
- [Export and Import — `/api/v1/export`, `/api/v1/import`](#export-and-import--apiv1export-apiv1import)
- [Account and Data Rights](#account-and-data-rights)
- [API Tokens — `/api/v1/api-tokens`](#api-tokens--apiv1api-tokens)
- [OAuth (Remote MCP Sign-in)](#oauth-remote-mcp-sign-in)
- [Notifications — `/api/v1/notifications`](#notifications--apiv1notifications)
- [Health and Observability](#health-and-observability)
- [Rate Limits](#rate-limits)
- [Static Media — `/media/exercises/*`](#static-media--mediaexercises)

REST base path `/api/v1`. Resource bodies use `application/json`; export downloads, multipart
imports and OAuth protocol endpoints declare their own content types below.
Authentication: `Authorization: Bearer <access_token>` (JWT) or `Authorization: Bearer <api_token>`
(programmatic clients, scope-checked).

Conventions and rationale: [Specification §4](reprise-specification.md#4-api-specification).
Persistence behind each resource: [Database Schema](reprise-database-schema.md).

## Shared Contracts

**Error format — RFC 9457 Problem Details**

```json
{
  "type": "https://reprise.io/errors/validation-failed",
  "title": "Validation failed",
  "status": 400,
  "detail": "Request contains invalid fields",
  "instance": "/api/v1/workout-sessions",
  "code": "VALIDATION_FAILED",
  "traceId": "6f1a2c9e4b7d",
  "errors": [
    { "field": "performedOn", "message": "must not be null" },
    { "field": "exercises[0].sets[1].reps", "message": "must be greater than or equal to 0" }
  ]
}
```

`detail` is the fixed sentence on every validation failure; `errors` carries the field violations.
`code` and `traceId` are on every error response. `errors` appears only on per-field validation
and field-violation failures. `traceId` matches `X-Request-Id` for log correlation.

Full error-code table: [Specification §4.3](reprise-specification.md#43-error-response-format).

**Pagination — cursor-based**

```
GET /api/v1/workout-sessions?cursor=eyJkIjoiMjAyNi0wOC0wOSJ9&limit=50
```
```json
{ "items": [ … ], "nextCursor": "eyJkIjoiMjAyNi0wNy0xOCJ9", "hasMore": true }
```

**Optimistic locking** — Mutable resources carry `version`, starting at 0 on creation and
incremented on writes. Endpoints that require `If-Match: <version>` say so below. On a supported
endpoint, a mismatch is `409 Conflict` carrying the current server `version`; an endpoint owns any
decision to apply version checks to deletion (BR-07).

> [!WARNING]
> **Version conflicts require a fresh read.** A `409` raised by the `If-Match` check
> carries `serverVersion`. One raised by a write that lost a concurrent race carries no version:
> there the check passed on both sides and the database refused the loser afterwards, so nothing at
> that layer knows what the winner wrote. Neither carries `serverState`: populating that needs the
> conflicting record itself, which only an endpoint that owns an aggregate can supply. The
> foundation's `VersionConflictException` carries the version alone, so until an endpoint documents
> `serverState` explicitly, a client that receives a `409` should re-`GET` the resource to obtain
> the server copy.
> Sync returns the server copy inline; the client retains its local payload — see
> [Synchronisation](#synchronisation--apiv1sync) — because resolving a conflict without showing the
> user both versions of a training record is exactly what
> [Key Decision 2](../CLAUDE.md) forbids. Treat `serverState` as present-if-documented, never as
> guaranteed.

**Common status codes** — `401` unauthenticated, `403` insufficient permission or scope, `404`
resource absent or owned by another user, `429` rate limited, `500` unexpected error.

---

## Auth — `/api/v1/auth`

| Method | Path | Description | Auth |
|---|---|---|---|
| POST | `/auth/register` | Register a new user with an invite code | None |
| POST | `/auth/login` | Issue access and refresh tokens | None |
| POST | `/auth/refresh` | Rotate the refresh token and issue a new pair | None |
| POST | `/auth/logout` | Revoke the refresh token family | JWT |
| POST | `/auth/password/forgot` | Send a reset link | None |
| POST | `/auth/password/reset` | Change the password using a reset token | None |

**POST /auth/login**

```json
{ "email": "user@example.com", "password": "…" }
```
```json
{
  "accessToken": "eyJhbGciOiJIUzUxMiJ9…",
  "refreshToken": "8f3a…",
  "expiresIn": 900,
  "user": {
    "id": "018f…",
    "email": "user@example.com",
    "displayName": "…",
    "locale": "en-GB",
    "unitSystem": "METRIC",
    "timezone": "Europe/Istanbul",
    "role": "USER",
    "createdAt": "2026-08-11T09:00:00Z"
  }
}
```

This is **the token-pair body**, and `/auth/register` and `/auth/refresh` return exactly the same
shape. `expiresIn` is the access token's remaining life in seconds; `refreshToken` is an opaque
random string, not a JWT, and the server stores only its digest. `user` is the same
representation `GET /users/me` returns, so a client needs no second call to render the profile.

`200` success · `400` missing field · `401` bad credentials · `429` after five attempts from one
IP in 15 minutes, **or** twenty attempts against one submitted address in 15 minutes.

A `429` carries `Retry-After` in seconds, and repeats it as `retryAfterSeconds` inside the problem
document so a client that cannot read the header still has it. The value is rounded **up**, so a
client that waits exactly that long does not wake a fraction of a second early and meet a second
`429`.

Two counters, and the second one is the one that survives a botnet: IP diversity is cheap, so an
attacker who spreads their guesses across many addresses never fills a per-IP window. The per-account
counter is keyed on the address **as submitted**, folded to lower case, before anything has looked
for an account under it — so an address that has an account and one that does not are counted
identically, refused on the same attempt, with the same document, at the same cost. A counter that
skipped unknown addresses would make the `429` the membership test the `401` refuses to be. Its
budget is deliberately the more generous of the two: anybody who knows an address can spend it on
the owner's behalf, so a tight per-account limit would be a lockout switch. Concretely: one client
address may spend five, so **four** addresses suffice to hold one account's 20-per-15-minutes budget
at zero, and `/auth/password/forgot` is the cheapest vehicle — it needs no credential, no invitation
and no account. `app.auth.account-attempts` is the knob if that ever has to be answered.

Both limits count **attempts, not failures** — a successful login spends from the same budget. This
agrees with the Rate Limits table below, and it is deliberate: a limiter that only counted failures
would have to ask whether the account exists before deciding to count, which would let a caller
distinguish a real address from an unknown one by whether they ran out of budget. That is precisely
the distinction the identical `401` exists to deny. A malformed body is rejected by validation
before the limiter is consulted, so it costs nothing.

Both are checked before the credential is looked at, so a refused request costs a map lookup and not
a bcrypt — which is both the work the limit exists to price and the work whose presence or absence
would otherwise time the answer to "does this address have an account?".

Token rotation and theft detection: [Specification §6.1](reprise-specification.md#61-authentication-flow).

**POST /auth/register**

```json
{ "inviteCode": "rpi_…", "email": "user@example.com", "password": "…", "displayName": "…" }
```

`201` created, returning the same token pair as login so the client needs no second round trip ·
`400` validation (the password floor is 12 characters, with no composition rules) · `401` the
invite is unknown, expired, already accepted, bound to another address, **or the address already
has an account**. Registration failures are deliberately indistinguishable from one another: a
distinct "email already registered" response would enumerate accounts for a small, identifiable
group, and the account check folds case because `users.email` is `citext`.

Rate limited on both counters, like login. The invitation is not enough on its own: the code carries
256 bits of randomness and cannot be guessed, but the **address** presented alongside it can be
chosen freely, and a taken address is refused *without spending the seat*. So one genuinely open
invitation lets its holder probe candidate address after candidate address for nothing, learning
which of them already have accounts, until one does not and consumes the seat. The per-IP counter is
what bounds that walk — each probe names a different account, so no per-account window ever fills.

This prices the probing; it does not close it. A holder of an open invitation can still learn, at
five addresses per fifteen minutes per IP, whether a given address has an account. Closing it would
mean spending the seat on a refused attempt, which punishes an honest typo with the loss of an
invitation, or answering `201` to an address that already exists, which is a lie the client would
act on. The residual is accepted and recorded here rather than papered over.

**The first account.** `inviteCode` also accepts `app.auth.bootstrap-invite-code` while — and only
while — the `users` table is empty; that registration produces an `ADMIN`. From the first account
onward the code is refused with the same `401` as any other unusable invitation, whatever it is set
to. See [Environment](reprise-environment-config.md#environment-variables).

**POST /auth/refresh**

```json
{ "refreshToken": "8f3a…" }
```

`200` with a fresh token pair · `400` missing or over-long field · `401` for a token that is
unknown, expired, revoked **or already spent**. Rotation is one-use: the presented generation is
revoked as the successor is issued, and presenting a spent one is treated as theft — the entire
family is revoked, so the legitimate client's current token stops working too and everyone must log
in again. The `401` says only that the session is over: naming the reason would confirm to whoever
replayed it that they hold a real token.

**POST /auth/logout**

```json
{ "refreshToken": "8f3a…" }
```

`204` · `401` without a bearer token. The one auth endpoint that requires a JWT: the family to
revoke is resolved from the token in the body **and** the authenticated caller, so a signed-in
user cannot end somebody else's session. Idempotent and deliberately silent about a token that is
unknown or not theirs — a distinguishable answer would reveal whether a guessed value is live.
Access tokens remain valid until expiry because logout does not change `credentials_changed_at`.
Every authenticated request compares the token's credential claim with that column. A password
change or recovery ends access tokens too; see
[Access tokens and a credential change](#access-tokens-and-a-credential-change).

**POST /auth/password/forgot**

```json
{ "email": "user@example.com" }
```

`204` with an empty body, whether or not the address has an account · `400` when the field is
missing · `429` from both of login's budgets — the per-IP one and the per-account one, the latter
also capping how many messages one mailbox can be made to receive. The response and its timing must
not answer "does this address have an account?" for a user base of single digits, so the mail send
is dispatched off the request thread, and the per-account counter is keyed on the submitted string
without looking anything up. The link opens the PWA's `/reset-password`, which removes the token from the address bar on load.

**POST /auth/password/reset**

```json
{ "token": "…", "newPassword": "…" }
```

`204` · `400` when the new password is under 12 characters · `401` for a token that is unknown,
expired or already used — one answer for all three · `429`. The token is single use and its digest
is what the row stores. A successful reset ends **every** session the account has — every
refresh-token family, and every access token already issued — because recovery is what someone does
when they believe their account is taken. See
[Access tokens and a credential change](#access-tokens-and-a-credential-change).

### Access tokens and a credential change

An access token is a signed JWT and no table is consulted for it, so revoking the refresh tokens
ends every session that can be *renewed* and none that is already in somebody's hand. Registration,
`PUT /users/me/password` and `POST /auth/password/reset` therefore stamp `users.credentials_changed_at`,
every access token carries that value as a claim, and a token whose claim no longer matches the row
is refused.

For a client this is one rule: **after a password change or a recovery, every access token issued
before it answers `401`, at once rather than within fifteen minutes.** The refusal is the ordinary
`UNAUTHENTICATED` problem document and is deliberately indistinguishable from an expired or
malformed token — a distinguishable one would tell whoever holds a stolen token what happened. A
token minted *after* the change works immediately, including one issued in the same second, so
logging in again is the whole of the remedy. The pair returned by `/auth/register`,
`/auth/login` and `/auth/refresh` is always usable at once.

---

## Invites — `/api/v1/invites`

Registration is invite-only, and invites are issued by an administrator.

| Method | Path | Description | Auth |
|---|---|---|---|
| POST | `/invites` | Create an invite; the raw code is returned **only in this response** | JWT, `ADMIN` |
| GET | `/invites` | List issued invites and their state (codes are never shown again) | JWT, `ADMIN` |
| DELETE | `/invites/{id}` | Revoke an unaccepted invite | JWT, `ADMIN` |

**POST /invites**

```json
{ "email": "friend@example.com", "expiresInDays": 14 }
```
```json
{ "id": "018f…", "code": "rpi_9f3a2c8e…", "email": "friend@example.com", "expiresAt": "2026-08-25T00:00:00Z" }
```

`201` · `400` when `expiresInDays` is outside 1–365 or `email` is malformed · `401` unauthenticated
· `403 INSUFFICIENT_SCOPE` for a caller who is not an `ADMIN`. No `Location` header: there is no
`GET /invites/{id}` to point one at. `email` is optional; when set, only that address may redeem
the invite, compared case-insensitively because `invites.email` is `citext`.

`code` appears in this response and nowhere else, ever. The row keeps only its SHA-256 digest, so
an administrator who loses the code issues another invitation rather than looking this one up.

**GET /invites**

```json
[
  {
    "id": "018f…",
    "email": "friend@example.com",
    "expiresAt": "2026-08-25T00:00:00Z",
    "acceptedAt": "2026-08-12T07:41:03Z",
    "createdAt": "2026-08-11T09:00:00Z"
  }
]
```

`200` · `401` · `403`. State without the credential: there is no `code` field in this shape, so the
listing cannot leak one. `acceptedAt` is absent while the seat is still open — null fields are
omitted throughout the API. Newest first, and **every** invitation in the system rather than only
the caller's: the deployment has one administrator by design. A second one would make that a
decision to revisit.

**A bare array, and deliberately unpaged** — the one documented exemption from the cursor
pagination [CLAUDE.md](../CLAUDE.md#api-conventions) requires of list endpoints. The user base is
single digits and invitations are issued by hand, so every invitation this system will ever create
fits comfortably in one response; a cursor envelope here would be ceremony with no page to turn.
The exemption is bounded by that argument, not by convenience: any list that grows with user
activity — sessions, sets, measurements, the change feed — takes the envelope. If the invitation
list ever needs one, adding it is a breaking change to this shape, so it is recorded here rather
than left as a surprise.

**DELETE /invites/{id}**

`204` · `400` for a malformed id · `401` · `403` · `404 RESOURCE_NOT_FOUND` for an unknown id ·
`422 BUSINESS_RULE_VIOLATION` for an invitation that has already been accepted. An accepted
invitation is the record of who was let in, and deleting it would erase that; revocation is for
seats that are still open. The row is deleted outright rather than tombstoned — an invitation is
not user data that syncs to a device.

---

## Users — `/api/v1/users`

| Method | Path | Description | Auth |
|---|---|---|---|
| GET | `/users/me` | Profile | JWT |
| PATCH | `/users/me` | Display name, unit system, locale, timezone | JWT |
| PUT | `/users/me/password` | Change password (old password required) | JWT |

Every route is `/me`: the account acted on is the authenticated caller's, and there is no path
variable with which to name another. That is the authorisation rule, enforced by the shape of the
API rather than by a check somebody can forget.

**GET /users/me**

```json
{
  "id": "018f…",
  "email": "user@example.com",
  "displayName": "Ada",
  "locale": "en-GB",
  "unitSystem": "METRIC",
  "timezone": "Europe/Istanbul",
  "role": "USER",
  "createdAt": "2026-08-11T09:00:00Z"
}
```

`200` · `401`. There is no field here able to carry a credential, and none for `email` or `role` in
the PATCH body either — a patch DTO is the whole model of what a caller may change about
themselves, so a field that does not exist is a privilege that cannot be self-granted.

**PATCH /users/me** — `200` with the updated profile · `400` when a value exceeds its column width,
or when a field is named but blank · `401`. Every field is optional and an omitted one is left
alone, never blanked. Omitting a field and sending it empty are different requests: the first means
"leave it alone", the second is refused, because registration requires a non-blank display name and
a patch must not be able to reach a state registration cannot.

**PUT /users/me/password**

```json
{ "currentPassword": "…", "newPassword": "…" }
```

`204` · `400` when the new password is under 12 characters · `403 CURRENT_PASSWORD_INCORRECT` when the
**current** password is wrong (not `401`: a client reads `401` as an expired token and would
refresh, retry and sign the user out over a typo; account deletion answers the same) · `429` after 5 attempts in 15 minutes, counted per authenticated caller and not per IP
(row 3 of [Rate Limits](#rate-limits)). PUT and not PATCH: a password is replaced whole. Requiring
the current one means a stolen access token is not by itself enough to lock the owner out.

Changing the password ends every session for that user: a password change is what someone does when
they believe they are compromised, so nothing that existed before it must survive it. Every
refresh-token family is revoked, and every access token already issued stops being accepted — see
[Access tokens and a credential change](#access-tokens-and-a-credential-change). The access token
the caller made this very request with is included; the client re-authenticates.

---

## Exercise Catalogue — `/api/v1/exercises`

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/exercises` | Search and filter | `exercises:read` |
| GET | `/exercises/{id}` | Single exercise with instructions | `exercises:read` |
| POST | `/exercises` | Create a user-owned exercise | `exercises:write` |
| PATCH | `/exercises/{id}` | Update a custom exercise (catalogue rows are immutable, BR-05) | `exercises:write` |
| DELETE | `/exercises/{id}` | Soft-delete a custom exercise | `exercises:write` |
| GET | `/exercises/filters` | Available equipment, muscle and category values | `exercises:read` |

The scopes above are enforced for API tokens by `TokenRouteScopes` in the filter chain:
`exercises:read` for the `GET` endpoints, and `exercises:write` for `POST`, `PATCH`, and `DELETE`.
A token lacking the required scope receives `403 INSUFFICIENT_SCOPE`. Token writes additionally
require `app.features.mcp-write-tools: true` (`403 FEATURE_DISABLED` when off). Standard JWT
authentication is also accepted.

`GET /exercises` and `GET /exercises/{id}` return the global catalogue (`owner_id IS NULL`) plus the
caller's own exercises and nothing else; `GET /exercises/filters` returns catalogue values alone,
for the reason given under it. `PATCH` and `DELETE` reach only the caller's own rows — another
user's exercise is `404` and never `403`, so its existence does not leak, while a catalogue row is
`403`, because it is globally visible and refusing it leaks nothing (BR-05). `POST` names no
existing row: an id already taken is a failed insert and answers `409`, whoever holds it.

Exercise detail and sync responses expose `imagePaths`, not `imageUrls`. Catalogue images are mirrored locally
and served by Caddy at `/media/exercises/*`; see [Static Media](#static-media--mediaexercises).

**GET /exercises**

Query parameters: `q` (free text), `equipment`, `muscle`, `category`, `level`, `ownedOnly`
(`true` or `false` — any other value is refused), `cursor`, `limit` (default 50, max 200).

A parameter this endpoint does not understand is `400`, and so is one sent twice. A misspelt filter
would otherwise return the unfiltered catalogue to a client that believed it had filtered it, and
choosing between two values for one parameter would be a guess. A blank value means "not sent".

`muscle` matches **primary muscles only**. A row's `secondaryMuscles` are returned but never
filtered on, so an exercise that works a muscle secondarily is absent from that filter's results.

`q` folds the query the same way every stored name was folded, then matches a substring or a
trigram-similar word, so a fragment inside a word and a mistyped word both find rows. A query that
folds to nothing — a stray space — is dropped rather than refused, and the unfiltered list comes
back.

```json
{
  "items": [
    {
      "id": "018f2c…",
      "name": "Seated Cable Rows",
      "equipment": "cable",
      "category": "strength",
      "defaultKind": "STRENGTH",
      "level": "beginner",
      "primaryMuscles": ["middle back"],
      "secondaryMuscles": ["biceps", "lats"],
      "source": "FREE_EXERCISE_DB"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

`200` · `400` for an unknown or repeated parameter, a non-numeric `limit`, a `limit` above 200 or
below 0, an `ownedOnly` that is neither `true` nor `false`, or a malformed `cursor` · `401`.

**GET /exercises/filters**

The values a client may build a filter menu from. Catalogue rows only: the answer is cached and
shared between callers, so a value taken from one user's own exercise would be offered to everyone
else.

```json
{
  "equipment": ["barbell", "cable", "dumbbell"],
  "muscles": ["biceps", "middle back", "quadriceps"],
  "categories": ["strength", "stretching"]
}
```

`200` · `401`. Each list is sorted and free of duplicates. Only a catalogue import can change these
values, and that import empties the cache when it finishes; the cache's own one-hour expiry is a
backstop under that, not the mechanism.

**No client builds a menu from this route.** The PWA filters its local mirror of the catalogue
(`db.exercises`) and derives its facet menus from the rows actually on the device
(`features/exercise/facets.ts`), so the options describe what this device can return — a
server-supplied list rendered offline would offer values matching zero local rows. The route stays
correct for a client that filters server-side; mirrored clients calculate their facets locally.

**GET /exercises/{id}**

```json
{
  "id": "018f2c…",
  "name": "Seated Cable Rows",
  "force": "pull",
  "level": "beginner",
  "mechanic": "compound",
  "equipment": "cable",
  "category": "strength",
  "defaultKind": "STRENGTH",
  "primaryMuscles": ["middle back"],
  "secondaryMuscles": ["biceps", "lats"],
  "instructions": ["Sit down on the machine…", "…"],
  "imagePaths": ["Seated_Cable_Rows/0.jpg", "Seated_Cable_Rows/1.jpg"],
  "source": "FREE_EXERCISE_DB",
  "ownerId": null,
  "version": 0,
  "updatedAt": "2026-08-12T09:00:00Z"
}
```

`200` · `400` for an id that is not a UUID · `401` · `404` when the exercise is absent, tombstoned or
another user's — one answer for all three. `ownerId` is `null` on a catalogue row and the caller's id
on their own. `version` is the value the next `If-Match` on this row must carry; the list items in
`GET /exercises` do not include it, so a client that only searched must fetch the detail before it
can write. `source` may be `FREE_EXERCISE_DB`, `WGER`, or `USER`. Attribution fields `licenseCode`
(`CC-BY-SA-3.0`, `CC-BY-SA-4.0` or `CC0-1.0`), `licenseAuthor` (upstream credit, omitted when upstream
names nobody) and `sourceUrl` (`https://wger.de/exercise/{id}/view/`) are present for `WGER` rows;
they are null and omitted from the JSON (via `default-property-inclusion: non_null`) on every non-WGER row.
`imagePaths` holds stored relative image names (`Barbell_Squat/0.jpg`), never URLs; it is empty for
wger, custom and imageless rows, and the PWA builds `/media/exercises/<name>` from each.

**POST /exercises**

```json
{
  "id": "018f2c…",
  "name": "Sled Push",
  "force": "push",
  "level": "beginner",
  "mechanic": "compound",
  "equipment": "sled",
  "category": "strength",
  "defaultKind": "STRENGTH",
  "primaryMuscles": ["quadriceps"],
  "secondaryMuscles": ["glutes"],
  "instructions": ["Load the sled…"]
}
```

`id` is **supplied by the client** — a UUIDv7 — because a row created offline must keep the identity
it already has on the device that made it. It stays optional: a client with no offline life (an
assistant holding an API token, or curl) sends none and the server mints one. An id already in the
table fails as an insert and never lands on the row that holds it, including when that row belongs
to somebody else.

`externalId` is **refused**, not ignored: sending one is `400` naming that field. It identifies a
catalogue row and must not be forgeable. `source` and `ownerId` are not accepted at all — the server
sets both, to `USER` and the caller. `defaultKind` is optional (`STRENGTH`, `CARDIO`, `HOLD`),
defaulting to `STRENGTH`; a misspelt kind is `400`. `name` is required and at most 160 characters;
`force`, `level` and `mechanic` at most 20, `equipment` 40, `category` 30.

`201` with `Location: /api/v1/exercises/{id}` and the full detail body · `400` for a missing or
over-length field, an `externalId`, a misspelt `defaultKind`, a name that contains a control or
invisible character, or a name that folds to nothing (a non-breaking space is not blank to
`@NotBlank`, but it is to the fold) · `401` · `409 DUPLICATE_RESOURCE` when the caller already has
a live exercise whose name folds to the same value, or when the supplied `id` is already taken. A
catalogue name may be re-used: one owner's own variant of "Bench Press" is legitimate.

**PATCH /exercises/{id}**

```json
{ "name": "Sled Drag", "equipment": "sled", "defaultKind": "STRENGTH" }
```

Every field of the POST body except `id` and `externalId`, all optional. An omitted field is left
alone rather than blanked (`defaultKind` sent as null or omitted leaves the stored value unchanged),
so a patch cannot discard data the client never mentioned. A misspelt `defaultKind` is `400`. A
`name` that is sent meets the same rules a created one does.

Nullable text fields (`force`, `level`, `mechanic`, `equipment`, `category`) may be cleared by
listing them in `clearFields`. A field cannot be both set to a value and listed in
`clearFields` (`400 VALIDATION_FAILED` naming the field). Unknown or null members in `clearFields`
are `400 VALIDATION_FAILED`. An empty array `clearFields: []` clears nothing. Lists (`primaryMuscles`,
`secondaryMuscles`, `instructions`) are emptied by sending `[]` (they are not clearable via `clearFields`).
`name` and `defaultKind` cannot be cleared.

```json
{ "equipment": null, "clearFields": ["equipment", "category"], "primaryMuscles": [] }
```

`200` with the updated detail — carrying the version the **next** write must send · `400` when
`If-Match` is missing or a field is invalid · `401` · `403` when the id names a catalogue row
(BR-05) · `404` when it names another user's row or none · `409 VERSION_CONFLICT` with
`serverVersion` when `If-Match` is stale, or `409 DUPLICATE_RESOURCE` when the new name collides
with another of the caller's.

**DELETE /exercises/{id}**

`204` · `400` when `If-Match` is missing · `401` · `403` for a catalogue row · `404` for another
user's row or none · `409 VERSION_CONFLICT` when `If-Match` is stale.

A tombstone, never a removal: a delete made on one device has to propagate to the next, and a row
that was really gone would be re-inserted by the following sync. The name is freed — the uniqueness
index is partial on `deleted_at IS NULL` — so the owner may create it again.

---

## Places — `/api/v1/places`

Three routes manage renameable places owned by the caller. `PlaceSeeder` seeds Gym, Home and
Outdoor at registration.

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/places` | The caller's own places, unarchived, alphabetical by name | `places:read` |
| POST | `/places` | Create | — |
| PATCH | `/places/{id}` | Rename and/or archive | — |

**API token access**: `GET /places` requires the `places:read` scope so an
assistant can resolve a place name. `POST /places`, `PATCH /places/{id}` and every other
`/places/**` route stay `DENIED` in the central `TokenRouteScopes` table and answer an API token
`403 INSUFFICIENT_SCOPE`; they require standard JWT authentication. There is no places write
scope, because no tool writes places. The line count of this paragraph is kept at six on purpose:
code comments cite `docs/reprise-api-endpoints.md:<line>` for later sections.

**No `GET /{id}`.** `GET /places` already returns everything a caller with a handful of places
needs — there is no list page to page through, so there is nothing a single-row fetch would save.
**No `DELETE`.** Removal is archiving, the `archived` flag `PATCH` sets, so a session logged two
years ago can still say where it happened.

Every route resolves the caller from the authenticated principal and reaches only places that
principal owns. A place that is absent, tombstoned or another user's is one answer everywhere —
`404` for all three, never `403` — so a stranger's place cannot be told apart from one that never
existed; see `PATCH`, below, for why that correction mattered enough to record. Ownership is
resolved before a version is ever read, so a stale `If-Match` against a stranger's row still answers
`404` rather than a `409` that would hand the caller the stranger's real version number.

**GET /places**

No query parameters, and **no cursor pagination**, unlike every other list route in this document —
the response is a plain JSON array. A handful of places per user is the shape this table exists for;
the paging machinery every other list carries buys nothing at that size, and if that ever stops
being true this is the one route that needs revisiting rather than copying.

Returns the caller's places that are neither archived nor tombstoned, alphabetical by name.

```json
[
  {
    "id": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a40",
    "name": "Gym",
    "archived": false,
    "mode": "INFERRED",
    "version": 0,
    "updatedAt": "2026-08-12T09:00:00Z",
    "clientUpdatedAt": null
  }
]
```

**`mode`** is `"INFERRED"` or `"DESCRIBED"`, never absent — every place has
one, defaulting to `INFERRED` at the database level. **`equipment`** is a JSON array of rack entries
(one per described implement — barbell, a loadable dumbbell pair, a fixed-dumbbell rack, …) when
`mode` is `"DESCRIBED"` and the caller has actually described something; `application.yml`'s
`default-property-inclusion: non_null` means a place nobody has described (the example above) omits
the key entirely rather than sending `"equipment": null`. `RackEntryDto`'s own javadoc records why
its `kind`/`mode` fields are validated as string patterns rather than closed enums: the server
validates the shape and never interprets it, so a client bundle newer than the server can describe
an equipment kind this server has never heard of without being refused. See
[Database Schema — places](reprise-database-schema.md#places).

`200` · `401`.

**POST /places**

```json
{ "id": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a40", "name": "Garage" }
```

`id` is **mandatory**, client-generated, matching `POST /routines` rather than the catalogue's
optional one — offline-created rows keep their identity after sync (Key Decision 1). `name` is
required, at most 60 characters. No `archived` field: a place created through this route is always
active. An offline client that creates and archives one before its outbox ever reaches the server
carries that final state through the sync push instead. `CreatePlaceRequest`'s javadoc records that `archived` is not accepted here; the reason a REST caller
cannot pre-archive a place while an offline one can is spelled out on `PlaceService#create` and on
`PlaceSyncHandler#archivedOf`, which reads the field off the payload as a named exception. `POST`
accepts optional `nativeEquipmentVersion: 1` and empty `removeNativeEquipment: []`; non-empty create
removals are rejected `400`. See [Synchronisation](#synchronisation--apiv1sync) below.

Response: the full place, `version: 0`.

`201` with `Location: /api/v1/places/{id}` and the place body · `400` for a missing or blank `name`,
or one over 60 characters, or non-empty create removals · `401` · `409 DUPLICATE_RESOURCE` when the supplied `id` already names a
place, whoever owns it. **Not `409` for a duplicate name** — V16 deliberately carries no unique
index on `(owner_id, name)`: a unique index on a syncable table turns an offline duplicate into a
dead-lettered push, and two devices independently naming the same gym while offline is the exact
scenario this table exists for; see [Database Schema — places](reprise-database-schema.md#places).

**PATCH /places/{id}**

```json
{ "name": "Garage", "archived": true }
```

**`name` is required on every call, unlike `PATCH /routines/{id}`'s optional one**: a caller
renaming or archiving a place is expected to resend the name it already has when that is not the
field changing. `archived` is a boxed boolean and optional; absent means "no change" — never
"un-archive" — the same tri-state rule `PATCH /routines/{id}` already follows for its own
`archived`, needed here for the identical reason: a primitive `boolean` would silently un-archive a
place on every rename-only patch, because Jackson has no way to leave a primitive field unset.

**`mode` and `equipment`** accompany
`name`/`archived` on this route. Both are optional and follow the identical tri-state rule: absent
means "no change requested", so a plain rename never silently wipes a rack description. `mode`
accepts only `"INFERRED"` or `"DESCRIBED"`; `equipment` is a JSON array of rack entries, each
cascade-validated by `RackEntryDto`.

**Rack entry units and wire forms:** each entry carries its own unit:
- *Legacy kg wire form:* `baseKg`, plates `sizeKg`, no `unit` field. New kg entries are written in
  this form; legacy documents read as kg and are never rewritten.
- *Native form:* `unit` (`"kg"` or `"lb"`), `base`, plates `size`, and `step`/`min`/`max` for RANGE.
  Lb entries are always native. Equipment numbers stay in their own unit; account units never convert
  or rewrite equipment.
- *Native limits (`NativeRackLimits`):* lb loads/base/steps/min/max sit on a 0.1 lb grid, and lb plate
  sizes on a 0.05 lb grid (paired plates always produce a 0.1 lb load). At most 12 plate sizes per
  native entry; plate counts 0–100; numeric values ≤ 100000. Legacy kg validation is unchanged.

**Native removal protocol:**
Two write-only fields at the request top level govern equipment updates:
- `nativeEquipmentVersion`: optional integer marker; accepts exactly `1` (absent/null retains unmarked
  carry-over behaviour).
- `removeNativeEquipment`: optional array of `{ "kind": "...", "unit": "kg" | "lb" }` keys to delete.
- *Carry-over invariant:* omission, marker alone, `equipment: []`, or rename/archive never remove a
  native entry. Stored native entries missing from incoming `equipment` are carried over and appended.
- *Removal rules:* non-empty removals require marker `1` and a present `equipment` array. Unsupported
  markers, unmarked removals, duplicate keys, malformed keys, removals naming an entry also present in
  incoming `equipment`, and removals on `POST` are rejected `400`. A removal naming a missing stored
  key is a no-op.
- *Concurrency:* checked by ordinary `If-Match` / `serverVersion`; there is no per-removal version.
- *Write-only:* neither field appears in `PlaceResponse` or stored `equipment` JSONB.
- *Mode resolution:* when `equipment` is present, `mode` reflects the final list after carry-over and
  removal: non-empty is `DESCRIBED`, empty is `INFERRED`.

```json
{
  "name": "Gym",
  "archived": false,
  "mode": "DESCRIBED",
  "equipment": [
    {
      "kind": "BARBELL",
      "mode": "COUNT",
      "unit": "lb",
      "base": 45,
      "implementCount": 1,
      "plates": [
        { "size": 45, "count": 4 },
        { "size": 25, "count": 2 }
      ]
    }
  ],
  "nativeEquipmentVersion": 1,
  "removeNativeEquipment": [
    { "kind": "FIXED_DUMBBELL", "unit": "lb" }
  ]
}
```

**404 for an absent, tombstoned or foreign place.** One answer prevents disclosure of another
user's place, matching `RoutineDetailReader#require`.

`200` with the updated place · `400` when `If-Match` is missing, `name` is blank or over-length,
`mode`/`equipment` fail `RackEntryDto`/`NativeRackLimits` validation, or removal protocol is violated
(unsupported marker, unmarked removal, missing equipment array, duplicate/malformed removal keys, or
removal also in incoming equipment) · `401` · `404` when the place is absent, tombstoned or another
user's · `409 VERSION_CONFLICT` with `serverVersion` when `If-Match` is stale.

---

## Routines — `/api/v1/routines`

Eight routine routes are shipped, alongside the nine-route
[Routine Sharing](#routine-sharing--apiv1routine-shares) family:

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/routines` | The user's routines (`?includeArchived=`) | `routines:read` |
| GET | `/routines/{id}` | Single routine with exercises | `routines:read` |
| POST | `/routines` | Create, with its whole exercise list | `routines:write` |
| PUT | `/routines/{id}` | Full replacement, including the exercise list | `routines:write` |
| PATCH | `/routines/{id}` | Name, description, placeId, archive state | `routines:write` |
| DELETE | `/routines/{id}` | Soft delete, tombstoning every live exercise too | `routines:write` |
| POST | `/routines/{id}/duplicate` | Create a copy, keeping the copy's origin | `routines:write` |
| POST | `/routines/from-session/{sessionId}` | Turn a logged session into a reusable routine | `routines:write` |

The scopes above are enforced for API tokens by `TokenRouteScopes`: `routines:read` for `GET`
routes, and `routines:write` for `POST`, `PUT`, `PATCH`, `DELETE`, duplicate, and from-session.
A token lacking the required scope receives `403 INSUFFICIENT_SCOPE`. Token writes additionally
require `app.features.mcp-write-tools: true` (`403 FEATURE_DISABLED` when off). Standard JWT
authentication is also accepted.

Every route resolves the caller from the authenticated principal and reaches only routines that
principal owns. A routine that is absent, tombstoned or another user's is one answer everywhere —
`404` for all three — so a stranger's routine cannot be told apart from one that never existed. A
path `{id}` that is not a UUID is `400`, the same shared type-mismatch handling every
`@PathVariable UUID` route in this document uses.

**Every route below also answers `403`** for a caller authenticated as a principal type other than
the one it expects — `CurrentUser.require` guards all eight, exactly as it guards the catalogue's
routes, and answers before any routine is looked up. There is only one principal type today; the
next is the personal API token an MCP client will present.

**`orderIndex` in every response is the server's own dense numbering** — `0, 1, 2, …` with no gaps
— never necessarily the value a create or replace payload sent. A client's numbers express relative
order only; the server sorts by them, renumbers densely from zero, and what comes back in the
response is authoritative from that point on.

**GET /routines**

Query parameters: `includeArchived` (`true` or `false` — any other value is refused), `cursor`,
`limit` (default 50, max 200).

An unknown or a repeated query parameter is `400`, for the same reason `GET /exercises` refuses
one: Spring drops an unrecognised `@RequestParam` silently, and a client that misspelt
`includeArchived` would otherwise be shown the unfiltered list as though it had been filtered.
`includeArchived` accepts the literal strings `true` or `false` only — `Boolean.parseBoolean`-style
leniency is deliberately not used, because it answers `false` to anything that is not `"true"`,
which would silently list active routines only for a value like `includeArchived=yes`.

Sorted by `name`, tie-broken by `id` — not by `updatedAt` or creation order — so the cursor carries
a name and an id rather than a date, opaque to the client either way.

```json
{
  "items": [
    {
      "id": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a44",
      "name": "Gym — Lower Body",
      "placeId": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a40",
      "archived": false,
      "exerciseCount": 6,
      "version": 2,
      "updatedAt": "2026-08-12T09:00:00Z"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

`200` · `400` for an unknown or repeated parameter, a non-numeric `limit`, a `limit` above 200 or
below 0, an `includeArchived` that is not `true` or `false`, or a malformed `cursor` · `401` · `403`.

**GET /routines/{id}**

The full detail body (below), with the exercises the routine still has, in the server's dense
order.

`200` · `400` for an id that is not a UUID · `401` · `403` · `404` when the routine is absent,
tombstoned or another user's.

**POST /routines**

```json
{
  "id": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a44",
  "name": "Gym — Lower Body",
  "placeId": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a40",
  "description": "Wednesdays and Saturdays",
  "exercises": [
    {
      "id": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a45",
      "exerciseId": "018f2c…",
      "orderIndex": 0,
      "kind": "STRENGTH",
      "targetSets": 3,
      "targetReps": "12",
      "targetRestSeconds": 90,
      "targetDurationSeconds": null,
      "targetWeightKg": 40.00,
      "bodyweight": false,
      "supersetGroup": "018f4a7c-…-90"
    },
    {
      "id": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a46",
      "customName": "Standing Wall March",
      "orderIndex": 1,
      "kind": "CARDIO",
      "targetSets": 2,
      "targetReps": "8/leg",
      "targetDurationSeconds": 60,
      "bodyweight": true,
      "supersetGroup": "018f4a7c-…-90"
    }
  ]
}
```

`id` is **mandatory**, unlike the catalogue's create: every exercise entry already carries a
client-assigned id of its own, so a server-minted parent beside client-named children would split
one aggregate's identity between the two sides. Each entry names an exercise by `exerciseId`, by
`customName`, or both (BR-01) — at least one is required. `name` is required and at most 120
characters; `customName` at most 160, `targetReps` at most 20, matching `routine_exercises`; at
most 200 entries per routine. `archived`
and `originRoutineId` are not accepted on create — the server owns both; a new routine is always
active and never has an origin.

`kind` is optional; when omitted, it is seeded from the exercise's `defaultKind` (for an
`exerciseId`) or defaults to `STRENGTH` (for a `customName`). `targetSets` (must be non-negative,
`@PositiveOrZero @Max(100)`) and `targetRestSeconds` (must be non-negative, `@PositiveOrZero`)
prescribe sets and rest; zero and `null` are legal. `targetDurationSeconds` is optional (must be
strictly positive, `@Positive`, published in `docs/openapi.json` as `exclusiveMinimum: 0`) and
prescribes target duration in seconds for `CARDIO` or `HOLD` entries. Optional `targetWeightKg`
(0–9999.99 kg, at most two decimal places) is a starting weight, returned in routine detail and
accepted by create and replace (omitting it on replace clears it). It seeds session weights only
when the exercise has no eligible history; the PWA uses prescription → last value → starting
weight → none, and the server uses last value → starting weight → none. Own-routine duplication
keeps it; routines drafted from a session and shared copies leave it null.

Optional `targetSetReps` (`List<String>`, elements max 20 chars) and `targetSetWeightsKg`
(`List<BigDecimal>`, 0–9999.99 kg or null) prescribe reps and starting weights set by set for
`STRENGTH` entries (V29). When either array is sent, `targetSets` is required and its count must match
the array length (1..100); the corresponding scalar target (`targetReps` or `targetWeightKg`) must be
omitted for that column (one form per column). Equal rows sent in arrays are normalised on the web
client to the uniform scalar form; the API enforces that an entry does not specify both scalar and array
targets for the same column.

`bodyweight` defaults to `false` and, when an entry omits it, is seeded from the catalogue's
`equipment` value for the named `exerciseId` (`"body only"` seeds `true`); an entry naming only a
`customName` has no catalogue row to read and is left `false`. An explicit value always wins over
the seed. `supersetGroup` is optional and nullable — adjacent entries (by the server's own dense
`orderIndex`) sharing a value form one superset, as the two entries above do; it is not unique across
routines, and duplication carries it over verbatim.

Response: the full detail body, `version: 0`, exercises in the server's dense order.

`201` with `Location: /api/v1/routines/{id}` and the full detail body · `400` for a missing or
blank `name`, an over-length `name`/`customName`/`targetReps`, a negative `targetSets` or
`targetRestSeconds`, a `targetSets` exceeding 100, a non-positive `targetDurationSeconds`, more
than 200 exercise entries, an entry naming neither `exerciseId` nor `customName`, an exercise entry
repeating an `id` already used earlier in the same list, an `exerciseId` the caller cannot see (a
stranger's private exercise, or an id naming no row at all — the two are indistinguishable on
purpose), or a `placeId` the caller cannot use (absent or another user's place, likewise
indistinguishable — the caller's own **archived** place is accepted) · `401` · `403` ·
`409 DUPLICATE_RESOURCE` when the supplied routine `id` already names a routine, whoever owns it. The
repeated-child-id case is the same rule `PUT` enforces below, for the same reason: both routes take
one `exercises` array with client-supplied ids, and an offline outbox can resend either.

**PUT /routines/{id}**

Replaces the routine's own fields outright and reconciles its whole exercise list against the
payload, matched on each child's own `id`. Four cases:

- an entry naming a **stored, live** child updates that row in place;
- a **stored, live** child absent from the payload is **tombstoned**, never removed — a hard
  delete would be re-inserted by the next sync from a device that still holds the row (BR-08);
- an entry naming a child stored **nowhere** is inserted;
- an entry naming a child that is **currently tombstoned** is **revived**: the tombstone is
  cleared and the row updated in place, rather than inserting a second row under the same id —
  the sync feed could not otherwise say which of the two rows the client means.

Every field the body names is replaced, **including the ones it omits**: an absent `description`
is blanked and an absent `archived` means active — that is what a full replacement is, and a
client that wants to change one field alone sends `PATCH`. `originRoutineId` is never accepted; a
replacement cannot rewrite where a routine came from.

**An entry that omits `bodyweight` is re-seeded from the catalogue on every replace, not left as it
stood.** A `PUT` carries no previous state to compare an omitted field against, so an entry stored
with an explicit `false` on a `"body only"` movement and then replaced without the field comes back
`true` — the same full-replacement rule `note`, `kind`, `targetSets` and `targetDurationSeconds`
already follow, stated here because it is the one case a client is likely to read as a bug rather
than as the intended semantics of a full replace
(`RoutineBodyweightSeedIT.should_reSeedTheFlagToTrue_when_replacePutOmitsAnExplicitFalse`). An
omitted `kind` is re-seeded from the exercise's `defaultKind` (or `STRENGTH` for a custom name).

`If-Match` is mandatory, checked before the payload is read. The version always advances by **at
least 1** on a successful replace, whether or not any of the routine's own fields changed: a
replacement that only rewrites the exercise list still spends the version, because that list is
exactly what the routine's one `If-Match` exists to guard.

**`perSetTargets` on replace.** `ReplaceRoutineRequest` accepts an optional boolean marker
`perSetTargets`. When the stored routine carries per-set target arrays on any of its live entries,
the replace payload must explicitly send `"perSetTargets": true`; omitting it (or sending `false`) is
refused with `422 PER_SET_TARGETS_UNSUPPORTED` before the replace modifies any rows. This
prevents older clients that only know scalar targets from silently clobbering per-set routine targets
on full replacement.

`200` with the updated detail, exercises in the server's dense order · `400` when `If-Match` is
missing, `name` is blank or over-length, a negative `targetSets` or `targetRestSeconds`, a `targetSets`
exceeding 100, an exercise entry repeats an `id` already used earlier in the same list, an entry names
neither `exerciseId` nor `customName`, a non-positive `targetDurationSeconds`, more than 200 entries
are sent, an `exerciseId` the caller cannot see is named, or `placeId` names a place the caller cannot
use (absent or another user's place; the caller's own archived place is accepted) — the refusal leaves
the routine's stored place untouched rather than clearing it · `401` · `403` · `404` when the routine
is absent, tombstoned or another user's · `409 VERSION_CONFLICT` with `serverVersion` when `If-Match`
is stale · `422 PER_SET_TARGETS_UNSUPPORTED` when the stored routine carries per-set target arrays and
the replace payload omits `perSetTargets: true`.

**PATCH /routines/{id}**

```json
{ "archived": true }
```

Every field of the `PUT` body except `exercises` — there is no way to touch the exercise list
through `PATCH`; a client that wants to change it sends `PUT`. A field the request does not name
is left alone rather than blanked; `archived` runs through the same rule as every other field, so
an explicit `false` un-archives. `name`, if sent, must contain at least one non-whitespace
character — `PUT`'s `@NotBlank` cannot be reused here, because `null` is the ordinary "not
mentioned" case for `PATCH` rather than an error, so the same floor is phrased as a pattern
instead. No forced version increment: a patch that changes nothing spends nothing, unlike `PUT`.

`200` with the updated detail · `400` when `If-Match` is missing, `name` is sent blank or
over-length, or `placeId` names a place the caller cannot use (absent or another user's place;
the caller's own archived place is accepted) — the stored place is left untouched by the refusal ·
`401` · `403` · `404` when the routine is absent, tombstoned or another user's ·
`409 VERSION_CONFLICT` with `serverVersion` when `If-Match` is stale.

**DELETE /routines/{id}**

Tombstones the routine and every exercise it still has, at one shared instant — the same
reasoning as the catalogue's delete, extended to the whole aggregate.

`204` · `400` when `If-Match` is missing · `401` · `403` · `404` when the routine is absent,
tombstoned or another user's · `409 VERSION_CONFLICT` with `serverVersion` when `If-Match` is
stale.

**POST /routines/{id}/duplicate**

No request body. Copies the source routine's own fields — the name suffixed with `" (copy)"`,
truncated first if the source name is long enough that the suffix would not otherwise fit inside
`varchar(120)` — and every exercise the source still has, into a new row owned by the same caller;
the copy's `originRoutineId` names the source. The copy's exercises keep whichever exercise
reference the source held, including one that has since been soft-deleted from the catalogue — the
copy carries the same reference the source already carries rather than re-validating it, so this is
not a new hole (the reference already passed the visibility check once, when the source itself was
written). No `If-Match`: this creates a row rather than modifying one, so there is no version of
the copy for the caller to have already held — the copy's own version starts at 0, and the
source's version does not move.

**The copy re-resolves the source's `placeId` rather than carrying it across unchecked, through the
same `PlaceLinkResolver` every other write on this aggregate uses.** An ordinary source routine's
`placeId` already passed that check when the source itself was written, so this normally cannot
fail — but a routine written before this ownership check existed could carry a place its owner
never controlled, and duplicating it is refused rather than propagating the stale link into a new
row.

`201` with `Location: /api/v1/routines/{copyId}` and the full detail body, `version: 0` · `400`
when the source routine's stored `placeId` names a place the caller cannot use, naming the field
`placeId`; no copy is written · `401` · `403` · `404` when the source routine is absent, tombstoned
or another user's.

The PWA duplicates routines offline through `duplicateRoutine` in
`web/src/features/routine/writes.ts` and the outbox. It copies named fields and omits
`originRoutineId` in both the mirror and the server. This REST route supports server-side clients
and sets provenance, but the PWA does not call it.

**POST /routines/from-session/{sessionId}**

Turns one of the caller's logged sessions back into a reusable routine — the mirror of `POST
/workout-sessions/from-routine/{routineId}`.

Request body **optional**; when present:

```json
{ "id": "018f5b10-2c44-7a91-9e02-77d3c1b6ee80", "name": "Wednesday lower body", "description": "From 9 August" }
```

All three fields are optional. **`id` is accepted** — when given, the new routine takes it, and a
supplied `id` that already names a routine (whoever owns it) is `409 DUPLICATE_RESOURCE`, matching
`POST /routines`. Both routes derive a new routine from a row the server is holding at that moment.
When omitted, the server mints a UUIDv7, exactly as `duplicate` does. A dry run does not check `id`
collision.

**The name is resolved in order:** the body's `name` when present; else the session's `note`,
trimmed and truncated to 120 characters, when it is present and not blank; else `"Session of
{performedOn}"`. `routines.name` is `varchar(120) NOT NULL` and a session has no name of its own, so
the truncation is load-bearing rather than defensive — `workout_sessions.note` is `text`. A `name`
that **is** present must be non-blank and at most 120 characters; a blank one is `400` rather than a
silent fall through to the note, because a caller that sent the field meant to name it.
`description` is copied when present, else `null`, and is bounded no further than `POST /routines`
bounds it — both columns are `text`.

`placeId` is copied from the session's own `placeId` directly — both name the same `places` row, so
there is nothing to convert — and is `null` when the session has none. That copy is re-resolved
through `PlaceLinkResolver`, the same as every other write on this aggregate, rather than carried
across unchecked: an ordinary session's `placeId` already passed the check when the session itself
was written, so this normally cannot fail, but a pre-fix session carrying a place its owner never
controlled is refused here instead of propagating the stale link into the new routine. `archived` is
false.
**`originRoutineId` is `null`**: that column names a source *routine*, and the source here is a
session — writing the session's id into it would make a foreign key point at the wrong table.

**Targets are derived from what the session actually did.** One routine entry per live session
exercise, in `orderIndex` order, carrying `exerciseId`, `customName`, `kind` (by name) and `note`
across and renumbered densely. Over the *eligible* sets — live and not `WARMUP`, the same rule
`/last-values` applies to its `topSet`:

- **`targetSets`** — the eligible count; `null` when there are none.
- **`targetReps` and `targetSetReps`** — For `STRENGTH` entries, each eligible set's element is its
  `reps` as text, or its `repsLabel` when it has no numeric reps. If every eligible set has an element
  and they all agree, scalar `targetReps` takes that common value. If they differ, `targetSetReps` is
  written (one element per set, matching `targetSets`) and `targetReps` is omitted. If any eligible
  set has neither reps nor a label (or for non-`STRENGTH` entries), the previous rule applies:
  common value as a string when they all agree, otherwise `"{min}-{max}"`. When no eligible set
  carries a numeric `reps` at all, the most frequent non-null `repsLabel` instead. `null` when neither
  exists. Ties are broken by first occurrence in set order, so the answer is deterministic rather than
  dependent on iteration order.
- **`targetRestSeconds`** — the most frequent non-null `restSeconds` among eligible sets, ties
  broken the same way; `null` when there are none.

**Weights are dropped**, because starting weights (`targetWeightKg`, `targetSetWeightsKg`) are not
written from a session. Key Decision 7 — shared routines carry structure only — therefore needs no
enforcement on this path; the schema enforces it.

**A session's repeated exercise entries become repeated routine entries.** Merging them would
silently restructure the session the user asked to reuse. A session with no live exercises yields a
routine with no entries: `201`, not an error.

**Unlike `from-routine`, exercise visibility *is* re-checked here**, because the write reuses `POST
/routines`' own path unchanged. An entry naming an exercise the caller can no longer see — one
soft-deleted from the catalogue since the session was logged — is refused `400`, the same answer a
hand-written `POST /routines` gets. This is the one place a composed body can fail on a reference the
source row still legally holds.

**`dryRun`.** `?dryRun=true` composes the whole routine and **writes nothing**, answering `200` with
the composed `RoutineDetailResponse`. Absent or `dryRun=false` stores the routine and answers `201`
with `Location`. The query parameter is parsed strictly via `DryRunCriteria`
(`com.reprise.common.web`): an unknown or misspelled parameter, a repeat, an empty value or anything
but the literals `true` or `false` is `400` (e.g. `dryRun=yes` is refused rather than parsed as
false). A dry-run body carries `version: 0` and `updatedAt: null`, matching `from-routine`.

`200` with the composed detail body on `?dryRun=true` · `201` with `Location: /api/v1/routines/{id}`
and the full detail body, `version: 0` on create · `400` for an invalid `dryRun` query parameter, a
`{sessionId}` that is not a UUID, a blank or over-length `name`, an exercise the caller cannot see,
or the session's copied `placeId` naming a place the caller cannot use (naming the field `placeId`) ·
`401` · `403` · `404` when the session is absent, tombstoned or another user's · `409 DUPLICATE_RESOURCE`
when the supplied `id` already exists. No `If-Match`: the route creates a row, so there is no version.

**The `409` body.** Every `VERSION_CONFLICT` above follows the shape in
[Shared Contracts](#shared-contracts): it carries `serverVersion` and **not** a copy of the
routine. A client that receives one has to re-`GET` the resource — which it must do anyway to see
the fields it did not send — rather than being handed a `serverState` inline; only the
[sync endpoint](#synchronisation--apiv1sync) does that.

---

## Routine Sharing — `/api/v1/routine-shares`

Paths are relative to `/api/v1`. JWT authentication is required
except for the unauthenticated token preview. **Every share route denies API tokens**
(`403 INSUFFICIENT_SCOPE`), including that public preview; no MCP sharing tool exists.

| Method | Path | Body / result |
|---|---|---|
| POST | `/routines/{id}/shares` | `{email}` → `202 {}`; or `{link: {reusable, expiresInDays}}` → `201 {id, url, expiresAt, reusable}` |
| GET | `/routine-shares/incoming` | `200` cursor page of pending email shares addressed to the caller |
| GET | `/routine-shares/outgoing` | `200` cursor page of the caller's shares; optional `?routineId=` filter |
| GET | `/routine-shares/{id}` | `200 SharedRoutinePayload`, incoming email preview, addressee only |
| POST | `/routine-shares/{id}/accept` | Addressee only → `201 {routineId}` |
| POST | `/routine-shares/{id}/decline` | Addressee only → `204`, no body |
| DELETE | `/routine-shares/{id}` | Sharer's link only, idempotent → `204`, no body |
| GET | `/routine-shares/token/{token}` | Unauthenticated preview → `200 SharedRoutinePayload` |
| POST | `/routine-shares/token/{token}/accept` | Authenticated accept → `201 {routineId}` |

Link creation sends no `Location` (a share has no route its creator can read); both accepts send
`Location: /api/v1/routines/{routineId}`. Exactly one of `email` and `link` is required. Links
support `reusable` (default false) and `expiresInDays` (1, 7 or 30, default 7). Email shares expire
in 30 days. The source routine must be live and owned by the sharer (`404` otherwise).

Email sends to an unknown address, oneself, or an existing unexpired pending recipient are silent
no-ops, with the same `202 {}` as a successful send; the email address is not stored. Pending email
shares are invisible in outgoing even after expiry, and cannot be revoked. Only accepted or
declined email shares appear there, with the recipient's display name. There is no email or push
notification: the recipient sees the share on Train.

Both lists take `cursor` and `limit` and return `{items, nextCursor, hasMore}`, newest first by
`createdAt` then id. Incoming items are `{id, routineName, sharedBy: {displayName}, exerciseCount,
createdAt}`. Outgoing items are `{id, kind: EMAIL|LINK, status, recipient: {displayName}?, reusable,
expiresAt, acceptedCount, createdAt}`. Reusable-link acceptance rows are not listed individually.

**Link and expiry contracts (R1–R3):**

- `url` is the app-relative `/share/{token}`; the web makes it absolute with
  `new URL(url, window.location.origin)`. The raw token is 32 random bytes, unpadded base64url
  (43 characters), returned once; only its SHA-256 digest is stored.
- Token preview and accept share a dedicated client-address counter: 60 requests per minute,
  independent of the login budget. Email sends and link creation each have their own 20-per-day
  counter per sharer, counting attempts. Exceeding a counter answers `429` with `Retry-After`.
- Outgoing `status` reports `EXPIRED` for a PENDING row whose `expiresAt <= now`, judged against
  the server clock. `EXPIRED` is view-only, never stored; no expiry job rewrites rows.

Both token handlers set `Referrer-Policy: no-referrer` and `Cache-Control: no-store` before
rate limiting and lookup, including their resulting error responses.

`SharedRoutinePayload` is `{routineName, description, sharedBy: {displayName}, exercises: [{name,
kind, bodyweight, supersetGroup, targetSets, targetReps, targetDurationSeconds, targetRestSeconds,
note, custom}]}`. Entries are ordered; names are resolved server-side and no source exercise id is
exposed. This distinct DTO contains no weights, place, history, measurements or symptoms (BR-06).
Name, description and entry notes are deliberately shared. Preview and accept read the routine's
**current live state**, with no snapshot and no later updates to an accepted copy.

Accept locks the share and creates an independent, unarchived routine with new ids through the
normal routine validation path. Place and every starting weight are null; superset groups are
preserved. Live catalogue exercises keep their ids; retired catalogue exercises become by-name
entries. Custom exercises reuse the recipient's own live exercise by normalized name (case and
spacing insensitive), or copy its name, measure kind, muscles, equipment and instructions into a
new recipient-owned exercise, even if the source custom exercise was deleted. Repeated references
reuse that one adopted exercise. Free-text entries remain free text.

Email and single-use link acceptance spends the share. A reusable link remains open and records
an acceptance row each time; accepting it again creates another copy. Two concurrent accepts of a
single-use link yield one copy and one `404`. Revoking a link or deleting the source routine leaves
already accepted copies intact.

| Case | Answer |
|---|---|
| Unknown, malformed, expired, revoked, declined or spent share; deleted source routine | `404 SHARE_NOT_AVAILABLE` |
| Accepting one's own available link | `422 CANNOT_ACCEPT_OWN_SHARE` |
| Email preview, accept or decline by another user; revoke by a non-sharer or for an email share | `404 SHARE_NOT_AVAILABLE` |
| Invalid `expiresInDays`, both or neither of `email`/`link`, invalid email | `400` |
| Send or token-route budget exceeded | `429` |
| Any share route with an API token | `403 INSUFFICIENT_SCOPE` |
| Accept without authentication | `401` |

These use the shared Problem Details format and error-code catalogue
([Specification §4.3](reprise-specification.md#43-error-response-format)). The PWA redirects a
signed-out `/share/:token` visitor through `/login?share=<token>` and previews after sign-in.
Sharing needs a connection; successful accepts await a mirror pull and navigate even if it fails.

---

## Workout Sessions — `/api/v1/workout-sessions`

Ten routes are shipped; the whole table is live.

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/workout-sessions` | History, cursor-paginated | `sessions:read` |
| GET | `/workout-sessions/{id}` | Single session with exercises and sets | `sessions:read` |
| POST | `/workout-sessions` | Create (draft or completed) | `sessions:write` |
| PUT | `/workout-sessions/{id}` | Full replacement, including the exercise and set lists | `sessions:write` |
| PATCH | `/workout-sessions/{id}` | Session-level fields only | `sessions:write` |
| DELETE | `/workout-sessions/{id}` | Soft delete, tombstoning every live exercise and set too | `sessions:write` |
| POST | `/workout-sessions/{id}/complete` | `DRAFT → COMPLETED` | `sessions:write` |
| POST | `/workout-sessions/{id}/reopen` | `COMPLETED → DRAFT`, within 48 hours (BR-03) | `sessions:write` |
| POST | `/workout-sessions/from-routine/{routineId}` | Draft a session from a routine, prefilled with last values (`?dryRun=`) | `sessions:write` |
| GET | `/workout-sessions/last-values` | Most recent set data per exercise (`?exerciseIds=`) | `sessions:read` |

The scopes above are enforced for API tokens by `TokenRouteScopes`: `sessions:read` for `GET`
endpoints, and `sessions:write` for `POST`, `PUT`, `PATCH`, `DELETE`, `/complete`, `/reopen`, and
`POST /workout-sessions/from-routine/{routineId}`. A token lacking the required scope receives
`403 INSUFFICIENT_SCOPE`. Token writes additionally require `app.features.mcp-write-tools: true`
(`403 FEATURE_DISABLED` when off). Standard JWT authentication is also accepted.

Every route resolves the caller from the authenticated principal and reaches only sessions that
principal owns. A session that is absent, tombstoned or another user's is one answer everywhere —
`404` for all three — so a stranger's session cannot be told apart from one that never existed. A
path `{id}` that is not a UUID is `400`, the same shared type-mismatch handling every
`@PathVariable UUID` route in this document uses.

**Every route below also answers `403`** for a caller authenticated as a principal type other than
the one it expects — `CurrentUser.require` guards all ten, exactly as it guards the routine
aggregate's routes, and answers before any session is looked up. Both user JWT sessions and
personal API tokens resolve to `CurrentUser`.

**`orderIndex` and `setIndex` in every response are the server's own dense numbering** — `0, 1, 2,
…` with no gaps — at both levels of the aggregate, never necessarily the values a create or
replace payload sent. A client's numbers express relative order only; the server sorts by them,
renumbers densely from zero at the exercise level and again at each exercise's own set level, and
what comes back in the response is authoritative from that point on.

**GET /workout-sessions**

Query parameters: `from`, `to` (dates), `placeId` (a UUID), `routineId`, `exerciseId`, `status`
(`DRAFT` or `COMPLETED` — any other value is refused), `cursor`, `limit` (default 50, max 200) —
six filters plus the two paging parameters.

**A malformed `placeId` is `400`; an unknown or foreign UUID returns an empty page.** The filter
is ordinary equality within owner-scoped sessions. Checking existence would disclose another
user's place.

An unknown or a repeated query parameter is `400`, for the same reason `GET /routines` refuses
one: Spring drops an unrecognised `@RequestParam` silently, and a client that misspelt a filter
would otherwise be shown the unfiltered history as though it had been filtered. `status` accepts
the literal strings `DRAFT` or `COMPLETED` only — no other value resolves to "no filter" the way a
lenient parser might.

Sorted by `performedOn`, tie-broken by `id`, both descending — not by `updatedAt` — so the cursor
carries a date and an id rather than an opaque token built from either of the others.

```json
{
  "items": [
    {
      "id": "018f5b10-2c44-7a91-9e02-77d3c1b6ee80",
      "performedOn": "2026-08-09",
      "placeId": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a40",
      "status": "COMPLETED",
      "exerciseCount": 2,
      "version": 0,
      "updatedAt": "2026-08-09T08:05:00Z"
    }
  ],
  "nextCursor": "eyJkIjoiMjAyNi0wNy0xOCJ9",
  "hasMore": false
}
```

`200` · `400` for an unknown or repeated parameter, a non-numeric `limit`, a `limit` above 200 or
below 0, a `status` that is not one of its named values, a `placeId` that does not parse as a UUID,
or a malformed `cursor` · `401` · `403`.

**GET /workout-sessions/{id}**

The full detail body — the same shape `POST /workout-sessions` returns (see its `Response:` line,
below), carrying `version`, `updatedAt` and `routineId` alongside the fields shown in that route's
request example — with the exercises the session still has, each carrying its own live sets, both
in the server's dense order.

`200` · `400` for an id that is not a UUID · `401` · `403` · `404` when the session is absent,
tombstoned or another user's.

**POST /workout-sessions**

```json
{
  "id": "018f5b10-2c44-7a91-9e02-77d3c1b6ee80",
  "performedOn": "2026-08-09",
  "placeId": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a40",
  "status": "COMPLETED",
  "startedAt": "2026-08-09T07:12:00Z",
  "completedAt": "2026-08-09T08:05:00Z",
  "perceivedEffort": 6,
  "note": "Morning session",
  "exercises": [
    {
      "id": "018f5b10-2c44-7a91-9e02-77d3c1b6ee81",
      "exerciseId": "018f2c…",
      "orderIndex": 0,
      "kind": "STRENGTH",
      "bodyweight": false,
      "supersetGroup": null,
      "targetSets": 3,
      "targetReps": 12,
      "targetWeightKg": 40.0,
      "targetDurationSeconds": null,
      "targetRestSeconds": 90,
      "sets": [
        { "id": "018f5b10-…-01", "setIndex": 0, "setType": "WORKING", "reps": 12, "weightKg": 29.0, "rir": 3.0 },
        { "id": "018f5b10-…-02", "setIndex": 1, "setType": "WORKING", "reps": 12, "weightKg": 39.0, "rpe": 8.0 }
      ]
    },
    {
      "id": "018f5b10-2c44-7a91-9e02-77d3c1b6ee82",
      "customName": "Treadmill walk",
      "orderIndex": 1,
      "kind": "CARDIO",
      "sets": [
        { "id": "018f5b10-…-03", "setIndex": 0, "durationSeconds": 720, "distanceKm": 1.2 }
      ]
    }
  ]
}
```

`id` is **optional**, unlike the routine's own create: every exercise entry, and every set beneath
one, already carries an optional client id of its own, so there is no aggregate-wide rule forcing
the root to be client-named too — the server mints one when none is sent. Each exercise entry names
an exercise by `exerciseId`, by `customName`, or both (BR-01) — at least one is required, refused
as `400` when neither is present. `performedOn` is required; `status` defaults to `DRAFT` when
absent; at most 200 exercise entries; `customName` at most 160 characters, a set's `repsLabel` at
most 20 and its `note` at most 255, matching `session_exercises` and `exercise_sets`.
`perceivedEffort` is 1–10. `durationSeconds` is non-negative (`@PositiveOrZero`), with zero and
`null` legal. Each exercise entry's own `sets` list is bounded at
`ExerciseSetFields.MAX_SETS_PER_EXERCISE` (100), wired with `@Size` on `SessionExerciseFields.sets`
the same way `MAX_EXERCISES_PER_SESSION` is wired on `exercises`.

**`bodyweight` on a session exercise is seeded from the catalogue, exactly as on a routine entry.**
An entry that omits the field takes `true` when the `exerciseId` it names carries the catalogue's
`"body only"` equipment value and `false` otherwise; an entry naming only a `customName` has no
catalogue row to read and is left `false`; an explicit value always wins over the seed. The lookup
is one query for the whole payload, not one per entry. `PUT /workout-sessions/{id}` re-seeds an
omitted flag for the same full-replacement reason `PUT /routines/{id}` does, stated above. A
session composed from a routine (`POST /workout-sessions/from-routine/{routineId}`) carries the
routine entry's already-decided flag across and asks the catalogue nothing. `supersetGroup` follows the same rule stated
under `POST /routines` above: a nullable grouping key, adjacent entries sharing a value form one
superset, no uniqueness across parents. `targetReps` here is numeric only, unlike the routine's own string field: it is what a session was actually
asked for on that day, resolved once when the session is composed and never re-read from the routine
afterwards — a value a client posts directly here is taken as-is, with no resolution against anything.
Optional `targetSetReps` (`List<String>`, 1–100 elements, each non-blank and max 20 chars; V30) freezes
the routine's per-set reps plan for `STRENGTH` entries, copied verbatim on composition. It is not tied
to the session's set count. A full replace (`PUT`) that omits it clears it. Like other targets, it is
never re-read from the routine afterwards. **A `null` `target*` value means the
session carried no prescription — it was logged freehand — not that the prescription was missed**;
a client reading these fields for its own display must not treat an absent target as a miss.

**Session-exercise targets and set training measures enforce non-negative floors (`>= 0`).**
On each session exercise, `targetSets`, `targetReps`, `targetDurationSeconds` and `targetRestSeconds`
carry `@PositiveOrZero`: zero and `null` stay legal, and a negative is refused with
`400 VALIDATION_FAILED` naming the field path (e.g. `exercises[0].targetRestSeconds`). `targetWeightKg`
and set `weightKg` enforce at most two decimals within −9999.99 to 9999.99 (`@Digits(integer = 4,
fraction = 2)`, matching `numeric(6,2)`); both remain signed for assisted loads, with zero and `null`
legal. On each set, `reps`, `durationSeconds`, `rpm` and `restSeconds` carry `@PositiveOrZero`: zero and
`null` stay legal, and a negative is refused with `400 VALIDATION_FAILED` naming the path (e.g.
`exercises[0].sets[0].reps`). `distanceKm` carries `@PositiveOrZero` and `@Digits(integer = 3,
fraction = 3)`: at most three decimals from 0 to 999.999, matching `numeric(6,3)`. An over-precise or
over-large value is refused with `400 VALIDATION_FAILED` naming the path (e.g.
`exercises[0].sets[0].weightKg`) on REST create/replace and on
`POST /workout-sessions/from-routine/{routineId}`, refused rather than rounded.

**A set carries at most one of `rir`/`rpe`, and never both.** Whichever scale a set was logged in is
the one it keeps — a set is never rewritten from one scale into the other, so a session's sets may
legitimately mix the two, as the example above does. **`0` means opposite things on the two
scales**: `"rir": 0` is a set taken to failure, the most informative value the field holds, while
`rpe` has no `0` at all — a client or importer writing `0` for "not rated" must send it as absent
instead, or the record is corrupted in the direction that most distorts a progression reading. The
two are the same judgement read from opposite ends (`rpe: 8` is `rir: 2`), but the API never converts
one into the other; a set keeps whichever scale it was logged in, permanently.

**A set naming both `rir` and `rpe`, an `rpe` outside 6–10, or a `rir` outside 0–10, is refused
with `400 VALIDATION_FAILED`** naming the offending set — `exercises[i].sets[j]` for the first,
`exercises[i].sets[j].rpe` or `.rir` for the other two — on both `POST` and `PUT
/workout-sessions/{id}`, which bind the body with `@Valid`. The database's own
`chk_sets_effort_scale`/`chk_sets_rpe`/`chk_sets_rir` say the same thing at the column; without the
request-level check any of them would instead reach a `500 INTERNAL_ERROR` for something the
field-naming `400` here tells the client instead. `POST /sync/push` reaches the identical check
through the identical validator, so a pushed mutation carrying any of the three, or an over-precise or
over-large weight or distance, is refused `MALFORMED` rather than applied — which matters most for `rir`
and numeric overflow: reaching the column there is reported `APPLY_FAILED`, a reason the client treats
as transient and retries forever. Import preview reports the same invalid values as a problem naming
the field, and import confirm answers `400`. See [Synchronisation](#synchronisation--apiv1sync).

**Both effort fields accept at most one decimal place**, matching `numeric(3,1)` on both columns.
`"rpe": 7.55` is refused `400 VALIDATION_FAILED` naming the field rather than silently rounded to
`7.6` — a stored value disagreeing with the `201` body the client just received is worse than a
refusal it can act on.

`ExerciseSetResponse.rir` and `rpe` are `BigDecimal`, matching `numeric(3,1)`.
Both accept half-point ratings and serialise whole-number ratings as decimals, such as `"rir": 3.0`.

**`routineId` is optional and records which routine this session was composed from.** It exists on
this route, not only on `POST /workout-sessions/from-routine/{routineId}` below, because the PWA
composes a session from a routine client-side and never calls that route — see
`SessionRoutineLinkResolver`. A `routineId` naming a routine that is absent, tombstoned or another
user's is refused as `400 VALIDATION_FAILED` naming the field, the same treatment `exerciseId` gets
on this route: the three stay indistinguishable on purpose. **`PUT /workout-sessions/{id}` neither
sets nor clears it** — `ReplaceSessionRequest` carries no such field at all — so the link is
write-once provenance: once a session names the routine it was composed from, no later edit,
including a full replacement, can change or clear that link.

Response: the full detail body, `version: 0`, `updatedAt`, `routineId` (`null` in the example above,
since its request omits the field; carries the sent value otherwise), exercises and sets in the
server's dense order.

`201` with `Location: /api/v1/workout-sessions/{id}` and the full detail body · `400` for a missing
`performedOn`, a negative `durationSeconds`, an over-length `customName`/`repsLabel`/`note`, an
out-of-range `perceivedEffort`, a negative `targetSets`/`targetReps`/`targetDurationSeconds`/`targetRestSeconds`
on an exercise, a negative `reps`/`durationSeconds`/`distanceKm`/`rpm`/`restSeconds` on a set, a set
naming both `rir` and `rpe`, an `rpe` outside 6–10, a `rir` outside 0–10 or either carrying more
than one decimal place, more than 200 exercise entries, more than 100 sets on one exercise, an entry
naming neither `exerciseId` nor `customName`, an entry or a set repeating an id already used earlier
in the payload, an `exerciseId` the caller cannot see (a stranger's private exercise, or an id
naming no row at all — the two are indistinguishable on purpose), a `routineId` the caller cannot
use (absent, tombstoned or another user's routine, also indistinguishable on purpose), or a `placeId`
the caller cannot use (absent or another user's place, likewise indistinguishable — the caller's own
**archived** place is accepted) · `401` · `403` · `409 DUPLICATE_RESOURCE` when the supplied
session `id` already names a session, whoever owns it · `422 BUSINESS_RULE_VIOLATION` (BR-02) when
`status` is `COMPLETED` and `completedAt` is absent.

**PUT /workout-sessions/{id}**

Replaces the session's own fields outright and reconciles its whole exercise list — and, within
each surviving exercise, its whole set list — against the payload, matched at each level on the
child's own `id`. The same four cases apply at both levels:

- an entry naming a **stored, live** child updates that row in place;
- a **stored, live** child absent from the payload is **tombstoned**, never removed — a hard
  delete would be re-inserted by the next sync from a device that still holds the row (BR-08);
- an entry naming a child stored **nowhere** is inserted;
- an entry naming a child that is **currently tombstoned** is **revived**: the tombstone is
  cleared and the row updated in place, rather than inserting a second row under the same id —
  the sync feed could not otherwise say which of the two rows the client means.

A set moved from one exercise to another within the same payload is re-pointed to its new parent
rather than tombstoned and re-inserted, provided its id appears exactly once in the whole payload.

Every field the body names is replaced, **including the ones it omits**: an absent `note` is
blanked and an absent `placeId` is stored as absent — that is what a full replacement is, and a
client that wants to change one field alone sends `PATCH`. Unlike `PATCH`, this route carries
`status` and `completedAt`, so BR-02 runs over it exactly as it runs over `POST`: `status` defaults
to `DRAFT` when the body omits it, and `completedAt` is replaced like any other field, blanked when
absent. **`reopenedAt` is optional and write-only**: the client's own instant of the reopen being
judged, never stored and never returned in responses. On REST and MCP calls that omit it, the server
evaluates against its own clock.

**BR-03's 48-hour reopen window applies to this route** (`SessionStateMachine.requireReplaceAllowed`).
A replacement that moves a `COMPLETED` session to `DRAFT` (including an omitted `status`, which defaults
to `DRAFT`), or leaves it `COMPLETED` with a different `completedAt` (judged at millisecond precision),
counts as a reopen. Reopening is permitted only within 48 hours of the session's stored `completedAt`;
if the judged instant exceeds that window, the replace is refused with `422 BUSINESS_RULE_VIOLATION`
and the message `"Session can only be reopened within 48 hours of completion"`, identical to `POST /reopen`.
The instant judged is `reopenedAt` (or the server clock when omitted), clamped into
`[row.updatedAt − 5 minutes, clock + 5 minutes]`. A content edit to an already-completed session that
leaves `completedAt` unchanged is not a reopen and is permitted at any age.

`If-Match` is mandatory, checked before the payload is read. The version always advances by **at
least 1** on a successful replace, whether or not any of the session's own fields changed: a
replacement that only rewrites the exercise or set lists still spends the version, because those
lists are exactly what the session's one `If-Match` exists to guard.

`200` with the updated detail, exercises and sets in the server's dense order · `400` when
`If-Match` is missing, `performedOn` is absent, a negative `durationSeconds`, an over-length field
is sent, a negative `targetSets`/`targetReps`/`targetDurationSeconds`/`targetRestSeconds` on an
exercise, a negative `reps`/`durationSeconds`/`distanceKm`/`rpm`/`restSeconds` on a set, a set names
both `rir` and `rpe`, sends an `rpe` outside 6–10 or a `rir` outside 0–10, sends either with more
than one decimal place, an entry or a set repeats an id already used earlier in the payload, an entry
names neither `exerciseId` nor `customName`, more than 200 exercise entries are sent, more than 100
sets are sent on one exercise, an `exerciseId` the caller cannot see is named, or `placeId` names a
place the caller cannot use (absent or another user's place; the caller's own archived place is
accepted) — the refusal leaves the session's stored place untouched rather than clearing it · `401`
· `403` · `404` when the session is absent, tombstoned or another user's · `409 VERSION_CONFLICT` with
`serverVersion` when `If-Match` is stale · `422 BUSINESS_RULE_VIOLATION` when `status` is `COMPLETED`
and `completedAt` is absent (BR-02), or when the replacement would reopen a session outside the
48-hour window (BR-03, "Session can only be reopened within 48 hours of completion").

**PATCH /workout-sessions/{id}**

```json
{ "note": "Felt strong today" }
```
```json
{ "clearFields": ["note", "placeId"] }
```

`performedOn`, `placeId`, `startedAt`, `durationSeconds`, `perceivedEffort`, `note` and
`clientUpdatedAt` only. `durationSeconds` is non-negative (`@PositiveOrZero`); zero and `null` stay
legal, and a negative is refused with `400 VALIDATION_FAILED`. There is no `exercises` field — a
patch cannot touch the exercise or set lists; a client changing either sends `PUT`. There is also no
`status` and no `completedAt`: the state machine below (`POST /complete`, `POST /reopen`) is the only
path other than a full `PUT` replacement to change `status`, so a patch specifically cannot bypass
BR-03's 48-hour reopen window or drive the row into a `COMPLETED` state with no `completedAt` — see
`PUT`, above, for the route that can. A field the request does not name is left alone rather than
blanked. To clear a field, send optional `clearFields`: an array of `"note"`, `"placeId"`,
`"startedAt"`, `"durationSeconds"`, `"perceivedEffort"`. Each named field is set to `null`; a `null`
value still means "not supplied", so `{"note": null, "clearFields": ["note"]}` clears the note. A
field named in `clearFields` that is also given a non-null value is refused `400 VALIDATION_FAILED`
with that field in `errors[].field` (nothing written). An unknown name (e.g. `performedOn`) or a
`null` member is `400 VALIDATION_FAILED`. Absent, `null` or `[]` clears nothing; a repeated name is the
same as one. Clearing works on a `COMPLETED` session at any age (PATCH edits fields, it does not
reopen; BR-03 governs state transitions only). Clearing a field that is already `null` changes
nothing and does not bump `version`. `performedOn`, `clientUpdatedAt`, `status` and `completedAt`
cannot be cleared. No forced version increment: a patch that changes nothing spends nothing, unlike
`PUT`.

`200` with the updated detail · `400` when `If-Match` is missing, `durationSeconds` is negative,
`perceivedEffort` is out of range, a field is both given a value and named in `clearFields`,
`clearFields` holds an unknown name or a `null` member, or `placeId` names a place the caller cannot
use (absent or another user's place; the caller's own archived place is accepted) — the stored place is left untouched by the
refusal · `401` · `403` · `404` when the session is absent, tombstoned or another user's ·
`409 VERSION_CONFLICT` with `serverVersion` when `If-Match` is stale.

**DELETE /workout-sessions/{id}**

Tombstones the session and every exercise and set it still has, at one shared instant — the same
reasoning as the routine aggregate's delete, extended one level further.

`204` · `400` when `If-Match` is missing · `401` · `403` · `404` when the session is absent,
tombstoned or another user's · `409 VERSION_CONFLICT` with `serverVersion` when `If-Match` is
stale.

**POST /workout-sessions/{id}/complete**

```json
{ "perceivedEffort": 7 }
```

`DRAFT → COMPLETED`. No `status` and no `completedAt` in the body — this route is the governed way
to set both, so `completedAt` is always the server's own `Clock`, never a client-supplied value.
`perceivedEffort` is optional: omitted, it leaves whatever value the session already carries;
supplied, it overwrites.

`200` with the updated detail · `400` when `If-Match` is missing, or `perceivedEffort` is out of
range · `401` · `403` · `404` when the session is absent, tombstoned or another user's ·
`409 VERSION_CONFLICT` with `serverVersion` when `If-Match` is stale · `422 BUSINESS_RULE_VIOLATION`
when the session is already `COMPLETED`.

**POST /workout-sessions/{id}/reopen**

No request body. `COMPLETED → DRAFT`, permitted only within **48 hours** of `completedAt` (BR-03);
`completedAt` is cleared, not left standing, since a `DRAFT` row carrying a stale completion instant
would record something false.

`200` with the updated detail · `400` when `If-Match` is missing · `401` · `403` · `404` when the
session is absent, tombstoned or another user's · `409 VERSION_CONFLICT` with `serverVersion` when
`If-Match` is stale · `422 BUSINESS_RULE_VIOLATION` (BR-03) when the session is not `COMPLETED`, or
`completedAt` is more than 48 hours in the past.

**POST /workout-sessions/from-routine/{routineId}**

Drafts — and by default stores — a new session from one of the caller's routines, with each
exercise's sets prefilled from what that exercise weighed the last time it was trained. This is one
of **two** write paths that set `workout_sessions.routine_id` — the other is `routineId` on `POST
/workout-sessions` above, added so the PWA can set the same link when it composes offline and
cannot reach this route at all.

Query parameter: `dryRun`. Request body **optional**; when present:

```json
{
  "id": "018f5b10-2c44-7a91-9e02-77d3c1b6ee80",
  "performedOn": "2026-08-20",
  "placeId": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a40",
  "note": "Deload week"
}
```

Every field is optional and each has a defined default:

| Field | When absent |
|---|---|
| `id` | minted server-side |
| `performedOn` | today, from the server's own `Clock` |
| `placeId` | the routine's own `placeId`, copied directly — `null` when the routine has none |
| `note` | `null` |

Whichever `placeId` results — the body's own or the routine's — is re-resolved through
`PlaceLinkResolver` before either the dry-run preview or the persisted write, exactly as every
other write on this aggregate resolves it. The routine's own `placeId` normally cannot fail this
check, since it already passed it when the routine itself was written; the check exists for the
same pre-fix-data reason `POST /routines/{id}/duplicate` re-resolves its source's `placeId` above,
and for the body's own `placeId` when the caller supplies one directly.

`id` is accepted **because `POST /workout-sessions` accepts one** — a second route creating the same
kind of row should not have a different identity contract, or a client's rule for minting session
ids becomes per-route. It is not an offline-drafting argument: a client with no network cannot call
this route at all, and anything composed offline arrives later through `POST /workout-sessions`.
`note` is at most 2000 characters here, which `POST /workout-sessions` does not bound at all —
neither reaches a limit in the database, `workout_sessions.note` being `text`.

**`status` is always `DRAFT` and no request field can change it.** There is no `status` field, no
`completedAt` and no `startedAt`: the route drafts a session the user has not performed yet, and a
`COMPLETED` session composed from a template would record something that did not happen. BR-02 is
therefore unreachable from this route.

**What the routine decides, and what the history decides.** Exercises come from the routine's live
entries in their stored order, each carrying `exerciseId`, `customName` and `kind` across, with
`orderIndex` renumbered densely from zero as on every other write path. For each entry, *eligible*
means the live non-warm-up sets of that exercise's last completed session — the same set
`/last-values` ranks its `topSet` over. Then:

- **Set count**, in order of precedence: the routine's `targetSets` when it states one; else the
  eligible count; else 1.
- **Set *i*'s values**: `weightKg`, `reps`, `perSide` and `restSeconds` from eligible set *i*. Past
  the end of that list — the routine asks for four sets and you did three — the surplus repeats the
  **last** eligible set. With no eligible sets at all, no values are carried.
- **The routine's targets override the history wherever it states one.** `targetReps` becomes
  `reps` when it parses as a positive `Short` and `repsLabel` otherwise (`"8-12"` is a label), with
  the other of the pair left `null`. `targetRestSeconds` becomes `restSeconds`. The entry's `note` becomes the session exercise's `note` (the cue shown while logging; the session's copy is its own, so editing it never changes the routine). The PWA's offline composer copies it the same way, held to this by `session-from-routine-per-set.json`.

Every prefilled set is `setType: WORKING`, `completed: false`, with a dense `setIndex` and a
server-minted id — they are planned sets, not performed ones. An entry naming only a `customName`
has no `exerciseId` to look history up by, so it is prefilled from the routine's targets alone.
A routine with no live entries drafts a session with no exercises: `201`, not an error.

**An archived routine is usable.** Archiving hides a routine from the default list; it does not
retire it, and refusing to draft from one would be a rule no document states.

**Exercise visibility is not re-checked** on this path. The routine's entries passed the check when
the routine was written and the routine is the caller's own — anything else is a `404` before
composition begins — so the draft carries the same references the source already carries. This is
also the rule for [`POST /routines/{id}/duplicate`](#routines--apiv1routines): the caller owns the
source, and its references were visible when it was written.

**`dryRun`.** `?dryRun=true` composes the whole draft and **writes nothing**, answering `200` with
the composed body. Absent or `dryRun=false` answers `201`. Accepted as the literal `true` or `false`
only — anything else is `400`, the rule `includeArchived` follows on `GET /routines` and for its
stated reason: `Boolean.parseBoolean` answers `false` to everything that is not `"true"`, so
`dryRun=yes` would silently write the row the caller was asking to preview.

A `dryRun` body carries **`version: 0` and `updatedAt: null`**. Nothing was written, so there is no
stored version and no audited timestamp; synthesising one from the clock would put a value on the
wire describing a row that does not exist. `routineId`, `orderIndex` and `setIndex` are exactly what
the stored path would have produced, and every id in the body is a real UUIDv7 minted the same way,
so the body can be posted back through `POST /workout-sessions` unchanged — **but only because
Spring Boot's default leaves `FAIL_ON_UNKNOWN_PROPERTIES` disabled.** `routineId`, `version` and
`updatedAt` are not fields of `CreateSessionRequest`; a strict deserializer would refuse them. This
same aggregate deliberately refuses an unknown *query* parameter with `400` (`GET
/workout-sessions`, above), so the reliance is an asymmetry worth stating rather than an equally
deliberate rule: the body is forgiving only because nothing has chosen to make it strict.

**Validation of the composed session.** The composed `CreateSessionRequest` is validated against the
same Bean Validation rules as `POST /workout-sessions` before place resolution, before the dry-run
preview, and before insert. If the composed draft contains invalid values (for example, negative
targets or set measures carried over from a routine or session history written before bounds were
enforced), both `dryRun=true` and the persisted write fail with `400 VALIDATION_FAILED`, an `errors[]`
array naming the composed field paths (e.g. `exercises[0].sets[0].reps` or `exercises[0].targetRestSeconds`),
and detail exactly `"Composed session contains invalid values from the routine or session history"`.
Every other route's detail stays `"Request contains invalid fields"`.

`201` with `Location: /api/v1/workout-sessions/{id}` and the full detail body, `version: 0` (or
`200` with the body and no `Location` under `dryRun=true`) · `400` for a `{routineId}` that is not a
UUID, a `dryRun` that is not exactly `true` or `false`, an unrecognised query parameter — a
misspelt or miscased `dryRun` is refused rather than ignored, since ignoring it would write the row
the caller was previewing — a body field failing its bounds, composed values failing validation,
or the resolved `placeId` naming a place the caller cannot use (naming the field `placeId`; the
caller's own archived place is accepted) — refused identically **under `dryRun=true`**, before the
preview is built, so a foreign or absent place is never shown back to the caller either · `401` · `403` ·
`404` when the routine is absent, tombstoned or another user's · `409 DUPLICATE_RESOURCE` when a
supplied `id` already names a session, whoever owns it — **not under `dryRun=true`**, which returns
before the insert, so no key is claimed and a preview carrying an already-used `id` still answers
`200`. No `If-Match`: the route creates a row, so
there is no version of it the caller could already hold, and the source routine's own version does
not move.

**GET /workout-sessions/last-values**

The most recent set data per exercise — the reference point a client fills a new session in from.

Query parameter: `exerciseIds`, **required**, a comma-separated list of 1 to 200 UUIDs
(`?exerciseIds=018f2c…,018f3d…`). The bound is `MAX_EXERCISES_PER_SESSION`, because the caller this
exists for is a client holding one session's exercise list.

**One parameter carrying many values, rather than the conventional repeated
`?exerciseId=a&exerciseId=b`.** This aggregate answers `400` to a repeated query parameter on `GET
/workout-sessions`; admitting a repeat on one route and refusing it on its neighbour would make that
rule a per-route accident.

```json
{
  "items": [
    {
      "exerciseId": "018f2c…",
      "sessionId": "018f5b10-2c44-7a91-9e02-77d3c1b6ee80",
      "performedOn": "2026-08-09",
      "topSet": { "id": "018f5b10-…-02", "setIndex": 1, "setType": "WORKING", "reps": 12,
                  "weightKg": 39.00, "perSide": false, "completed": true },
      "sets": [ { "id": "018f5b10-…-01", "setIndex": 0, "setType": "WARMUP", "reps": 12, "weightKg": 29.00 },
                { "id": "018f5b10-…-02", "setIndex": 1, "setType": "WORKING", "reps": 12, "weightKg": 39.00 } ]
    }
  ]
}
```

Not a `CursorPage`: the input is bounded at 200 and the output cannot exceed it, so there is nothing
to page and no cursor to keep stable. `topSet` and each element of `sets` are the same
`ExerciseSetResponse` the session detail body carries.

**Only `COMPLETED` sessions are consulted.** A `DRAFT` is a session in progress, and the population
using this endpoint is a client filling in the draft it is working on right now — were drafts
eligible, adding bench press to today's draft and asking for its last values would answer with the
empty sets just created. "Most recent" is `performedOn DESC, id DESC`, the same total order `GET
/workout-sessions` pages by; two sessions on one date is an ordinary week, and the id tie-break is
what makes the answer a single row rather than an arbitrary one. Live rows only at all three levels,
and the caller's own sessions only.

**`items` is not positionally aligned with `exerciseIds` and may be shorter, including empty.** An
id the caller cannot see and an id with no completed history are both simply absent, and the two are
indistinguishable — returning a null-valued entry for "no history" while omitting the invisible ones
would let a caller subtract one list from the other and learn that a UUID names somebody's private
exercise. The order of `items` is the server's own; match entries by `exerciseId`, never by index.

**`sets` is every live set of that exercise in that session, warm-ups included**, in `(orderIndex,
setIndex)` order. A caller showing "what I did last time" should see what it did last time; the
non-warm-up eligibility rule governs `topSet` and the from-routine prefill, not this list.

**An exercise logged twice in one session contributes both entries**, concatenated — taking only the
first would answer "your last three sets" to someone who did six. Because of that, **`setIndex` may
repeat within `sets`**: each entry numbers its own sets from zero. The list order is authoritative
and `setIndex` is not a key over it. This is the one array in this document whose returned index is
not unique within itself.

**`topSet` is the heaviest eligible set by the stored `weightKg`**, ties to the higher `reps`, then
to the lowest `setIndex`. Eligible means live and not `WARMUP`; `DROP` and `FAILURE` stay eligible,
both being real working sets. It is `null` when no eligible set carries a `weightKg` — a cardio or
hold exercise gets `null`, never a fabricated zero. **`perSide` is not doubled and `repsLabel` is
never parsed**: both are reported untouched. Only `TOTAL_VOLUME` doubles `perSide`; no progression
metric or personal record parses `repsLabel`. Last values and analytics keep independent eligibility
rules because they answer different questions.

`200` · `400` for an unknown or repeated query parameter, a missing or empty `exerciseIds`, an entry
that is not a UUID, an empty entry between two commas, more than 200 entries, or **the same id twice
in one list** — a caller that asked about one exercise twice has a bug, and deduplicating silently
would make the response's own size disagree with the caller's count for a reason it cannot see ·
`401` · `403`.

**The `409` body.** Every `VERSION_CONFLICT` above follows the shape in
[Shared Contracts](#shared-contracts): it carries `serverVersion` and **not** a copy of the
session. A client that receives one has to re-`GET` the resource — which it must do anyway to see
the fields it did not send — rather than being handed a `serverState` inline; only the
[sync endpoint](#synchronisation--apiv1sync) does that.

---

## Body Measurements — `/api/v1/body-measurements`

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/body-measurements` | `?from=&to=&cursor=&limit=` | `measurements:read` |
| GET | `/body-measurements/{id}` | Single record | `measurements:read` |
| POST | `/body-measurements` | Create | `measurements:write` |
| PUT | `/body-measurements/{id}` | Full replacement | `measurements:write` |
| DELETE | `/body-measurements/{id}` | Soft delete | `measurements:write` |
| GET | `/body-measurements/series` | `?field=weightKg&from=&to=` time series | `measurements:read` |

The scopes above are enforced for API tokens by `TokenRouteScopes`: `measurements:read` for `GET`
endpoints (`/body-measurements`, `/series`, `/{id}`), and `measurements:write` for `POST`, `PUT`,
and `DELETE`. A token lacking the required scope receives `403 INSUFFICIENT_SCOPE`. Token writes
additionally require `app.features.mcp-write-tools: true` (`403 FEATURE_DISABLED` when off). Standard
JWT authentication is also accepted. Measurements also travel through `/api/v1/sync/push` and
`/api/v1/sync/pull` as `BODY_MEASUREMENT` (see Synchronisation); a REST write clears the row's client
stamp.
Every read and write is owner-scoped. `GET /body-measurements` accepts `from`, `to`, `cursor` and
`limit`, returns cursor pages newest first, and excludes tombstones. `GET /body-measurements/{id}`
also excludes a tombstoned or another user's row.

**POST /body-measurements** — creates the client-supplied UUIDv7 record and returns `201` with
`Location`. A live row with the same `(user_id, measured_on)` is `409`; its RFC 9457 problem `type`
ends in `duplicate-resource`. `DUPLICATE_RESOURCE` is reserved for a database unique violation;
an unrelated foreign-key or CHECK violation is an unexpected `500`, never a duplicate-date response.

**PUT /body-measurements/{id}** — the body is the complete record. An omitted nullable measured
value or `note` is cleared. `If-Match: <version>` is required. A date collision is `409` with a
`type` ending `duplicate-resource`; a stale `If-Match` is `409` with a `type` ending
`version-conflict` and `serverVersion`. Callers distinguish these conflicts by problem `type`, not
by the shared status code.

**DELETE /body-measurements/{id}** — soft-deletes the row and returns `204`. `If-Match: <version>`
is required, as on `PUT`: a missing header is `400`, a stale one is `409` with a `type` ending
`version-conflict`, so a delete from a stale screen cannot remove a row edited elsewhere.

**GET /body-measurements/series** — accepts `field`, `from` and `to`. `field` is one of
`weightKg`, `bodyFatPercent`, `waistCm`, `chestCm`, `hipCm`, `armCm`, `thighCm` or `neckCm`; an
unknown field or query parameter is `400`. It returns ascending `{ date, value }` points for the
caller only, omitting null values and tombstones.

---

## Symptom Diary — `/api/v1/symptoms` and `/api/v1/symptom-issues`

The PWA and the Android app create, edit, delete and read symptom entries and issues through
`/api/v1/sync/push` and `/api/v1/sync/pull`. The REST routes below also serve personal API tokens.
There is no REST route to write an issue or read a symptom summary.

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/symptoms` | List entries (`?from=&to=&bodyRegion=&minSeverity=&cursor=&limit=`, newest first) | `symptoms:read` |
| GET | `/symptoms/{id}` | Single entry | `symptoms:read` |
| GET | `/symptom-issues` | List issues (`?cursor=&limit=`, newest `openedOn` first) | `symptoms:read` |
| POST | `/symptoms` | Create entry | `symptoms:write` |
| PATCH | `/symptoms/{id}` | Edit selected entry fields (`If-Match` required) | `symptoms:write` |
| DELETE | `/symptoms/{id}` | Soft-delete entry (`If-Match` required) | `symptoms:write` |

The `symptoms:*` scopes can be selected at personal API token creation in Settings (after a polite
live-region warning that health records are being shared with the assistant holding the token). They
reach only the REST routes above; `/sync/**` and `GET /export/symptoms` remain `DENIED` to every
token, and symptom scopes are never grantable through OAuth (`GrantableScopes`). Token writes additionally
require `app.features.mcp-write-tools: true` (`403 FEATURE_DISABLED` when off). Standard JWT authentication
is also accepted.

Every symptom handler sets `Cache-Control: no-store` as its first statement before any check can fail,
preventing decrypted health records or error bodies from persisting in browser or intermediate caches.
A request refused before the handler runs (such as unreadable JSON or a path variable mismatch) carries
Spring Security's default cache-control headers, which also include `no-store`.

**GET /symptoms**

`?from=2026-09-01&to=2026-10-01&bodyRegion=KNEE_LEFT&minSeverity=3&cursor=…&limit=50`

Query parameters:
- `from`, `to`: both optional inclusive `LocalDate`s.
- `cursor`: optional pagination cursor.
- `limit`: optional integer, default 50, max 200.
- `bodyRegion`: optional string matching one of the 29 `BodyRegion` enum names (`NECK`, `SHOULDER_LEFT`, `KNEE_LEFT`, etc.).
- `minSeverity`: optional integer, 0 to 10 inclusive.

Parameters are parsed via `SymptomListCriteria` (in `com.reprise.symptom`), which delegates date range
and pagination to `DateRangePageCriteria`. Unknown or repeated parameters are rejected via
`QueryParameterValidation.requireKnown` (`"Unknown query parameter: <name>"`, `"Parameter must not be repeated: <name>"`).
Invalid `bodyRegion` is rejected with `"bodyRegion must be one of the body regions"`. Non-numeric or
fractional `minSeverity` is rejected with `"minSeverity must be a whole number"`; out-of-range values (< 0 or > 10)
are rejected with `"minSeverity must be between 0 and 10"`. An inverted date range (`from` after `to`) or
an invalid `limit` also returns `400`.

Both filter predicates are applied in the JPQL `WHERE` clause before keyset pagination. Returns
non-deleted entries of the authenticated caller, decrypted, newest first (`occurredOn` desc, then `id` desc),
cursor-paginated with `CursorPage`.

```json
{
  "items": [
    {
      "id": "01925b4a-…",
      "occurredOn": "2026-10-03",
      "bodyRegion": "KNEE_LEFT",
      "severity": 4,
      "description": "ache on the stairs after squats",
      "issueId": "01925a10-…",
      "version": 0,
      "updatedAt": "2026-10-03T10:00:00Z"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

Null fields are omitted via Jackson non-null inclusion.

`200` with `Cache-Control: no-store` · `400` validation/parameter error · `401` · `403 INSUFFICIENT_SCOPE`.

**GET /symptoms/{id}**

Returns a single entry by id for the authenticated caller, decrypted.

`200` with `Cache-Control: no-store` · `400` for a non-UUID id · `401` · `403 INSUFFICIENT_SCOPE` ·
`404` when absent, tombstoned, or owned by another user (one answer, leaking no existence).

**GET /symptom-issues**

`?cursor=…&limit=50`

Query parameters: `cursor`, `limit` (default 50, max 200). Unknown or repeated parameters return `400`.
Returns non-deleted issues of the caller, decrypted, newest `openedOn` first (then `id` desc),
cursor-paginated with `CursorPage`.

```json
{
  "items": [
    {
      "id": "01925a10-…",
      "title": "Left knee",
      "bodyRegion": "KNEE_LEFT",
      "openedOn": "2026-09-20",
      "version": 0,
      "updatedAt": "2026-09-20T08:00:00Z"
    }
  ],
  "nextCursor": null,
  "hasMore": false
}
```

`200` with `Cache-Control: no-store` · `400` · `401` · `403 INSUFFICIENT_SCOPE`.

**POST /symptoms**

```json
{
  "id": "01925b4a-…",
  "occurredOn": "2026-10-03",
  "bodyRegion": "KNEE_LEFT",
  "severity": 4,
  "description": "ache on the stairs after squats",
  "issueId": "01925a10-…",
  "relatedSessionId": null,
  "relatedExerciseId": null,
  "customExerciseName": null
}
```

`id` (UUIDv7, mandatory client-supplied), `occurredOn` (required, not after today in UTC+14), `bodyRegion`
(required, one of the 29 `BodyRegion` enum names), and `severity` (required integer 0–10) are required.
`description` (up to 2000 characters, encrypted at rest via the entity converter), `issueId`,
`relatedSessionId`, `relatedExerciseId`, and `customExerciseName` (up to 120 characters, mutually exclusive
with `relatedExerciseId`) are optional. No `clientUpdatedAt`: the row is new, so the server clock stamps
it.

Responses:
- `201 Created` (documented with `@ResponseStatus`) with `Location: /api/v1/symptoms/{id}`, `Cache-Control: no-store`, and the full entry body (`version: 0`).
- `400 VALIDATION_FAILED` when required fields are missing, strings exceed limits, `occurredOn` is in the future, or both an exercise id and custom name are sent.
- `401` unauthenticated.
- `403 INSUFFICIENT_SCOPE` when the token lacks `symptoms:write`.
- `403 FEATURE_DISABLED` for token callers while `app.features.mcp-write-tools` is false.
- `409 DUPLICATE_RESOURCE` with detail `"The request conflicts with existing data"` if `id` already exists.
- `422 BUSINESS_RULE_VIOLATION` with detail `"A referenced session, exercise or issue does not exist or is not visible to this account"` if a foreign or non-existent `issueId`, `relatedSessionId` or `relatedExerciseId` is referenced.

**PATCH /symptoms/{id}**

`If-Match: <version>` is required. The body can include any of the editable fields from `POST` (not
`id`). For example, `{"severity":2,"clearFields":["relatedExerciseId"]}` changes severity and clears
the exercise link. Omitted and null values leave existing values alone, so a patch that sets no
field and names nothing in `clearFields` changes nothing and returns `400`. Name `description`, `issueId`,
`relatedSessionId`, `relatedExerciseId` or `customExerciseName` in `clearFields` to clear it; a field
cannot be set and cleared together. The server merges the patch onto the current entry, then validates
the result with the same rules as create, including the exercise id/custom name exclusivity rule.

Returns `200` with the updated entry. Text fields remain encrypted at rest. Invalid fields or a
missing/malformed `If-Match` return `400`; a reference that cannot be used returns the same generic
`422` as create. An absent, deleted or other user's entry returns `404`. A stale `If-Match` returns
`409 VERSION_CONFLICT` with `serverVersion`, not the entry. As for create, unauthenticated requests
return `401`, and token writes can return `403 INSUFFICIENT_SCOPE` or `403 FEATURE_DISABLED`.

**DELETE /symptoms/{id}**

`If-Match: <version>` is required. Returns `204 No Content` and soft-deletes just the entry; its
linked issue, session and exercise are unchanged. The tombstone appears under `deletions` in
`GET /sync/pull`. The same `400` (header), `401`, `403`, `404` and `409` rules apply as for `PATCH`.

In the sync payload, `description`, `customExerciseName` and issue `title` are encrypted before
database storage and decrypted on pull. `tags` remains a database column with its default; it is not
exposed in the REST DTOs.

---

## Analytics — `/api/v1/analytics`

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/analytics/progression` | Time series for one exercise | `analytics:read` |
| GET | `/analytics/summary` | Period summary (sessions, weekly consistency, hard sets per muscle, top exercises) | `analytics:read` |
| GET | `/analytics/personal-records` | Personal records, derived on read | `analytics:read` |

`/analytics/summary` includes volume and consistency. There are no separate `/volume` or
`/consistency` endpoints.

All three routes enforce `analytics:read` for API tokens via `TokenRouteScopes`; a token lacking
this scope receives `403 INSUFFICIENT_SCOPE`. Standard JWT authentication is also accepted.

For `progression` and `personal-records`, an `exerciseId` the caller cannot see is **`404`, never `403`** —
the same rule `SessionReader.get` applies to sessions — and a visible exercise with no history is a
**`200`** with an empty series or an empty `items` list, never an error.

**GET /analytics/summary**

`?from=2026-09-08&to=2026-10-05` — both required ISO dates (`yyyy-MM-dd`), inclusive. `days = to − from + 1`,
with `1 ≤ days ≤ 366`. Strict parsing (`SummaryCriteria`): an unknown or repeated query parameter,
a missing or unparseable date, `from` after `to`, or more than 366 days returns `400 VALIDATION_FAILED`.
In OpenAPI, error responses carry no body schema. The server never guesses "today": the caller must
pass both dates explicitly.

```json
{
  "from": "2026-09-08",
  "to": "2026-10-05",
  "days": 28,
  "sessions": {
    "completed": 11,
    "perWeek": 2.8,
    "activeWeeks": 4,
    "totalWeeks": 5,
    "longestWeekStreak": 4,
    "weeks": [
      { "weekStart": "2026-09-07", "sessions": 3 },
      { "weekStart": "2026-09-14", "sessions": 2 },
      { "weekStart": "2026-09-21", "sessions": 3 },
      { "weekStart": "2026-09-28", "sessions": 3 },
      { "weekStart": "2026-10-05", "sessions": 0 }
    ]
  },
  "volume": {
    "muscles": [
      { "muscle": "chest", "hardSets": 36.0, "setsPerWeek": 9.0 },
      { "muscle": "triceps", "hardSets": 21.5, "setsPerWeek": 5.4 }
    ],
    "notTrained": ["abdominals", "abductors", "adductors", "biceps", "calves", "forearms", "glutes", "hamstrings", "lats", "lower back", "middle back", "neck", "quadriceps", "shoulders", "traps"],
    "unattributedSets": 4
  },
  "topExercises": [
    { "exerciseId": "018f2c…", "exerciseName": "Bench Press", "sessions": 4, "workingSets": 16 }
  ]
}
```

Rules:
- **Sessions & consistency:** Counted sessions are the user's live sessions with `status = COMPLETED`
  and `performed_on` inside the date range. `perWeek = completed ÷ (days ÷ 7)`, rounded half-up to
  one decimal. Weeks are ISO weeks (Monday to Sunday) touching the range; `weeks` lists every touching
  week oldest first (including weeks with zero sessions), where `weekStart` is that week's Monday date.
  `totalWeeks` is the number of touching weeks; `activeWeeks` is the number of weeks with at least one
  completed session; `longestWeekStreak` is the longest run of consecutive touching weeks with at least
  one completed session.
- **Volume (PWA parity):** Hard sets are completed live sets of type WORKING, DROP, or FAILURE
  (`SetEligibility.isWorking`, which excludes only WARMUP) in live session-exercises whose `kind` is
  not CARDIO (STRENGTH and HOLD count), in counted sessions. Primary muscles receive 1.0, secondary
  muscles receive 0.5; a muscle listed in both lists counts as primary only; names are trimmed and
  lower-cased and custom muscle names are preserved. A hard set with no exercise id (a free-text entry),
  an unresolvable exercise, or an exercise with no muscles adds 1 to `unattributedSets`.
  `setsPerWeek = hardSets ÷ (days ÷ 7)`, rounded half-up to one decimal. `muscles` is ordered by
  `hardSets` descending, then muscle name ascending. `notTrained` lists the 17 canonical muscle names
  with no sets in the period, in canonical order. Attribution rules match the PWA balance screen; the
  server rounds `hardSets`/`setsPerWeek` to one decimal (HALF_UP) where the PWA keeps raw values.
- **Top exercises:** Up to 10 exercises, ordered by `workingSets` descending, then `sessions`
  descending, then `exerciseId` ascending. `workingSets` counts completed live non-WARMUP sets of any
  kind (including cardio). `exerciseName` is resolved via `namesIncludingDeleted`, keeping names for
  soft-deleted exercises.
- **Empty history:** Returns `200` with 0 completed sessions, 0.0 perWeek, all touching weeks present
  at 0 sessions, empty `muscles` and `topExercises`, and all 17 canonical names in `notTrained` —
  never an error.

`200` · `400` for an unknown or repeated query parameter, missing/unparseable dates, `from > to`, or
range > 366 days · `401` · `403 INSUFFICIENT_SCOPE`.

**GET /analytics/progression**

`?exerciseId=…&metric=TOP_SET_WEIGHT&from=2026-01-01&to=2026-08-10`

`exerciseId` and `metric` are required; `from`/`to` are optional and default to the caller's whole
history. `metric` values: `TOP_SET_WEIGHT`, `EST_ONE_REP_MAX`, `TOTAL_VOLUME`, `DURATION`,
`DISTANCE`. Each is a separate strategy implementation —
[Specification §1.4](reprise-specification.md#14-design-pattern-map). `DISTANCE` reports the session
sum of working sets' distance in kilometres, unit `km`.

```json
{
  "exerciseId": "018f2c…",
  "exerciseName": "Seated Cable Rows",
  "metric": "TOP_SET_WEIGHT",
  "unit": "kg",
  "points": [
    { "date": "2026-07-18", "value": 20.0, "sessionId": "018f…" },
    { "date": "2026-07-25", "value": 29.0, "sessionId": "018f…", "changePercent": 45.0 },
    { "date": "2026-08-09", "value": 39.0, "sessionId": "018f…", "changePercent": 34.5 }
  ],
  "trend": { "direction": "UP", "totalChange": 19.0, "totalChangePercent": 95.0 }
}
```

`changePercent` lets the client highlight large jumps. The server reports the number and offers no
interpretation. `changePercent` is null on the first point and whenever the previous value was zero
— never an infinity. `trend` is null below two points; otherwise `direction` is `UP`, `DOWN` or
`FLAT`, comparing only the first and last point of the returned series.

`200` · `400` for an unknown or repeated query parameter, an unparseable `exerciseId`, an unknown
`metric`, or `from` after `to` · `401` · `404` when the exercise does not exist or is not visible to
the caller (never `403`).

**GET /analytics/personal-records**

`?exerciseId=…` — optional; omitted, every exercise the caller has history for.

The six personal-record types keep `V6__create_analytics.sql`'s vocabulary even though its table did
not survive: `MAX_WEIGHT`, `MAX_REPS`, `MAX_VOLUME`, `EST_1RM`, `MAX_DURATION`, `MAX_DISTANCE` —
deliberately a different enum from `metric` above, because `MAX_REPS` has no progression metric and
`TOP_SET_WEIGHT` has no personal-record type. Five are a single set's best effort (`MAX_DISTANCE` is
the longest single working set, in `km`); `MAX_VOLUME` is the one session aggregate and carries no
`producingSet`.

```json
{
  "items": [
    {
      "exerciseId": "018f2c…",
      "exerciseName": "Seated Cable Rows",
      "recordType": "EST_1RM",
      "value": 52.0,
      "unit": "kg",
      "achievedOn": "2026-08-09",
      "sessionId": "018f…",
      "producingSet": { "reps": 8, "weightKg": 40.0, "perSide": false, "durationSeconds": null, "distanceKm": null }
    },
    {
      "exerciseId": "018f2c…",
      "exerciseName": "Seated Cable Rows",
      "recordType": "MAX_VOLUME",
      "value": 960.0,
      "unit": "kg",
      "achievedOn": "2026-07-25",
      "sessionId": "018f…",
      "producingSet": null
    }
  ]
}
```

A record type with no qualifying set is **absent from `items`**, never present with a null or zero
value — `MAX_DURATION` does not appear for a barbell press. Ties resolve to the **earliest**
`achievedOn`, then the lowest `sessionId`: a record is the first time you did it, not the most
recent time you matched it. There is no cursor — one row per (exercise, record type) the caller has
history for, bounded by their exercise count rather than their session count.

`200` · `400` for an unknown or repeated query parameter or an unparseable `exerciseId` · `401` ·
`404` under the same visibility rule as `progression`.

---

## Synchronisation — `/api/v1/sync`

The offline-first core. The client pushes local changes first, then pulls server changes.

| Method | Path | Description |
|---|---|---|
| POST | `/sync/push` | Batch upload of local mutations |
| GET | `/sync/pull` | One merged page of changes — `?cursor=&limit=&full=` |
| GET | `/sync/status` | Server time, newest change, oldest surviving tombstone |

```mermaid
sequenceDiagram
    participant Client as PWA (mirror and outbox)
    participant API as Reprise API
    Note over Client,API: Push first, then pull. Sync conflicts are HTTP 200, not HTTP 409.
    Client->>API: POST /api/v1/sync/push (mutations, baseVersion, payload)
    alt Versions match
        API-->>Client: HTTP 200 (applied ids)
        Client->>Client: Remove applied mutations from outbox
    else Version mismatch
        API-->>Client: HTTP 200 (conflicts: VERSION_MISMATCH, serverVersion, stampVersion, stampMutationId, serverPayload)
        Client->>Client: Show retained local payload beside serverPayload
        Note over Client: User chooses the copy to keep
    end
    loop Until hasMore is false
        Client->>API: GET /api/v1/sync/pull?cursor=nextCursor
        API-->>Client: HTTP 200 (changes, deletions, nextCursor, hasMore, omittedTypes)
        Client->>Client: Apply page and save cursor atomically, deduplicate by id and version
    end
    opt Ordinary REST write with stale If-Match
        Client->>API: PUT resource (If-Match: version)
        API-->>Client: HTTP 409 (serverVersion, no server copy)
        Client->>API: GET resource
        API-->>Client: HTTP 200 (server copy)
        Client->>Client: Compare server copy with retained local payload
    end
```

A batch can contain both applied ids and conflicts. Each mutation commits independently.
For sync, only the server copy travels back; the local copy is the mutation retained by the client.

**The unit of a mutation is the aggregate.** A pushed change names a root — a workout session, a
routine, place, symptom entry or symptom issue — and its `payload` carries that whole aggregate, children included,
in the shape the root's own `PUT` accepts. A place has no children, so for it the aggregate is the
row. There is no child mutation and no child version on the wire: `baseVersion` is the
root's and the only one there is, exactly as the root's own `If-Match` is the only one on the REST
routes above.

**POST /sync/push**

```json
{
  "clientId": "018f7a…",
  "mutations": [
    {
      "entityType": "WORKOUT_SESSION",
      "operation": "UPSERT",
      "entityId": "018f5b10-…",
      "baseVersion": 3,
      "clientUpdatedAt": "2026-08-10T06:41:12Z",
      "mutationId": "01994473-6000-7000-8000-000000000001",
      "payload": {
        "performedOn": "2026-08-10",
        "placeId": "018f4a7c-9b21-7c3e-a0d1-5e2f9c8b1a40",
        "status": "COMPLETED",
        "completedAt": "2026-08-10T06:40:55Z",
        "exercises": [
          {
            "id": "018f5b10-…-11",
            "exerciseId": "018f2c…",
            "orderIndex": 0,
            "kind": "STRENGTH",
            "sets": [
              {
                "id": "018f5b10-…-21",
                "setIndex": 0,
                "setType": "WORKING",
                "reps": 12,
                "weightKg": 40.0,
                "completed": true
              }
            ]
          }
        ]
      }
    },
    {
      "entityType": "ROUTINE",
      "operation": "DELETE",
      "entityId": "018f4a7c-…",
      "baseVersion": 1,
      "clientUpdatedAt": "2026-08-10T06:42:01Z",
      "mutationId": "01994473-6000-7000-8000-000000000002"
    }
  ]
}
```

```json
{
  "applied": ["018f5b10-…"],
  "conflicts": [
    {
      "entityType": "ROUTINE",
      "entityId": "018f4a7c-…",
      "reason": "VERSION_MISMATCH",
      "stampVersion": 4,
      "stampMutationId": "01994473-6000-7000-8000-000000000003",
      "serverVersion": 4,
      "serverPayload": { }
    }
  ],
  "serverTime": "2026-08-10T06:42:05Z"
}
```

The envelope's `entityId` and `clientUpdatedAt` outrank anything the payload repeats: a create that
trusted the payload's own (usually absent) `id` would store the row under a fresh UUID while
reporting the client's id applied. `baseVersion: null` asserts the row is new, and an `UPSERT` that
makes that assertion about a row which turns out to exist is refused rather than overwriting it. An
`UPSERT` must carry a payload; a `DELETE` carries none and must carry a `baseVersion`.

`mutationId` is a client-generated UUIDv7 for the queued write, distinct from `entityId` and
`clientId`. An edit gets a new id; a retry of the same write keeps its id. The field remains
optional for legacy clients. A stamped write stores the id with its stamp version, or clears the
id if none was supplied (including a stamped REST `PUT`). Pull does not return these ids.

Mutations are applied in the order the client sent them — a batch may legitimately create a row and
then update it, and only the client knows which came first. Each one commits in its own transaction,
which is why the answer is a `200` rather than a `207`: `applied` names the ids that landed,
`conflicts` the ones that did not, and one refused mutation costs the other 499 nothing.

Conflicts are never resolved silently. The client shows both copies via `ConflictBanner` and the
user chooses.

`entityType` values a push accepts: `WORKOUT_SESSION`, `ROUTINE`, `PLACE`, `SYMPTOM_ENTRY`, `SYMPTOM_ISSUE` and `BODY_MEASUREMENT`. All six roots carry their own `client_updated_at`; `EXERCISE` is pull-only and a push naming it is refused `FORBIDDEN`. A push carries at most 500 mutations (BR-09). Symptom reference ids are accepted only when they identify the caller’s session, visible exercise or issue, including a tombstone; an unresolved reference returns `UNRESOLVED_REFERENCE` without disclosing which id failed.

**A `BODY_MEASUREMENT` mutation meets the REST rules.** Its payload is the `PUT
/api/v1/body-measurements/{id}` body; the envelope's `entityId` is the row's id. `UPSERT` creates or
replaces and `DELETE` soft-deletes, with the same validation as REST, the future-date rule included. A
create, or a replace that moves `measuredOn`, onto a date another live measurement of the same user
holds is answered `DATE_TAKEN` (BR-04) rather than written. A REST write to a measurement clears
its client stamp, so a device's lost push never matches it.

**A `PLACE` mutation is always an upsert, whatever `operation` names.** `PlaceSyncHandler.apply`
does not switch on it — unlike `RoutineSyncHandler` and its session counterpart, no path
soft-deletes a place; removal is archiving, an ordinary field on the same row, set through
`PATCH /api/v1/places/{id}` like any other. There is therefore no `DELETE` semantics for this type on
this route: a `DELETE` mutation naming a place carries no payload, `requirePayload` refuses it, and
it comes back `MALFORMED`.

**Native equipment and removals on `PLACE` upsert:** `PLACE` mutation payloads
support the native removal protocol at the top level of the mutation payload
(`nativeEquipmentVersion: 1` and `removeNativeEquipment: [{kind, unit}]`). Omitted native entries
are preserved via carry-over unless explicitly named in `removeNativeEquipment`. Non-empty removals
require marker `1` and a present `equipment` array. Unsupported markers, unmarked removals,
removals without `equipment`, duplicate keys, malformed keys, or keys also present in incoming
`equipment` produce a per-mutation `MALFORMED` conflict. Concurrency is checked against
`baseVersion` (`VERSION_MISMATCH`). The removal fields are write-only and stripped before
persistence in `places.equipment`.

`reason` values, and what each one carries back:

| `reason` | Raised when | Server copy |
|---|---|---|
| `VERSION_MISMATCH` | `baseVersion` is not the row's current version, or was null for a row that already exists | `serverVersion`, `serverPayload`, and `stampVersion` and `stampMutationId` when known |
| `DELETED` | the target is tombstoned server-side — a push never resurrects a row silently | `serverVersion`, the tombstoned row's `serverPayload`, and `stampVersion` when known |
| `REOPEN_WINDOW_CLOSED` | the replace would reopen a session outside BR-03's window — spec 2026-09-28 §3.1 | `serverVersion`, `serverPayload`, and `stampVersion` when known |
| `NOT_FOUND` | the mutation names a row that never existed: a `DELETE`, or an `UPSERT` carrying a `baseVersion` | neither |
| `FORBIDDEN` | the row exists and belongs to another user, or the `entityType` is not pushable | neither — returning another user's row to prove it is theirs is an existence oracle |
| `MALFORMED` | the mutation cannot be applied as sent: an `UPSERT` with no payload, a payload that does not bind, a field constraint the payload violates (such as a negative value on a constrained duration, rep, distance, rpm, rest, or target field) — the same annotations the aggregate's own `POST`/`PUT` enforces, run where the handler binds it — or a business rule the payload breaks (other than BR-03's window) | neither |
| `APPLY_FAILED` | an unexpected server-side fault, including a create that lost a race for its own id, or a `WORKOUT_SESSION`/`ROUTINE` mutation naming a `placeId` the caller cannot use | neither |
| `UNRESOLVED_REFERENCE` | A symptom references a session, exercise or issue not resolvable for this caller, including a parent not yet synced | neither; the refusal names no link |
| `DATE_TAKEN` | a `BODY_MEASUREMENT` create, or a replace that moves its date, lands on a date another live measurement of the same user holds (BR-04) | the other row: `serverVersion` is its version and `serverPayload` its whole copy, with its own `id` |

The first four and `DATE_TAKEN` are disagreements: the server understood the mutation and declined
it, and all but `NOT_FOUND` have a second copy to show. `DATE_TAKEN`'s copy is a different row from
the one pushed: keeping the pushed values means replacing that row at `serverVersion`, keeping the
other means dropping the push. It is not `MALFORMED`, because the pushed measurement exists only on
the device. A push that loses the date to a concurrent write after the check is reported
`APPLY_FAILED`; its retry is answered `DATE_TAKEN`. `FORBIDDEN` and `MALFORMED` are permanent refusals with nobody
to ask — drop the mutation and report it, never retry, because the same bytes fail identically every
time. A pushed mutation with a negative numeric value is a `MALFORMED` conflict for that single
mutation (the rest of the batch is unaffected); `ConflictResponse` carries no `errors` array, and the
client's visible dead-letter list retains the local payload. `APPLY_FAILED` and `UNRESOLVED_REFERENCE`
retry unattended (the latter shown as waiting, sent after every non-waiting row): each is neither a
disagreement nor permanent, and with no `serverVersion` and no `serverPayload` a client that opened
a comparison view for it would ask the user to resolve something with nothing on one side. A create
that collided with a concurrent push for the same id is deliberately in that row and not in
`MALFORMED`'s: the same request would have succeeded a moment earlier, and the retry converges — the
next attempt finds the row and gets `VERSION_MISMATCH` with the server copy.

**An absent or foreign `placeId` reaches `APPLY_FAILED` too, not `MALFORMED`.** The session and
routine sync handlers each catch `FieldViolationException`'s family and report it `MALFORMED`, but
`PlaceLinkException` is deliberately left off that catch, so it escapes the handler uncaught and
lands in `SyncService`'s own catch-all instead — a place created offline may simply not have synced
yet, so the same session or routine mutation that fails now can succeed on an unattended retry once
its place does exist server-side; another user's place never will, so that one fails on every
retry (only rows written before this check can carry such a link). REST answers the
identical refusal as `400 VALIDATION_FAILED` naming `placeId`, since there the request is
synchronous and there is no later retry to wait for. The caller's own **archived** place is
accepted on both transports.

A decryption failure is different from a per-mutation conflict: `FIELD_DECRYPTION_FAILED` is a generic HTTP 500 Problem Detail. The server does not advance a failed pull page or turn a push decryption failure into `APPLY_FAILED`.

`200` with the body above, per-mutation refusals included · `400` when the batch itself is invalid —
no `clientId`, an empty `mutations`, more than 500 of them, a mutation missing `entityType`,
`operation`, `entityId` or `clientUpdatedAt`, a negative `baseVersion`, or an `entityType` /
`operation` naming a value this build does not define · `401`.

**GET /sync/pull**

```
GET /api/v1/sync/pull?cursor=M3wyMDI2LTA4LTEwVDA2…&limit=50
```
```json
{
  "changes": [
    { "entityType": "PLACE", "id": "018f5b10-…", "name": "Gym", "archived": false, "version": 0,
      "updatedAt": "2026-08-10T06:41:58Z", "clientUpdatedAt": "2026-08-10T06:41:55Z" }
  ],
  "deletions": [
    { "entityType": "ROUTINE", "entityId": "018f…", "deletedAt": "2026-08-09T18:02:11Z" }
  ],
  "nextCursor": "M3wyMDI2LTA4LTEwVDA2…",
  "hasMore": true,
  "serverTime": "2026-08-10T06:42:05Z",
  "omittedTypes": []
}
```

`changes` is one flat list rather than a map keyed by type: every synced type is merged into a
single `(updatedAt, id)` order so that one cursor walks all of them. **Each entry carries
`entityType` as a sibling of the row's own fields, not a wrapper around them** — `{ "entityType":
"WORKOUT_SESSION", "id": …, "performedOn": …, … }`, one flat object, matching the example above.
`entityType` identifies the row without guessing from its fields. The remaining fields match
that type's detail `GET /{id}` body, including `imagePaths`; places have no detail route.
Tombstones travel in `deletions` with type, id and deletion time, without the row's last contents.

`limit` is the shared list-endpoint parameter: 200 at most, and 50 when the request omits it. A
negative value, or one above 200, is **refused with a `400`, not clamped** — a client that asked for
500 and silently received 200 would page on a bound it does not know it has. `0` is not a rejected
value but the absent one: it reads as "unspecified" and gets the default.

`nextCursor` is opaque and **never null, on an empty page included**. Absence of a cursor is not the
end of the feed on this endpoint; `hasMore` is the only signal of a truncated page, and a client
that read a missing cursor as "caught up" and fell back to `serverTime` would step over exactly the
transactions still in flight. When `hasMore` is `false` the client is up to date and re-sends
`nextCursor` on its next poll.

That cursor can sit slightly *behind* the last row on the page. `updated_at` is stamped when a
transaction flushes, not when it commits, so the returned position is held back to at most five
seconds before `serverTime`. A row that committed late is therefore re-served rather than skipped,
and re-delivery is part of the contract: a client keyed on `(id, version)` applies a row it already
holds as a no-op, and must anyway, since a connection dropped mid-response produces the same
duplicate.

> [!WARNING]
> `?full=true` walks every row visible to the user from the beginning, tombstones included, paged exactly as
> an incremental pull is. **It ignores `cursor` on every page, not only the first**, so a client
> continuing a full resync sends the returned `nextCursor` back with `full=false`. Re-sending
> `full=true` beside it restarts the walk, and a client looping on `hasMore` that way never reaches
> the end of the feed. Nothing is lost by flipping it: page one has already replaced the local state
> wholesale, so from page two onward a full reload would do nothing different.

`?full=true` is the route for a client too far behind for an incremental pull to be safe — one whose
stored cursor predates the point at which tombstones may already have been purged, which is not the
`tombstoneHorizon` `/sync/status` reports; see there. It is also why the cursor is not even decoded
on that path — a client whose cursor is unreadable, or was
minted by a much older build, must still be able to reload. Key Decision 3 plans a 90-day tombstone
window, but **no job purges tombstones by age yet**, so no deletion has aged out of the feed and a full
reload is reachable without yet being required. Retention:
[Database Schema — Cleanup Jobs](reprise-database-schema.md#retention-and-cleanup-jobs).

`?types=` is the client naming the entity types it can actually mirror, comma-separated
(`?types=WORKOUT_SESSION,ROUTINE,EXERCISE,PLACE,SYMPTOM_ENTRY,SYMPTOM_ISSUE`). Handlers for every other type are not asked, so
their rows never reach that client. **Absent means all types**, which is what every client built
before this parameter existed sends. An unrecognised name is **ignored, not refused** — a client
deployed ahead of the server is the normal state during a rollout and the case this parameter exists
to survive, so naming a type this build does not define is a `200`, unlike the `entityType` of a
push mutation. A `types` list in which *no* name is recognised is not the same as an absent one: it
narrows the feed to nothing, because a client that has just said it cannot read any of this server's
types must not be sent them anyway.

The feed has one merged cursor. A client cannot leave an unreadable type behind independently,
so it must declare the types it can mirror.

`omittedTypes` is the other half, and the response is dishonest without it: it lists the types this
server serves that the request did not ask for. Filtering silently would trade a loud,
self-announcing stall for a table that is quietly and permanently empty — strictly the worse
failure. It names only types this build actually has handlers for, never every value of the enum, so
a client is never sent looking for an upgrade that would not help it. Empty for a request that named
no types, and for any client current with the server.

**F-20 release gate:** token-authenticated access to `GET /sync/pull` and `POST /sync/push` must not ship until a token without `symptoms:read` receives `SYMPTOM_ENTRY` and `SYMPTOM_ISSUE` in `omittedTypes` and never their rows, and a push of either type without `symptoms:write` is refused. The JWT-only sync path does not implement token scope filtering.

> [!IMPORTANT]
> **A client whose readable set grows owes itself one `?full=true` pull.** `nextCursor` is computed
> from the rows a page actually served, so a filtered page advances the caller's position *past* the
> rows it withheld — and no incremental pull revisits a position it has passed. The first pull made
> after a client learns a new type must therefore be a full one, or that type's history stays
> invisible while its future arrives normally. The client stores the type set its cursor was advanced
> under, alongside the cursor, and compares.

`200` · `400` when `cursor` is not a readable cursor of this feed's own format, or `limit` is
negative or above 200 · `401`. An unrecognised name in `types` is **not** among them.

**GET /sync/status**

```json
{
  "serverTime": "2026-08-10T06:42:05Z",
  "latestChangeAt": "2026-08-10T06:41:58Z",
  "tombstoneHorizon": "2026-05-14T08:15:00Z"
}
```

Three facts about the server a client cannot establish for itself, read as twelve aggregate
queries — a newest change and an oldest tombstone per each of the six synced types — that return
no rows of their own. Cheap enough to poll.

`serverTime` is how far the device's own clock has drifted, so a UI can date things honestly.
`latestChangeAt` is the newest `updated_at` visible to the caller across every synced type, tombstones
counted, and is a cheap check before asking for a page. It is not held back by the five-second lag
`nextCursor` is, so for a few seconds after a change it can still report "something to pull" to a
client that has in fact pulled everything. That costs an empty pull, never correctness.

> [!WARNING]
> `tombstoneHorizon` is the **oldest tombstone still present** for the caller — the minimum, across
> the synced types, of each type's oldest surviving `deleted_at`. It is a reading of the table and
> nothing more. It is **not a purge boundary**, and a client must **not** use it to choose between an
> incremental pull and `?full=true`: that decision needs the newest point at which tombstones could
> already have been lost, which is a different number, and it does not arise while nothing deletes a
> tombstone at all. When retention lands, the metric it needs is defined then, against the job that
> creates the risk.

`latestChangeAt` and `tombstoneHorizon` are **absent from the body**, not null, when there is no
answer — a user with no rows has no newest change, and one who has deleted nothing has no horizon.
`serverTime` is always present.

`200` · `401`.

**A push whose answer is lost.** The retry carries the old `baseVersion` and receives
`VERSION_MISMATCH`. The client recognises its own earlier write when `stampMutationId` matches an
id it sent against this base and `stampVersion` equals `serverVersion`, which must be newer than
the base. When `stampVersion` is absent, require exactly one version past the base (0 for create).
An unstamped PATCH, complete or reopen leaves the stamp and its metadata in place, so a later
change can leave `stampVersion` below `serverVersion` and require a user decision.

If the server omits `stampMutationId` or returns null, `clientUpdatedAt` can identify a lost
push only when all attempts against the queued base were legacy sends without ids. After any
id-bearing attempt, a missing or different id is a conflict even at the same time and version.

If the server holds the exact queued edit, the client drops that edit. If a newer local edit
exists, the client rebases it to `serverVersion`. Other mismatches go to the user. A `DELETE`
answered `DELETED` is dropped because the row is gone. A `DELETE` queued while its create was
in flight has no `baseVersion` and receives `VERSION_MISMATCH` with the live copy or
`NOT_FOUND` if the create never arrived. The client resends it at the create's version or
drops it. The session and routine copies use the same shape as their GET responses.

The round-trip and conflict path is covered by the most important integration test in the suite —
[Testing Strategy](reprise-testing-strategy.md#integration-tests).

---

## Export and Import — `/api/v1/export`, `/api/v1/import`

The session export/import contract is implemented. Exports stream their response; imports preview
before an explicit confirmation writes.

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/export/sessions` | Stream a CSV, JSON or PDF export | `sessions:read` |
| GET | `/export/measurements` | Stream a CSV or JSON measurement export | `measurements:read` |
| GET | `/export/symptoms` | CSV, JSON or PDF; owner-scoped; `Cache-Control: no-store` | — (DENIED) |
| GET | `/export/sessions/template` | Generated `SUMMARY` session-import template (CSV or JSON) | `sessions:write` |
| POST | `/import/sessions` | Upload CSV or JSON, return a preview | `sessions:write` |
| POST | `/import/sessions/confirm` | Confirm the preview and write | `sessions:write` |

For API tokens, `TokenRouteScopes` enforces `sessions:read` on `GET /export/sessions`,
`measurements:read` on `GET /export/measurements`, and `sessions:write` on
`GET /export/sessions/template`, `POST /import/sessions`, and `POST /import/sessions/confirm`
(with write endpoints additionally gated by `app.features.mcp-write-tools`). `GET /export/symptoms`
is classified as `DENIED` (`403 INSUFFICIENT_SCOPE`), reserved for F-20's release gate.
Standard JWT authentication is also accepted.

**GET /export/sessions**

`?format=CSV&profile=FULL&from=2026-06-01&to=2026-08-10`

| Parameter | Required | Notes |
|---|---|---|
| `format` | yes | `CSV`, `JSON` or `PDF` |
| `profile` | no | `FULL` (default) or `SUMMARY`. `400` if sent together with `format=PDF` |
| `from`, `to` | no | `LocalDate`, inclusive. Absent means the caller's whole history |

The response carries `Content-Disposition: attachment; filename="reprise-sessions-{from}_{to}.{ext}"`
in the request that reads and flattens the session tree. Session exports and the full-account
archive are generated in memory without a stored file or cleanup lifecycle.

`FULL` carries every column, including every id, and is what a `FULL` import upserts by id rather
than duplicating. `SUMMARY` carries the fourteen columns a person reads in a spreadsheet and no ids,
so a `SUMMARY` file always imports as new records. `FULL` is the default deliberately: an export
kept as a copy of one's training history must not turn out lossy because nobody knew to ask for the
other profile — the abbreviated form is the one that has to be requested. `profile` means nothing
for a PDF, so it is rejected with `400` rather than silently ignored when sent alongside
`format=PDF`.

The `PDF` format produces a physiotherapist report: a header, session frequency by
week, a volume summary computed through `TotalVolumeMetric` (never
re-implemented against raw `weight_kg × reps`), and per-exercise progression tables through
`ProgressionService` for exercises with at least two sessions in range, capped at twenty and stating
so when it truncates. **The contract has no flag to request symptom or measurement data in the
report.**
The report has no measurement flag: body measurements have their own export, and a flag accepting a
value the system cannot honour would misinform its caller worse than not offering it, because the
caller cannot tell "declined" from "silently ignored".

`200` · `400` for an unknown format, an unparseable date, `to` before `from`, or `profile` sent with
`format=PDF` · `401`.

**GET /export/measurements**

`?format=CSV|JSON&from=&to=`. The response contains only the authenticated caller's live
measurements in ascending date order. `profile` is rejected as an unknown parameter, and `PDF` is
rejected because this resource has no report. `from` and `to` are inclusive `LocalDate` bounds and
must not be inverted.

**GET /export/symptoms**

`?format=CSV|JSON|PDF&from=&to=`

| Parameter | Required | Notes |
|---|---|---|
| `format` | yes | `CSV`, `JSON` or `PDF` |
| `from`, `to` | no | `LocalDate`, inclusive. Absent means the caller's whole history |

Owner-scoped export of symptom entries and their issues. Returns an attachment named
`reprise-symptoms-<from|all>_<to|all>.<ext>` (e.g. `reprise-symptoms-2026-06-01_2026-08-10.csv` or
`reprise-symptoms-all_all.pdf`). Every response carries `Cache-Control: no-store`, including error
responses and validation failures, so decrypted health data never lingers in caches.

`profile` is rejected as an unknown parameter with `400` (symptom exports have no summary/full
profiles). Unknown query parameters, unparseable dates, unknown formats, and an inverted date range
(`to` before `from`) return `400`.

All export bytes are generated atomically in memory before writing to the servlet output stream. If
field decryption fails on any row, the endpoint returns an RFC 9457 Problem Detail with
`FIELD_DECRYPTION_FAILED` and status `500` before any byte of the CSV, JSON, or PDF body is
written — no partial file is ever served.

- **CSV and JSON:** Contain one row per non-deleted entry, sorted in ascending date order (oldest
  first). The 10 columns are `occurred_on`, `body_region`, `severity`, `description`, `issue_title`,
  `issue_status` (`OPEN`, `RESOLVED`, `DELETED`, or empty), `issue_opened_on`, `issue_resolved_on`,
  `session_performed_on`, and `exercise_name`. Decrypted fields are empty if absent. Unresolvable or
  foreign linked sessions and exercises leave their cells empty without leaking existence.
  JSON serialises an envelope with `schemaVersion` (currently 1), `exportedAt` (UTC timestamp),
  `from`, `to`, and `symptoms` (array of flat objects with the 10 column keys).
- **PDF:** Renders a physiotherapist report. Section order:
  1. Header: "Symptom report", date range, and generation timestamp.
  2. Per-region severity charts: small charts for regions with entries in range, plotting the
     highest severity per day on a fixed 0–10 axis, ordered by entry count descending (most first).
  3. Issues: one section per issue with entries in range, open issues before resolved, showing title,
     region, opened and resolved dates, and a table of entries with training context.
  4. Standalone symptoms: entries with no issue, or whose issue is missing or tombstoned.
  Training context (a column in 3 and 4): for an entry linked to a session, the exercise and its sets
     from `SessionReader#exportRows` (read once for the report range), keeping only working sets:
     `setType != WARMUP` and `completed == true`. Rendered compactly (e.g. "Leg extension —
     40 kg × 10, 40 kg × 8"). Per-side sets are marked "/side". If the linked session is outside the
     report range or deleted, the cell displays "Session on YYYY-MM-DD (not in this report's range)"
     or "Session deleted".

`200` · `400` for unknown parameters, `profile`, unknown format, bad date, or inverted range ·
`401` · `500` with `FIELD_DECRYPTION_FAILED` if ciphertext cannot be decrypted.

**GET /export/sessions/template**

`?format=CSV|JSON`. This is generated from the live `SUMMARY` session columns; it has no `profile`
parameter, and `PDF` is rejected. The response is an attachment named
`reprise-session-template.{csv|json}`.

**POST /import/sessions** — multipart upload, CSV or JSON. Parses the file, detects which profile
produced it, matches exercise names against the catalogue, and returns the preview. **Writes
nothing.**

Detection is the exact header column set for a `FULL` or `SUMMARY` CSV, and the JSON envelope's own
`profile` field for JSON; a shape matching neither is treated as a foreign export from another
application and matched by name the same way `SUMMARY` is, because a foreign CSV carries no Reprise
ids either. The preview carries the detected profile, the resolved rows, a `word_similarity`
confidence score for each unmatched exercise name (`ExerciseRepository`'s existing trigram search,
threshold 0.6 — no new matching code), and, for a foreign file, which columns were mapped and which
were ignored.

Rows group into sessions by session id first, then by start time. A row with neither groups by
`(performed_on, place)`, never by the date alone, so two visits to different places on one day stay
two sessions in every day-only import — `SUMMARY`, generic CSV and the Fitness spreadsheet alike.

**Generic CSV column mapping.** For a foreign CSV that matches no known app dialect, `columns`
contains `{ header, samples, mappedColumn }` in file order. `header` retains the file's exact
spelling, including spaces, `samples` contains up to three nonblank cell values, and `mappedColumn`
is the mapped column name or `null`. If no column maps to `performed_on`, no column maps to
`exercise_name`, or none maps to `weight_kg`, `reps`, `set_duration_seconds` or `distance_km`, the
preview returns `needsColumnMap: true`, `rowCount: 0` and `rows: []`.

Automatic mapping gives each target to the first header that names it and reports later aliases
as ignored. It can recognise non-id export columns outside `SUMMARY` (such as `rpm` or
`rest_seconds`); those are not valid explicit targets, so a client must not echo every preview
`mappedColumn` back as its `columnMap`.

To override the aliases, re-upload the same file with an optional `columnMap` multipart part
(`Content-Type: application/json`). Each key must be an exact `header` from the preview, and each
value must be `"ignore"` or one of the `SUMMARY` column names: `performed_on`, `place`,
`exercise_name`, `set_index`, `set_type`, `reps`, `weight_kg`, `per_side`, `rir`, `rpe`,
`set_duration_seconds`, `distance_km`, `is_completed`, `session_note`.
For example, for `Day,Lift,Kilos,Times`:

```json
{"Day":"performed_on","Lift":"exercise_name","Kilos":"weight_kg","Times":"reps"}
```

The map replaces the aliases: omitted headers and those mapped to `"ignore"` are not read. An
unknown file header, an invalid target or two headers targeting the same column returns `400`
Problem Details naming the offending headers. A valid map that still lacks a required column
returns `needsColumnMap: true`. Strong, Hevy, Fitness Antrenman Takibi and Reprise exports ignore
the part; they do not return `columns`. Confirm still accepts only the previewed rows and name
decisions.

**Strong and Hevy exports.** A foreign CSV whose header carries Strong's signature (`workout_name`,
`exercise_name`, `set_order`) or Hevy's (`exercise_title`, `set_type`, `start_time`) is read as that
app's export. Two optional multipart parts say what such a file cannot:
- `timeZone` — an IANA zone (`ZoneId.of`); the files hold wall-clock times with no zone, so a
  start becomes `performed_on` plus `started_at` in this zone. Defaults to `UTC`; an unknown zone is
  `400`, naming `timeZone`. The PWA sends the browser's own zone.
- `weightUnit` — `KG` or `LB`, for a file that does not name its unit (Strong). Defaults to the
  account's `unitSystem` (`IMPERIAL` is `LB`); anything else is `400`, naming `weightUnit`. Hevy's
  header (`weight_lbs`, `distance_miles`) overrides it.

Weights are converted to kilograms (pounds × 0.45359237, to 0.01 kg) and distances to kilometres
(miles × 1.609344, to 0.001 km), rounding half up. Strong distances follow the weight unit: miles when
`weightUnit` is `LB`. A `0` in weight, reps, distance, seconds or effort means "not recorded", so a
cardio row stays cardio. Strong's `Set Order` digit is a working set and `W`/`D`/`F` are warm-up,
drop and failure sets; Hevy's `set_type` is `normal`/`warmup`/`dropset`/`failure`. Strong's
`Rest Timer` rows are skipped. Sessions group by `started_at` where the file has one, so two workouts
on one day stay two sessions. Confirm needs neither part: it takes the previewed rows, which are
already kilograms and instants.

**Fitness Antrenman Takibi spreadsheet.** Export it as UTF-8 CSV (with or without a BOM), not as
ODS. The importer recognises `Tarih`, `Egzersiz` and `Tekrar / Süre` together. Dates use `M/D/YYYY`;
rows group by date and `Yer`, preserving exercise order. For day-only imports without session IDs,
different place names mean separate sessions even on the same day. On confirm a unique, exact
match to one of the caller's undeleted place names is linked; missing or ambiguous names leave the
session unlinked instead of creating a place.

A `Set` number describes one set; `a-b` expands into sets `a` through `b`, and `-` describes one
set without a stated number. `Tekrar / Süre` accepts reps with optional `her kol`, `her taraf`
or `her bacak` qualifiers (saved as exercise notes), or times such as `5.5 dk`, `40 sn` and
`2 dk 15 sn`. A range like `3-5 dk` uses the lower bound and adds a notice identifying the source
line. `Ağırlık (kg)` accepts plain kilograms or `6+6` (6 kg per side); `Vücut ağırlığı` means no
recorded load. `Bölge / Tür` marks `Kardiyo` as cardio and all other rows as strength. `Mesafe (km)`
and `RPM` are read as written; a `-` in any measurement is empty. Notes in `Not` and rep qualifiers
within an exercise block are joined with ` · `. `Gün` and `Efektif Ağırlık` appear as ignored
columns. An invalid date, missing exercise name or malformed set number/range skips that source
line and explains why in `problems`. A file that expands beyond the preview limit is refused with
`400`; split it into smaller CSVs along session boundaries.

**Status and completion resolution.** Imported sessions are written `COMPLETED` unless the file's
`status` explicitly states `DRAFT`. If `completed_at` is absent on a completed session, it resolves
to `started_at + session_duration_seconds` when both exist, or else is estimated from `started_at`
alone, or `performed_on` at **12:00 UTC**. An estimated completion cannot be reopened from the
logging screen if older than 48 hours (BR-03).

**Preview problems.** The preview response carries **`problems: [{ line, message }]`**, reporting
parse failures followed by validation violations. The preview runs the identical Bean Validation as
confirm on each reconstructed session (`CreateSessionRequest`), mapping violations back to the source
line of the offending row: `"Session <date>, row <line>: <path> <message>"` (where date reads
`"(no date)"` when missing). The preview remains advisory (the reconstructed rows are returned, and
nothing is stored server-side); `confirm` validates independently and turns any violation away with
`400 VALIDATION_FAILED`.

**Preview notices.** The preview response carries **`notices: [{ performedOn, message }]`**,
separated from `problems` ("problems" flag invalid input; "notices" record decisions made by the
importer). One notice each is emitted when:
- status was absent and the session will be imported as completed:
  `"Will be imported as completed."`
- `completed_at` was estimated at 12:00 UTC:
  `"No completion time in the file; recorded as <YYYY-MM-DD HH:mm UTC>. Sessions older than 48 hours cannot be reopened."`
- an exercise's entry kind was inferred from its set measures (reps/weight → strength, distance/rpm →
  cardio, duration → hold):
  `"\"<exercise_name>\" will be logged as <kind> (inferred from its measures)."`
- a `FULL` file names one of the caller's live sessions, completed more than 48 hours ago, and would
  reopen it — a status other than `COMPLETED` or a different `completed_at` (BR-03), judged at the
  server clock now:
  `"Completed more than 48 hours ago; this file would change its completion, so confirm will be refused. Remove this session from the file or keep its original completed_at."`
  The notice sits on the session's `performedOn`. The confirm would refuse that file.
- the file is a Strong export (always; `performedOn` is null, since the notice is about the whole
  file): `"Strong does not record the unit; weights were read as <kg|lb>. Change Settings → Weights
  in and upload again if that is wrong."`, then
  `"Strong distances follow the weight unit; they were read as <km|miles>."`, and
  `"<n> Rest Timer row(s) were skipped."` when any were.

**POST /import/sessions/confirm** — takes the previewed rows back, plus the caller's decision for
each unresolved name (link to an existing exercise, create it as a custom exercise, or skip those
rows — skipping exists so one unrecognised name never blocks the whole file), and writes.

There is no preview id between the two calls: holding the preview server-side to look one up later
is the same storage problem `GET /export/sessions` will avoid by not storing generated files.
The consequence is that **the preview is advisory, not a guarantee** — a client can alter rows
between the two calls.
This is not a security gap: `confirm` re-validates ownership and schema against exactly what it is
sent and trusts nothing carried over from the preview, but the contract does not claim "what you
saw is what is written", because that would be false.

A `FULL` file carries session, session-exercise and set ids. Every id in an upload is checked
against the authenticated caller, and a row naming a session, session exercise or set the caller
does not own is rejected — the confirm fails as a whole rather than partially applying. This is
stated as binding, not advisory, because owner scoping has already shipped untested twice on this
project; the test that catches it needs a second real user in the fixture, never a mocked one.

A file that reopens a session outside the BR-03 window is refused whole: the confirm answers `422`
with a `detail` that names the session, e.g. `"Session 2026-09-20 (id <uuid>) was completed more than
48 hours ago and cannot be reopened by an import; nothing was imported."`, and nothing is written.

One confirm carries at most 50 000 rows — a row is one logged set — and more is a `400` on `rows`;
a longer file is imported in parts. The confirm stays one transaction, and its last write moves
`updated_at` to now on every session it wrote and every custom exercise it created, leaving
`version` alone. A row is stamped when it is written and visible only at commit, and a pull's
cursor trusts that gap to be shorter than its five-second lag; a large import is not, so without
the restamp a pull during the import could move past rows it had never seen.

`200` for the preview and for a successful confirm · `400` for an unparseable file, an unrecognised
`schemaVersion`, a confirm missing a decision for one of its unresolved names, or invalid session,
exercise or set fields failing Bean Validation on confirm · `401` · `422` for
a session the file would reopen after its 48-hour window.

---

## Account and Data Rights

`GET /users/me` has a nullable `deletionScheduledFor` instant 30 days after a pending request.
The normal profile response omits it when null; archive `profile.json` includes the null field.

| Method | Path | Description |
|---|---|---|
| GET | `/export/archive` | Download the caller's full data archive |
| POST | `/account/deletion` | Request account deletion (30-day delay) |
| DELETE | `/account/deletion` | Cancel the deletion request |

**GET /export/archive**

Returns a direct `application/zip` attachment named `reprise-archive-<yyyy-mm-dd>.zip`, using the
UTC date. It accepts no parameters: any query parameter returns `400`. The handler sets
`Cache-Control: no-store` before validation or ZIP generation, so those errors carry it too.

The ZIP is generated entirely in memory before its content type, disposition, or any response byte
is written. A later decryption failure therefore returns only `FIELD_DECRYPTION_FAILED` with `500`,
never a partial archive. It contains exactly `manifest.json`, `profile.json`, `places.json`,
`routines.json`, `exercises.json`, `sessions.json`, `measurements.json`, `symptoms.json`,
and `symptom-issues.json`.
`manifest.json` has `schemaVersion: 1`, `exportedAt`, and that exact file list. The archive contains
the caller's live personal rows, including archived places and routines; it excludes tombstones and
global catalogue exercises. Sessions use the existing `FULL` JSON envelope, while measurements and
symptoms use their existing JSON envelopes. `symptom-issues.json` is an array of live issues,
including issues with no entries.

`200` · `400` for any query parameter · `401` · `500` with `FIELD_DECRYPTION_FAILED` before any ZIP
byte is written.

**POST /account/deletion**

JWT-only, with `{ "currentPassword": "…" }`, returns `200` and
`{ "deletionScheduledFor": "<instant>" }`. It shares the current-password limit of 5 attempts in
15 minutes per authenticated caller. A wrong password returns `403 CURRENT_PASSWORD_INCORRECT`
because the authenticated caller's password re-check failed, not their token; a second request returns `409`
without changing the original date; the last `ADMIN` returns `422`; and scheduling sends a notice
email after the transaction commits. The scheduled instant is the request time plus 30 days.
`400` · `401` · `403` · `409` · `422` · `429` apply for a malformed body, no JWT, wrong
password, repeat request, last administrator, and rate limit respectively.

**DELETE /account/deletion**

JWT-only. It returns `204` after clearing a pending request and sends a cancellation notice after
commit; it returns `404` when no deletion is scheduled. `401` applies without a JWT.

The account remains usable during the 30-day window, including sign-in. Cancellation is explicit;
no session is revoked when a request is made. `AccountPurgeJob` runs daily at 03:30 UTC and
permanently removes eligible accounts. A failed account is retried on the next nightly run.

---

## API Tokens — `/api/v1/api-tokens`

For the MCP server and other programmatic clients. Personal API tokens allow clients to authenticate
with permissions strictly scoped to specific resources.

| Method | Path | Description | Scope |
|---|---|---|---|
| GET | `/api-tokens` | List live tokens (raw values are never shown) | — (JWT only) |
| POST | `/api-tokens` | Create a token — raw credential returned **only in this response** | — (JWT only) |
| DELETE | `/api-tokens/{id}` | Revoke a token | — (JWT only) |
| GET | `/api-tokens/current` | The calling token's own metadata — **the only token-accessible route here** | Any valid token |

### Management Endpoints (JWT Only)

Every `/api/v1/api-tokens` route except `GET /api-tokens/current` requires an authenticated user
session carrying a JWT. They are classified as `DENIED` in `TokenRouteScopes`: presenting an API token
to list, create or revoke API tokens returns `403 INSUFFICIENT_SCOPE`. A compromised token cannot mint
or inspect other credentials. `/current` is the one exception, classified `AnyToken` and ordered before
the denial, so a token may read its own metadata and nothing else.

**GET /api-tokens/current**

Describes the token making the call, so a client such as the MCP server can discover its scopes. The
token is identified from the authentication, never from the request. Any valid token may call it
whatever scopes it holds; a JWT session has no current token and gets `404`, and a revoked, expired or
unknown token is refused with `401` before the route runs.

Response `200 OK`:
```json
{
  "id": "01923dd4-7f1a-7b3e-8c5d-2e1f4a9b6c8d",
  "name": "Claude Desktop",
  "tokenPrefix": "rpr_live_ab12cd34…",
  "scopes": ["analytics:read", "exercises:read", "sessions:read"],
  "expiresAt": "2026-12-28T12:00:00Z",
  "writeToolsEnabled": false
}
```

`scopes` is sorted by wire name. `writeToolsEnabled` indicates whether the server currently accepts
token writes (`app.features.mcp-write-tools`); it can change without the token changing, so a client
caching discovery metadata must expect it to go stale. The response carries no `createdAt` or
`lastUsedAt` (the list response does), and never the raw token or its hash.

**GET /api-tokens**

Returns active tokens (`revoked_at IS NULL AND expires_at > now`) owned by the caller, ordered newest
first (at most 10 live tokens exist per user). The raw token is never exposed; `tokenPrefix` shows the
first eight random characters formatted for display.

Response `200 OK`:
```json
[
  {
    "id": "01923dd4-7f1a-7b3e-8c5d-2e1f4a9b6c8d",
    "name": "Claude Desktop",
    "tokenPrefix": "rpr_live_ab12cd34…",
    "scopes": [
      "analytics:read",
      "exercises:read",
      "routines:read",
      "routines:write",
      "sessions:read",
      "sessions:write"
    ],
    "createdAt": "2026-09-29T12:00:00Z",
    "expiresAt": "2026-12-28T12:00:00Z",
    "lastUsedAt": "2026-09-29T12:15:30Z"
  }
]
```

`lastUsedAt` is written during authentication, in its own short transaction (`ApiTokenToucher`), at
most once every 5 minutes per token, so it is approximate.
Recording last use is best effort: a write failure is logged and never denies an authenticating request.

**POST /api-tokens**

Creates a scoped API token. The raw token string appears **only in this 201 response body**; the
database stores only the SHA-256 digest of the full raw string.
A creation request authenticated by a login that predates a password change or recovery is refused
with `401`, including when that change commits while the request waits for the account lock.

Request body:
```json
{
  "name": "Claude Desktop",
  "scopes": [
    "sessions:read",
    "sessions:write",
    "routines:read",
    "routines:write",
    "exercises:read",
    "analytics:read"
  ],
  "expiresInDays": 90
}
```

Response `201 Created` with `Location: /api/v1/api-tokens/{id}`:
```json
{
  "id": "01923dd4-7f1a-7b3e-8c5d-2e1f4a9b6c8d",
  "name": "Claude Desktop",
  "token": "rpr_live_ab12cd34ef56gh78ij90kl12mn34op56qr78st90uv1",
  "tokenPrefix": "rpr_live_ab12cd34…",
  "scopes": [
    "analytics:read",
    "exercises:read",
    "routines:read",
    "routines:write",
    "sessions:read",
    "sessions:write"
  ],
  "createdAt": "2026-09-29T12:00:00Z",
  "expiresAt": "2026-12-28T12:00:00Z"
}
```

Validation rules (`400 VALIDATION_FAILED` / `InvalidRequestException`):
- `name`: trimmed, 1–80 characters, non-blank.
- `scopes`: non-empty set of valid scopes. Unknown scope names return `400`. Both symptom scopes
  (`symptoms:read` and `symptoms:write`) are creatable on a personal token and reach only
  `GET/POST /api/v1/symptoms`, `GET/PATCH/DELETE /api/v1/symptoms/{id}` and `GET /api/v1/symptom-issues`; OAuth never grants them, and
  `/sync/**` and `/export/symptoms` stay denied to every token.
- `expiresInDays`: integer between 1 and 365 (defaults to 90 if omitted). Tokens must expire;
  perpetual tokens are not permitted.

Business rule violations (`422 BUSINESS_RULE_VIOLATION` / `BusinessRuleException`):
- **10 live tokens cap:** a user may have at most 10 active tokens at any time. Attempting to create an
  11th returns `422` ("At most 10 live API tokens are allowed").
- **Pending account deletion:** token creation is refused while account deletion is pending
  (`deletion_requested_at != null`), returning `422` ("Account deletion is pending"). Creation and
  deletion requests take a pessimistic write lock on the user row to prevent races.

**DELETE /api-tokens/{id}**

Revokes the specified token (`revoked_at = now`). Returns `204 No Content`.
- Returns `404 RESOURCE_NOT_FOUND` if the token id does not exist or belongs to another user.
- Revoking an already revoked token is idempotent and returns `204 No Content`.

---

### Token Format and Storage

Raw tokens follow the format `rpr_live_` followed by 43 base64url random characters. The database
stores only the SHA-256 hash (`token_hash char(64)` unique). `token_prefix` stores the first 8
characters of the random string, exposed to clients as `rpr_live_ab12cd34…` so users can tell their
tokens apart without leaking credential material.

### Authentication and Indistinguishable 401

`ApiTokenAuthenticationFilter` runs before `JwtAuthenticationFilter`. An `Authorization: Bearer rpr_…`
header is checked by hashing the token and looking up live matches (`revoked_at IS NULL AND expires_at > now`).
If a token is unknown, revoked, or expired, the authentication context remains unpopulated and the
request receives the standard `401 UNAUTHENTICATED` Problem Details response — **completely indistinguishable**
from a missing or invalid JWT. A database error during the lookup is not converted to 401: like the JWT filter's, it escapes to
the servlet container and is answered as a 500 by the error controller, not as a problem document.

Authenticated token requests resolve to `CurrentUser(userId, email, role)`. Authorities are granted as
`SCOPE_<scope>` and never `ROLE_*`, preventing tokens from satisfying role-based rules.

### Central Route Table and Authorisation

Authorisation is evaluated fail-closed via `TokenRouteScopes` in the filter chain before standard Spring
Security rules. Any route unclassified or classified as `DENIED` returns `403 INSUFFICIENT_SCOPE`.

| Resource | Scope required | Mapped routes |
|---|---|---|
| Exercises | `exercises:read` | `GET /exercises`, `GET /exercises/filters`, `GET /exercises/{id}` |
| Exercises | `exercises:write` | `POST /exercises`, `PATCH /exercises/{id}`, `DELETE /exercises/{id}` |
| Routines | `routines:read` | `GET /routines`, `GET /routines/{id}` |
| Routines | `routines:write` | `POST /routines`, `PUT /routines/{id}`, `PATCH /routines/{id}`, `DELETE /routines/{id}`, `POST /routines/{id}/duplicate`, `POST /routines/from-session/{sessionId}` |
| Sessions | `sessions:read` | `GET /workout-sessions`, `GET /workout-sessions/{id}`, `GET /workout-sessions/last-values`, `GET /export/sessions` |
| Sessions | `sessions:write` | `POST /workout-sessions`, `PUT /workout-sessions/{id}`, `PATCH /workout-sessions/{id}`, `DELETE /workout-sessions/{id}`, `POST /workout-sessions/{id}/complete`, `POST /workout-sessions/{id}/reopen`, `POST /workout-sessions/from-routine/{routineId}`, `GET /export/sessions/template`, `POST /import/sessions`, `POST /import/sessions/confirm` |
| Measurements | `measurements:read` | `GET /body-measurements`, `GET /body-measurements/series`, `GET /body-measurements/{id}`, `GET /export/measurements` |
| Measurements | `measurements:write` | `POST /body-measurements`, `PUT /body-measurements/{id}`, `DELETE /body-measurements/{id}` |
| Analytics | `analytics:read` | `GET /analytics/progression`, `GET /analytics/summary`, `GET /analytics/personal-records` |
| Symptoms | `symptoms:read` | `GET /symptoms`, `GET /symptoms/{id}`, `GET /symptom-issues` |
| Symptoms | `symptoms:write` | `POST /symptoms`, `PATCH /symptoms/{id}`, `DELETE /symptoms/{id}` |
| Places | `places:read` | `GET /places` |
| Any token | `AnyToken` | `GET /api-tokens/current` |
| Denied | `DENIED` (`403`) | the rest of `/places/**`, `/sync/**`, `/users/**`, `/account/**`, the rest of `/api-tokens/**`, `/invites/**`, `/auth/**`, `/oauth/**`, `/notifications/**`, `/routine-shares/**`, `/routines/{id}/shares`, `GET /export/symptoms`, `GET /export/archive`, `/actuator/**`, `/error`, `/v3/api-docs/**`, `/swagger-ui/**` |

`POST /workout-sessions/from-routine/{routineId}` creates a session, so it requires `sessions:write`.
Only the `GET /places` list is reachable by a token, under `places:read`; every other `/places/**` route stays `DENIED` because there is no place-writing tool.
Symptom routes are accessible only by personal API tokens holding the respective scope; OAuth access tokens are never granted symptom scopes, and `/sync/**` and `/export/symptoms` remain denied to every token.

### Write Kill Switch (`app.features.mcp-write-tools`)

Token writes matching any `*:write` scope require the feature flag `app.features.mcp-write-tools: true`
(default `false`, bound by `FeatureProperties`, environment variable `APP_FEATURES_MCP_WRITE_TOOLS`,
guarded by `BooleanPropertyGuard` in production; changing requires a restart; enabled in production
via `deploy.yml` / `compose.prod.yml`). While `false`, any token write attempt returns
`403 FEATURE_DISABLED`. This provides a one-switch stop against unexpected assistant behaviour without
revoking tokens. Reads remain available, and JWT sessions are never affected.

### Token Lifecycle and Revocation Rules

- **Account deletion request (`POST /account/deletion`):** immediately revokes all live tokens
  (`revoked_at = now`) via `ApiTokenRevoker.revokeAll(userId)`. Cancelling the deletion does **not**
  restore the tokens. Token creation returns `422` while deletion is pending.
- **Password recovery (`POST /auth/password/reset`):** revokes all tokens, as recovery implies account
  compromise.
- **Voluntary password change (`PUT /users/me/password`):** leaves tokens valid. Tokens are distinct
  programmatic credentials; changing a login password does not break assistant integrations.
- **Account purge:** `AccountPurgeJob` permanently removes all `api_tokens` and `api_token_scopes` rows
  upon final account deletion.

---

## OAuth (Remote MCP Sign-in)

Reprise acts as its own OAuth 2.0 authorization server (RFC 6749, RFC 8414) for remote AI assistants
(ChatGPT, Claude, Claude Code) connecting to the hosted MCP endpoint (`https://app.reprise.fyi/mcp`).
OAuth access tokens (`rpr_oat_…`) are minted strictly for MCP access and resolve to the same
`ApiTokenAuthentication` principal as personal tokens (`rpr_live_…`). All `/api/v1/oauth/**` routes are
denied to API tokens and OAuth access tokens in `TokenRouteScopes` (`403 INSUFFICIENT_SCOPE`).

The protocol endpoints (`GET /.well-known/oauth-authorization-server`, `GET /api/v1/oauth/authorize`,
`POST /api/v1/oauth/token`) are marked `@Hidden` from OpenAPI (`docs/openapi.json`) because they are
RFC 6749 / RFC 8414 protocol endpoints for third-party clients rather than part of the app's internal
REST contract. The consent endpoints (`/api/v1/oauth/requests/**`) and grant management endpoints
(`/api/v1/oauth/grants/**`) are included in the OpenAPI contract.

| Method | Path | Description | Auth |
|---|---|---|---|
| GET | `/.well-known/oauth-authorization-server` | Authorization server metadata (RFC 8414) | None (public, cached 5 min) |
| GET | `/oauth/authorize` | Authorization endpoint (RFC 6749 §3.1) — redirects to consent or error | None (public) |
| POST | `/oauth/token` | Token endpoint (RFC 6749 §3.2) — issue/refresh tokens via PKCE | None (public, form-encoded) |
| GET | `/oauth/requests/{id}` | Describe pending authorization request for consent screen | JWT (user session) |
| POST | `/oauth/requests/{id}/approve` | Approve requested scopes; issues authorization code | JWT (user session) |
| POST | `/oauth/requests/{id}/deny` | Deny authorization request | JWT (user session) |
| GET | `/oauth/grants` | List active OAuth grants for current user | JWT (user session) |
| DELETE | `/oauth/grants/{id}` | Revoke an OAuth grant and all its tokens | JWT (user session) |

### Protocol Endpoints (Hidden from OpenAPI)

**GET /.well-known/oauth-authorization-server**

Public metadata endpoint defined by RFC 8414. Marked `@Hidden` from OpenAPI. Cached for five minutes
(`Cache-Control: max-age=300`). Caddy proxies this route directly to `api:8080`.

Response `200 OK`:
```json
{
  "issuer": "https://app.reprise.fyi",
  "authorization_endpoint": "https://app.reprise.fyi/api/v1/oauth/authorize",
  "token_endpoint": "https://app.reprise.fyi/api/v1/oauth/token",
  "response_types_supported": ["code"],
  "grant_types_supported": ["authorization_code", "refresh_token"],
  "code_challenge_methods_supported": ["S256"],
  "token_endpoint_auth_methods_supported": ["none"],
  "client_id_metadata_document_supported": true,
  "authorization_response_iss_parameter_supported": true,
  "scopes_supported": [
    "analytics:read",
    "exercises:read",
    "exercises:write",
    "measurements:read",
    "measurements:write",
    "places:read",
    "routines:read",
    "routines:write",
    "sessions:read",
    "sessions:write",
    "offline_access"
  ]
}
```

`scopes_supported` lists every grantable `ApiScope` plus `offline_access`. Symptom scopes (`symptoms:read`,
`symptoms:write`) are deliberately omitted: health records reach an assistant only through an explicitly
created personal token, never through an OAuth sign-in flow.

**GET /api/v1/oauth/authorize**

The authorization endpoint (RFC 6749 §3.1). Public; marked `@Hidden` from OpenAPI. It never renders an HTML
page directly. Instead, it validates the client against the client allowlist, checks query parameters,
stores a pending consent request in memory, and redirects to the PWA consent route or back to the client.

Query parameters:
- `client_id` (required): Client ID Metadata Document (CIMD) URL. Must match an entry in `app.oauth.clients`.
- `redirect_uri` (required): Target redirect URL. Must match one of the redirect URIs declared in the verified CIMD.
- `response_type` (required): Must be `code`.
- `code_challenge` (required): 43-character base64url-encoded PKCE challenge (RFC 7636).
- `code_challenge_method` (required): Must be `S256`.
- `resource` (optional): If provided, must match `app.oauth.resource` (`https://app.reprise.fyi/mcp`).
- `scope` (optional): Space-delimited wire scope names. `offline_access` is accepted and ignored. A name that
  is not grantable (a symptom scope, or an unknown name) is not offered; the consent screen lists it under
  `unavailableScopes`. If no grantable scope remains, the request asks for all grantable scopes.

Repeated query parameters are not refused here: the endpoint reads the first value of each. It is
rate-limited to 60 requests per minute per client IP (`429`), checked before anything else.
- `state` (optional): Opaque state parameter echoed back on redirect.

Responses:
- Untrusted client or unregistered redirect URI: `400 Bad Request` (`text/plain; charset=utf-8`,
  `Cache-Control: no-store`). The endpoint never redirects to an unverified URI.
- Parameter validation error, checked in this order: `302 Found` to
  `redirect_uri?error={error}&error_description={desc}&state={state}&iss={issuer}` (`Cache-Control: no-store`,
  `Referrer-Policy: no-referrer`). Error codes: `unsupported_response_type` (response_type != "code"),
  `invalid_target` (resource mismatch), `invalid_request` (missing/malformed challenge or method != "S256").
- Success: `302 Found` (`Cache-Control: no-store`, `Referrer-Policy: no-referrer`) to
  `/oauth/consent?request={id}`, where `{id}` is a 22-character random pending request ID.

Pending requests are held in memory (at most 1,000, 10-minute lifetime).

**POST /api/v1/oauth/token**

The token endpoint (RFC 6749 §3.2). Public; marked `@Hidden` from OpenAPI. Rate-limited to 60 requests per
minute per client IP (`429`).

Request requirements:
- `Content-Type`: `application/x-www-form-urlencoded` only (`415 Unsupported Media Type` for JSON or other types).
- Query string: Must be absent. A query string returns `400 invalid_request` ("Parameters belong in the form body").
- Repeated parameters: Refused with `400 invalid_request`. Empty parameters are treated as omitted.

Form parameters by grant type:
- `grant_type=authorization_code`:
  - `code` (required): 60-second single-use authorization code issued upon user approval.
  - `code_verifier` (required): 43–128 character PKCE verifier matching `code_challenge`.
  - `client_id` (required): Must match the client the code was issued to.
  - `redirect_uri` (required): Must match the redirect URI the code was issued to.
  - `resource` (optional): If supplied, must match the resource requested during authorization.
- `grant_type=refresh_token`:
  - `refresh_token` (required): Raw refresh token string (`rpr_ort_…`).
  - `client_id` (required): Must match the client the grant was issued to.
  - `resource` (optional): If supplied, must match the grant's resource.
  - `scope` (optional): Must be a subset of the approved grant's scopes (else `400 invalid_scope`). Refresh
    never narrows the grant: the rotated token and the response `scope` always carry the grant's full scope set (RFC 6749 §6).

Response `200 OK` (`Cache-Control: no-store`, `Pragma: no-cache`):
```json
{
  "access_token": "rpr_oat_019241b7…",
  "token_type": "Bearer",
  "expires_in": 3600,
  "refresh_token": "rpr_ort_019241b8…",
  "scope": "analytics:read exercises:read sessions:read"
}
```

OAuth access tokens have a 1-hour TTL (`app.oauth.access-ttl: PT1H`); refresh tokens have a 30-day TTL
(`app.oauth.refresh-ttl: P30D`). The database stores only the SHA-256 hash of each token.

Error response shape follows RFC 6749 (§5.2) `{"error": "...", "error_description": "..."}` with
`Cache-Control: no-store` and `Pragma: no-cache`:
- `400 invalid_request`: Query string present, repeated parameters, or malformed/missing required fields.
- `400 unsupported_grant_type`: `grant_type` is neither `authorization_code` nor `refresh_token`.
- `400 invalid_grant`: Invalid, expired, or replayed authorization code or refresh token, or a code whose
  user has requested account deletion since approving.
- `400 invalid_target`: Resource does not match the server's MCP resource.
- `400 invalid_scope`: Refresh request scope exceeds what the user approved.
- `401 invalid_client`: `client_id` is unknown or unconfigured.
- `429 Too Many Requests`: Exceeded 60 requests/minute per client IP.

Replay protection and revocation rules:
- Spent authorization code memory lasts 10 minutes. If a code is replayed after redemption, the associated
  grant and all its tokens are revoked immediately (`revoked_at = now`).
- Strict refresh token rotation: presenting an already-spent refresh token immediately revokes the grant
  (`revoked_at = now`) and all associated tokens.

### Consent and Grant Endpoints (Included in OpenAPI)

These endpoints require an authenticated user session carrying a JWT (`Authorization: Bearer <jwt>`).
API tokens and OAuth tokens are classified as `DENIED` in `TokenRouteScopes` and answer `403 INSUFFICIENT_SCOPE`.

**GET /api/v1/oauth/requests/{id}**

Retrieves details of a pending authorization request for display on the PWA consent screen. The caller's
user ID is bound to the request ("claim"); if already claimed by another user, `404` is returned.

Response `200 OK` (`Cache-Control: no-store`):
```json
{
  "clientName": "ChatGPT",
  "clientHost": "chatgpt.com",
  "redirectHost": "chatgpt.com",
  "loopback": false,
  "requestedScopes": ["analytics:read", "exercises:read", "sessions:read"],
  "unavailableScopes": [],
  "expiresAt": "2026-10-01T12:10:00Z"
}
```

Returns `404 Not Found` (`ResourceNotFoundException`) if `{id}` does not exist, has expired (> 10 minutes),
was already consumed, or was claimed by another user.

**POST /api/v1/oauth/requests/{id}/approve**

Submits user consent for the approved scopes. Consumes the pending request and issues a 60-second authorization code.

Request:
```json
{
  "scopes": ["analytics:read", "exercises:read", "sessions:read"]
}
```

Validation:
- `scopes` must be present and not empty, and every entry must be one of the request's
  `requestedScopes`; otherwise `400 VALIDATION_FAILED`.
- The request must already have been read by the same user (`GET` above binds it); otherwise `404`.
- The JWT must carry the user's current credentials stamp, as for creating an API token: one issued
  before a password change or reset answers `401`, so a stolen session cannot mint a fresh grant
  after the reset revoked the old ones. An account with deletion pending answers `422`. Both are
  checked before the request is consumed.

Response `200 OK` (`Cache-Control: no-store`):
```json
{
  "redirectTo": "<redirect_uri>?code=…&state=xyz123&iss=https%3A%2F%2Fapp.reprise.fyi"
}
```

The PWA performs a full browser navigation (`window.location.assign(redirectTo)`) to deliver the user back to the assistant.

**POST /api/v1/oauth/requests/{id}/deny**

Records user rejection of the authorization request. Consumes the pending request and returns the client error
redirect. Like approve, it answers `404` unless the same user has already read the request.

Response `200 OK` (`Cache-Control: no-store`):
```json
{
  "redirectTo": "<redirect_uri>?error=access_denied&error_description=The+user+declined&state=xyz123&iss=https%3A%2F%2Fapp.reprise.fyi"
}
```

**GET /api/v1/oauth/grants**

Lists the authenticated user's usable OAuth grants, newest first: not revoked, and holding a refresh
token that has not expired. A grant whose refresh token lapsed can no longer be used, so it is left out. Powers the
"Connected assistants" list in Settings (`/settings/assistants`).

Response `200 OK`:
```json
[
  {
    "id": "019241b6-7f1a-7b3e-8c5d-2e1f4a9b6c8d",
    "clientName": "Claude",
    "clientHost": "claude.ai",
    "scopes": ["analytics:read", "exercises:read", "sessions:read"],
    "createdAt": "2026-10-01T12:00:00Z",
    "lastUsedAt": "2026-10-01T12:15:30Z"
  }
]
```

`scopes` is a sorted list of wire scope names. `lastUsedAt` is updated (approximate, throttled to 5 minutes)
when the assistant presents an access token for an MCP request.

**DELETE /api/v1/oauth/grants/{id}**

Revokes an OAuth grant. Immediately marks `revoked_at = now`, revoking both the access token and the refresh
token in a single transaction. Revoking also drops the user's unredeemed authorization codes and pending
consent requests held in memory. Subsequent MCP requests with tokens from this grant are refused with `401`.

Response: `204 No Content`.
Returns `404 Not Found` if the grant does not exist, belongs to another user, or has already been revoked.

---

## Notifications — `/api/v1/notifications`

Web Push subscriptions and the account's weekly training reminder (sub-project 53, F-16). Every
route requires a JWT user session (`CurrentUser.require`); `/api/v1/notifications` and
`/api/v1/notifications/**` are `DENIED` in `TokenRouteScopes`, so personal API tokens and OAuth
access tokens receive `403 INSUFFICIENT_SCOPE`. When `app.push.public-key` and
`app.push.private-key` (`VapidProperties`) are both blank, `VapidKeys.enabled()` is `false` and
the vapid-key, subscription and test routes refuse with `403 FEATURE_DISABLED` (`"Reminders are not
set up on this server"`; the four reminder routes still answer, because the Android app fires the
schedule from its own alarms and needs no keys, sub-project 55e R1;
`@Valid` Bean Validation on `POST` and `PATCH` bodies runs before the controller method and still
answers `400 VALIDATION_FAILED`).

| Method | Path | Description | Status |
|---|---|---|---|
| GET | `/notifications/vapid-key` | Server's P-256 VAPID public key (base64url, unpadded) | `200`, `401`, `403` |
| GET | `/notifications/subscriptions` | List the caller's browser subscriptions in creation order | `200`, `401`, `403` |
| POST | `/notifications/subscriptions` | Register or refresh this browser's Web Push subscription | `201`, `400`, `401`, `403` |
| DELETE | `/notifications/subscriptions/{id}` | Remove a push subscription owned by the caller | `204`, `401`, `403`, `404` |
| GET | `/notifications/reminders` | List the caller's reminders (`createdAt ASC`; at most one row) | `200`, `401`, `403` |
| POST | `/notifications/reminders` | Create the caller's weekly reminder | `201`, `400`, `401`, `403`, `409` |
| PATCH | `/notifications/reminders/{id}` | Partially update schedule (`daysOfWeek`, `timeOfDay`, `timeZone`, `enabled`) | `200`, `400`, `401`, `403`, `404` |
| DELETE | `/notifications/reminders/{id}` | Delete a reminder owned by the caller | `204`, `401`, `403`, `404` |
| POST | `/notifications/test` | Send a test push immediately to all of the caller's subscriptions | `204`, `401`, `403` |

**GET `/notifications/vapid-key`** — returns `{ "publicKey": "<65-byte uncompressed P-256 point, base64url without '=' padding>" }`.

**GET `/notifications/subscriptions`** returns an array ordered by `createdAt` ascending.
Each item carries `id`, `label`, `createdAt`, and `lastSuccessAt` when a push has succeeded.
The server derives the label from the stored user agent, for example `Safari · iPhone`.
If it recognizes only one part, it returns that part alone. If neither part is recognized,
it returns `Browser`. The response excludes the endpoint and push keys. Without VAPID keys
the route returns `403 FEATURE_DISABLED`.

**POST `/notifications/subscriptions`** — registers or updates a browser push subscription:

```json
{
  "endpoint": "https://fcm.googleapis.com/fcm/send/...",
  "keys": {
    "p256dh": "BEl62iUYgUivxIkv69yViEuiBIa-Ib9-SkvMeAtA3LFgDzkrxZJjSgSnfckjBJuBkr3qBUYIHBQFLXYp5Nksh8U",
    "auth": "UUQM04vu21s52T3N2-m_0A"
  },
  "userAgent": "Mozilla/5.0 ..."
}
```

Validation (`CreateSubscriptionRequest`, `PushSubscriptionService`):
- **SSRF host allowlist (`endpoint`, `@NotBlank`, `@Size(max = 2048)`):** must parse as a URI with
  scheme `https`, no userinfo (`user@host`), port omitted (`-1`) or explicit `:443` (any other
  explicit port such as `:8443` is rejected), and
  a host equal to or a subdomain (`.host`) of `fcm.googleapis.com`, `push.services.mozilla.com`,
  `push.apple.com` or `notify.windows.com`. Any other URL answers `400 VALIDATION_FAILED` on field
  `endpoint`.
- **Key validation (`keys` `@NotNull @Valid`):** `keys.p256dh` (`@NotBlank`, `@Size(max = 256)`)
  must decode from base64url to a 65-byte uncompressed P-256 point (`0x04 || X || Y`) verified to
  lie on `secp256r1` (`EcKeys.publicKey`), and is stored re-encoded without `=` padding; otherwise
  `400 VALIDATION_FAILED` on field `keys.p256dh`. `keys.auth` (`@NotBlank`, `@Size(max = 256)`)
  must decode from base64url to exactly 16 bytes; otherwise `400 VALIDATION_FAILED` on field
  `keys.auth`.
- `userAgent` (`@Size(max = 255)`, optional): stored as supplied (neither trimmed nor converted from
  blank to `null`).
- **Upsert and ownership reassignment:** always returns `201 Created` with `{ "id": "<uuid>" }`. If
  `endpoint` already exists, its row and subscription `id` are preserved, `user_id` is reassigned
  to the caller (so a shared device that changed accounts does not keep delivering to the previous
  user), and `p256dh_key`, `auth_key` and `user_agent` are replaced in place.

**DELETE `/notifications/subscriptions/{id}`** — deletes the row matching `(id, userId)` and
returns `204 No Content`. Answers `404 RESOURCE_NOT_FOUND` when the subscription does not exist or
belongs to another user.

**GET `/notifications/reminders`**, **POST `/notifications/reminders`**, **PATCH `/notifications/reminders/{id}`**, **DELETE `/notifications/reminders/{id}`** — manage the account's weekly reminder:

```json
// POST / PATCH request (ReminderRequest)
{
  "daysOfWeek": [1, 3, 5],
  "timeOfDay": "18:00",
  "timeZone": "Europe/Istanbul",
  "enabled": true
}

// 200 / 201 response (ReminderResponse)
{
  "id": "0195c1e0-8b2a-7000-8000-000000000001",
  "daysOfWeek": [1, 3, 5],
  "timeOfDay": "18:00",
  "timeZone": "Europe/Istanbul",
  "enabled": true
}
```

Validation and rules (`ReminderRequest`, `ReminderService`):
- **Required vs partial fields:** `ReminderRequest` carries no field-level `@NotNull` / `@NotEmpty`
  / `@NotBlank` so the same record serves both `POST` and partial `PATCH`. `ReminderService.create`
  requires `daysOfWeek`, `timeOfDay` and `timeZone` (`"is required"` on each missing field, `400
  VALIDATION_FAILED`) and defaults an omitted/`null` `enabled` to `true`; `ReminderService.update`
  is partial and preserves any omitted or `null` field.
- `daysOfWeek` (`@Size(min = 1, max = 7)` of `@NotNull @Min(1) @Max(7) Integer`): ISO-8601 day
  integers `1..7` (`1` = Monday .. `7` = Sunday), deduplicated and sorted ascending when stored
  (`smallint[]`, backed by `chk_reminders_days_of_week` in V31). Null or out-of-range elements
  answer `400 VALIDATION_FAILED`.
- `timeOfDay` (`@Pattern(regexp = "([01][0-9]|2[0-3]):[0-5][0-9]")`): any valid `HH:mm` local
  wall-clock time (`00:00`–`23:59`, parsed with `LocalTime.parse`, with no 15-minute grid); invalid
  strings answer `400 VALIDATION_FAILED` on field `timeOfDay`.
- `timeZone` (`@Size(min = 1, max = 64)`): must parse via `ZoneId.of` (stored as `ZoneId.getId()`);
  unknown zones answer `400 VALIDATION_FAILED` on field `timeZone`.
- **One reminder per account:** `POST /notifications/reminders` returns `201 Created` (body only,
  no `Location` header), or `409 DUPLICATE_RESOURCE` (`"You already have a reminder; edit it
  instead"`) when the caller already has a row (enforced both in `ReminderService` and by unique
  index `idx_reminders_user_id` in V31).
- **Owner scoping and concurrency:** `PATCH` and `DELETE` look up by `(id, userId)` and answer
  `404 RESOURCE_NOT_FOUND` if the row does not exist or belongs to another user. Reminders are not
  mirrored offline and carry no `version` column or `If-Match` header; `PATCH` updates the supplied
  columns among `days_of_week`, `time_of_day`, `timezone` and `is_enabled` along with `updated_at`
  (which `ReminderSchedule` uses so an occurrence at or before the edit instant does not fire right
  after editing), and `DELETE` hard-deletes the row (`204 No Content`).

**POST `/notifications/test`** — sends `PushMessage.test()` (`title: "Time to train"`,
`body: "This is how Reprise reminders look"`, `url: "/routines"`) synchronously through `PushSender`
to every `push_subscriptions` row of the caller and returns `204 No Content` (including when the
caller has no subscriptions). Delivery uses JDK `HttpClient` (`Redirect.NEVER`, 5 s connect / 10 s
request timeout) with VAPID ES256 (`Authorization: vapid t=..., k=...`) and RFC 8291
`Content-Encoding: aes128gcm`; a `2xx` sets `last_success_at = now` and `failure_count = 0`, `404`
or `410` deletes the dead subscription row, and any other status or transport error increments
`failure_count` and sets `last_failure_at = now` without throwing to the caller.

iOS limitations apply — see [Requirements §6.2](reprise-requirements.md#62-constraints).

---

## Health and Observability

| Method | Path | Description | Auth |
|---|---|---|---|
| GET | `/actuator/health` | Liveness and readiness | None (probes only) |
| GET | `/actuator/info` | Version, commit | None |
| GET | `/actuator/prometheus` | Metrics | Internal network |
| GET | `/v3/api-docs` | OpenAPI 3.1 document | None in `dev`; JWT in other profiles |
| GET | `/swagger-ui.html` | Swagger UI | None; enabled in the `dev` profile only |

---

## Rate Limits

| Endpoint group | Limit |
|---|---|
| `/auth/login`, `/auth/register`, `/auth/password/*` | 5 requests / 15 minutes per client IP |
| `/auth/login`, `/auth/register`, `/auth/password/forgot` | 20 requests / 15 minutes per **submitted** email address |
| `PUT /users/me/password` | 5 requests / 15 minutes per authenticated user |
| `POST /account/deletion` | 5 requests / 15 minutes per authenticated user |
| `POST /oauth/token` | 60 requests / minute per client IP |
| `GET /oauth/authorize` | 60 requests / minute per client IP |
| `POST /routines/{id}/shares` with `email` | 20 requests / day per sharer |
| `POST /routines/{id}/shares` with `link` | 20 requests / day per sharer, separate from email |
| `/routine-shares/token/{token}` preview and accept | 60 requests / minute per client IP, separate from login |
| `/sync/*` | 60 requests / minute per user |
| `/export/*` | 10 requests / hour per user |
| Everything else | 300 requests / minute per user |

Exceeding a limit returns `429` with a `Retry-After` header, and the same value repeated as
`retryAfterSeconds` in the problem document.

The first four rows, the two OAuth rows and the three sharing rows are implemented.
The `/sync/*`, `/export/*` and general limits remain planned.
All are fixed windows, and the auth limits are configurable — `app.auth.client-*`, `app.auth.account-*` and
`app.auth.password-change-*` ([Environment](reprise-environment-config.md#environment-variables)).

Row 1, the two OAuth rows and the sharing token row are counted per **client** IP, and behind a proxy that is the client's address
only because the `prod` profile sets `server.forward-headers-strategy: native` — without it every request carries
Caddy's address and one attacker locks out the whole user base
([Environment](reprise-environment-config.md#application-prodyml)).

Row 2 is counted per address as submitted, whichever IP it arrived from, and is what remains when an
attacker has enough IPs to make row 1 irrelevant. `/auth/password/reset` carries a token rather than
an address, so only row 1 applies to it.

The planned `/export/*` limit bounds the cost of reading and flattening the caller's session tree
per download request; see [Export and Import](#export-and-import--apiv1export-apiv1import).

Rows 3 and 4 share the same counter per authenticated user id, never per IP: the request carries a principal, so an IP
bucket would share one budget across an office NAT and give a caller with several addresses none.

The auth counters count attempts rather than failures, for the reason given under `POST /auth/login`.
`/auth/refresh` and `/auth/logout` are not limited: both present a 256-bit opaque token matched by
digest, which is not a guess a limiter can usefully make expensive.

Exceeding any of them returns the same document. Which counter fired is visible only in the
`Retry-After` value, and that value is a function of the caller's own history under a key they chose
— never of whether an account exists.

One residual is named rather than hidden: row 2's bucket is shared between everybody who submits an
address, its owner included, and every attempt spends from it. A caller who has a bucket largely to
themselves can therefore notice that fewer of their attempts were admitted than they sent, and infer
that somebody else submitted the same address recently. That is an activity signal rather than an
existence one, though for a real account the two correlate. It is strictly weaker than the timing
oracle `POST /auth/password/forgot` already accepts, and closing it would mean refunding a
successful attempt after the fact — an exception to the "attempts, not failures" rule that exists
precisely so no counter branches on an outcome.

---

## Static Media — `/media/exercises/*`

Public exercise images served directly by Caddy from the `exercise_media` named volume (mounted
read-only at `/srv/media`), populated asynchronously by the API's catalogue image mirror.

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/media/exercises/{name}/{index}.{ext}` | None (public) | Static exercise image |

This is a static asset route handled by Caddy ahead of the single-page application fallback rule,
not an API endpoint: no `/api/v1` prefix, and no authentication is needed.

- **Allowed paths:** matches `^[A-Za-z0-9_\-]+/[0-9]+\.(jpg|jpeg|png|gif)$` (e.g.
  `/media/exercises/Barbell_Squat/0.jpg`), matching `ExerciseDetailResponse.imagePaths` values.
- **Caching:** an existing file carries `Cache-Control: public, max-age=2592000` (30 days); a 404 carries none.
  Responses are not marked `immutable` because upstream pictures can occasionally be replaced under
  the same filename.
- **Missing files:** an absent image responds with `404 Not Found` directly from the web server,
  preventing fallback to `index.html`.
- **Client behaviour:** the PWA caches fetched images using a Workbox `CacheFirst` strategy in the
  `exercise-images` cache (capped at 400 entries, 30-day expiration, 200 status only). In local dev
  (`npm run dev`), Vite does not proxy `/media`, so images do not load and the exercise detail
  screen hides them.

