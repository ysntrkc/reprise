import { describe, expect, it } from 'vitest'
import type { SessionDraft } from '../session/types'
import { defaultPlaceId } from './defaultPlace'
import type { Place } from './types'

const place = (id: string, archived = false): Place => ({ id, name: id, archived, version: 1, mode: 'INFERRED', equipment: [] })

const session = (placeId: string | null, performedOn: string, startedAt: string | null = null): SessionDraft => ({
  performedOn, placeId, status: 'COMPLETED', startedAt, completedAt: null, durationSeconds: null,
  perceivedEffort: null, note: null, routineId: null, exercises: [],
})

describe('defaultPlaceId', () => {
  it('should_returnTheNewestSessionsPlace_when_itIsStillActive', () => {
    // given
    const places = [place('gym'), place('home')]
    const sessions = [session('gym', '2026-10-01'), session('home', '2026-10-05')]

    // when / then
    expect(defaultPlaceId(places, sessions)).toBe('home')
  })

  it('should_judgeNewestByStartTime_when_sessionsShareADay', () => {
    // given
    const places = [place('gym'), place('home')]
    const sessions = [
      session('gym', '2026-10-05', '2026-10-05T18:00:00Z'),
      session('home', '2026-10-05', '2026-10-05T07:00:00Z'),
    ]

    // when / then
    expect(defaultPlaceId(places, sessions)).toBe('gym')
  })

  it('should_returnTheFirstActivePlace_when_theNewestSessionsPlaceIsArchivedOrMissing', () => {
    // given
    const places = [place('attic', true), place('gym'), place('home')]

    // when / then
    expect(defaultPlaceId(places, [session('attic', '2026-10-05')])).toBe('gym')
    expect(defaultPlaceId(places, [session(null, '2026-10-05')])).toBe('gym')
    expect(defaultPlaceId(places, [session('gone', '2026-10-05')])).toBe('gym')
  })

  it('should_returnTheFirstActivePlace_when_thereAreNoSessions', () => {
    // given / when / then
    expect(defaultPlaceId([place('gym'), place('home')], [])).toBe('gym')
  })

  it('should_toleratePlaceIdsTheMirrorOmitted_when_aSessionHasNoPlace', () => {
    // given: a pulled row has no placeId key at all
    const pulled = { ...session(null, '2026-10-05') } as Record<string, unknown>
    delete pulled.placeId

    // when / then
    expect(defaultPlaceId([place('gym')], [pulled as unknown as SessionDraft])).toBe('gym')
  })

  it('should_returnNull_when_noPlaceIsActive', () => {
    // given / when / then
    expect(defaultPlaceId([], [session('gym', '2026-10-05')])).toBeNull()
    expect(defaultPlaceId([place('attic', true)], [])).toBeNull()
  })
})
