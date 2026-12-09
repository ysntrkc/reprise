import { randomBytes } from 'node:crypto'
import { describe, expect, it } from 'vitest'
import * as z from 'zod/v4'
import { uuidv7 } from './uuidv7.js'

const FROZEN = Date.parse('2026-09-29T12:00:00.000Z')

describe('uuidv7', () => {
  it('should_encode_timestamp_version_and_variant_when_time_is_frozen', () => {
    // Given
    const zeros = (size: number) => new Uint8Array(size)
    // When
    const id = uuidv7(() => FROZEN, zeros)
    // Then
    const hex = id.replaceAll('-', '')
    expect(hex.slice(0, 12)).toBe(FROZEN.toString(16).padStart(12, '0'))
    expect(id[14]).toBe('7')
    expect(id[19]).toMatch(/[89ab]/)
    expect(id).toBe('01a0ed09-3a00-7000-8000-000000000000')
  })

  it('should_keep_variant_and_version_when_random_bytes_are_all_ones', () => {
    // Given
    const ones = (size: number) => new Uint8Array(size).fill(0xff)
    // When
    const id = uuidv7(() => FROZEN, ones)
    // Then
    expect(id).toBe('01a0ed09-3a00-7fff-bfff-ffffffffffff')
  })

  it('should_request_ten_random_bytes_when_generating', () => {
    // Given
    const sizes: number[] = []
    // When
    uuidv7(
      () => FROZEN,
      (size) => {
        sizes.push(size)
        return new Uint8Array(size)
      },
    )
    // Then
    expect(sizes).toEqual([10])
  })

  it('should_be_canonical_lowercase_and_accepted_by_zod_when_using_defaults', () => {
    // Given / When
    const id = uuidv7()
    // Then
    expect(id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
    expect(z.uuid().safeParse(id).success).toBe(true)
  })

  it('should_produce_100_distinct_ids_when_time_is_frozen', () => {
    // Given / When
    const ids = new Set(Array.from({ length: 100 }, () => uuidv7(() => FROZEN, (size) => new Uint8Array(randomBytes(size)))))
    // Then
    expect(ids.size).toBe(100)
  })

  it('should_sort_by_time_when_generated_at_increasing_instants', () => {
    // Given / When
    const a = uuidv7(() => FROZEN)
    const b = uuidv7(() => FROZEN + 1)
    // Then
    expect(a < b).toBe(true)
  })
})
