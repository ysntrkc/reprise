/**
 * This is a server-only path: it touches neither Dexie nor the outbox. It is the fourth caller
 * allowed to bypass them, after authentication, `features/exercise/writes.ts`, and export
 * download. The call site pulls the change feed after a successful confirm so imported sessions
 * become visible through the mirror's one read path.
 */
import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import { NEEDS_CONNECTION } from './download'

export type ImportRow = Record<string, unknown>

export type ImportSuggestion = {
  exerciseId: string
  name: string
  confidence: number
}

/** One header of a generic CSV: a few sample cells and the column the server mapped it to, if any. */
export type ImportColumn = {
  header: string
  samples: string[]
  mappedColumn: string | null
}

/** Exact file header to one of the SUMMARY column names, or `ignore`. */
export type ColumnMap = Record<string, string>

export type ImportPreviewResponse = {
  profile: string
  foreign: boolean
  rowCount: number
  mappedColumns: string[]
  ignoredColumns: string[]
  rows: ImportRow[]
  unresolvedNames: { name: string; suggestions: ImportSuggestion[] }[]
  problems: { line: number; message: string }[]
  /** Absent from an older server. A notice about the whole file, not one day, has no date. */
  notices?: { performedOn?: string | null; message: string }[]
  /** A generic foreign CSV only; absent otherwise and from an older server. */
  columns?: ImportColumn[]
  /** True when no rows were returned because the date, exercise name or every measure is unmapped. */
  needsColumnMap?: boolean
}

export type ImportDecision =
  | { name: string; action: 'LINK'; exerciseId: string }
  | { name: string; action: 'CREATE' | 'SKIP' }

export type ImportResultResponse = {
  created: number
  updated: number
  skipped: number
}

export async function preview(
  api: ApiClient,
  file: File,
  columnMap?: ColumnMap,
): Promise<ImportPreviewResponse> {
  requireOnline(NEEDS_CONNECTION)
  const body = new FormData()
  body.append('file', file)
  // Strong and Hevy write wall-clock times with no zone; the server reads them in this one.
  const timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone
  if (timeZone) body.append('timeZone', timeZone)
  // Replaces the server's alias table for this file; the other profiles ignore it.
  if (columnMap !== undefined) {
    body.append('columnMap', new Blob([JSON.stringify(columnMap)], { type: 'application/json' }))
  }
  return api.request('/import/sessions', { method: 'POST', body })
}

export async function confirm(
  api: ApiClient,
  rows: ImportRow[],
  decisions: ImportDecision[],
): Promise<ImportResultResponse> {
  // Guarded separately from preview: the connection can be lost between the two calls, and this is
  // the one that writes.
  requireOnline(NEEDS_CONNECTION)
  return api.request('/import/sessions/confirm', {
    method: 'POST',
    body: JSON.stringify({ rows, decisions }),
  })
}
