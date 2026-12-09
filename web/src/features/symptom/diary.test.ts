import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { entriesInRange, groupsOf, selectEntries, selectIssues } from './diary'
import type { SymptomEntryRow } from './model'

type CaseRow = {
  id: string; version: number; updatedAt: string; deletedAt?: string; data: Record<string, unknown>
}

// The case files leave an absent deletedAt out; the mirror stores null.
const mirrored = (rows: CaseRow[]): MirroredRow[] =>
  rows.map((row) => ({ ...row, deletedAt: row.deletedAt ?? null, clientUpdatedAt: null }))

describe('contract/symptom-diary.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/symptom-diary.json'), 'utf8',
  )) as {
    selectEntries: { name: string; rows: CaseRow[]; region?: string; issueId?: string; expected: string[] }[]
    selectIssues: { name: string; rows: CaseRow[]; expected: string[] }[]
    entriesInRange: { name: string; entries: SymptomEntryRow[]; from?: string; to?: string; expected: string[] }[]
    groupsOf: { name: string; entries: SymptomEntryRow[]; expected: { date: string; ids: string[] }[] }[]
  }

  it.each(cases.selectEntries)('selectEntries: $name', ({ rows, region, issueId, expected }) => {
    // When / Then
    expect(selectEntries(mirrored(rows), { region, issueId }).map((row) => row.id)).toStrictEqual(expected)
  })

  it.each(cases.selectIssues)('selectIssues: $name', ({ rows, expected }) => {
    // When / Then
    expect(selectIssues(mirrored(rows)).map((row) => row.id)).toStrictEqual(expected)
  })

  it.each(cases.entriesInRange)('entriesInRange: $name', ({ entries, from, to, expected }) => {
    // When / Then
    const kept = entriesInRange(entries, { from: from ?? null, to: to ?? null })
    expect(kept.map((row) => row.id)).toStrictEqual(expected)
  })

  it.each(cases.groupsOf)('groupsOf: $name', ({ entries, expected }) => {
    // When / Then
    const groups = groupsOf(entries).map(([date, group]) => ({ date, ids: group.map((row) => row.id) }))
    expect(groups).toStrictEqual(expected)
  })
})
