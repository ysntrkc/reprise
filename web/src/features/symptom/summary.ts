import { formatIsoDay } from '../stats/dates'
import { regionLabel } from './regions'

function objectOf(value: unknown): Record<string, unknown> {
  return value != null && typeof value === 'object'
    ? value as Record<string, unknown>
    : {}
}

function text(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() !== '' ? value.trim() : undefined
}

export function summariseSymptom(payload: unknown): string {
  const row = objectOf(payload)
  const date = text(row.occurredOn)
  const region = text(row.bodyRegion)
  const severity = typeof row.severity === 'number' ? `${row.severity}/10` : undefined
  const firstLine = text(row.description)?.split(/\r?\n/, 1)[0]?.slice(0, 80)
  const parts = [
    date === undefined ? undefined : formatIsoDay(date),
    region === undefined ? undefined : regionLabel(region),
    severity,
    firstLine,
  ].filter((part): part is string => part !== undefined)
  return parts.join(' · ') || 'Symptom details unavailable'
}

export function summariseIssue(payload: unknown): string {
  const row = objectOf(payload)
  const title = text(row.title) ?? 'Issue details unavailable'
  const region = text(row.bodyRegion)
  const state = row.resolvedOn == null ? 'Open' : 'Resolved'
  const parts = [
    title.slice(0, 80),
    region === undefined ? undefined : regionLabel(region),
    state,
  ].filter((part): part is string => part !== undefined)
  return parts.join(' · ')
}
