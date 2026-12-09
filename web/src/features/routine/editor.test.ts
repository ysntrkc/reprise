import { describe, expect, it, vi } from 'vitest'
import cases from '../../../../contract/routine-editor.json'
import { sanitizeExercise, sanitizeRoutine, withOrderIndex, reorderExercises, removeExerciseAt } from './editor'
import { copyName, duplicateDraft, type RoutineDraft, type RoutineExerciseDraft } from './writes'
import { draftFromRowData, draftSignature } from './draft'
import { resizeSets, repsForSet, startingWeightForSet, entryFigure } from './perSet'
import { rowsOf, commitCell, entryFromRows, missingRepsSet, type SetRows } from './setRows'
import { isLinkedAt, linkAt, unlinkAt } from '../../lib/supersets'
import { uuidv7 } from '../../lib/uuidv7'

vi.mock('../../lib/uuidv7', async (original) => {
  const actual = await original<typeof import('../../lib/uuidv7')>()
  return { ...actual, uuidv7: vi.fn(actual.uuidv7) }
})

type Case = { name: string; args: unknown[]; expected: unknown; error?: string; ids?: string[]; kind?: string; column?: string }
function revive(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(revive)
  if (value !== null && typeof value === 'object') {
    const object = value as Record<string, unknown>
    if ('$number' in object) return Number(object.$number)
    return Object.fromEntries(Object.entries(object).map(([key, field]) => [key, revive(field)]))
  }
  return value
}
const json = (value: unknown): unknown => JSON.parse(JSON.stringify(value, (_key, field: unknown) =>
  typeof field === 'number' && !Number.isFinite(field) ? { $number: String(field) } : field))

describe('contract/routine-editor.json', () => {
  for (const [key, rows] of Object.entries(cases)) {
    for (const [index, row] of rows.entries()) {
      const c = revive(row) as Case
      it(`${key} ${index}: ${c.name}`, () => {
        // Given
        vi.mocked(uuidv7).mockReset()
        for (const id of c.ids ?? []) vi.mocked(uuidv7).mockReturnValueOnce(id)
        const draft = c.args[0] as RoutineDraft
        const entries = c.args[0] as RoutineExerciseDraft[]
        const gap = c.args[1] as number
        const run = () => {
          switch (key) {
            case 'sanitize': return c.kind === 'routine' ? sanitizeRoutine(draft) : sanitizeExercise(c.args[0] as RoutineExerciseDraft)
            case 'withOrderIndex': return withOrderIndex(draft)
            case 'reorder': return reorderExercises(entries, gap, c.args[2] as number)
            case 'remove': return removeExerciseAt(entries, gap)
            case 'linkAt': return linkAt(entries, gap)
            case 'unlinkAt': return unlinkAt(entries, gap)
            case 'isLinkedAt': return isLinkedAt(entries, gap)
            case 'copyName': return copyName(c.args[0] as string)
            case 'duplicate': return duplicateDraft(draft, uuidv7)
            case 'resizeSets': return resizeSets(c.args[0] as RoutineExerciseDraft, gap)
            case 'repsForSet': return repsForSet(c.args[0] as RoutineExerciseDraft, gap)
            case 'startingWeightForSet': return startingWeightForSet(c.args[0] as RoutineExerciseDraft, gap)
            case 'entryFigure': return entryFigure(c.args[0] as RoutineExerciseDraft)
            case 'rowsOf': return rowsOf(c.args[0] as RoutineExerciseDraft)
            case 'commitCell': return c.column === 'reps'
              ? commitCell(c.args[0] as string[], gap, c.args[2] as string, value => value.trim() === '')
              : commitCell(c.args[0] as (number | null)[], gap, c.args[2] as number | null, value => value === null)
            case 'entryFromRows': return entryFromRows(c.args[0] as RoutineExerciseDraft, c.args[1] as SetRows, c.args[2] as boolean)
            case 'missingRepsSet': return missingRepsSet(c.args[0] as RoutineExerciseDraft)
            case 'draftSignature': return draftSignature(draft) === draftSignature(c.args[1] as RoutineDraft)
            case 'parse': return draftFromRowData(c.args[0] as Record<string, unknown>)
            default: throw new Error(`Unknown key ${key}`)
          }
        }
        // When / Then
        if (c.error) expect(run).toThrow(c.error)
        else expect(json(run())).toEqual(json(c.expected))
      })
    }
  }
})
