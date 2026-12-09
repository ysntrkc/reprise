import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import type { HistoryEntry } from '../session/history'
import { swapSuggestions } from '../session/suggest'
import type { WeightUnit } from '../units/units'
import { parseExercise, type CatalogueExercise } from './catalogue'
import { filterExercises, rankExercises, type ExerciseCriteria } from './filter'
import { deriveFacets } from './facets'
import { exerciseUsage, lastTimeFor, recentExerciseIds, setLabel, type LastTime } from './usage'

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
type Case = { name: string; expected: unknown } & Record<string, unknown>
const contract = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/exercise-ranking.json'), 'utf8')) as Record<
  string,
  Case[]
>

const exercises = (c: Case, key = 'exercises') => c[key] as CatalogueExercise[]
const entries = (c: Case) => c.entries as HistoryEntry[]
const ids = (list: CatalogueExercise[]) => list.map((exercise) => exercise.id)

const run: Record<string, (c: Case) => unknown> = {
  facets: (c) => deriveFacets(exercises(c)),
  parseExercise: (c) => parseExercise(c.row as MirroredRow),
  filterExercises: (c) => filterExercises(exercises(c), c.criteria as ExerciseCriteria),
  rankExercises: (c) => ids(rankExercises(exercises(c), c.q as string, new Map(Object.entries(c.usage as Record<string, number>)))),
  swapSuggestions: (c) => ids(swapSuggestions(c.current as CatalogueExercise | null, exercises(c, 'catalogue'))),
  recentExerciseIds: (c) => recentExerciseIds(entries(c), c.limit as number),
  exerciseUsage: (c) => {
    const usage = exerciseUsage(entries(c))
    return { ids: usage.ids, lastDone: Object.fromEntries(usage.lastDone), sessions: Object.fromEntries(usage.sessions) }
  },
  lastTimeFor: (c) => lastTimeFor(entries(c), c.exerciseId as string),
  setLabel: (c) => setLabel(c.set as LastTime['sets'][number], c.unit as WeightUnit, c.compact as boolean),
}

describe('contract/exercise-ranking.json', () => {
  it('should_haveARunner_when_aCaseGroupExists', () => {
    // Given / When / Then
    expect(Object.keys(run).sort()).toEqual(Object.keys(contract).sort())
  })

  for (const [key, cases] of Object.entries(contract)) {
    it.each(cases)(`${key}: $name`, (c) => {
      // Given / When / Then
      expect(run[key]!(c)).toEqual(c.expected)
    })
  }
})
