import { formatValue } from '../stats/format'
import { LB_PER_KG, type WeightUnit } from '../units/units'
import type { RecordHit } from './records'

export function formatRecordValue(hit: RecordHit, unit: WeightUnit): string {
  if (hit.type === 'EST_1RM') return `${Math.round(hit.value * (unit === 'lb' ? LB_PER_KG : 1))} ${unit}`
  return formatValue(hit.value, hit.type === 'MAX_DURATION' ? 's' : hit.type === 'MAX_DISTANCE' ? 'km'
    : hit.type === 'MAX_REPS' ? 'reps' : 'kg', unit)
}
