import { pageCue } from './pagination.js'

/** Present, non-empty value test shared by the formatters (the API omits null fields). */
export function has<T>(v: T | null | undefined): v is T {
  return v != null
}

export function list(values: readonly string[] | undefined): string | undefined {
  return values != null && values.length > 0 ? values.join(', ') : undefined
}

/** Joins the defined parts with a separator. */
export function parts(items: readonly (string | undefined | false)[], sep = ' | '): string {
  return items.filter((x): x is string => typeof x === 'string' && x !== '').join(sep)
}

export function labelled(label: string, value: string | number | undefined): string | undefined {
  return value == null || value === '' ? undefined : `${label}: ${value}`
}

export function seconds(v: number | undefined): string | undefined {
  return v == null ? undefined : `${v} s`
}

export function count(n: number | undefined, noun: string): string | undefined {
  return n == null ? undefined : `${n} ${noun}${n === 1 ? '' : 's'}`
}

/** Header, one line per item, then the continuation cue when more pages exist. */
export function pageText(
  lines: readonly string[],
  empty: string,
  nextCursor: string | null | undefined,
  hasMore: boolean | undefined,
): string {
  if (lines.length === 0) return empty
  const cue = pageCue(nextCursor, hasMore === true)
  return cue === '' ? lines.join('\n') : `${lines.join('\n')}\n${cue}`
}

/** Joins the present lines; `undefined` and `false` (from `cond && line`) are left out. */
export function block(lines: readonly (string | false | undefined)[]): string {
  return lines.filter((l): l is string => typeof l === 'string').join('\n')
}
