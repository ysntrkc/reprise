# Shared contract cases

Rules the PWA (`web/`) and the Android app (`mobile/android/`) must apply identically live here as
JSON cases: input → expected output. Both test suites read the same files, so a case that passes in
one runtime and fails in the other is a bug in a port, found by a test and not by a user. Where the
server applies the rule too, `api` reads the same file from its test classpath as `/contract/…`
(`api/pom.xml` adds this folder as a test resource).

| File | Rule | Web | Android |
|---|---|---|---|
| `conflict-routing.json` | `routeConflict`, `ownEarlierPush` | `web/src/db/conflicts.ts` | `core/.../sync/ConflictRouting.kt` |
| `outbox-merge.json` | `mergeMutation` | `web/src/db/outbox.ts` | `core/.../sync/OutboxMerge.kt` |
| `problem-parsing.json` | `parseProblem` | `web/src/api/problem.ts` | `core/.../api/Problem.kt` |
| `personal-records.json` | log-time records; `api` too (`PersonalRecordContractTest`) | `web/src/features/session/records.ts` | `core/.../session/Records.kt` (`PersonalRecordsContractTest`) |
| `session-from-routine-per-set.json` | session composition per set; `api` too (`SessionDraftFactoryTest`) | `web/src/features/session/compose.ts` | `core/.../session/Compose.kt` (`ComposeContractTest`) |
| `session-compose.json` | composition from a routine, the preview Start makes, frozen target weight, target reps, effective and default place | `web/src/features/session/{compose,start}.ts`, `place/defaultPlace.ts` | `core/.../session/Compose.kt`, `core/.../place/Place.kt` |
| `last-values.json` | the last completed session's sets per exercise | `web/src/features/session/lastValues.ts` | `core/.../session/LastValues.kt` |
| `progression.json` | history, verdicts, rules, steps (rack, learned, default in kg and lb), prescriptions and their reason text | `web/src/features/progression/` | `core/.../progression/` |
| `session-edit.json` | the live set, the current exercise, where logging goes next (superset, round, unit, done), moving units, removing and swapping, warm-ups, the next set's carry-forward | `web/src/features/session/edit.ts`, `lib/supersets.ts` | `core/.../session/{Edit,Supersets}.kt` |
| `warmups.json` | warm-up rungs on the rack, learned and default steps | `web/src/features/session/warmups.ts` | `core/.../session/WarmupRung.kt` |
| `rest-duration.json` | rest after a set, the rest timer's pause, resume and ±30 s, hold elapsed | `web/src/features/session/{restTimer,holdTimer}.ts` | `core/.../session/Rest.kt` |
| `session-summary.json` | the 1RM estimate, records per set and their pool, a record's figure, the end-of-session summary, the best working set | `web/src/features/session/{records,recordFormat,summary}.ts` | `core/.../session/{Records,SessionSummary}.kt` |
| `session-history.json` | history filters, the parsed and ordered list, totals, weeks, durations; the stats number and value formats | `web/src/features/session/history.ts`, `stats/format.ts` | `core/.../session/SessionHistory.kt`, `core/.../stats/Format.kt` |
| `stats-board.json` | records board, offered and selected metrics, record priority, labels | `web/src/features/stats/metrics.ts` | `core/.../stats/Metrics.kt` (`StatsBoardContractTest`) |
| `stats-range.json` | range validation, parameter maps, query bounds, calendar dates and month-end clamping | `web/src/features/stats/{range,dates}.ts` | `core/.../stats/Range.kt`, `core/.../{Dates,StatsTime}.kt` (`StatsRangeContractTest`) |
| `stats-format.json` | estimates, percentages, trend and record wording, accessible chart summaries, unsynced counts and date/time display | `web/src/features/stats/{format,dates}.ts` | `core/.../stats/Format.kt`, `core/.../{Dates,StatsTime}.kt` (`StatsFormatContractTest`) |
| `chart-geometry.json` | axis ticks, padded domains, chart positioning and label anchors, point selection | `web/src/features/stats/geometry.ts` | `core/.../stats/Geometry.kt` (`ChartGeometryContractTest`) |
| `stats-view.json` | query snapshot to screen state and empty-state messages | `web/src/features/stats/status.ts` | `core/.../stats/StatsView.kt` (`StatsViewContractTest`) |
| `measurement-writes.json` | field controls, draft validation and omission, same-day merge, exact kept kilograms | `web/src/features/measurement/{fields,schema,draft}.ts`, `MeasurementForm.tsx` | `core/.../measurement/{Fields,Draft}.kt` (`MeasurementWritesContractTest`) |
| `symptom-writes.json` | symptom entry and issue validation (first message per field), the session prefill, which field each link removal clears, and the outbox order of an entry behind its issue and session | `web/src/features/symptom/{model,prefill,writes,ordering}.ts` | `core/.../symptom/{Model,Prefill,Links,Ordering}.kt` (`SymptomWritesContractTest`) |
| `balance.json` | hard sets per week, trained and untrained muscles, canonical vocabulary and labels | `web/src/features/balance/{balance,muscles}.ts` | `core/.../balance/{Balance,Muscles}.kt` (`BalanceContractTest`) |
| `recovery.json` | effort and muscle share, saturated session load, timed decay, state boundaries, weekly hard sets and volume, and suggestion priority | `web/src/features/recovery/recovery.ts` | `core/src/jvmMain/.../recovery/Recovery.kt` (`RecoveryTest`) |
| `strength-retention.json` | strength after time off (F-23): last trained, the 28-day recent best, the day bands, the long-break cut-off and which sets can vote | `web/src/features/recovery/retention.ts` | `core/src/jvmMain/.../recovery/StrengthAfterBreak.kt` (`StrengthAfterBreakTest`) |
| `exercise-ranking.json` | the mirrored exercise read, facets from all local rows, search filters, typed-search ranking, Recent and use counts, the last time an exercise was done and its set labels, swap suggestions | `web/src/features/exercise/{catalogue,facets,filter,usage}.ts`, `session/suggest.ts` | `core/.../exercise/` |
| `exercise-images.json` | allowed and refused exercise picture paths, encoded per segment | `web/src/features/exercise/images.ts` | `core/.../exercise/Images.kt` (`ImagesContractTest`) |
| `exercise-writes.json` | create bodies with blanks dropped, edit bodies with `clearFields` and empty lists | `web/src/features/exercise/writes.ts` | `core/.../exercise/ExerciseBodies.kt` (`ExerciseBodiesContractTest`) |
| `share-link.json` | share token validation and parsing a pasted token or HTTPS share URL | `web/src/features/share/shareLink.ts` | `core/.../share/ShareLink.kt` (`ShareLinkContractTest`) |
| `session-validation.json` | the write-path check (`validate`) and the mirror read (`mirror`) of a session | `web/src/features/session/{validate,mirror}.ts` | `core/.../session/{SessionValidation,SessionParse}.kt` |
| `units.json` | kg/lb display, typed-lb storage, formatting, `storableKg` | `web/src/features/units/units.ts`, `equipment/storable.ts` | `core/.../units/Units.kt` |
| `equipment.json` | rack read and merge (both wire forms), entry selection, ladders, the rack's own figure, plates per side; inference, chips, permanent corrections, the place summary, new entries and their checks | `web/src/features/equipment/{model,kinds,ladder,inference,chips,corrections,summary,draft}.ts`, `web/src/lib/plates.ts` | `core/.../equipment/` |
| `routine-from-session.json` | a routine composed from a completed session (Save as routine); `api` too (`RoutineDraftFactoryContractTest`) | `web/src/features/routine/fromSession.ts` | `core/.../routine/FromSession.kt` (`FromSessionContractTest`) |
| `routine-editor.json` | routine sanitization, ordering, removal, superset links, copy names, duplicate field picking, pulled-draft parsing, per-set rows and draft equality | `web/src/features/routine/{editor,draft,writes,perSet,setRows}.ts`, `lib/supersets.ts` | `core/.../routine/{Routine,RoutineParse,RoutineEditor,PerSet,SetRows,DraftSignature}.kt`, `session/Supersets.kt` |
| `routine-update-from-session.json` | session structure merged into a routine while preserving its plan, and the changed-since warning | `web/src/features/routine/updateFromSession.ts` | `core/.../routine/UpdateFromSession.kt` (`UpdateFromSessionContractTest`) |
| `symptom-diary.json` | the diary's entry and issue order, range filter and day groups, the chart's highest severity per day, and the region and conflict-summary wording | `web/src/features/symptom/{diary,summary,regions}.ts`, `SeverityChart.tsx` | `core/.../symptom/{Diary,Wording,Regions}.kt` (`SymptomDiaryContractTest`) |
| `symptom-reminder.json` | the FocusView note: which entry reminds for an exercise (13-day window, open issues, newest entry, others counted) and its wording | `web/src/features/symptom/reminder.ts` | `core/.../symptom/Reminder.kt` (`SymptomReminderContractTest`) |
| `reminder-schedule.json` | the Settings row's schedule text, the day picker's toggle (the last day cannot go) and the zone's city | `web/src/features/reminder/schedule.ts` | `core/.../reminder/Schedule.kt` (`ReminderScheduleContractTest`) |
| `account-tools.json` | invite status and link, the Create token form's scope rows and symptom warning, and the export path, formats and fallback filename | `web/src/features/{invite/status,apitoken/scopes,export/download}.ts` | `core/.../tools/{Invites,Scopes,Export}.kt` (`AccountToolsContractTest`) |
| `import-column-map.json` | generic CSV targets, initial suggestions, readiness requirements, duplicate targets and request mapping | `web/src/features/export/columnMap.ts` | `core/.../tools/ImportColumnMap.kt` (`ImportColumnMapContractTest`) |

Conventions:

- A case is `{ "name", …inputs, "expected" }`. Keys with no value are left out, not `null`, except
  where `null` is the meaning (`baseVersion: null` means "the row is new"; `expected: null` means
  "not recognised"). In `equipment.json` a plate with no `count` is unlimited (JSON has no
  `Infinity`), and a ladder too long to list is pinned by `expectedLength`, `expectedHead` and
  `expectedTail`.
- Rows are usually `{ id, data }`. Balance and recovery carry `deletedAt` on the row when a case
  needs to represent a tombstone. A recovery case's `now` without an offset is read in the device's
  local zone, to exercise the date-only fallback without assuming UTC.
- Android's test tasks declare this folder as an input (`core/build.gradle.kts`): the build cache
  would otherwise reuse a pass from before a case changed.
- Names sort as `localeCompare` does, by ICU's root collation: `core` takes the collator as a
  parameter, the app passes Android's ICU and the tests ICU4J.
- Change a rule in one runtime: change its cases here first, watch both suites go red, then fix both.

`routine-editor.json` records non-finite form numbers as `{ "$number": "NaN" }` (or `"Infinity"` /
`"-Infinity"`); both runners revive them before calling the rules. Its `draftSignature` cases compare
pairs of drafts for equality rather than prescribing a serialized signature. `sources` lists the web
tests whose calls produced each deduplicated case; incidental minted UUIDs are replaced consistently.
