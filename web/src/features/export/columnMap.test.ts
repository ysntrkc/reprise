import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { ColumnMap, ImportColumn } from './importClient'
import {
  COLUMN_TARGETS,
  duplicateIndexes,
  initialChoices,
  missingRequirements,
  statusLine,
  toColumnMap,
} from './columnMap'

const columns = [
  { header: 'Day', samples: ['2026-12-12'], mappedColumn: 'performed_on' },
  { header: 'Lift', samples: ['Back squat'], mappedColumn: null },
  { header: 'Kilos', samples: ['80'], mappedColumn: 'weight_kg' },
]

describe('contract/import-column-map.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/import-column-map.json'), 'utf8',
  )) as {
    targets: { name: string; expected: string[] }[]
    missingRequirements: { name: string; choices: string[]; expected: string[] }[]
    duplicateIndexes: { name: string; choices: string[]; expected: number[] }[]
    initialChoices: { name: string; columns: ImportColumn[]; expected: string[] }[]
    toColumnMap: { name: string; columns: ImportColumn[]; choices: string[]; expected: ColumnMap }[]
  }

  it.each(cases.targets)('targets: $name', ({ expected }) => {
    expect(COLUMN_TARGETS.map((target) => target.value)).toEqual(expected)
  })

  it.each(cases.missingRequirements)('missingRequirements: $name', ({ choices, expected }) => {
    expect(missingRequirements(choices)).toEqual(expected)
  })

  it.each(cases.duplicateIndexes)('duplicateIndexes: $name', ({ choices, expected }) => {
    expect(duplicateIndexes(choices)).toEqual(expected)
  })

  it.each(cases.initialChoices)('initialChoices: $name', ({ columns, expected }) => {
    expect(initialChoices(columns)).toEqual(expected)
  })

  it.each(cases.toColumnMap)('toColumnMap: $name', ({ columns, choices, expected }) => {
    expect(toColumnMap(columns, choices)).toEqual(expected)
  })
})

describe('column-map status', () => {

  it('should_sayWhatIsNeeded_when_thePickersAreIncomplete', () => {
    expect(statusLine(columns, ['performed_on', '', 'weight_kg'])).toEqual({
      ready: false,
      text: 'Still needed: an exercise name.',
    })
  })

  it('should_namePickersAndWhatIsNeeded_when_aTargetIsDuplicated', () => {
    expect(statusLine(columns, ['performed_on', '', 'performed_on'])).toEqual({
      ready: false,
      text: 'Use different Reprise columns for Day and Kilos. Still needed: an exercise name and one measure.',
    })
  })

  it('should_beReady_when_dateExerciseAndAMeasureAreMappedOnce', () => {
    expect(statusLine(columns, ['performed_on', 'exercise_name', 'weight_kg'])).toEqual({
      ready: true,
      text: 'Ready to preview.',
    })
  })
})
