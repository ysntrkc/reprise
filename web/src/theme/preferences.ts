import type { WeightUnit } from '../features/units/units'
import { readLocal, writeLocal } from './storage'

export const EFFORT_STORAGE_KEY = 'reprise.effort'

/**
 * Whether the set row asks for RIR/RPE at all.
 *
 * This governs whether you are *asked*, never whether data is shown: a set that already carries an
 * effort value renders it whatever this returns (spec §1.5). Not collecting a datum and hiding one
 * already collected are different things, and only the first was asked for. `exercise_sets.rir`
 * and `.rpe` stay in the schema either way.
 *
 * The set row honouring this belongs to phase 3, with the rest of the session screen.
 */
export function readEffortEnabled(): boolean {
  return readLocal(EFFORT_STORAGE_KEY) === 'true'
}

export function setEffortEnabled(enabled: boolean): boolean {
  return writeLocal(EFFORT_STORAGE_KEY, enabled ? 'true' : 'false')
}

export type RestDefaults = { betweenSets: number | null; betweenExercises: number | null }
const restKey = (kind: keyof RestDefaults) => `reprise.rest.${kind}`

export function readRestDefaults(): RestDefaults {
  const read = (kind: keyof RestDefaults, fallback: number): number | null => {
    const raw = readLocal(restKey(kind))
    if (raw === 'off') return null
    const seconds = Number(raw)
    return seconds >= 30 && seconds <= 300 && seconds % 15 === 0 ? seconds : fallback
  }
  return { betweenSets: read('betweenSets', 120), betweenExercises: read('betweenExercises', 180) }
}

export function setRestDefault(kind: keyof RestDefaults, seconds: number | null): boolean {
  return writeLocal(restKey(kind), seconds == null ? 'off' : String(seconds))
}

export const REST_SOUND_STORAGE_KEY = 'reprise.rest.sound'

/** On unless the user turned it off: a rest that ends silently is the surprise, not the tone. */
export function readRestSound(): boolean {
  return readLocal(REST_SOUND_STORAGE_KEY) !== 'false'
}

export function writeRestSound(on: boolean): boolean {
  return writeLocal(REST_SOUND_STORAGE_KEY, on ? 'true' : 'false')
}

export const UNITS_STORAGE_KEY = 'reprise.units'
let unrememberedUnit: WeightUnit | null = null

export function readWeightUnit(): WeightUnit {
  const saved = readLocal(UNITS_STORAGE_KEY)
  return unrememberedUnit ?? (saved === 'lb' ? 'lb' : 'kg')
}

export function setWeightUnit(unit: WeightUnit): boolean {
  const stored = writeLocal(UNITS_STORAGE_KEY, unit)
  unrememberedUnit = stored ? null : unit
  window.dispatchEvent(new Event(UNITS_STORAGE_KEY))
  return stored
}

export const WELCOME_STORAGE_KEY = 'reprise.welcome.done'
let unrememberedWelcome = false

export function readWelcomeDone(): boolean {
  return unrememberedWelcome || readLocal(WELCOME_STORAGE_KEY) != null
}

export function setWelcomeDone(): void {
  unrememberedWelcome = !writeLocal(WELCOME_STORAGE_KEY, 'true')
}

export function clearAccountPreferences(): void {
  unrememberedWelcome = false
  unrememberedUnit = null
  for (const key of [WELCOME_STORAGE_KEY, UNITS_STORAGE_KEY, REST_SOUND_STORAGE_KEY]) {
    try { localStorage.removeItem(key) } catch { /* Blocked storage must not prevent signing out. */ }
  }
  window.dispatchEvent(new Event(UNITS_STORAGE_KEY))
}
