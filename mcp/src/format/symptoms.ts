import type { components } from '../api/types.js'
import { block, has, parts } from './text.js'

type Schemas = components['schemas']
type Entry = Schemas['SymptomEntryResponse']
type EntryPage = Schemas['CursorPageSymptomEntryResponse']
type IssuePage = Schemas['CursorPageSymptomIssueResponse']

/** How many issues `list_symptoms` reads, in one page (the API's maximum limit). */
export const ISSUE_PAGE = 200

/** One entry on one line; every optional part is left out when the API omitted it. */
export function formatSymptomEntry(e: Entry, issueTitles: ReadonlyMap<string, string>): string {
  const issue = e.issueId == null ? undefined : issueTitles.has(e.issueId) ? `[issue: ${issueTitles.get(e.issueId) ?? ''}]` : `[issue id ${e.issueId}]`
  return parts(
    [
      `${e.occurredOn ?? 'undated'} ${e.bodyRegion ?? 'unknown region'} severity ${e.severity ?? '?'}`,
      has(e.description) ? `— ${e.description}` : undefined,
      issue,
      has(e.customExerciseName) ? `[exercise: ${e.customExerciseName}]` : undefined,
      has(e.relatedExerciseId) ? `[exercise id ${e.relatedExerciseId}]` : undefined,
      has(e.relatedSessionId) ? `[session id ${e.relatedSessionId}]` : undefined,
      `(id ${e.id ?? 'unknown'})`,
    ],
    ' ',
  )
}

function continuation(
  page: EntryPage,
  from: string | undefined,
  to: string | undefined,
  filters?: { bodyRegion?: string; minSeverity?: number },
): string | undefined {
  if (page.hasMore !== true) return undefined
  if (page.nextCursor == null || page.nextCursor === '') return 'More entries exist, but the API returned no cursor to continue from.'
  const range = [from == null ? undefined : `from "${from}"`, to == null ? undefined : `to "${to}"`].filter(has)
  const filterParts = [
    filters?.bodyRegion == null ? undefined : `bodyRegion "${filters.bodyRegion}"`,
    filters?.minSeverity == null ? undefined : `minSeverity ${filters.minSeverity}`,
  ].filter(has)
  return `More entries: call list_symptoms again with ${[...range, ...filterParts, `cursor "${page.nextCursor}"`].join(' and ')}.`
}

/** Entries of one page, then the open issues among the first `ISSUE_PAGE` issues. */
export function formatSymptoms(
  entries: EntryPage,
  issues: IssuePage,
  from: string | undefined,
  to: string | undefined,
  filters?: { bodyRegion?: string; minSeverity?: number },
): string {
  const allIssues = issues.items ?? []
  const titles = new Map(allIssues.filter((i) => i.id != null).map((i) => [i.id ?? '', i.title ?? 'Untitled issue']))
  const items = entries.items ?? []
  const open = allIssues.filter((i) => i.resolvedOn == null)
  const filterText = [filters?.bodyRegion, filters?.minSeverity == null ? undefined : `severity ${String(filters.minSeverity)} or more`].filter(has).join(', ')
  const lines = [
    `Symptoms from ${from ?? 'the first entry'} to ${to ?? 'the latest entry'}${filterText ? `, ${filterText}` : ''} (${items.length} shown)`,
    ...(items.length === 0 ? ['No symptom entries in this range.'] : items.map((e) => formatSymptomEntry(e, titles))),
    continuation(entries, from, to, filters),
    open.length === 0 ? 'Open issues: none.' : 'Open issues:',
    ...open.map((i) => `- ${parts([`${i.title ?? 'Untitled issue'} (id ${i.id ?? 'unknown'})`, i.bodyRegion, `open since ${i.openedOn ?? 'an unknown date'}`], ', ')}`),
    issues.hasMore === true ? `Only the first ${ISSUE_PAGE} issues were read; an entry linked to a later one shows its issue id.` : undefined,
    filterText ? 'Open issues are not filtered.' : undefined,
  ]
  return block(lines)
}
