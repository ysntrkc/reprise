import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { inviteLink, inviteStatus } from './status'

const now = new Date('2026-10-22T12:00:00Z')

describe('inviteStatus', () => {
  it('should_bePending_when_theInviteExpiresAfterNowAndIsUnused', () => {
    expect(inviteStatus({ expiresAt: '2026-10-22T12:00:01Z' }, now)).toBe('PENDING')
  })

  it('should_beExpired_when_theInviteExpiresExactlyNow', () => {
    expect(inviteStatus({ expiresAt: '2026-10-22T12:00:00Z' }, now)).toBe('EXPIRED')
  })

  it('should_beExpired_when_theExpiryIsPast', () => {
    expect(inviteStatus({ expiresAt: '2026-10-01T00:00:00Z' }, now)).toBe('EXPIRED')
  })

  it('should_beAccepted_when_itWasUsedEvenIfItHasSinceExpired', () => {
    expect(inviteStatus({ expiresAt: '2026-10-01T00:00:00Z', acceptedAt: '2026-09-30T00:00:00Z' }, now)).toBe('ACCEPTED')
  })

  it('should_bePending_when_theServerOmitsTheExpiry', () => {
    expect(inviteStatus({}, now)).toBe('PENDING')
  })
})

describe('inviteLink', () => {
  it('should_putTheCodeInTheFragment_when_buildingTheLink', () => {
    expect(inviteLink('https://app.reprise.fyi', 'rpi_abc')).toBe('https://app.reprise.fyi/register#code=rpi_abc')
  })
})

describe('contract/account-tools.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/account-tools.json'), 'utf8',
  )) as {
    inviteStatus: { name: string; now: string; invite: Parameters<typeof inviteStatus>[0]; expected: string }[]
    inviteLink: { name: string; origin: string; code: string; expected: string }[]
  }

  it.each(cases.inviteStatus)('inviteStatus: $name', ({ now, invite, expected }) => {
    // When / Then
    expect(inviteStatus(invite, new Date(now))).toBe(expected)
  })

  it.each(cases.inviteLink)('inviteLink: $name', ({ origin, code, expected }) => {
    // When / Then
    expect(inviteLink(origin, code)).toBe(expected)
  })
})
