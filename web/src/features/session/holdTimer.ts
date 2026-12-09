import { z } from 'zod'

export const HOLD_TIMER_STORAGE_KEY = 'reprise.holdTimer'
type TimerStorage = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>
const holdSchema = z.object({ setId: z.string().min(1), startedAt: z.number().finite().nonnegative() })
export type HoldTimerState = z.infer<typeof holdSchema>

export function readHoldTimer(storage: TimerStorage, validSetIds: readonly string[]): HoldTimerState | null {
  try {
    const raw = storage.getItem(HOLD_TIMER_STORAGE_KEY)
    if (raw == null) return null
    const result = holdSchema.safeParse(JSON.parse(raw))
    if (result.success && validSetIds.includes(result.data.setId)) return result.data
  } catch {
    // Unreadable or blocked storage is not a running hold.
  }
  writeHoldTimer(storage, null)
  return null
}

export function writeHoldTimer(storage: Pick<Storage, 'setItem' | 'removeItem'>, timer: HoldTimerState | null): void {
  try {
    if (timer == null) storage.removeItem(HOLD_TIMER_STORAGE_KEY)
    else storage.setItem(HOLD_TIMER_STORAGE_KEY, JSON.stringify(timer))
  } catch {
    // Counting still works in memory when site storage is blocked.
  }
}

export function elapsedSeconds(timer: HoldTimerState | null, nowMs: number): number {
  return timer == null ? 0 : Math.max(0, Math.floor((nowMs - timer.startedAt) / 1000))
}
