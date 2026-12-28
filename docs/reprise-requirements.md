# Reprise — Requirements

> **Reprise docs** · [README](../README.md) · **Requirements** · [Specification](reprise-specification.md) · [Folder Structure](reprise-folder-structure.md) · [Database Schema](reprise-database-schema.md) · [API Endpoints](reprise-api-endpoints.md) · [MCP Server](reprise-mcp-server.md) · [Testing](reprise-testing-strategy.md) · [CI/CD](reprise-cicd.md) · [Environment](reprise-environment-config.md) · [Toolchain](reprise-toolchain.md) · [Docs index](README.md)

## At a glance

- Gym logging, routine editing, history and the symptom diary work from local data while offline.
- Server-backed analytics, measurements, exports, shares and custom-exercise writes need a connection.
- Routine sharing transfers live structure into an independent copy; no starting weights or health history travel.
- Registration is invite-only; the bootstrap code admits the first administrator.
- Versions and tombstones protect sync; conflicts require an explicit user choice.
- Personal tokens have separate scopes; OAuth assistants cannot receive symptom scopes.

## Contents

- [1. Executive Summary](#1-executive-summary)
- [2. Project Overview](#2-project-overview)
- [3. Functional Requirements](#3-functional-requirements)
- [4. Non-Functional Requirements](#4-non-functional-requirements)
- [5. External Dependencies and Integrations](#5-external-dependencies-and-integrations)
- [6. Assumptions and Constraints](#6-assumptions-and-constraints)
- [7. Glossary](#7-glossary)

This document defines *what* Reprise does. For *how* it is built, see the
[Specification](reprise-specification.md).

---

## 1. Executive Summary

Reprise is an application for recording training sessions, building reusable routines and
tracking progression over time. Its primary environment is the gym, where connectivity is often
unreliable; both clients — a PWA and a native Android app — are therefore designed offline-first.

The system mirrors a global exercise catalogue (the public-domain free-exercise-db dataset alongside
a curated selection from wger), lets users add their own exercises, and stores each session with
exercise, set, rep, weight and cardio detail. On top of that sit progression analysis,
body-measurement tracking, a symptom diary, and a report suitable for sharing with a
physiotherapist.

The user base is small and invite-only. Design priorities are therefore data durability,
correctness of offline behaviour, and protection of personal health data — not scalability.

Three characteristics distinguish it from off-the-shelf trackers: a synchronisation layer that
genuinely works offline and surfaces conflicts to the user rather than resolving them silently;
symptom records that can be linked to specific training sessions; and an MCP server, built on the
same REST API, that lets AI assistants work with the data.

## 2. Project Overview

### 2.1 Name and Description

Reprise — an offline-first application for workout logging, routine management and progression
tracking. It comprises a Spring Boot REST API, a React PWA, a native Android app that speaks the
same REST contract and offline protocol, and an MCP server providing access over the Model Context
Protocol.

### 2.2 Business Domain

Health and fitness. The application is not a medical device. It does not diagnose, recommend
treatment, or generate exercise prescriptions. It records and visualises what the user enters. This
boundary is stated explicitly in the interface and in every generated report.

### 2.3 Target Users

| User | Need | Core scenario |
|---|---|---|
| Primary user (application owner) | Log training quickly from a phone in the gym; see progression | Finishes a set, opens the phone, enters the weight, starts the rest timer |
| Invited users (family, friends) | Keep their own log; share routines | Accepts a shared routine, applies it with their own weights |
| Physiotherapist / doctor (indirect) | Review a patient's training and symptom history | Reads the PDF report the user generated |
| AI assistant (MCP client) | Read, analyse and create records | Extracts a session from free-text notes, writes it after confirmation |

### 2.4 Current Scope

Every feature in §3.1 is implemented in the API and the PWA, and the Android app covers the same
screens. The features build on each other in this order, which is also the order to read them in:

| Area | Scope | Why it depends on what precedes it |
|---|---|---|
| **Core** | Authentication, exercise catalogue, routines, session logging, history, offline synchronisation, rest timer | The synchronisation layer is the riskiest component and everything else sits on top of it |
| **Analysis and portability** | Progression metrics, personal records, CSV/JSON import and export, PDF report | Analysis is meaningless before history accumulates |
| **Health modules** | Body measurements, symptom diary, reminder notifications, data export and account deletion | Health data requires field-level encryption and data-rights infrastructure |
| **Sharing and assistants** | Routine sharing, scoped API tokens, MCP server (read, write, routine editing) | A write-capable MCP server is only safe once business rules and version control are in place |

## 3. Functional Requirements

### 3.1 Feature List

| ID | Feature | Description |
|---|---|---|
| F-01 | User registration and login | Invite-code registration, email and password login, JWT session |
| F-02 | Exercise catalogue | Search over catalogue exercises (free-exercise-db and curated wger), equipment and muscle filters, instructions and attribution |
| F-03 | Custom exercises | Add exercises not present in the catalogue, scoped to the user |
| F-04 | Routine management | Create, edit, drag reorder and archive routines; duration and starting-weight targets |
| F-05 | Session logging | Exercise, set, reps, weight, RIR, duration, distance and notes |
| F-06 | Start session from routine | Populate the routine template with last-used values |
| F-07 | History | List by date, filter, view session detail |
| F-08 | Offline operation and sync | Local writes, outbox queue, send on reconnect, surface conflicts |
| F-09 | Rest timer | Countdown after a set; target duration comes from the routine |
| F-10 | Progression analysis | Per-exercise time series, five metrics, change percentages |
| F-11 | Personal records | Derived on read from session history (max weight, max reps, max volume, estimated 1RM, max duration, max distance); nothing is stored |
| F-12 | Export | CSV, JSON and PDF output |
| F-13 | Import | CSV or JSON upload (Reprise's own files, Strong, Hevy, the Fitness Antrenman Takibi sheet saved as CSV, or any CSV through a column map), exercise-matching preview, write only after confirmation; imported sessions are completed unless the file says draft |
| F-14 | Body measurements | Weight, body-fat percentage and circumferences, time series |
| F-15 | Symptom diary | Region, severity, description, issues, session reminder, severity chart, and CSV/JSON/PDF export |
| F-16 | Reminder notifications | Weekly day-and-time Web Push reminders (`ReminderJob`, VAPID + RFC 8291 `aes128gcm`), per-device subscription and Settings → Reminders; the Android app raises the same weekly reminder as a local notification |
| F-17 | Data export and account deletion | Direct full archive download; password-confirmed, cancellable 30-day deferred account deletion |
| F-18 | Routine sharing | Share with an existing account by email or by link; accepting creates an independent copy |
| F-19 | API token management | Create and revoke scoped personal tokens |
| F-20 | MCP server | Read, write and routine-editing tools |
| F-21 | Progression engine | Offline, history-derived weight, rep and duration prescriptions with an auditable reason (LINEAR, DOUBLE, PYRAMID for per-set rep targets, and TIME) |
| F-22 | Recovery map | Offline muscle recovery estimates from completed sessions, a Today suggestion, and a front/back map with per-muscle state, time since training, and seven-day volume |
| F-23 | Strength after time off | Offline, per-exercise estimate of how much recent strength is left after a break, shown as a range on the exercise's Stats page and never applied to a prescription |

Endpoint-level detail for every feature: [API Endpoints](reprise-api-endpoints.md).

**F-02 and F-03 — exercise library and custom exercises.** The exercise library (`/exercises`)
browses and filters a local mirror of the catalogue offline — by equipment, muscle, category, level
and ownership — and the detail view shows instructions, both muscle lists, equipment, category,
level, mechanic and force. Exercise images, named in F-02's description, are shown on the detail view
served by Caddy under `/media/exercises/*` from the `exercise_media` volume
mirrored by the API, and cached offline by the service worker. F-03's custom-exercise editor
(`/exercises/new`, `/exercises/:id/edit`) creates, edits and soft-deletes user-owned rows online only,
because `exercises` is not a pushable sync type; a routine or session can still reference an
off-catalogue exercise by free-text name offline.

**F-02 — curated wger catalogue.** Alongside the public-domain
free-exercise-db dataset, Reprise imports 70 curated exercises from wger (`wger.de`), committed in
`api/src/main/resources/catalog/wger-selection.json` to cover stretching and mobility, foam rolling,
cardio machines and functional movements (carries, get-ups, holds). Each wger exercise carries a
Creative Commons licence (`CC-BY-SA-3.0`, `CC-BY-SA-4.0` or `CC0-1.0`) recorded per row, rendered as
attribution on the exercise detail screen with upstream author credit, a link to the deed and a
change notice recording the plain-text conversion. Images from wger carry separate upstream licences
and are not imported.

**F-04 — routine editor.** The routine editor (`/routines/:id`) edits every
`RoutineExerciseFields` entry field, including kind, bodyweight, rest, notes and superset groups.
Adjacent entries link through the gap control; archive and duplicate work offline. Drag reorder
(`usePointerReorder`) has ↑/↓ buttons as the accessible fallback. Target duration
(`targetDurationSeconds`, V21) supports CARDIO/HOLD entries. Optional
starting weight (`targetWeightKg`, V28) for STRENGTH entries, entered in the account unit and
stored in kg. It survives local drafts and outbox writes and seeds sessions only without eligible
exercise history: prescription → last value → starting weight → none on the PWA; last value →
starting weight → none on the server. Own-routine duplication keeps it; session-derived and shared
routines clear it.

**F-18 — routine sharing.** Sharing needs a connection and sends the current server
routine, with a warning for unsynced edits. Email shares go to an existing account's Shared with
you section on Train, expire in 30 days, and always answer identically even for unknown addresses,
self-sends and pending duplicates. Pending email shares stay invisible to the sender. Links may
be single-use or reusable, expiring in 1, 7 or 30 days (default single-use, 7 days); the raw link is
shown once. Sending email shares and creating links each allow 20 attempts per sharer per day;
token preview/accept allow 60 requests per client address per minute, separately from login.

Preview and accept use the source's current live structure, including name, description, times,
rest, notes and supersets. Accept creates an independent routine, with no place, starting weights,
history, measurements or symptoms (BR-06); catalogue exercises are retained where live, and custom
exercises are matched to the recipient's own normalized name or copied into their account. A
retired catalogue exercise becomes a by-name entry. Reusable links can create multiple copies;
revoking a link or deleting its source never removes existing copies. There are no email/push
notifications, live updates, snapshots or MCP sharing tools; every share route denies API tokens.
A signed-out link visitor signs in and returns to the share before previewing and accepting.

**F-09 — routine rest targets.** `restDurationSeconds` returns
`set.restSeconds ?? exercise.targetRestSeconds ?? null`; null means no timer. Routine composition
copies the entry's `targetRestSeconds` to the session exercise and its sets. The routine editor
supplies the target; the session screen has no per-set rest input.

**F-05 — equipment-aware weight entry.** The session screen's weight
field (`WeightSheet` → `WeightEntry`) infers what a place's equipment can actually produce, from
that place's own history: `useRack` (`web/src/features/equipment/`) looks at sessions logged at the
same place for the same exercise and, once at least three exist (`SESSION_FLOOR` in
`inference.ts`), renders "What you've used here" chips plus a small "Inferred, not entered" card
(smallest jump, seen range, session count) beneath the plain numeric input — below that
three-session floor it renders the input alone, no chips, no card. Typing is never blocked: "a weight is never blocked for not being on file" is the
input's own on-screen copy, and nothing in `WeightEntry` validates a typed value against inventory.
A `STRENGTH` set with a positive weight and no bodyweight flag additionally offers a "Plates"
calculator (`PlateCalculator`) in `WeightSheet`. It is offered for STRENGTH, non-bodyweight
sets with a positive draft weight, unless the selected rack is a dumbbell rack or rack use is
disabled for the entry (`rackOff`).
None of this needs a description: with no rack entered, inference falls back to observed history
alone, which is the `INFERRED` mode every place starts in. A place can instead be **described** once, in the rack editor
(`/settings/places/:placeId/equipment`, screen 09), one entry per equipment kind (a barbell, a
loadable-dumbbell pair, a fixed-dumbbell rack, …) in one of three modes — Plentiful (a base and
smallest step, unbounded supply, the commercial-gym case), Count (a base plus a plate inventory,
each size with a total count owned) or Range (min, max, step, the enumerated rack) — after which
the Places screen's own settings surface shows what was described, the chips are bounded by that
rack rather than by history alone, and — for a Count-mode rack with known plate sizes — the plate
tray inside `PlateCalculator` offers only the sizes that rack actually holds. What a description
changes there is the tray's contents; dumbbell racks and disabled rack use suppress the
calculator. Typed input remains available. The "Inferred, not entered" card always derives from raw session
history, described or not; a rack description narrows what is offered, it does not replace the
evidence the card shows. The server validates
this shape (`RackEntryDto`, `places.mode`/`places.equipment`, V17) and never interprets it — no Java
code computes a ladder, a jump size or a reachable weight; that logic is entirely client-side
(`web/src/features/equipment/{ladder,inference,summary}.ts`) by design, so a client bundle ahead of
the server can describe an equipment kind the server does not yet recognise. One gap remains: inference is keyed on exercise, not equipment, so a place already proven to
own barbell plates still shows nothing for a brand-new exercise there until it, too, clears the
three-session floor.

**F-07 — session history.** The history screen (`/sessions`) filters the
mirrored session list by date range, place, routine and exercise performed — the last matching
either a catalogue exercise or a free-text `customName`. Filter state lives in the URL
(`useSearchParams`), so the browser's back button and a reload both restore it. Each row names the
exercises performed, not only the date and place.

**F-16 — reminder notifications.** Settings → Reminders (`/settings/reminders`) configures the
account's one weekly training reminder (`daysOfWeek` `1..7` for Monday..Sunday, `timeOfDay` in
local `HH:mm`, IANA `timeZone`, `enabled`; V31 enforces weekday validity via
`chk_reminders_days_of_week` and one reminder per user via `idx_reminders_user_id`) alongside a
per-device opt-in toggle ("Notify this phone") that requests permission inside the tap gesture,
fetches the public key via `GET /notifications/vapid-key`, subscribes via `pushManager.subscribe`,
registers via `POST /notifications/subscriptions`, and stores this device's subscription id under
`reprise.push.subscriptionId`. `ReminderJob` (`app.notifications.reminder-cron`, every minute in
UTC) evaluates enabled reminders for accounts without a pending deletion request in each reminder's
IANA time zone (`ReminderSchedule`, 10-minute catch-up window, ignoring occurrences at or before
`updated_at`), claims the occurrence with a conditional `UPDATE` on `last_sent_at` so concurrent
sweeps cannot double-send, and delivers a lock-screen-safe payload (`"Time to train"`, `"Open
Reprise to start your next session"`, `"/routines"`) signed with VAPID ES256 and encrypted with RFC
8291 (`aes128gcm`) using JDK `java.security` and `java.net.http.HttpClient` (`Redirect.NEVER`).
Subscription endpoints must be `https://` on `fcm.googleapis.com`, `push.services.mozilla.com`,
`push.apple.com` or `notify.windows.com` (or a subdomain) with no userinfo or non-`:443` explicit
port; `404` or `410` from the push service deletes the subscription row, while other failures
increment `failure_count`. Signing out best-effort deletes this device's subscription row and
unsubscribes the browser push registration. Leaving `VAPID_PUBLIC_KEY` and `VAPID_PRIVATE_KEY` blank
disables Web Push (`403 FEATURE_DISABLED` on `/notifications/vapid-key`, `/notifications/subscriptions`
and `/notifications/test`, no-op in `ReminderJob`); the schedule itself (`/notifications/reminders`)
stays available. The Android app reads that same schedule and raises its own local notification
with an alarm on the phone, so it does not depend on Web Push or VAPID keys. API tokens are denied
on `/notifications/**`.

### 3.2 User Stories

#### Session logging (F-05, F-06, F-08)

- As a user, I want to enter my sets even when there is no internet in the gym, so that logging
  does not depend on connectivity.
- As a user, I want to see the value I last used for an exercise while entering a new set, so that
  progression decisions rest on the record rather than my memory.
- As a user, I want to load my routine into today with one tap, so that I don't re-add exercises
  every session.
- As a user, I want to decide which copy survives when I have edited the same session on two
  devices, so that my training history is never silently corrupted.

*Acceptance criteria:* a session created in airplane mode survives closing and reopening the app
and remains queued; it is sent automatically on reconnect; on a version conflict both copies are
shown and neither is written until the user chooses.

#### Progression tracking (F-10, F-11)

- As a user, I want to see how the weight for an exercise changed over time on a chart.
- As a user, I want to see the percentage change from one session to the next, so that large jumps
  are visible.
- As a user, I want to switch between estimated 1RM, total volume, top set, duration and distance,
  because the same metric is not meaningful for every exercise.
- As a user, I want to see my all-time personal records for an exercise across the six record types
  (max weight, max reps, max volume, estimated 1RM, max duration, max distance).

*Acceptance criteria:* warm-up sets are excluded from every metric, and `DROP`/`FAILURE` sets remain
eligible. A set loaded per side counts double only inside total volume — never in top set or
estimated 1RM, where a lifter's own entered weight must read back unchanged. A non-numeric rep label
such as `8/leg` excludes that set from total volume and estimated 1RM, the two metrics that need a
rep count, and from nothing else — it still competes for top set. An estimated 1RM refuses above 12
reps and returns the measurement unchanged at exactly one rep, never a formula's distortion of it.
Distance metrics sum working sets' distance in kilometres; `MAX_DISTANCE` records the single longest
working set effort. A session exercise logged with a free-text name and no exercise id has nothing
to key analytics on and therefore never appears in a progression series or a personal record, however
much history it has.

*The PWA surface* is online, with an in-memory cache: the two analytics endpoints are not mirrored
into IndexedDB and their numbers are not recomputed on the device. A chart already loaded during a
launch survives losing the network and is shown with the time it was fetched; one never loaded says
it needs a connection. The reason is that the metrics are computed in one place, on the server, so
the report, the MCP server and this screen cannot disagree — and a chart, unlike the last-values
and equipment prescriptions, is read after training rather than during it. Sessions still queued in
the outbox are not counted yet, and the screen says how many.

#### Progression prescriptions (F-21)

- As a user starting a session from a routine, I want the opening working load, reps or duration filled from my own completed sessions while offline.
- As a user logging a session, I want to see why that number was chosen and whether later history edits changed the current recommendation.
- As a user, I can always type a different load; the prescription is a starting value, not a rack constraint.

*Acceptance criteria:* LINEAR, DOUBLE, PYRAMID and TIME rules derive from the routine target (PYRAMID from per-set rep targets); the previous session is judged against its own frozen target; three consecutive misses at the same base deload; the frozen draft target never changes when history changes; no rule, ad-hoc entry or unreadable history prevents a session from opening. The cases in [`contract/progression.json`](../contract/progression.json) pin these rules for both clients.

#### Recovery map (F-22)

- As a user opening Train, I want to see which muscles have recovered and what to train today, without a connection.
- As a user, I want a body map that shows each muscle's state, how long ago I trained it and its volume over the last seven days.

*Acceptance criteria:* the estimate is computed on the device from completed sessions in the mirror and the device clock; no endpoint or MCP tool serves it. Balance's sets count: completed working, drop and failure sets, never warm-ups or cardio. A primary muscle takes a set's full share and a secondary one half. Effort comes from RIR, or `10 − RPE` when RIR is absent: 1 at a reserve of 1 or less, 0.8 below 4, 0.5 from 4, and 0.8 when neither is logged. Each session's load on a muscle saturates as `1 − exp(−stimulus / 6)` and halves every 48 h (chest, lats, middle and lower back, quadriceps, hamstrings, glutes) or 36 h (the rest); sessions from the last seven days are summed and capped at 1. Below 0.25 is Recovered, below 0.6 Recovering, otherwise Fatigued, and each state carries a label and pattern, never colour alone. Up to three Recovered muscles are suggested: those not trained in 28 days first, then fewest hard sets in seven days, then canonical order. The Train card is hidden when no session was completed in the last 28 days. Seven-day volume follows BR-14, so an assisted set adds zero. The cases in [`contract/recovery.json`](../contract/recovery.json) pin these rules for both clients. Strength after time off is F-23.

#### Strength after time off (F-23)

- As a user coming back after a break, I want to know roughly how much of an exercise's strength I have kept, so that I can choose a sensible first weight myself.

*Acceptance criteria:* the estimate is computed on the device from completed sessions in the mirror and the device clock; no endpoint or MCP tool serves it, and prescriptions (F-21) never read it. An exercise was last trained on the latest completed session with a completed working, drop or failure set of it; cardio entries and warm-ups do not count. The recent best is the highest estimated one-rep maximum (Epley up to 12 reps, a single at its own weight, per-side loads not doubled) among those sets with a positive load, from the 28 days ending on that session; a tie keeps the later day. Nothing is shown with fewer than 21 days off or without a recent best. From 21 to 41 days off the estimate is 90–100 % of the recent best, from 42 to 83 days 85–95 %, from 84 to 181 days 80–92 %, and from 182 days a long break is shown with no number. The cases in [`contract/strength-retention.json`](../contract/strength-retention.json) pin these rules for both clients.

#### Health modules (F-14, F-15, F-17)

- As a user, I want to record pain felt during a workout and link it to that session.
- As a user, I want confidence that my symptom records cannot be read by arbitrary parties.
- As a user, I want to download a symptom report as a PDF so that my physiotherapist can review my
  pain history alongside my training context.
- As a user, I want to download all my data and close my account.

*Acceptance criteria:* symptom descriptions are written to the database encrypted; no shared object
ever contains symptom data; an account-deletion request results in permanent deletion from every
table after 30 days, proven by `AccountPurgeIT`.

#### AI access (F-19, F-20)

- As a user, I want to grant my assistant only the permissions I select.
- As a user, I want to see what the assistant will write before it writes it.
- As a user, I want to disable the assistant's write access in one move.

*Acceptance criteria:* tools corresponding to scopes absent from the token are never listed; write
tools support `dryRun`; when the server-side feature flag is off, writes are refused even with a
valid token. Details: [MCP Server](reprise-mcp-server.md).

### 3.3 Entity Definitions

| Entity | Definition | Key relationships |
|---|---|---|
| User | A person using the system | Owner of all user data |
| Exercise | Catalogue or user-owned exercise definition | Referenced by RoutineExercise and SessionExercise |
| Routine | Reusable training template | 1—N RoutineExercise; shareable |
| RoutineExercise | An exercise and its targets within a routine | N—1 Exercise (optional), N—1 Routine |
| WorkoutSession | Training performed on a given day | 1—N SessionExercise; optionally derived from a Routine |
| SessionExercise | An exercise within a session | 1—N ExerciseSet |
| ExerciseSet | A single set: reps, weight, duration, distance, RIR | N—1 SessionExercise |
| BodyMeasurement | Measurements for a given date | N—1 User |
| SymptomEntry | A pain or discomfort record | N—1 User, optional session, exercise and issue |
| SymptomIssue | An open or resolved symptom grouping | N—1 User, 1—N SymptomEntry |
| RoutineShare | Email or link share and its acceptance state | N—1 Routine; sender, optional recipient and parent link |
| ApiToken | Scoped token for programmatic access | N—1 User |

Columns, types, constraints and indexes: [Database Schema](reprise-database-schema.md).

### 3.4 Business Rules and Validation

| ID | Rule | Violation response |
|---|---|---|
| BR-01 | A session exercise must reference a catalogue exercise or carry a free-text name; both cannot be empty | 400 |
| BR-02 | A session in `COMPLETED` state must have a completion timestamp | 422 |
| BR-03 | A completed session can only be reopened within 48 hours — on `/reopen`, `PUT`, sync replace and import | 422 |
| BR-04 | A second body measurement cannot be created for the same user and date | 409 |
| BR-05 | Global catalogue exercises cannot be edited or deleted by users | 403 |
| BR-06 | A shared routine payload cannot contain weights, session history, measurements or symptoms | Guaranteed by design, verified by test |
| BR-07 | `If-Match` is mandatory on mutable resources; a version mismatch blocks the write | 409 |
| BR-08 | Deletions are soft; permanent removal happens only via scheduled cleanup jobs | — |
| BR-09 | A single sync push carries at most 500 mutations | 400 |
| BR-10 | Symptom descriptions cannot be written to the database in plaintext | Guaranteed by design |
| BR-11 | An operation whose scope is absent from the API token is refused | 403 |
| BR-12 | An account-deletion request cannot take effect without the 30-day waiting period | — |
| BR-13 | Warm-up sets are excluded from progression metrics | — |
| BR-14 | Sets loaded per side count double toward total load | — |

The session headline volume on Today, History and the finish summary uses the same BR-14
multiplier as `TotalVolumeMetric`. It sums completed non-warm-up strength sets with positive
weight and positive numeric reps, including added weight on bodyweight exercises. A completed
working set with zero or negative load (unloaded bodyweight or assistance) adds zero to both the
headline volume and the exercise volume used for progression and `MAX_VOLUME`, but still counts
as a working set. Top set weight and estimated 1RM use the stored weight without doubling. New
dumbbell sets default to per hand when no source set supplies a flag. The per-set **Weight is**
control selects **Per hand** or **Total** on dumbbell sets and sets already marked per side. See
[Specification §3.3](reprise-specification.md#33-schema-decisions).

### 3.5 State Machines

**Workout session**

```
DRAFT ──complete()──> COMPLETED
  │                       │
  │                       └──reopen()──> DRAFT   (within 48 hours only)
  └──delete()──> deleted (tombstone; no age-based purge yet)
```

Completing a session does not publish a record-calculation event. Personal records are derived
on read and analytics has no cache.

**Routine share**

```
PENDING ──accept()───> ACCEPTED   (an independent copy is created)
   │
   ├──decline()──────> DECLINED   (email recipient only)
   ├──revoke()───────> REVOKED    (sharer only)
   └──expires_at reached         (access refused; no EXPIRED enum state)
```

A reusable link stays `PENDING`; each acceptance creates an `ACCEPTED` audit row linked to it.
A single-use link becomes `ACCEPTED` itself. Exports and account archives are generated directly
for download; there is no export-request state machine.

Persistence details: [Database Schema — State Machines](reprise-database-schema.md#state-machines).

## 4. Non-Functional Requirements

### 4.1 Performance and Scalability

| Metric | Target | Note |
|---|---|---|
| Concurrent users | 10 | Invite-only usage |
| Read endpoints, p95 | < 200 ms | Server-side processing time |
| Sync push, p95 | < 500 ms | Batch of 100 mutations |
| App start from cache | < 1.5 s | On 3G, service worker active |
| Offline write latency | < 50 ms | IndexedDB write, no network wait |
| PDF report generation | < 10 s | Generated directly for download |
| Database connection pool | 5 | Single production instance; production Compose override |

Horizontal scaling is not a goal. The application is designed to run as a single instance, and that is a **correctness premise and not only a capacity choice**. No user *session*
state is held server-side — a restart is still harmless — but two in-process structures are
load-bearing and neither is shared between instances:

- `CachingCredentialsChangeTracker` holds `users.credentials_changed_at` and is invalidated in
  process when the column is written. A second instance never sees the first's eviction, so a
  password change made on one would leave the other admitting the retired access token for up to
  `MAX_STALENESS` — one minute. That turns §4.2's "not qualified by the token's remaining lifetime"
  into "qualified by a minute", which is a security property, not a performance one.
- `AuthRateLimiter` counts in process, so every budget in §4.2 multiplies by the instance count:
  5 per client IP becomes 5 × N, 20 per address becomes 20 × N.

> [!WARNING]
> Adding a replica requires a shared counter and credential-cache invalidation channel first.
> This is a correctness change, not just deployment configuration. See
> [Environment — Running exactly one instance](reprise-environment-config.md#running-exactly-one-instance).

### 4.2 Security and Authentication

- Authentication uses email and password; passwords are stored with bcrypt (cost 12). Access tokens
  live 15 minutes, refresh tokens 30 days.
- Refresh tokens rotate and are tracked by family id. Re-presenting a used token revokes the entire
  family — this is how token theft is detected.
- A password change or a recovery ends every session, access tokens included: `users` records when
  the credential was last set, every access token carries that value, and one minted before it is
  refused. "Every session ends" is not qualified by the token's remaining lifetime.
- Programmatic access uses scoped API tokens, stored only as SHA-256 digests.
- Authorisation is enforced by resource ownership: every query filters by user id, and another
  user's record returns 404 rather than 403, so existence is not leaked.
- Three fixed-window counters guard the credential endpoints, and each counts attempts rather than
  failures: 5 per 15 minutes per **client IP** on `/auth/login`, `/auth/register` and
  `/auth/password/*`; 20 per 15 minutes per **submitted email address** on `/auth/login`,
  `/auth/register` and `/auth/password/forgot`, which is what remains when an attacker has client
  addresses to spare; and 5 per 15 minutes per **authenticated caller** on
  `PUT /users/me/password` and `POST /account/deletion`, where the cost being defended is bcrypt
  rather than a guess. `/auth/refresh` and `/auth/logout` are not limited: both present a 256-bit
  opaque token matched by digest, which is not a guess a limiter makes expensive. Full table:
  [API Endpoints — Rate Limits](reprise-api-endpoints.md#rate-limits).
- All traffic is HTTPS; HSTS, `X-Content-Type-Options` and `Referrer-Policy` are added by Caddy.

Implementation detail: [Specification §6](reprise-specification.md#6-security-specification).

### 4.3 Compliance and Data Privacy

An instance that stores data for people other than the person running it is likely subject to data
protection law (KVKK and GDPR for the hosted instance). Symptom, pain and body-measurement records
are health data, a special category under GDPR. The table lists the controls Reprise implements;
whether they are sufficient for a given deployment is for whoever runs it to judge.

| Requirement | Implementation |
|---|---|
| Data minimisation | Only fields the application needs are collected; no date of birth, address or phone number |
| Purpose limitation | Health data is used only for the user's own viewing and their generated report; no analytics or marketing use |
| Encryption | Symptom free-text is encrypted with AES-256-GCM at the application layer; disk encryption applies in addition |
| Right of access | The user can download all their data as a single archive |
| Right to erasure | An account-deletion request results in permanent deletion from every table after 30 days |
| Consent | Exposing health data to an AI assistant is governed by a separate scope, disabled by default |
| Retention | Tombstones are kept until an age-based purge exists (planned at 90 days; no job yet); auth token rows are kept for a window measured from **expiry** — `refresh_tokens` 30 days past expiry, `password_reset_tokens` 7 days past expiry |

The auth token windows are stated from expiry because that is the only predicate `AuthTokenCleanupJob`
uses. **Revocation and use are not deletion triggers**, and this is deliberate rather than an
oversight: a revoked refresh token is the evidence that detects theft — a replayed generation is
recognised because its row is still there and still marked revoked — so deleting on revocation would
delete the mechanism. The practical consequence, stated plainly because it is the number a data
subject would be answered with: a refresh token revoked early in its 30-day life is not removed 30
days after that revocation but roughly 60 days after it was issued (its remaining lifetime, then the
retention window past expiry). `password_reset_tokens` rows live 30 minutes and are removed 7 days
past that, and they buy only a "this account was recovered, and when" trail. Both windows are
configurable (`app.auth.refresh-token-retention`, `app.auth.reset-token-retention`); the reasoning is
in [Database Schema — Auth token retention](reprise-database-schema.md#auth-token-retention).

### 4.4 Monitoring and Logging

| Level | Logged | Not logged |
|---|---|---|
| ERROR | Unexpected exceptions, external service failures, migration failures | Stack traces are never returned to clients |
| WARN | Version conflicts, refused authentication attempts, rate-limit hits | The refusal's cause, and anything naming who was attempted |
| INFO | Application startup, scheduled job results, account-deletion requests | Bodies containing personal data |
| DEBUG | `dev` profile only: SQL, sync decision detail | Disabled in production |

`GlobalExceptionHandler` logs authentication refusals through `AuthenticationRefusalLog` for
login, registration, refresh and reset failures. The record carries only the
request URI and client address. Cause details would reveal distinctions the identical 401 hides.

The DEBUG row's `dev`-only allowance is for **SQL**, meaning the statement and not the parameters
bound into it. Bound-parameter logging prints submitted addresses and password hashes, so it is not
covered by that allowance and is not enabled in any profile — see
[Environment](reprise-environment-config.md#application-devyml).

Production logs are JSON and every record carries a `traceId`, which is also returned to the client
in error responses so a user report can be matched to a server log. Symptom descriptions,
passwords, tokens and email addresses are never logged at any level.

Metrics are exposed in Prometheus format at `/actuator/prometheus` inside the Compose network;
Caddy does not route it. When the deployment has the Grafana Cloud secrets, the API also pushes
them every minute over OTLP to Grafana Cloud (free tier, 14-day retention); without them export
stays off. Key indicators: request latency and error rate (`http.server.requests`), sync conflicts
(`reprise.sync.conflicts`, tagged by entity type and conflict reason and never by user or record),
and connection-pool utilisation (`hikaricp.connections.*`). Exports run synchronously; there is
no queued export-job metric.

### 4.5 Caching Strategy

| Layer | Cached | Validity |
|---|---|---|
| Client (IndexedDB) | Routines, sessions, exercises, places, symptom entries and issues | Updated by sync; persistent |
| Client (service worker) | App shell, static assets, exercise images | Version-based; `sw.js` is `no-cache` |
| Server (Caffeine) | Catalogue filter values | 1 hour; the importer evicts after import |
| Client (in memory) | Server-backed analytics, measurements, account, tokens, invites, reminders, assistants and shares | The launch, or until the signed-in user changes; never written to IndexedDB |

Redis is not used: an in-process cache is sufficient for a single-instance deployment, and the cost
of operating another component exceeds its benefit.

Catalogue search results are not cached. Search includes the caller's custom exercises, so a
shared key would leak rows and a per-user cache would hide new exercises until expiry. Only
global equipment, muscle and category filter values are cached on the server.

## 5. External Dependencies and Integrations

| Dependency | Use | Failure behaviour |
|---|---|---|
| free-exercise-db (GitHub, public domain) | Exercise catalogue, weekly import | On import failure the existing catalogue continues to serve; the application is unaffected |
| wger (wger.de, CC-BY-SA / CC0) | Curated exercise catalogue, weekly import | On import failure the existing catalogue continues to serve; isolated from free-exercise-db |
| Web Push (browser push services) | Weekly training reminder notifications | `404`/`410` deletes the subscription row; other failures increment `failure_count` and log at WARN without stopping other devices |
| SMTP provider | Password reset and account-deletion notices | Asynchronous send after commit; failures are logged, with no durable retry queue |
| Let's Encrypt (via Caddy) | TLS certificates | Automatic renewal; on failure the existing certificate serves until expiry |

Gym logging and catalogue browsing have no runtime external-service dependency. The catalogue
lives in the local database and images are served by the application. Password recovery and
account notices use SMTP; certificate renewal uses ACME. An upstream catalogue outage does not
stop local browsing or logging.

## 6. Assumptions and Constraints

### 6.1 Assumptions

- The user count stays small and registration is invite-only.
- Users run modern browsers: Service Worker, IndexedDB and Web Crypto API are available.
- The primary device is a smartphone; desktop is a secondary scenario.
- Weights are stored in kilograms; imperial display is a presentation-layer concern only.

### 6.2 Constraints

- A single small VM running a single application instance. High availability is not a goal; brief downtime
  during planned maintenance is acceptable.
- On iOS, web push works only when the app has been added to the home screen, and background
  scheduling is restricted by the operating system. The reminder feature is designed with this
  limit in mind, and the rest timer does not depend on notifications.
- No separate staging environment is assumed; risky changes ship behind feature flags. See
  [Environment — Feature Flags](reprise-environment-config.md#feature-flags).
- Flyway migrations are not reversible; schema changes are made backward-compatibly in three steps
  (add column, deploy code, remove old column). See [CI/CD — Database Backup](reprise-cicd.md#database-backup).

### 6.3 Out of Scope

- Exercise prescription, programme generation or medical advice.
- Nutrition and calorie tracking.
- Wearable integration, heart-rate data.
- Social feed, likes, following; sharing is limited to routine structure.
- Payments, subscriptions, multi-tenancy.
- Encoding person-specific health restrictions — such as a free-weight upper limit — as business
  rules. Such restrictions are person-specific and change over time.

## 7. Glossary

| Term | Meaning |
|---|---|
| Offline-first | A design approach where the application writes locally first and reconciles with the server afterwards |
| Tombstone | The retained trace of a deleted record, kept so the deletion can propagate to other devices |
| Optimistic locking | Protecting a record with a version number; conflicts are detected at write time |
| RIR (Reps in Reserve) | The estimated number of additional reps a set could have sustained |
| 1RM | The maximum weight liftable for one repetition; estimated here by formula |
| Volume | The sum of load × reps over eligible sets, per-side loads doubled; a zero or negative load adds zero for that set (BR-14) |
| PWA | Progressive Web App; installable to the home screen, capable of running offline |
| MCP | Model Context Protocol; the protocol AI clients use to connect to external systems |
| Scope | A permission label determining which operations an API token may perform |
| Mutation | A single create, update or delete operation queued for synchronisation |
| DOMS | Delayed onset muscle soreness; normal post-training soreness lasting a few days |
