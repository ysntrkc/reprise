interface Entry {
  readonly scopes: ReadonlySet<string>
  readonly expires: number
}

/**
 * Discovered scopes per token digest. It only decides which tools are listed: every tool call still
 * reaches the API, which checks the token itself, so a stale entry can never grant access.
 */
export class ScopeCache {
  private readonly entries = new Map<string, Entry>()

  constructor(
    private readonly ttlMs: number,
    private readonly maxEntries: number,
    private readonly now: () => number,
  ) {}

  get(key: string): ReadonlySet<string> | undefined {
    const entry = this.entries.get(key)
    if (entry === undefined) return undefined
    if (this.now() >= entry.expires) {
      this.entries.delete(key)
      return undefined
    }
    return entry.scopes
  }

  /** `expiresAtMs` is the token's own expiry: an entry never outlives the token it describes. */
  set(key: string, scopes: ReadonlySet<string>, expiresAtMs?: number): void {
    this.entries.delete(key)
    const now = this.now()
    const expires = Math.min(now + this.ttlMs, expiresAtMs ?? Infinity)
    if (expires <= now) return
    while (this.entries.size >= this.maxEntries) {
      const oldest = this.entries.keys().next().value
      if (oldest === undefined) break
      this.entries.delete(oldest)
    }
    this.entries.set(key, { scopes, expires })
  }

  delete(key: string): void {
    this.entries.delete(key)
  }

  get size(): number {
    return this.entries.size
  }
}
