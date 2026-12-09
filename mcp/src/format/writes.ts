import type { components } from '../api/types.js'
import { formatSession, formatSet } from './sessions.js'
import { block, count, labelled, parts, seconds } from './text.js'

type Schemas = components['schemas']

/** The exact `POST /workout-sessions` body a preview shows and a confirmation sends. */
export type CreateSessionPayload = Schemas['CreateSessionRequest']

/** The exact `POST /body-measurements` body a preview shows and a confirmation sends. */
export type SaveBodyMeasurementPayload = Schemas['SaveBodyMeasurementRequest']

/** Names looked up before the payload was composed; a name is absent when only an id was given. */
export interface ResolvedLabels {
  readonly place?: { readonly id: string; readonly name?: string }
  /** One entry per payload exercise, in order. */
  readonly exercises: readonly { readonly id: string; readonly name?: string }[]
}

const FOLLOW_UP = 'To save, call create_workout_session again with the same arguments plus dryRun: false'

function named(noun: string, target: { readonly id: string; readonly name?: string }): string {
  return target.name === undefined ? `${noun}: id ${target.id}` : `${target.name} (id ${target.id})`
}

function previewExercise(
  e: NonNullable<CreateSessionPayload['exercises']>[number],
  label: ResolvedLabels['exercises'][number] | undefined,
): string[] {
  const who = named('Exercise', label ?? { id: e.exerciseId ?? 'unknown' })
  const head = parts([`- ${who}`, e.kind ?? 'kind set by the server', e.bodyweight === true ? 'bodyweight' : undefined, labelled('note', e.note)])
  return [head, ...(e.sets ?? []).map((s, i) => `    set ${i + 1}: ${formatSet(s)}`)]
}

/**
 * The preview for a direct session create, composed from the exact payload that a confirmation
 * would send. `capturedCompletedAt` is set when the tool itself supplied the completion time, so
 * the follow-up can carry it and the confirmed write matches what was shown.
 */
export function formatSessionPreview(payload: CreateSessionPayload, labels: ResolvedLabels, capturedCompletedAt?: string): string {
  const place = labels.place === undefined ? 'no place' : named('Place', labels.place)
  const followUp = `${FOLLOW_UP}, id: "${payload.id ?? ''}"${capturedCompletedAt === undefined ? '' : `, completedAt: "${capturedCompletedAt}"`}`
  return block([
    'Preview — nothing has been saved.',
    `Session ${payload.performedOn} | ${payload.status ?? 'DRAFT'} | ${place}`,
    labelled('Completed at', payload.completedAt),
    labelled('Started at', payload.startedAt),
    labelled('Duration', seconds(payload.durationSeconds)),
    labelled('Effort', payload.perceivedEffort),
    labelled('Note', payload.note),
    ...(payload.exercises ?? []).flatMap((e, i) => previewExercise(e, labels.exercises[i])),
    `Session id: ${payload.id ?? ''}`,
    'Version, timestamps and ordering are set by the server on write.',
    followUp,
  ])
}

/** The result of a confirmed create, built only from what the server answered. */
export function formatSessionWrite(response: Schemas['WorkoutSessionResponse']): string {
  return block([
    'Saved.',
    formatSession(response),
    response.version == null ? undefined : `Version ${response.version}.`,
    'The Reprise app shows this after its next sync.',
  ])
}

/** The preview for a routine-derived draft: the server's own dryRun answer, shown as it came back. */
export function formatRoutineDraftPreview(response: Schemas['WorkoutSessionResponse'], followUp: string): string {
  return block(['Preview — nothing has been saved (composed by the server).', formatSession(response), followUp])
}

/**
 * The preview for completing a session, from a fresh read. A session that is already COMPLETED
 * gets no follow-up: completing it again is not possible, so there is nothing to confirm.
 */
export function formatCompletionPreview(session: Schemas['WorkoutSessionResponse'], perceivedEffort: number | undefined, followUp: string | undefined): string {
  const head = parts([
    `Session ${session.performedOn ?? 'undated'} (id ${session.id ?? 'unknown'})`,
    session.status,
    session.version == null ? 'version unknown' : `version ${session.version}`,
    count((session.exercises ?? []).length, 'exercise'),
  ])
  if (session.status === 'COMPLETED') {
    return block(['Preview — nothing has been changed.', head, 'This session is already COMPLETED, so completing it is not possible.'])
  }
  return block([
    'Preview — nothing has been changed.',
    head,
    labelled('Perceived effort', perceivedEffort),
    "Completing sets its completion time to the server's clock.",
    followUp,
  ])
}

type MeasuredValues = Omit<SaveBodyMeasurementPayload, 'id' | 'measuredOn' | 'note'>

/** One line per measured value present, with its unit; the same wording the read tool uses. */
function measuredLines(m: MeasuredValues): (string | undefined)[] {
  const line = (label: string, v: number | undefined, unit: string): string | undefined =>
    v == null ? undefined : `${label}: ${v}${unit === '%' ? '%' : ` ${unit}`}`
  return [
    line('Weight', m.weightKg, 'kg'),
    line('Body fat', m.bodyFatPercent, '%'),
    line('Waist', m.waistCm, 'cm'),
    line('Chest', m.chestCm, 'cm'),
    line('Hip', m.hipCm, 'cm'),
    line('Arm', m.armCm, 'cm'),
    line('Thigh', m.thighCm, 'cm'),
    line('Neck', m.neckCm, 'cm'),
  ]
}

/** The preview for logging a body measurement, composed from the exact payload a confirmation would send. */
export function formatMeasurementPreview(payload: SaveBodyMeasurementPayload): string {
  return block([
    'Preview — nothing has been saved.',
    `Body measurement ${payload.measuredOn}`,
    ...measuredLines(payload),
    labelled('Note', payload.note),
    `Measurement id: ${payload.id ?? ''}`,
    'Version and timestamps are set by the server on write.',
    `To save, call log_body_measurement again with the same arguments plus dryRun: false, id: "${payload.id ?? ''}"`,
  ])
}

/** The result of a confirmed measurement, built only from what the server answered. */
export function formatMeasurementWrite(response: Schemas['BodyMeasurementResponse']): string {
  return block([
    'Saved.',
    `${response.measuredOn ?? 'undated'} (id ${response.id ?? 'unknown'})`,
    ...measuredLines(response),
    labelled('Note', response.note),
    response.version == null ? undefined : `Version ${response.version}.`,
    'The Reprise app shows this after its next sync.',
  ])
}

export interface FieldChange {
  readonly label: string
  readonly current: string | undefined
  readonly next: string
}

/** "current → new" per named field; a field already at its new value is marked unchanged. */
export function formatUpdatePreview(session: Schemas['WorkoutSessionResponse'], changes: readonly FieldChange[], followUp: string | undefined): string {
  const lines = changes.map((c) => (c.current === c.next ? `${c.label}: ${c.next} (unchanged)` : `${c.label}: ${c.current ?? '(none)'} → ${c.next}`))
  return block([
    'Preview — nothing has been changed.',
    parts([`Session ${session.performedOn ?? 'undated'} (id ${session.id ?? 'unknown'})`, session.status, session.version == null ? 'version unknown' : `version ${session.version}`]),
    ...lines,
    changes.every((c) => c.current === c.next) ? 'Nothing would change.' : undefined,
    followUp,
  ])
}

/** What a delete would remove: the whole aggregate, named so the user can recognise it. */
export function formatDeletePreview(session: Schemas['WorkoutSessionResponse'], followUp: string | undefined): string {
  const exercises = session.exercises ?? []
  const sets = exercises.reduce((n, e) => n + (e.sets ?? []).length, 0)
  return block([
    'Preview — nothing has been deleted.',
    parts([
      `Session ${session.performedOn ?? 'undated'} (id ${session.id ?? 'unknown'})`,
      session.status,
      session.version == null ? 'version unknown' : `version ${session.version}`,
      count(exercises.length, 'exercise'),
      count(sets, 'set'),
      session.placeId == null ? 'no place' : `place ${session.placeId}`,
    ]),
    'Deleting it removes the session with all its exercises and sets. Nothing in Reprise can restore it.',
    followUp,
  ])
}
