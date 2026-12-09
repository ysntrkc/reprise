import type { components } from '../api/types.js'
import { SET_FIELD_NAMES, type SetEditArgs } from '../tools/setEditSchemas.js'
import { composeSetEdit, type ReplaceSessionBody } from '../tools/setEdit.js'
import { formatSet, orderedExercises, orderedSets } from './sessions.js'
import { block } from './text.js'

type Session = components['schemas']['WorkoutSessionResponse']
type SetRead = components['schemas']['ExerciseSetResponse']
type SetLike = object

const DRAFT_LINE =
  'This session is still a draft. If it is being logged on a phone, let the phone sync first: unsynced phone edits and this change will conflict, and the app will ask which copy to keep.'

/** formatSet takes optional fields; a composed body carries explicit nulls. */
function text(s: SetLike): string {
  return formatSet(Object.fromEntries(Object.entries(s).filter(([, v]) => v !== null)))
}

function changedFields(before: SetLike, after: SetLike): string[] {
  const b = before as Record<string, unknown>
  const a = after as Record<string, unknown>
  return SET_FIELD_NAMES.filter((k) => (b[k] ?? null) !== (a[k] ?? null))
}

interface Lines {
  lines: string[]
  differs: boolean
}

function exerciseLines(read: SetRead[], composed: SetLike[], n: number, args: SetEditArgs, baseline: Map<string, SetLike>): Lines {
  const removed = new Set((args.removeSets ?? []).filter((r) => r.exercise === n).map((r) => r.set))
  const named = new Set((args.changeSets ?? []).filter((c) => c.exercise === n).map((c) => c.set))
  const lines: string[] = []
  let differs = false
  let kept = 0
  read.forEach((before, i) => {
    const m = i + 1
    if (removed.has(m)) {
      lines.push(`  set ${m} (removed): ${text(before)}`)
      differs = true
      return
    }
    const after = composed[kept++]!
    if (!named.has(m)) return
    const fields = changedFields(baseline.get(before.id ?? '') ?? before, after)
    const [b, a] = [text(before), text(after)]
    differs ||= fields.length > 0
    lines.push(fields.length === 0 ? `  set ${m}: ${b} (unchanged)` : b === a ? `  set ${m}: ${b} | changes ${fields.join(', ')}` : `  set ${m}: ${b} → ${a}`)
  })
  composed.slice(kept).forEach((added, j) => {
    lines.push(`  set ${kept + j + 1} (new): ${text(added)}`)
    differs = true
  })
  return { lines, differs }
}

/** The read carried through the composer untouched: the one place API defaults live, so change detection never re-derives them. */
function baselineSets(session: Session, args: SetEditArgs): Map<string, SetLike> {
  const kept = composeSetEdit({ session, args: { ...args, changeSets: [], addSets: [], removeSets: [] }, newId: () => '', now: () => 0 })
  return new Map(kept.exercises.flatMap((e) => e.sets.map((s) => [s.id, s] as const)))
}

export function formatSetEditPreview(session: Session, body: ReplaceSessionBody, args: SetEditArgs, confirm: string | undefined): string {
  const baseline = baselineSets(session, args)
  const touched = new Set([...(args.changeSets ?? []), ...(args.addSets ?? []), ...(args.removeSets ?? [])].map((r) => r.exercise))
  const sections = orderedExercises(session).flatMap((e, i) => {
    if (!touched.has(i + 1)) return []
    const label = e.customName ?? `exercise (exerciseId ${e.exerciseId ?? 'custom'})`
    const result = exerciseLines(orderedSets(e), body.exercises[i]?.sets ?? [], i + 1, args, baseline)
    return [{ head: `#${i + 1} ${label}`, ...result }]
  })
  const differs = sections.some((s) => s.differs)
  return block([
    'Preview — nothing has been changed.',
    `Session ${session.performedOn ?? 'undated'} (id ${session.id ?? 'unknown'}), version ${session.version ?? 'unknown'}, ${session.status ?? 'unknown status'}`,
    ...sections.flatMap((s) => [s.head, ...s.lines]),
    args.removeSets?.length ? 'Removed sets are deleted with the change; nothing in Reprise restores them.' : undefined,
    differs ? undefined : 'Nothing would change.',
    session.status === 'DRAFT' ? DRAFT_LINE : undefined,
    differs ? confirm : undefined,
  ])
}
