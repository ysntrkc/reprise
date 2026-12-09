/** Caps requests in flight across the whole process; the host has 96 MiB for this container. */
export class ConcurrencyGate {
  private count = 0
  constructor(private readonly max: number) {}

  tryEnter(): boolean {
    if (this.count >= this.max) return false
    this.count++
    return true
  }

  leave(): void {
    if (this.count > 0) this.count--
  }

  get inFlight(): number {
    return this.count
  }
}

interface Window {
  start: number
  count: number
}

/**
 * Fixed-window counter per key. Bounded: when `maxKeys` is reached the oldest key is dropped, so a
 * flood of distinct (invalid) tokens cannot grow memory.
 */
export class RateLimiter {
  private readonly windows = new Map<string, Window>()

  constructor(
    private readonly limit: number,
    private readonly windowMs: number,
    private readonly maxKeys: number,
    private readonly now: () => number,
  ) {}

  /** `0` when allowed; otherwise whole seconds until this key's window resets. */
  hit(key: string): number {
    const now = this.now()
    let window = this.windows.get(key)
    if (window === undefined || now - window.start >= this.windowMs) {
      this.windows.delete(key)
      this.evictIfFull()
      window = { start: now, count: 0 }
      this.windows.set(key, window)
    }
    window.count++
    if (window.count <= this.limit) return 0
    return Math.max(1, Math.ceil((window.start + this.windowMs - now) / 1000))
  }

  get size(): number {
    return this.windows.size
  }

  private evictIfFull(): void {
    while (this.windows.size >= this.maxKeys) {
      const oldest = this.windows.keys().next().value
      if (oldest === undefined) return
      this.windows.delete(oldest)
    }
  }
}
