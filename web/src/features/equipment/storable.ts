import { SESSION_WEIGHT_LIMIT_KG } from '../session/validate'

/**
 * The nearest load `exercise_sets.weight_kg` (numeric(6,2)) stores exactly. Through integer grams,
 * as `ladder.ts` and `progression/step.ts` do, so float kg arithmetic never decides the rounding.
 * Only generated loads pass through here; a typed weight is never rounded (validate.ts refuses it).
 */
export const storableKg = (kg: number): number => Math.round(Math.round(kg * 1000) / 10) / 100


/**
 * True when the load, as it would be stored, fits `weight_kg` (numeric(6,2)). Judged on the rounded
 * value, so the first load that rounds above 9999.99 is refused. For generated writes only: a
 * physical ladder keeps every rung, and a typed weight is validated, never clamped.
 */
export const inSessionDomain = (kg: number): boolean => Math.abs(storableKg(kg)) <= SESSION_WEIGHT_LIMIT_KG
