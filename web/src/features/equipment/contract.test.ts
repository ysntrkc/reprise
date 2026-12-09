import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { platesPerSide } from '../../lib/plates'
import { chipsFor } from './chips'
import { withAddition, withExclusion, withNativeAddition, withNativeExclusion } from './corrections'
import { newEntryFor, validateEntry } from './draft'
import { observeLadder, type ExerciseKey, type Observed } from './inference'
import { ambiguousKind, implementCountFor, kindName, pairName, rackKindsFor, selectEntry } from './kinds'
import { baseOf, formatIn, kgOfSub, kgToUnit, ladderFor, perEndInventory, perEndPlates, rackFigure, storableKgIn, toSub } from './ladder'
import { mergeRack, onGrid, parseRack, unreadKinds, type LegacyRackEntry, type RackEntry, type WeightUnit } from './model'
import { describeRack, summariseByKind } from './summary'

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
type Case = { name: string; expected: unknown } & Record<string, unknown>
const contract = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/equipment.json'), 'utf8')) as Record<
  string,
  Case[]
>

const entry = (c: Case) => c.entry as RackEntry
const entries = (c: Case) => c.entries as RackEntry[]
const unit = (c: Case, key = 'unit') => c[key] as WeightUnit
/** A plate with no `count` is unlimited: JSON has no Infinity. */
const available = (c: Case) =>
  (c.available as { sizeKg: number; count?: number }[]).map((p) => ({ sizeKg: p.sizeKg, count: p.count ?? Infinity }))

/** Session documents as mirror rows: the rules read only `data`. */
const rows = (c: Case) => (c.rows as unknown[]).map((data) => ({ data }) as MirroredRow)
const unread = (c: Case) => c.unread as string[]

const run: Record<string, (c: Case) => unknown> = {
  parseRack: (c) => parseRack(c.value),
  mergeRack: (c) => mergeRack(c.stored, c.edited as RackEntry[], c.removed as string[]),
  unreadKinds: (c) => unreadKinds(c.value),
  onGrid: (c) => onGrid(c.value as number, c.stepHundredths as number),
  selectEntry: (c) => selectEntry(entries(c), c.equipment as string | null, c.unread as string[]),
  ambiguousKind: (c) => ambiguousKind(entries(c), c.equipment as string | null, c.unread as string[]),
  kindName: (c) => kindName(c.kind as string),
  pairName: (c) => pairName(c.kind as string),
  implementCountFor: (c) => implementCountFor(c.kind as string) ?? null,
  rackKindsFor: (c) => rackKindsFor(c.equipment as string | null),
  ladder: (c) => ladderFor(entry(c), c.ceilingKg as number),
  plates: (c) => platesPerSide(c.targetKg as number, c.barKg as number, available(c)),
  kgToUnit: (c) => kgToUnit(c.kg as number, unit(c)),
  storableKgIn: (c) => storableKgIn(c.value as number, unit(c)),
  formatIn: (c) => formatIn(c.value as number, unit(c)),
  rackFigure: (c) => rackFigure(c.kg as number, c.rack as RackEntry | null, unit(c, 'accountUnit')),
  perEndPlates: (c) => perEndPlates(entry(c)),
  perEndInventory: (c) => perEndInventory(c.entry as LegacyRackEntry),
  kgOfSub: (c) => kgOfSub(c.sub as number, unit(c)),
  toSub: (c) => toSub(c.value as number, unit(c)),
  baseOf: (c) => baseOf(entry(c)),
  observeLadder: (c) => observeLadder(rows(c), c.placeId as string, c.key as ExerciseKey),
  summariseByKind: (c) => {
    const kindOf = c.kindOf as Record<string, string | null>
    return summariseByKind(rows(c), c.placeId as string, (id) => kindOf[id] ?? null, c.kinds as string[])
  },
  describeRack: (c) => describeRack(entry(c), unit(c)),
  chipsFor: (c) =>
    chipsFor({ observed: c.observed as Observed | null, rack: c.rack as RackEntry | null, currentKg: c.currentKg as number | null, excludedToday: c.excludedToday as number[] }),
  withExclusion: (c) => withExclusion(entries(c), c.kind as string, c.weightKg as number, { unit: unit(c), unread: unread(c) }),
  withAddition: (c) => withAddition(entries(c), c.kind as string, c.weightKg as number, { unit: unit(c), unread: unread(c) }),
  withNativeExclusion: (c) => withNativeExclusion(entries(c), c.kind as string, unit(c), c.value as number, unread(c)),
  withNativeAddition: (c) => withNativeAddition(entries(c), c.kind as string, unit(c), c.value as number, unread(c)),
  newEntryFor: (c) => newEntryFor(c.kind as string, unit(c)),
  validateEntry: (c) => validateEntry(entry(c)),
}

describe('contract/equipment.json', () => {
  it('should_haveARunner_when_aCaseGroupExists', () => {
    // Given / When / Then
    expect(Object.keys(run).sort()).toEqual(Object.keys(contract).sort())
  })

  for (const [key, cases] of Object.entries(contract)) {
    it.each(cases)(`${key}: $name`, (c) => {
      // Given / When
      const actual = run[key]!(c)

      // Then: a ladder too long to pin whole is pinned by its size and both ends
      if ('expectedLength' in c) {
        const ladder = actual as number[]
        expect([ladder.length, ladder.slice(0, 5), ladder.slice(-5)]).toEqual([c.expectedLength, c.expectedHead, c.expectedTail])
      } else {
        expect(actual).toEqual(c.expected)
      }
    })
  }
})
