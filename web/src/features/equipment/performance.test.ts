import os from 'node:os'
import { describe, expect, it } from 'vitest'
import { platesPerSide } from '../../lib/plates'
import { stepDown, stepUp } from '../progression/step'
import { ladderFor, perEndPlates, kgToUnit } from './ladder'
import type { NativeRackEntry } from './model'

/**
 * Local engineering gate for the per-entry recompute (sub-project 46b, Task 12). Not phone
 * certification. Budgets are declared here BEFORE any timing and are the pass/fail line:
 *   - at most 100 ms per synchronous recompute (ladderFor + platesPerSide reconstruction);
 *   - at most 32 MiB of additional working storage (heapUsed delta around the call; a coarse
 *     signal, so it is only meaningful when GC is exposed — run with `node --expose-gc`, else the
 *     delta is reported and the bound still asserted on the retained result size).
 */
// The 100 ms / 32 MiB gate is run as `PERF_STRICT=1 npx vitest run src/features/equipment/performance.test.ts`
// on the named machine (Apple M3, Node 22: 8-47 ms per case on 2026-10-10). The default suite relies on
// Vitest's 5 s timeout for gross regressions and asserts timing and memory budgets only under PERF_STRICT.
const TIME_BUDGET_MS = 100
const MEMORY_BUDGET_BYTES = 32 * 1024 * 1024
/** Retained reachable states must stay far below the memory budget at 8 bytes a state. */
const MAX_RUNGS = 1_000_000

const entry = (over: Partial<NativeRackEntry>): NativeRackEntry => ({
  kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
  step: null, min: null, max: null, plates: [], additions: [], exclusions: [], ...over,
})

// 12 pound sizes on the 0.05 lb grid; 0.55 and 0.05 make the sub-unit gcd 5 (0.05 lb).
const SIZES = [100, 55, 45, 35, 25, 10, 5, 2.5, 1.25, 0.75, 0.55, 0.05]
const countRack = entry({ plates: SIZES.map((size) => ({ size, count: 100 })) })
const rangeRack = entry({ mode: 'RANGE', unit: 'lb', min: 0, max: 100000, step: 0.1 })

type Sample = { name: string; ms: number; heapMiB: number; states: number; remainder?: number }
const samples: Sample[] = []

function measure<T>(name: string, run: () => T, states: (value: T) => number, remainder?: (value: T) => number): { value: T; ms: number; heapBytes: number } {
  globalThis.gc?.()
  const heapBefore = process.memoryUsage().heapUsed
  const start = performance.now()
  const value = run()
  const ms = performance.now() - start
  const heapBytes = process.memoryUsage().heapUsed - heapBefore
  samples.push({ name, ms: Math.round(ms * 10) / 10, heapMiB: Math.round((heapBytes / 1048576) * 10) / 10, states: states(value), remainder: remainder?.(value) })
  return { value, ms, heapBytes }
}

describe('per-entry recompute performance gate', () => {
  it('should_recomputeAMaximumCountFixtureWithinBudget_when_12SizesAt100Each', () => {
    const { value, ms, heapBytes } = measure('COUNT 12x100 lb ladder', () => ladderFor(countRack, 0), (r) => r.length)
    expect(value.length).toBeLessThan(MAX_RUNGS)
    if (process.env.PERF_STRICT) {
      expect(ms).toBeLessThan(TIME_BUDGET_MS)
      expect(heapBytes).toBeLessThan(MEMORY_BUDGET_BYTES)
    }
  })

  it('should_reconstructAGcdOneTarget_withinBudget_when_12SizesAt100Each', () => {
    const top = ladderFor(countRack, 0).at(-1)!
    const target = kgToUnit(top - 0.07, 'lb') // off-grid: a real remainder, so every layer is searched
    const { ms, heapBytes } = measure('COUNT 12x100 lb reconstruct', () =>
      platesPerSide(target, 45, perEndPlates(countRack)), (r) => r.perSide.length, (r) => r.remainderKg)
    if (process.env.PERF_STRICT) {
      expect(ms).toBeLessThan(TIME_BUDGET_MS)
      expect(heapBytes).toBeLessThan(MEMORY_BUDGET_BYTES)
    }
  })

  it('should_recomputeTheLargestRangeWithinBudget_when_stepIsTheMinimumGridAndSpanIsMaximum', () => {
    const { value, ms, heapBytes } = measure('RANGE 0..100000 lb @0.1', () => ladderFor(rangeRack, 0), (r) => r.length)
    expect(value.length).toBeLessThan(MAX_RUNGS + 1)
    if (process.env.PERF_STRICT) {
      expect(ms).toBeLessThan(TIME_BUDGET_MS)
      expect(heapBytes).toBeLessThan(MEMORY_BUDGET_BYTES)
    }
  })

  it('should_failFastOnAnUnreachableTarget_withinBudget', () => {
    // Far above anything the fixture can load (~14000 lb), so every layer is searched to the cap.
    const { ms, heapBytes, value } = measure('COUNT 12x100 lb unreachable 100000 lb', () =>
      platesPerSide(100000, 45, perEndPlates(countRack)), (r) => r.perSide.length, (r) => r.remainderKg)
    expect(value.remainderKg).toBeGreaterThan(0)
    if (process.env.PERF_STRICT) {
      expect(ms).toBeLessThan(TIME_BUDGET_MS)
      expect(heapBytes).toBeLessThan(MEMORY_BUDGET_BYTES)
    }
  })

  it('should_stepWithinBudget_when_theRackIsTheLargestRange', () => {
    const place = { id: 'p', name: 'Gym', rack: [rangeRack] }
    const base = { bodyweight: false, perSide: false, equipment: 'barbell', place, exerciseId: 'e', sessions: [], unit: 'lb' as const }
    const { ms, heapBytes } = measure('progression stepUp+stepDown on max RANGE', () =>
      [stepUp({ ...base, baseKg: 45 }), stepDown({ ...base, baseKg: 45 })], (r) => r.length)
    if (process.env.PERF_STRICT) {
      expect(ms).toBeLessThan(TIME_BUDGET_MS)
      expect(heapBytes).toBeLessThan(MEMORY_BUDGET_BYTES)
    }
    expect(stepUp({ ...base, baseKg: 45 })).toMatchObject({ kind: 'STEP', source: { tier: 'RACK' } })
  })

  it('should_recordTheEnvironmentAndMeasurements', () => {
    process.stdout.write(JSON.stringify({ node: process.version, cpu: os.cpus()[0]?.model, cores: os.cpus().length,
      memGiB: Math.round(os.totalmem() / 2 ** 30), platform: `${os.platform()} ${os.arch()}`, gc: typeof globalThis.gc === 'function', samples }, null, 1) + '\n')
    expect(samples.length).toBeGreaterThan(0)
  })
})
