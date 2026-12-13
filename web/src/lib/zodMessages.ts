import { z } from 'zod'

type Issue = z.core.$ZodRawIssue

const NOUN: Record<string, [string, string]> = { string: ['String', 'character(s)'], array: ['Array', 'element(s)'] }

function bound(issue: Issue & { inclusive?: boolean }, limit: unknown, big: boolean): string | undefined {
  const inclusive = issue.inclusive !== false
  if (issue.origin === 'number') {
    return `Number must be ${big ? 'less' : 'greater'} than ${inclusive ? 'or equal to ' : ''}${String(limit)}`
  }
  const noun = NOUN[String(issue.origin)]
  if (noun == null) return undefined
  const word = big ? (inclusive ? 'at most' : 'under') : inclusive ? 'at least' : 'over'
  return `${noun[0]} must contain ${word} ${String(limit)} ${noun[1]}`
}

/** zod 3's name for an input's type, as its "received" wording used it. */
function received(input: unknown): string {
  if (input === null) return 'null'
  if (Array.isArray(input)) return 'array'
  if (typeof input === 'number') return Number.isNaN(input) ? 'nan' : 'number'
  if (input instanceof Date) return 'date'
  return typeof input
}

const options = (values: readonly unknown[]): string => values.map((v) => `'${String(v)}'`).join(' | ')

/**
 * Keeps zod 3's default messages under zod 4. `contract/symptom-writes.json`, which the Android
 * core also reads, pins them, and the forms show them to the user. Explicit messages win over this.
 */
export function zod3Message(issue: Issue): string | undefined {
  if (issue.input === undefined && (issue.code === 'invalid_type' || issue.code === 'invalid_value')) return 'Required'
  switch (issue.code) {
    case 'too_big':
      return bound(issue, issue.maximum, true)
    case 'too_small':
      return bound(issue, issue.minimum, false)
    case 'invalid_value':
      // zod 3 checked an enum's type first, so a non-string got the wrong-type wording
      return typeof issue.input === 'string'
        ? `Invalid enum value. Expected ${options(issue.values)}, received '${issue.input}'`
        : `Expected ${options(issue.values)}, received ${received(issue.input)}`
    case 'invalid_type':
      return issue.expected === 'int' ? 'Expected integer, received float' : `Expected ${issue.expected}, received ${received(issue.input)}`
    case 'unrecognized_keys':
      return `Unrecognized key(s) in object: ${issue.keys.map((key) => `'${key}'`).join(', ')}`
    case 'invalid_format':
      // guid is zod 3's lenient uuid check, so it keeps that name
      return issue.format === 'regex' ? 'Invalid' : `Invalid ${issue.format === 'guid' ? 'uuid' : issue.format}`
    default:
      return undefined
  }
}

z.config({ customError: zod3Message })
