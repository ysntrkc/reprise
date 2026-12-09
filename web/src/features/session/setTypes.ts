import type { SetType } from './types'

/** The server's limit on a set's note. */
export const SET_NOTE_MAX = 255

/** `glyph` replaces the set number in the ledger; a working set keeps its number. */
export const SET_TYPES: readonly { value: SetType; glyph: string | null; name: string; word: string; says: string }[] = [
  { value: 'WORKING', glyph: null, name: 'Working', word: 'working', says: 'Counts toward records, progression and muscle balance.' },
  { value: 'WARMUP', glyph: 'W', name: 'Warm-up', word: 'warm-up', says: 'Left out of records, progression and muscle balance.' },
  { value: 'DROP', glyph: 'D', name: 'Drop set', word: 'drop set', says: 'A lighter set straight after. Counts toward records and balance; progression skips it.' },
  { value: 'FAILURE', glyph: 'F', name: 'To failure', word: 'to failure', says: 'The last rep you could do. Counts like a working set.' },
]

export function setTypeOf(type: SetType) {
  return SET_TYPES.find((entry) => entry.value === type) ?? SET_TYPES[0]!
}
