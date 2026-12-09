import { randomBytes as nodeRandomBytes } from 'node:crypto'

const TIMESTAMP_BYTES = 6
const RANDOM_BYTES = 10

/**
 * A UUIDv7 per RFC 9562 §5.7: a 48-bit big-endian Unix-millisecond timestamp, version nibble 7,
 * variant bits 10, and 74 random bits, in canonical lowercase 8-4-4-4-12 form. Clock and entropy
 * are injected so tests can freeze both.
 */
export function uuidv7(now: () => number = Date.now, randomBytes: (size: number) => Uint8Array = nodeRandomBytes): string {
  const bytes = new Uint8Array(TIMESTAMP_BYTES + RANDOM_BYTES)
  let ms = BigInt(Math.trunc(now()))
  for (let i = TIMESTAMP_BYTES - 1; i >= 0; i--) {
    bytes[i] = Number(ms & 0xffn)
    ms >>= 8n
  }
  bytes.set(randomBytes(RANDOM_BYTES), TIMESTAMP_BYTES)
  bytes[6] = (bytes[6]! & 0x0f) | 0x70
  bytes[8] = (bytes[8]! & 0x3f) | 0x80
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}
