/**
 * The rules of the column-map step, apart from any rendering. The server decides what a map
 * means (`CsvColumnMap`); this file only keeps the client from sending one it would refuse, or
 * one that would leave the preview empty.
 */
import type { ColumnMap, ImportColumn } from './importClient'

/** What a picker holds for a header the user has not chosen a column for yet. */
export const UNCHOSEN = ''
export const IGNORE = 'ignore'

/**
 * The columns a file header may map to: the SUMMARY profile's, which is all `CsvColumnMap` accepts.
 * Order is the order of the picker.
 */
export const COLUMN_TARGETS: readonly { value: string; label: string }[] = [
  { value: 'performed_on', label: 'Date' },
  { value: 'exercise_name', label: 'Exercise name' },
  { value: 'set_index', label: 'Set index' },
  { value: 'weight_kg', label: 'Weight (kg)' },
  { value: 'reps', label: 'Reps' },
  { value: 'set_duration_seconds', label: 'Set duration (s)' },
  { value: 'distance_km', label: 'Distance (km)' },
  { value: 'per_side', label: 'Per side' },
  { value: 'set_type', label: 'Set type' },
  { value: 'rir', label: 'RIR' },
  { value: 'rpe', label: 'RPE' },
  { value: 'place', label: 'Place' },
  { value: 'is_completed', label: 'Completed' },
  { value: 'session_note', label: 'Session note' },
]

const MEASURES = ['weight_kg', 'reps', 'set_duration_seconds', 'distance_km']

const TARGET_VALUES = new Set(COLUMN_TARGETS.map((target) => target.value))

/**
 * The server's own suggestion for each header, when the picker can show it. The detector also
 * recognises columns outside SUMMARY (`rest_seconds`, `rpm`) that `CsvColumnMap` refuses, so such a
 * suggestion starts unchosen: kept, it would read as complete and be sent, then refused.
 */
export function initialChoices(columns: readonly ImportColumn[]): string[] {
  return columns.map((column) =>
    column.mappedColumn != null && TARGET_VALUES.has(column.mappedColumn) ? column.mappedColumn : UNCHOSEN)
}

export function missingRequirements(choices: readonly string[]): string[] {
  return [
    !choices.includes('performed_on') && 'a date',
    !choices.includes('exercise_name') && 'an exercise name',
    !MEASURES.some((measure) => choices.includes(measure)) && 'one measure',
  ].filter((entry): entry is string => entry !== false)
}

/** Positions whose target another position also holds. Unchosen and ignored columns never clash. */
export function duplicateIndexes(choices: readonly string[]): number[] {
  return choices.flatMap((choice, index) =>
    choice !== UNCHOSEN && choice !== IGNORE && choices.indexOf(choice) !== choices.lastIndexOf(choice)
      ? [index]
      : [],
  )
}

/** An unchosen header is left out: the server treats a header the map does not name as ignored. */
export function toColumnMap(columns: readonly ImportColumn[], choices: readonly string[]): ColumnMap {
  const map: ColumnMap = {}
  columns.forEach((column, index) => {
    const choice = choices[index]
    if (choice !== undefined && choice !== UNCHOSEN) map[column.header] = choice
  })
  return map
}

const list = new Intl.ListFormat('en', { style: 'long', type: 'conjunction' })

export function statusLine(
  columns: readonly ImportColumn[],
  choices: readonly string[],
): { ready: boolean; text: string } {
  const duplicates = duplicateIndexes(choices)
  const missing = missingRequirements(choices)
  const parts: string[] = []
  if (duplicates.length > 0) {
    const headers = duplicates.map((index) => columns[index]?.header ?? '')
    parts.push(`Use different Reprise columns for ${list.format(headers)}.`)
  }
  if (missing.length > 0) parts.push(`Still needed: ${list.format(missing)}.`)
  return parts.length === 0
    ? { ready: true, text: 'Ready to preview.' }
    : { ready: false, text: parts.join(' ') }
}
