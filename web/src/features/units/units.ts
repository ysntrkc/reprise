import { storableKg } from '../equipment/storable'

export type WeightUnit = 'kg' | 'lb'
export const LB_PER_KG = 2.20462262

export function toDisplay(kg: number, unit: WeightUnit): number {
  return unit === 'kg' ? kg : Math.round(kg * LB_PER_KG * 10) / 10
}

export function fromDisplay(value: number, unit: WeightUnit): number {
  // Round the converted value once to 10 g before storableKg's 1 g intermediate can double-round it.
  return unit === 'kg' ? value : storableKg(Math.round(value / LB_PER_KG * 100) / 100)
}

/** A complete load in hundredths of a pound as the kg the server stores: converted and rounded to a hundredth once. */
export function fromLbHundredths(hundredths: number): number {
  return storableKg(Math.round(hundredths / LB_PER_KG) / 100)
}

export function formatWeight(kg: number, unit: WeightUnit, { signed = false }: { signed?: boolean } = {}): string {
  return `${signed && kg > 0 ? '+' : ''}${toDisplay(kg, unit)} ${unit}`
}

export function formatTonnage(kg: number, unit: WeightUnit): string {
  return unit === 'kg' ? `${(kg / 1000).toFixed(1)} t` : `${(kg * LB_PER_KG / 1000).toFixed(1)}k lb`
}

/** Validation stays in kilograms; only its user-facing bounds change units. */
export function formatWeightError(message: string, unit: WeightUnit): string {
  return message.replace(/(-?\d+(?:\.\d+)?) kg\b/g, (_match, kg: string) => formatWeight(Number(kg), unit))
}
