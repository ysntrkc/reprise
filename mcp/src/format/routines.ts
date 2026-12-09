import type { components } from '../api/types.js'
import { danglingSupersets, type ReplaceEntryBody, type ReplaceRoutineBody } from '../tools/routineEdit.js'
import type { RoutineUpdateArgs } from '../tools/routineSchemas.js'
import { orderedExercises } from './sessions.js'
import { block, count, has, labelled, pageText, parts, seconds } from './text.js'

type Schemas = components['schemas']

export interface EntryFields {
  readonly kind?: string | null
  readonly bodyweight?: boolean | null
  readonly targetSets?: number | null
  readonly targetReps?: string | null
  readonly targetRestSeconds?: number | null
  readonly targetDurationSeconds?: number | null
  readonly targetWeightKg?: number | null
  readonly targetSetReps?: readonly string[] | null
  readonly targetSetWeightsKg?: readonly (number | null)[] | null
  readonly note?: string | null
}

export interface RoutineExerciseFields extends EntryFields {
  readonly id?: string | null
  readonly exerciseId?: string | null
  readonly customName?: string | null
  readonly orderIndex?: number | null
}

export interface RoutineDetailFields {
  readonly id?: string | null
  readonly name?: string | null
  readonly description?: string | null
  readonly placeId?: string | null
  readonly archived?: boolean | null
  readonly originRoutineId?: string | null
  readonly version?: number | null
  readonly updatedAt?: string | null
  readonly exercises?: readonly RoutineExerciseFields[] | null
}

export type Routine = RoutineDetailFields

export function formatRoutinePage(response: Schemas['CursorPageRoutineSummaryResponse']): string {
  const lines = (response.items ?? []).map((r) =>
    parts([
      `${r.name ?? 'Unnamed routine'} (id ${r.id ?? 'unknown'})`,
      count(r.exerciseCount, 'exercise'),
      r.archived === true ? 'archived' : undefined,
    ]),
  )
  return pageText(lines, 'No routines found.', response.nextCursor, response.hasMore)
}

export function entrySummary(e: EntryFields): string {
  const target =
    e.targetSetReps != null && e.targetSetReps.length > 0
      ? e.targetSetReps.join(' / ')
      : has(e.targetSets) || has(e.targetReps)
        ? `${e.targetSets ?? '?'} x ${e.targetReps ?? '?'}`
        : undefined
  const startWeight =
    e.targetSetWeightsKg != null && e.targetSetWeightsKg.length > 0
      ? `${e.targetSetWeightsKg.map((w) => (w == null ? '–' : `${w}`)).join(' / ')} kg`
      : e.targetWeightKg == null
        ? undefined
        : `${e.targetWeightKg} kg`
  return parts([
    e.kind ?? undefined,
    e.bodyweight ? 'bodyweight' : undefined,
    labelled('target', target),
    labelled('start', startWeight),
    labelled('hold', seconds(e.targetDurationSeconds ?? undefined)),
    labelled('rest', seconds(e.targetRestSeconds ?? undefined)),
    labelled('note', e.note ?? undefined),
  ])
}

function formatRoutineExercise(e: RoutineExerciseFields, index: number): string {
  const head = `#${index + 1} ${e.customName ?? 'exercise'} (exerciseId ${e.exerciseId ?? 'custom'})`
  return parts([head, entrySummary(e)])
}

export function formatRoutine(r: Routine, versionLabel: string = String(r.version ?? 'unknown')): string {
  return block([
    `Routine ${r.name ?? 'Unnamed routine'} (id ${r.id ?? 'unknown'}), version ${versionLabel}${r.archived === true ? ' [archived]' : ''}`,
    labelled('Description', r.description ?? undefined),
    labelled('Place', r.placeId ?? undefined),
    labelled('Derived from routine', r.originRoutineId ?? undefined),
    ...(r.exercises ?? []).map(formatRoutineExercise),
  ])
}

export function formatRoutineWrite(r: Routine): string {
  return block(['Saved. The Reprise app shows this after its next sync.', formatRoutine(r)])
}

export function formatRoutineDeletePreview(r: Routine, confirm: string | undefined): string {
  return block([
    'Preview — nothing has been changed.',
    `Would delete routine ${r.name ?? 'Unnamed routine'} (id ${r.id ?? 'unknown'}), version ${r.version ?? 'unknown'}${r.archived === true ? ' [archived]' : ''}, ${count((r.exercises ?? []).length, 'exercise') ?? '0 exercises'}.`,
    'The routine and every exercise in it are deleted. Nothing in Reprise can restore it. Sessions already logged from it are kept.',
    'To hide it from the routine list without deleting it, use update_routine with archived: true instead.',
    confirm,
  ])
}

export function formatRoutineCreatePreview(
  payload: Schemas['CreateRoutineRequest'],
  names: (string | undefined)[],
  placeLabel: string | undefined,
  followUp: string,
): string {
  return block([
    'Preview — nothing has been changed.',
    `Would create routine ${payload.name} (id ${payload.id})`,
    labelled('Description', payload.description),
    labelled('Place', placeLabel ?? payload.placeId),
    ...(payload.exercises ?? []).map((e, i) => parts([`#${i + 1} ${names[i] ?? 'exercise'} (exerciseId ${e.exerciseId ?? 'custom'})`, entrySummary(e)])),
    'Set on write: version, kind and bodyweight where omitted (from the catalogue).',
    followUp,
  ])
}

export function formatRoutineFromSessionPreview(r: Routine, followUp: string): string {
  return block([
    'Preview — nothing has been changed.',
    'The server composed this routine and stored nothing.',
    formatRoutine(r, '0 (set on write)'),
    followUp,
  ])
}

const unknownExercise = (id: string | null | undefined) => `exercise (exerciseId ${id ?? 'custom'})`

interface FieldLine {
  readonly text: string
  readonly changed: boolean
}

/** Compares the raw values (null and undefined are the same "absent"), then shows the display texts. */
function fieldLine(label: string, currentRaw: unknown, nextRaw: unknown, current: string, next: string): FieldLine {
  const same = (currentRaw ?? null) === (nextRaw ?? null)
  return { text: `${label}: ${current} → ${next}${same ? ' (unchanged)' : ''}`, changed: !same }
}

function fieldLines(r: Routine, body: ReplaceRoutineBody, placeLabel: string | undefined, args: RoutineUpdateArgs): FieldLine[] {
  const out: FieldLine[] = []
  if (args.name !== undefined) out.push(fieldLine('Name', r.name, body.name, r.name ?? '(none)', body.name))
  if (args.description !== undefined) {
    const next = body.description ?? (r.description == null ? '(none)' : '(cleared)')
    out.push(fieldLine('Description', r.description, body.description, r.description ?? '(none)', next))
  }
  if (args.place != null || args.placeId !== undefined) {
    const next = body.placeId == null ? (r.placeId == null ? '(none)' : '(cleared)') : (placeLabel ?? body.placeId)
    out.push(fieldLine('Place', r.placeId, body.placeId, r.placeId ?? '(none)', next))
  }
  if (args.archived !== undefined) {
    out.push(fieldLine('Archived', r.archived === true, body.archived, r.archived === true ? 'yes' : 'no', body.archived ? 'yes' : 'no'))
  }
  return out
}

const ENTRY_FIELDS = [
  'kind',
  'bodyweight',
  'targetSets',
  'targetReps',
  'targetRestSeconds',
  'targetDurationSeconds',
  'targetWeightKg',
  'note',
  'targetSetReps',
  'targetSetWeightsKg',
] as const

function fieldChanged(a: unknown, b: unknown): boolean {
  if (Array.isArray(a) || Array.isArray(b)) {
    if (!Array.isArray(a) || !Array.isArray(b)) return true
    if (a.length !== b.length) return true
    return a.some((val, i) => val !== b[i])
  }
  return (a ?? null) !== (b ?? null)
}

/** Raw comparison: two values can render alike ("?" and a cleared target) and still differ. */
function changedEntryFields(before: EntryFields, after: EntryFields): string[] {
  return ENTRY_FIELDS.filter((k) => fieldChanged(before[k], after[k]))
}

function entryLines(
  r: Routine,
  body: ReplaceRoutineBody,
  origins: (number | undefined)[],
  newNames: (string | undefined)[],
): FieldLine[] {
  const originals = orderedExercises(r)
  let nextNew = 0
  return body.exercises.map((e: ReplaceEntryBody, i) => {
    const from = origins[i]
    const original = from == null ? undefined : originals[from - 1]
    if (from == null || original === undefined) {
      const name = newNames[nextNew++] ?? unknownExercise(e.exerciseId)
      return { text: `#${i + 1} new ${parts([name, entrySummary(e)])}`, changed: true }
    }
    const label = original.customName ?? unknownExercise(original.exerciseId)
    const [before, after] = [entrySummary(original), entrySummary(e)]
    const changes = changedEntryFields(original, e)
    const head = `#${i + 1} (was #${from}) ${label}`
    const text =
      changes.length === 0 ? `${head} (unchanged)`
      : before === after ? `${head} | changes ${changes.join(', ')}`
      : `${head} | ${before || '(none)'} → ${after || '(none)'}`
    return { text, changed: changes.length > 0 || from !== i + 1 }
  })
}

function removedLine(r: Routine, args: RoutineUpdateArgs): string | undefined {
  if (!args.removeExercises?.length) return undefined
  const originals = orderedExercises(r)
  const list = args.removeExercises.map((n) => `#${n} ${originals[n - 1]?.customName ?? unknownExercise(originals[n - 1]?.exerciseId)}`).join(', ')
  return `Removed: ${list}. Removed entries are tombstoned; nothing in Reprise restores them.`
}

/** The update preview: field changes, the final list with each entry's origin, removals and warnings. */
export function formatRoutineUpdatePreview(
  r: Routine,
  body: ReplaceRoutineBody,
  origins: (number | undefined)[],
  newNames: (string | undefined)[],
  placeLabel: string | undefined,
  args: RoutineUpdateArgs,
  confirm: string | undefined,
): string {
  const fields = fieldLines(r, body, placeLabel, args)
  const entries = args.exercises === undefined ? [] : entryLines(r, body, origins, newNames)
  const removed = removedLine(r, args)
  const dangling = args.exercises === undefined ? [] : danglingSupersets(body.exercises)
  const changed = [...fields, ...entries].some((l) => l.changed) || removed !== undefined
  return block([
    'Preview — nothing has been changed.',
    `Routine ${r.name ?? 'Unnamed routine'} (id ${r.id ?? 'unknown'}), version ${r.version ?? 'unknown'}`,
    ...fields.map((l) => l.text),
    ...(args.exercises !== undefined ? ['Exercises after the change:', ...entries.map((l) => l.text)] : []),
    removed,
    ...dangling.map((i) => `Superset: #${i} loses its superset pairing (no neighbouring exercise shares its group).`),
    changed ? undefined : 'Nothing would change.',
    confirm,
  ])
}
