import { describe, expect, it } from 'vitest'
import { correctedNowIso } from './clock'

describe('correctedNowIso', () => {
  it('should_returnTheDeviceInstant_when_theClocksAgree', () => {
    // given: no offset was ever measured between this device and the server
    const offsetMs = 0
    const nowMs = Date.parse('2026-08-27T10:00:00Z')

    // when
    const result = correctedNowIso(offsetMs, nowMs)

    // then
    expect(result).toBe('2026-08-27T10:00:00.000Z')
  })

  it('should_correctForwards_when_theDeviceIsBehindTheServer', () => {
    // given: an offset of +30 minutes, as `pull` computed it
    const offsetMs = 1_800_000
    const nowMs = Date.parse('2026-08-27T10:00:00Z')

    // when
    const result = correctedNowIso(offsetMs, nowMs)

    // then
    expect(result).toBe('2026-08-27T10:30:00.000Z')
  })

  it('should_correctBackwards_when_theDeviceIsAheadOfTheServer', () => {
    // given: a phone half an hour fast would otherwise stamp a completion in the future, and a
    // clientUpdatedAt that wins every conflict it is ever compared in
    const offsetMs = -1_800_000
    const nowMs = Date.parse('2026-08-27T10:00:00Z')

    // when
    const result = correctedNowIso(offsetMs, nowMs)

    // then
    expect(result).toBe('2026-08-27T09:30:00.000Z')
  })
})
