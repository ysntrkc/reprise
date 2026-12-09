import { storableLoadKg } from '../equipment/ladder'
import { inSessionDomain } from '../equipment/storable'
import type { Tier } from '../progression/step'

export type WarmupRung = { weightKg: number; reps: number }

export function warmupRungs(workingKg: number, opts: { barKg: number | null; tier: Tier }): WarmupRung[] {
  const { barKg, tier } = opts
  if (!Number.isFinite(workingKg) || workingKg <= (barKg ?? 0)) return []
  const rungs: WarmupRung[] = barKg != null && barKg > 0 && inSessionDomain(barKg) ? [{ weightKg: barKg, reps: 10 }] : []
  for (const [fraction, reps] of [[0.4, 5], [0.6, 3], [0.8, 2]] as const) {
    const target = workingKg * fraction
    let weightKg: number | undefined
    if (tier.rack != null) {
      for (const sub of tier.rack.subs) {
        const kg = storableLoadKg(sub, tier.rack.unit)
        if (kg <= target) weightKg = kg
        else break
      }
    } else if (tier.grid != null) {
      const { toSub, toKg, jump } = tier.grid
      weightKg = toKg(Math.floor(toSub(target) / jump) * jump)
    }
    if (weightKg != null && weightKg > (barKg ?? 0) && weightKg < workingKg && inSessionDomain(weightKg)
      && !rungs.some(rung => rung.weightKg === weightKg)) rungs.push({ weightKg, reps })
  }
  return rungs
}
