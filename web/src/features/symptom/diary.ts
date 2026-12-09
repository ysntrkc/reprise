import type { MirroredRow } from '../../db/schema'
import type { QueryBounds } from '../stats/range'
import type { SymptomEntryRow, SymptomIssueRow } from './model'

export function toSymptomEntryRow(row: MirroredRow): SymptomEntryRow {
  return {
    ...row.data,
    id: row.id,
    occurredOn: String(row.data.occurredOn),
    bodyRegion: String(row.data.bodyRegion),
    severity: Number(row.data.severity),
    version: row.version,
    updatedAt: row.updatedAt,
  }
}

export function toSymptomIssueRow(row: MirroredRow): SymptomIssueRow {
  return {
    ...row.data,
    id: row.id,
    title: String(row.data.title),
    openedOn: String(row.data.openedOn),
    version: row.version,
    updatedAt: row.updatedAt,
  }
}

/** The diary's entries: live rows matching the filters, newest day first, then newest edit. */
export function selectEntries(
  rows: MirroredRow[],
  filter: { region?: string; issueId?: string } = {},
): SymptomEntryRow[] {
  return rows
    .filter((row) => {
      const matchesDeleted = row.deletedAt == null
      const matchesRegion = filter.region == null || row.data.bodyRegion === filter.region
      const matchesIssue = filter.issueId == null || row.data.issueId === filter.issueId
      return matchesDeleted && matchesRegion && matchesIssue
    })
    .map(toSymptomEntryRow)
    .sort((a, b) =>
      b.occurredOn.localeCompare(a.occurredOn) ||
      b.updatedAt.localeCompare(a.updatedAt))
}

/** Live issues, open before resolved, newest opened first. */
export function selectIssues(rows: MirroredRow[]): SymptomIssueRow[] {
  return rows
    .filter((row) => row.deletedAt == null)
    .map(toSymptomIssueRow)
    .sort((a, b) =>
      Number(a.resolvedOn != null) - Number(b.resolvedOn != null) ||
      b.openedOn.localeCompare(a.openedOn))
}

export function entriesInRange(entries: SymptomEntryRow[], bounds: QueryBounds): SymptomEntryRow[] {
  return entries.filter((entry) => {
    const afterStart = bounds.from == null || entry.occurredOn >= bounds.from
    const beforeEnd = bounds.to == null || entry.occurredOn <= bounds.to
    return afterStart && beforeEnd
  })
}

export function groupsOf(entries: SymptomEntryRow[]): [string, SymptomEntryRow[]][] {
  const groups = new Map<string, SymptomEntryRow[]>()
  for (const entry of entries) {
    const date = entry.occurredOn
    const existing = groups.get(date)
    if (existing != null) {
      existing.push(entry)
    } else {
      groups.set(date, [entry])
    }
  }
  return [...groups]
}
