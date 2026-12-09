/**
 * UUIDv7 (RFC 9562 §5.7) with the optional monotonic counter in `rand_a`.
 *
 * The counter is not decoration. Two rows created in the same millisecond — which happens
 * constantly when a routine's exercises are written in one loop — must still sort in creation
 * order, because that order is what the outbox replays and what the server's dense renumbering
 * is derived from. Pure random `rand_a` would order them by luck.
 */
const MAX_COUNTER = 0x0fff

let lastTimestamp = -1
let counter = 0

function nextCounter(timestamp: number): { timestamp: number; counter: number } {
  if (timestamp > lastTimestamp) {
    lastTimestamp = timestamp
    counter = 0
    return { timestamp, counter }
  }
  // Same millisecond, or a clock that went backwards: keep the previous timestamp so the
  // sequence never regresses, and step the counter.
  if (counter < MAX_COUNTER) {
    counter += 1
    return { timestamp: lastTimestamp, counter }
  }
  // 4096 ids inside one millisecond. Borrow from the next one rather than repeat.
  lastTimestamp += 1
  counter = 0
  return { timestamp: lastTimestamp, counter }
}

export function uuidv7(): string {
  const { timestamp, counter: seq } = nextCounter(Date.now())

  const bytes = new Uint8Array(16)
  crypto.getRandomValues(bytes)

  // 48-bit big-endian unix_ts_ms
  bytes[0] = Math.floor(timestamp / 2 ** 40) & 0xff
  bytes[1] = Math.floor(timestamp / 2 ** 32) & 0xff
  bytes[2] = Math.floor(timestamp / 2 ** 24) & 0xff
  bytes[3] = Math.floor(timestamp / 2 ** 16) & 0xff
  bytes[4] = Math.floor(timestamp / 2 ** 8) & 0xff
  bytes[5] = timestamp & 0xff

  // version 7 in the high nibble of byte 6, then 12 counter bits across bytes 6 and 7
  bytes[6] = 0x70 | ((seq >>> 8) & 0x0f)
  bytes[7] = seq & 0xff

  // RFC variant (10xx) in the high bits of byte 8; the rest stays random
  bytes[8] = 0x80 | (bytes[8]! & 0x3f)

  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

/**
 * Shape only — is this string a UUID at all? It says nothing about whether the id exists, is
 * version 7, or belongs to the caller. Two callers need exactly that much and no more:
 * `historyParams` refusing a hand-edited query string, and `RoutineEditorPage` refusing a typed
 * place id before it can reach the outbox. Declared here rather than twice, so the two cannot
 * drift into disagreeing about what a well-formed id looks like.
 */
export const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function isUuid(value: string): boolean {
  return UUID_PATTERN.test(value)
}
