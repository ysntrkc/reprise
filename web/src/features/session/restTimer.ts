import { z } from 'zod'
import type { RestDefaults } from '../../theme/preferences'
import type { SessionExerciseDraft, SetDraft } from './types'

export const REST_TIMER_STORAGE_KEY = 'reprise.restTimer'
export const LEGACY_REST_TIMER_STORAGE_KEY = 'reprise.restTimer.endsAt'
type TimerStorage = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>
type WritableStorage = Pick<Storage, 'setItem' | 'removeItem'>
const timerSchema = z.object({
  sessionId: z.string().nullable().default(null),
  endsAt: z.number().finite().nullable(),
  remainingMs: z.number().finite().nonnegative().nullable(),
  totalMs: z.number().finite().nonnegative(),
}).refine((timer) => (timer.endsAt == null) !== (timer.remainingMs == null))
export type RestTimerState = z.infer<typeof timerSchema>

const WARMUP_REST_SECONDS = 60

function restDurationSeconds(set: SetDraft, exercise: SessionExerciseDraft): number | null {
  return set.restSeconds ?? exercise.targetRestSeconds ?? null
}

export function restFor(kind: 'sets' | 'units', set: SetDraft, exercise: SessionExerciseDraft, defaults: RestDefaults): number | null {
  // A warm-up needs a short breather, not the working rest; Off still means no rest at all.
  if (set.setType === 'WARMUP') return defaults.betweenSets == null ? null : WARMUP_REST_SECONDS
  const betweenSets = restDurationSeconds(set, exercise) ?? defaults.betweenSets
  return kind === 'units' ? defaults.betweenExercises ?? betweenSets : betweenSets
}

export function readRestTimer(storage: TimerStorage, nowMs = Date.now()): RestTimerState | null {
  try {
    const raw = storage.getItem(REST_TIMER_STORAGE_KEY)
    if (raw != null) {
      const result = timerSchema.safeParse(JSON.parse(raw))
      storage.removeItem(LEGACY_REST_TIMER_STORAGE_KEY)
      return result.success ? result.data : null
    }
    const legacy = storage.getItem(LEGACY_REST_TIMER_STORAGE_KEY)
    if (legacy == null) return null
    const endsAt = legacy.trim() === '' ? NaN : Number(legacy)
    const timer = Number.isFinite(endsAt) ? { sessionId: null, endsAt, remainingMs: null, totalMs: Math.max(0, endsAt - nowMs) } : null
    writeRestTimer(storage, timer)
    return timer
  } catch {
    return null
  }
}

export function writeRestTimer(storage: WritableStorage, timer: RestTimerState | null): void {
  try {
    if (timer == null) storage.removeItem(REST_TIMER_STORAGE_KEY)
    else storage.setItem(REST_TIMER_STORAGE_KEY, JSON.stringify(timer))
    storage.removeItem(LEGACY_REST_TIMER_STORAGE_KEY)
  } catch {
    // Blocked site storage must not prevent an in-memory timer from working.
  }
}

export function remainingMs(timer: RestTimerState, nowMs: number): number {
  return timer.remainingMs ?? Math.max(0, (timer.endsAt ?? nowMs) - nowMs)
}

export function pause(timer: RestTimerState | null, nowMs: number): RestTimerState | null {
  return timer == null ? null : { ...timer, endsAt: null, remainingMs: remainingMs(timer, nowMs) }
}

export function resume(timer: RestTimerState | null, nowMs: number): RestTimerState | null {
  if (timer == null || timer.endsAt != null) return timer
  return { ...timer, endsAt: nowMs + (timer.remainingMs ?? 0), remainingMs: null }
}

export function adjust(timer: RestTimerState | null, seconds: number, nowMs: number): RestTimerState | null {
  if (timer == null) return null
  const left = Math.max(0, remainingMs(timer, nowMs) + seconds * 1000)
  return {
    sessionId: timer.sessionId,
    endsAt: timer.endsAt == null ? null : nowMs + left,
    remainingMs: timer.endsAt == null ? left : null,
    totalMs: Math.max(timer.totalMs, left),
  }
}
