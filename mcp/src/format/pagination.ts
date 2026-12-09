/**
 * Continuation line for a cursor page; empty when there is nothing more to fetch. A partial page
 * without a cursor still says so, so one page is never presented as the whole history.
 */
export function pageCue(nextCursor: string | null | undefined, hasMore: boolean): string {
  if (!hasMore) return ''
  if (nextCursor == null || nextCursor === '') {
    return 'More results exist, but the API returned no cursor to continue from.'
  }
  return `More results exist. Call this tool again with cursor: "${nextCursor}" to get the next page.`
}
