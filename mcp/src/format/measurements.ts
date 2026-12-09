import type { components } from '../api/types.js'
import { has, labelled, pageText, parts } from './text.js'

type Schemas = components['schemas']

function unit(label: string, v: number | undefined, u: string): string | undefined {
  return has(v) ? `${label} ${v}${u === '%' ? '%' : ` ${u}`}` : undefined
}

export function formatMeasurementPage(response: Schemas['CursorPageBodyMeasurementResponse']): string {
  const lines = (response.items ?? []).map((m) =>
    parts([
      `${m.measuredOn ?? 'undated'} (id ${m.id ?? 'unknown'})`,
      unit('weight', m.weightKg, 'kg'),
      unit('body fat', m.bodyFatPercent, '%'),
      unit('waist', m.waistCm, 'cm'),
      unit('chest', m.chestCm, 'cm'),
      unit('hip', m.hipCm, 'cm'),
      unit('arm', m.armCm, 'cm'),
      unit('thigh', m.thighCm, 'cm'),
      unit('neck', m.neckCm, 'cm'),
      labelled('note', m.note),
    ]),
  )
  return pageText(lines, 'No body measurements found.', response.nextCursor, response.hasMore)
}
