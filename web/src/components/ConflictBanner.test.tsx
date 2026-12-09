import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { db } from '../db/schema'
import { resolveConflict } from '../features/sync/resolve'
import ConflictBanner from './ConflictBanner'

vi.mock('../features/sync/resolve', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../features/sync/resolve')>()
  return { ...actual, resolveConflict: vi.fn(actual.resolveConflict) }
})

beforeEach(async () => {
  await db.open()
  await Promise.all([db.conflicts.clear(), db.outbox.clear(), db.routines.clear(), db.deadLetters.clear()])
  await db.conflicts.put({
    entityType: 'ROUTINE',
    entityId: 'r1',
    reason: 'VERSION_MISMATCH',
    operation: 'UPSERT',
    serverVersion: 5,
    serverPayload: { name: 'their name' },
    localPayload: { name: 'my name' },
    raisedAt: '2026-08-26T10:00:00Z',
  })
})

describe('ConflictBanner', () => {
  it('should_showBothCopies_when_aConflictIsWaiting', async () => {
    // given / when
    render(<ConflictBanner />)

    // then: neither copy wins until the user chooses (Key Decision 2)
    expect(await screen.findByText(/my name/)).toBeInTheDocument()
    expect(await screen.findByText(/their name/)).toBeInTheDocument()
  })

  it('should_offerAChoiceForEachSide_when_aConflictIsWaiting', async () => {
    // given / when
    render(<ConflictBanner />)

    // then
    expect(await screen.findByRole('button', { name: /keep mine/i })).toBeInTheDocument()
    expect(await screen.findByRole('button', { name: /keep theirs/i })).toBeInTheDocument()
  })

  it('should_clearTheConflict_when_theUserChooses', async () => {
    // given
    render(<ConflictBanner />)
    const keepTheirs = await screen.findByRole('button', { name: /keep theirs/i })

    // when
    await userEvent.click(keepTheirs)

    // then
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_keepTheConflictAndSaySo_when_theResolutionFails', async () => {
    // given: the user has a choice to make and the write is going to fail underneath it
    vi.mocked(resolveConflict).mockRejectedValueOnce(new Error('indexeddb unavailable'))
    render(<ConflictBanner />)
    const keepMine = await screen.findByRole('button', { name: /keep mine/i })

    // when
    await userEvent.click(keepMine)

    // then: the user is told, and the choice is still there to make again. Silence here is
    // indistinguishable from success, for a decision about which copy of their history survives.
    expect(await screen.findByText(/could not|try again/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /keep mine/i })).toBeInTheDocument()
  })

  it('should_clearAPriorError_when_aRetrySucceeds', async () => {
    // given: the first attempt fails and the error is shown
    vi.mocked(resolveConflict).mockRejectedValueOnce(new Error('indexeddb unavailable'))
    render(<ConflictBanner />)
    const keepMine = await screen.findByRole('button', { name: /keep mine/i })
    await userEvent.click(keepMine)
    await screen.findByText(/could not|try again/i)

    // when: the retry succeeds (the mock delegates to the real implementation by default)
    await userEvent.click(keepMine)

    // then: a successful resolve clears the stale error rather than leaving it behind — the
    // error-clearing path is pinned here rather than assumed
    await waitFor(async () => expect(await db.conflicts.count()).toBe(0))
    expect(screen.queryByText(/could not|try again/i)).not.toBeInTheDocument()
  })

  it('should_nameTheEntityAsAWorkoutSession_when_theConflictIsOnASession', async () => {
    // given
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'WORKOUT_SESSION',
      entityId: 's1',
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: 2,
      serverPayload: { name: 'their session' },
      localPayload: { name: 'my session' },
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: the same banner must not always claim it is a routine (C5)
    expect(await screen.findByText(/this workout session changed in two places/i)).toBeInTheDocument()
  })

  it('should_nameTheEntityAsAPlace_when_theConflictIsOnAPlace', async () => {
    // given: the third pushable type, and the one whose noun entry the compiler forced into the
    // map a task before anything could reach it
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'PLACE',
      entityId: 'p1',
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: 2,
      serverPayload: { name: 'their gym' },
      localPayload: { name: 'my gym' },
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: the noun for this row, not whichever entry sits first in the map (C5)
    expect(await screen.findByText(/this place changed in two places/i)).toBeInTheDocument()
  })

  it('should_sayHowManyMoreAreWaiting_when_moreThanOneConflictIsQueued', async () => {
    // given
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r2',
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: 1,
      serverPayload: { name: 'theirs 2' },
      localPayload: { name: 'mine 2' },
      raisedAt: '2026-08-26T10:01:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: the user should know they are not seeing the only conflict (C6)
    expect(await screen.findByText(/1 more conflict waiting/i)).toBeInTheDocument()
  })

  it('should_sayNothingAboutMoreWaiting_when_onlyOneConflictIsQueued', async () => {
    // given / when
    render(<ConflictBanner />)
    await screen.findByText(/my name/)

    // then
    expect(screen.queryByText(/more conflict/i)).not.toBeInTheDocument()
  })

  it('should_offerOnlyKeepForReview_when_theServerNamedNoVersion', async () => {
    // given: VERSION_MISMATCH is the reason that genuinely needs a version — both of its answers
    // are expressed in one. A DELETED conflict needs none, and is covered separately below.
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: null,
      serverPayload: null,
      localPayload: { name: 'my name' },
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: neither "keep mine" nor "keep theirs" is safe without a version (C1)
    expect(await screen.findByRole('button', { name: /keep for review/i })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /keep mine/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /keep theirs/i })).not.toBeInTheDocument()
  })

  it('should_sayTheUserDeletedItAndShowNoNullCopy_when_theRefusedMutationWasADelete', async () => {
    // given: a delete the user made offline, refused because the server's copy moved on
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'VERSION_MISMATCH',
      operation: 'DELETE',
      serverVersion: 5,
      serverPayload: { name: 'their name' },
      localPayload: null,
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: "Yours: null" beside "Keep mine" describes an edit that was never made. A delete has
    // no payload, and the choice is between deleting and keeping, not between two copies.
    expect(await screen.findByText(/you deleted this routine/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /delete it anyway/i })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /keep the server's copy/i })).toBeInTheDocument()
    expect(screen.queryByText(/yours:/i)).not.toBeInTheDocument()
  })

  it('should_offerToKeepTheWorkAsANewRoutine_when_theServerDeletedIt', async () => {
    // given
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'DELETED',
      operation: 'UPSERT',
      serverVersion: 7,
      serverPayload: { name: 'the tombstoned copy' },
      localPayload: { name: 'my name' },
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: the button has to name the outcome, because the outcome is a second routine
    expect(await screen.findByText(/deleted somewhere else/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /keep mine as a new routine/i })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /accept the deletion/i })).toBeInTheDocument()
  })

  it('should_offerOnlyAcceptance_when_bothSidesDeletedTheRoutine', async () => {
    // given
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'DELETED',
      operation: 'DELETE',
      serverVersion: 7,
      serverPayload: { name: 'the tombstoned copy' },
      localPayload: null,
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: both answers end with the row gone, so two buttons would be a false choice
    expect(await screen.findByRole('button', { name: /accept the deletion/i })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /keep mine/i })).not.toBeInTheDocument()
  })

  it('should_stillOfferBothAnswers_when_aDeletionArrivesWithNoVersion', async () => {
    // given: a DELETED conflict is resolvable with no version at all — keep theirs deletes the
    // local row, keep mine re-creates under a fresh id at `baseVersion: null`
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'DELETED',
      operation: 'UPSERT',
      serverVersion: null,
      serverPayload: null,
      localPayload: { name: 'my name' },
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: offering only "keep for review" here dead-letters a conflict the user could settle
    expect(await screen.findByRole('button', { name: /keep mine as a new routine/i })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /accept the deletion/i })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /keep for review/i })).not.toBeInTheDocument()
  })

  it('should_deadLetterAndClearTheConflict_when_theUserAcknowledgesAVersionlessRefusal', async () => {
    // given
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: null,
      serverPayload: null,
      localPayload: { name: 'my name' },
      raisedAt: '2026-08-26T10:00:00Z',
    })
    render(<ConflictBanner />)
    const button = await screen.findByRole('button', { name: /keep for review/i })

    // when
    await userEvent.click(button)

    // then
    expect(await db.conflicts.count()).toBe(0)
    expect(await db.deadLetters.count()).toBe(1)
  })

  it('should_explainTheWindowAndOfferTheTwoAnswers_when_theReopenWasRefused', async () => {
    // given
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'WORKOUT_SESSION',
      entityId: 's1',
      reason: 'REOPEN_WINDOW_CLOSED',
      operation: 'UPSERT',
      serverVersion: 4,
      serverPayload: { status: 'COMPLETED' },
      localPayload: { status: 'DRAFT' },
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then: the reason in plain words, both answers, and no generic "Keep mine" that would be
    // refused again
    expect(await screen.findByText(/more than 48 hours/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Keep my changes, left completed' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Keep the server copy' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Keep mine' })).not.toBeInTheDocument()
  })
})

describe('resolveConflict', () => {
  it('should_requeueAtTheServerVersion_when_theUserKeepsTheirOwnCopy', async () => {
    // given / when
    await resolveConflict(db, ['ROUTINE', 'r1'], 'local', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

    // then: re-sending at the old baseVersion would just conflict again forever
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.baseVersion).toBe(5)
  })

  it('should_replaceTheMirrorAndQueueNothing_when_theUserKeepsTheServerCopy', async () => {
    // given / when
    await resolveConflict(db, ['ROUTINE', 'r1'], 'server', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

    // then
    expect((await db.routines.get('r1'))?.data.name).toBe('their name')
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_requeueADelete_when_theUserKeepsTheirOwnDeleteOfARowTheServerStillHolds', async () => {
    // given: a routine deleted offline that then conflicted on version — "keep mine" must not
    // resurrect it by re-queuing an UPSERT (C2)
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'VERSION_MISMATCH',
      operation: 'DELETE',
      serverVersion: 7,
      serverPayload: { name: 'their name' },
      localPayload: null,
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    await resolveConflict(db, ['ROUTINE', 'r1'], 'local', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

    // then
    const queued = await db.outbox.get(['ROUTINE', 'r1'])
    expect(queued?.operation).toBe('DELETE')
    expect(queued?.baseVersion).toBe(7)
    expect(queued?.payload).toBeUndefined()
  })

  describe('when the server has already deleted the row', () => {
    async function seedDeletedConflict(overrides: Record<string, unknown> = {}): Promise<void> {
      await db.conflicts.clear()
      await db.routines.put({
        id: 'r1',
        version: 3,
        updatedAt: '2026-08-26T10:00:00Z',
        deletedAt: null,
        clientUpdatedAt: '2026-08-26T10:00:00Z',
        data: { name: 'my name' },
      })
      await db.conflicts.put({
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'DELETED',
        operation: 'UPSERT',
        serverVersion: 7,
        serverPayload: { name: 'the tombstoned copy' },
        localPayload: { name: 'my name', exercises: [{ id: 'child-1', exerciseId: 'e1' }] },
        raisedAt: '2026-08-26T10:00:00Z',
        ...overrides,
      })
    }

    it('should_removeTheLocalRow_when_theUserAcceptsTheDeletion', async () => {
      // given
      await seedDeletedConflict()

      // when
      await resolveConflict(db, ['ROUTINE', 'r1'], 'server', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

      // then: accepting a deletion means the row is gone. Writing the tombstoned payload back as a
      // live row leaves one nothing will ever remove — the pull already reported it deleted.
      expect(await db.routines.get('r1')).toBeUndefined()
      expect(await db.outbox.count()).toBe(0)
      expect(await db.conflicts.count()).toBe(0)
    })

    it('should_requeueTheWorkUnderAFreshId_when_theUserKeepsTheirOwnCopy', async () => {
      // given
      await seedDeletedConflict()

      // when
      await resolveConflict(db, ['ROUTINE', 'r1'], 'local', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

      // then: the server refuses an UPSERT against a tombstone whatever version it names, so
      // re-queuing under the old id conflicts again forever — and one stuck conflict hides every
      // later one. A new row is the only way to keep the work without an API change.
      expect(await db.outbox.get(['ROUTINE', 'r1'])).toBeUndefined()
      expect(await db.routines.get('r1')).toBeUndefined()

      const queued = await db.outbox.toArray()
      expect(queued).toHaveLength(1)
      expect(queued[0]?.entityId).not.toBe('r1')
      expect(queued[0]?.operation).toBe('UPSERT')
      // `null` asserts the row is new, which is exactly what it is. A 0 would claim a server
      // version this row has never had.
      expect(queued[0]?.baseVersion).toBeNull()
      expect((queued[0]?.payload as { name: string }).name).toBe('my name')

      const mirrored = await db.routines.get(queued[0]!.entityId)
      expect((mirrored?.data as { name: string }).name).toBe('my name')
    })

    it('should_mintFreshIdsForTheChildrenToo_when_theWorkIsRecreated', async () => {
      // given: the children of the tombstoned routine still hold their rows server-side, and they
      // are client-assigned primary keys — re-sending them under a new parent collides
      await seedDeletedConflict()

      // when
      await resolveConflict(db, ['ROUTINE', 'r1'], 'local', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

      // then
      const queued = await db.outbox.toArray()
      const payload = queued[0]?.payload as { exercises: { id: string; exerciseId: string }[] }
      expect(payload.exercises[0]?.id).not.toBe('child-1')
      // The catalogue id names a row this client does not own and must survive untouched
      expect(payload.exercises[0]?.exerciseId).toBe('e1')
    })

    it('should_removeTheLocalRow_when_aDeletionWithNoVersionIsAccepted', async () => {
      // given: the server refused without naming a version, which for this reason costs nothing —
      // accepting a deletion is expressed as a deletion, not as a version
      await seedDeletedConflict({ serverVersion: null, serverPayload: null })

      // when
      await resolveConflict(db, ['ROUTINE', 'r1'], 'server', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

      // then
      expect(await db.routines.get('r1')).toBeUndefined()
      expect(await db.conflicts.count()).toBe(0)
      expect(await db.deadLetters.count()).toBe(0)
    })

    it('should_requeueTheWorkUnderAFreshId_when_aDeletionWithNoVersionIsKept', async () => {
      // given
      await seedDeletedConflict({ serverVersion: null, serverPayload: null })

      // when
      await resolveConflict(db, ['ROUTINE', 'r1'], 'local', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

      // then: the re-created row asserts it is new, which needs no knowledge of the server at all
      const queued = await db.outbox.toArray()
      expect(queued).toHaveLength(1)
      expect(queued[0]?.baseVersion).toBeNull()
      expect(queued[0]?.entityId).not.toBe('r1')
      expect(await db.deadLetters.count()).toBe(0)
    })

    it('should_queueNothing_when_theUserKeepsTheirOwnDeleteOfAnAlreadyDeletedRow', async () => {
      // given: both sides deleted it. `refusalForOwnedWrite` refuses a DELETE against a tombstone
      // exactly as it refuses an UPSERT, so re-queuing the delete loops forever — and there is
      // nothing to keep, because what the user wanted is already true.
      await seedDeletedConflict({ operation: 'DELETE', localPayload: null })

      // when
      await resolveConflict(db, ['ROUTINE', 'r1'], 'local', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

      // then
      expect(await db.outbox.count()).toBe(0)
      expect(await db.routines.get('r1')).toBeUndefined()
      expect(await db.conflicts.count()).toBe(0)
    })
  })

  it('should_deadLetterTheLocalCopy_when_theServerRefusedWithoutNamingAVersion', async () => {
    // given: neither choice is safe to honour when a VERSION_MISMATCH carried no version (C1) —
    // both of its resolutions are expressed as a version, and inventing one writes a lie
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'ROUTINE',
      entityId: 'r1',
      reason: 'VERSION_MISMATCH',
      operation: 'UPSERT',
      serverVersion: null,
      serverPayload: null,
      localPayload: { name: 'my name' },
      raisedAt: '2026-08-26T10:00:00Z',
    })

    // when
    await resolveConflict(db, ['ROUTINE', 'r1'], 'local', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

    // then
    expect(await db.conflicts.count()).toBe(0)
    expect(await db.outbox.count()).toBe(0)
    const letters = await db.deadLetters.toArray()
    expect(letters).toHaveLength(1)
    expect(letters[0]?.detail).toContain('my name')
  })

  it('should_doNothing_when_noConflictIsQueuedForTheKey', async () => {
    // given / when
    await resolveConflict(db, ['ROUTINE', 'does-not-exist'], 'local', '2026-08-26T10:05:00Z', { raisedAt: '2026-08-26T10:00:00Z', pendingClientUpdatedAt: null })

    // then
    expect(await db.outbox.count()).toBe(0)
  })
})


describe('ConflictBanner — newest local intent', () => {
  it('should_showQueuedPayloadAndPassItsIdentityWithChoice_when_newerUpsertIsQueued', async () => {
    // given
    await db.outbox.put({
      entityType: 'ROUTINE', entityId: 'r1', operation: 'UPSERT', baseVersion: 2,
      clientUpdatedAt: '2026-08-26T10:03:00Z', queuedAt: '2026-08-26T10:01:00Z',
      payload: { name: 'newest name' },
    })

    // when
    render(<ConflictBanner />)

    // then
    expect(await screen.findByText('Yours: newest name')).toBeInTheDocument()
    expect(screen.queryByText('Yours: my name')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Keep mine' }))
    expect(resolveConflict).toHaveBeenLastCalledWith(db, ['ROUTINE', 'r1'], 'local', expect.any(String), {
      raisedAt: '2026-08-26T10:00:00Z',
      pendingClientUpdatedAt: '2026-08-26T10:03:00Z',
    })
  })

  it('should_updateDisplayedIntentAndChoices_when_newerDeleteArrives', async () => {
    // given
    render(<ConflictBanner />)
    await screen.findByText('Yours: my name')

    // when
    await db.outbox.put({
      entityType: 'ROUTINE', entityId: 'r1', operation: 'DELETE', baseVersion: 2,
      clientUpdatedAt: '2026-08-26T10:03:00Z', queuedAt: '2026-08-26T10:01:00Z',
    })

    // then
    expect(await screen.findByRole('button', { name: 'Delete it anyway' })).toBeInTheDocument()
    expect(screen.queryByText('Yours: my name')).not.toBeInTheDocument()
  })

  it('should_renderNothing_when_pendingQueryHasNotResolved', () => {
    // given: outbox.get never resolves (simulating pending query loading)
    const spy = vi.spyOn(db.outbox, 'get').mockImplementation(() => new Promise(() => {}) as unknown as ReturnType<typeof db.outbox.get>)

    // when
    render(<ConflictBanner />)

    // then: neither local copy nor buttons render while loading
    expect(screen.queryByText(/Yours:/)).not.toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    spy.mockRestore() // it leaked into every later test, which then never left the loading state
  })

  it('should_keepExplicitBr03Choices_when_newerDeleteIsQueued', async () => {
    // given
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'WORKOUT_SESSION', entityId: 's1', reason: 'REOPEN_WINDOW_CLOSED',
      operation: 'UPSERT', serverVersion: 4, serverPayload: { status: 'COMPLETED' },
      localPayload: { status: 'DRAFT' }, raisedAt: '2026-08-26T10:00:00Z',
    })
    await db.outbox.put({
      entityType: 'WORKOUT_SESSION', entityId: 's1', operation: 'DELETE', baseVersion: 2,
      clientUpdatedAt: '2026-08-26T10:03:00Z', queuedAt: '2026-08-26T10:01:00Z',
    })

    // when
    render(<ConflictBanner />)

    // then
    expect(await screen.findByRole('button', { name: 'Keep my changes, left completed' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Keep the server copy' })).toBeInTheDocument()
    expect(screen.getByText(/more than 48 hours/)).toBeInTheDocument()
  })
})

describe('ConflictBanner — PLACE rack facts and native removals', () => {
  const lbBar = { kind: 'BARBELL', unit: 'lb', mode: 'PLENTIFUL', implementCount: 1, base: 45, step: 5, plates: [] }
  const kgBar = { kind: 'BARBELL', mode: 'PLENTIFUL', implementCount: 1, baseKg: 20, stepKg: 2.5, plates: [] }
  const removal = { nativeEquipmentVersion: 1, removeNativeEquipment: [{ kind: 'BARBELL', unit: 'lb' }] }

  async function seed(local: Record<string, unknown>, server: Record<string, unknown>) {
    await db.conflicts.clear()
    await db.conflicts.put({
      entityType: 'PLACE', entityId: 'p1', reason: 'VERSION_MISMATCH', operation: 'UPSERT',
      serverVersion: 3, serverPayload: server, localPayload: local, raisedAt: '2026-08-26T10:00:00Z',
    })
  }

  it('should_showUnitLabelledRacksAndNamedRemovals_when_aPlaceRemovesANativeEntryTheServerEdited', async () => {
    // given: the server concurrently changed the lb bar the user removed
    await seed(
      { name: 'Gym', equipment: [kgBar], ...removal },
      { name: 'Gym', equipment: [kgBar, { ...lbBar, base: 35 }] },
    )

    // when
    render(<ConflictBanner />)

    // then
    const mine = await screen.findByRole('list', { name: 'Your rack' })
    expect(within(mine).getByText(/Barbell \(kg\)/)).toBeInTheDocument()
    expect(within(mine).queryByText(/lb/)).toBeNull()
    const theirs = screen.getByRole('list', { name: 'Server rack' })
    expect(within(theirs).getByText(/Barbell \(lb\).*35 lb bar/)).toBeInTheDocument()
    expect(screen.getByText('Removes: Barbell (lb)')).toBeInTheDocument()
  })

  it('should_renderTheCurrentPendingPayloadAndGuardItsIdentity_when_aNewerEditSupersededTheRefusedOne', async () => {
    // given: the refused payload removed lb; the newer pending edit removes nothing
    await seed({ name: 'Gym', equipment: [], ...removal }, { name: 'Gym', equipment: [lbBar] })
    await db.outbox.put({
      entityType: 'PLACE', entityId: 'p1', operation: 'UPSERT', baseVersion: 2, queuedAt: '2026-08-26T09:00:00Z',
      clientUpdatedAt: '2026-08-26T10:30:00Z', inFlightSince: null,
      payload: { name: 'Renamed', equipment: [lbBar], nativeEquipmentVersion: 1 },
    })

    // when
    render(<ConflictBanner />)
    const keepMine = await screen.findByRole('button', { name: /keep mine/i })

    // then: no removal is announced, and the choice is judged against that pending edit
    expect(screen.queryByText(/Removes:/)).toBeNull()
    expect(screen.getByText(/Renamed/)).toBeInTheDocument()
    await userEvent.click(keepMine)
    expect(await db.conflicts.count()).toBe(0)
    expect((await db.outbox.get(['PLACE', 'p1']))?.payload).toMatchObject({ name: 'Renamed' })
  })

  it('should_countEntriesItCannotRead_when_aRackHoldsUnmodelledOnes', async () => {
    // given
    await seed({ name: 'Gym', equipment: [kgBar, { kind: 'BARBELL', unit: 'stone' }] }, { name: 'Gym', equipment: [] })

    // when
    render(<ConflictBanner />)

    // then: they are carried untouched, so the user is told they exist
    expect(await screen.findByText('1 entry this app cannot read is kept as stored')).toBeInTheDocument()
  })

  it('should_sayNoRemovalsAndNothingAboutRacks_when_aPlaceConflictCarriesOnlyNames', async () => {
    // given
    await seed({ name: 'my gym' }, { name: 'their gym' })

    // when
    render(<ConflictBanner />)

    // then: unchanged wording for the name-only case
    expect(await screen.findByText('Yours: my gym')).toBeInTheDocument()
    expect(screen.queryByRole('list')).toBeNull()
    expect(screen.queryByText(/Removes:/)).toBeNull()
  })
})
