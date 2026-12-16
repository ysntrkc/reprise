import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { beforeEach, describe, expect, it } from 'vitest'
import { RepriseDb, type ConflictReason, type OutboxMutation } from './schema'
import { applyConflict, ownEarlierPush, routeConflict, type PushConflict } from './conflicts'

let db: RepriseDb

/** The token `takeBatch` stamps on every record one push carries. */
const PUSH = 'push-1'

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

function queued(overrides: Partial<OutboxMutation> = {}): OutboxMutation {
  return {
    entityType: 'ROUTINE',
    entityId: 'r1',
    operation: 'UPSERT',
    baseVersion: 2,
    clientUpdatedAt: '2026-08-26T10:00:00Z',
    queuedAt: '2026-08-26T10:00:00Z',
    payload: { name: 'mine' },
    inFlightSince: PUSH,
    ...overrides,
  }
}

describe('routeConflict', () => {
  it.each([
    ['VERSION_MISMATCH', 'UPSERT', 'ask-user'],
    ['VERSION_MISMATCH', 'DELETE', 'ask-user'],
    ['DELETED', 'UPSERT', 'ask-user'],
    ['DELETED', 'DELETE', 'drop'],
    ['NOT_FOUND', 'DELETE', 'drop'],
    ['NOT_FOUND', 'UPSERT', 'dead-letter'],
    ['FORBIDDEN', 'UPSERT', 'dead-letter'],
    ['MALFORMED', 'UPSERT', 'dead-letter'],
    ['APPLY_FAILED', 'UPSERT', 'retry'],
    ['UNRESOLVED_REFERENCE', 'UPSERT', 'retry'],
  ] as const)(
    'should_routeByWhatTheRefusalCarries_when_%s_meets_an_%s',
    (reason, operation, expected) => {
      // given / when / then: the table follows from what each reason carries back. NOT_FOUND is
      // the one that also depends on the operation — the same refusal means "already gone" for a
      // DELETE and "your edit has nowhere to land" for an UPSERT.
      expect(routeConflict(reason, operation)).toBe(expected)
    },
  )

  it('should_askTheUser_when_theReopenWindowClosed', () => {
    // given / when / then: both copies arrive, so it is a choice, never a dead letter
    expect(routeConflict('REOPEN_WINDOW_CLOSED', 'UPSERT')).toBe('ask-user')
  })

  it('should_deadLetter_when_theReasonIsUnknownToThisBundle', () => {
    // given: a reason newer than this bundle — at run time it falls out of the switch
    const unknown = 'SOMETHING_NEWER' as ConflictReason // import type { ConflictReason } from './schema'

    // when / then: visible, never a silent drop of the queued write
    expect(routeConflict(unknown, 'UPSERT')).toBe('dead-letter')
  })
})

describe('applyConflict', () => {
  it('should_queueBothCopiesAndClearTheMutation_when_theVersionMismatched', async () => {
    // given
    const mutation = queued()
    await db.outbox.put(mutation)

    // when
    const routing = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 5,
        serverPayload: { name: 'theirs' },
      },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then: the user has to see both, and the mutation must stop being retried meanwhile
    expect(routing).toBe('ask-user')
    const conflict = await db.conflicts.get(['ROUTINE', 'r1'])
    expect(conflict?.serverPayload).toEqual({ name: 'theirs' })
    expect(conflict?.localPayload).toEqual({ name: 'mine' })
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_deadLetterVisiblyAndStopRetrying_when_theMutationIsPermanentlyRefused', async () => {
    // given: the same bytes fail identically every time, so a retry loop would be infinite —
    // and silence here is the same failure as a lost write, arriving later
    const mutation = queued()
    await db.outbox.put(mutation)

    // when
    const routing = await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'MALFORMED' },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then
    expect(routing).toBe('dead-letter')
    expect(await db.outbox.count()).toBe(0)
    expect(await db.deadLetters.count()).toBe(1)
  })

  it('should_leaveTheMutationQueued_when_theFailureIsTransient', async () => {
    // given: APPLY_FAILED is the only reason the doc says retries converge on
    const mutation = queued()
    await db.outbox.put(mutation)

    // when
    const routing = await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'APPLY_FAILED' },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then
    expect(routing).toBe('retry')
    expect(await db.outbox.count()).toBe(1)
    expect(await db.deadLetters.count()).toBe(0)
  })

  it('should_markTheQueuedRowAndClearItsFlightStamp_when_aReferenceIsUnresolved', async () => {
    // Given
    const sent = queued({ entityType: 'SYMPTOM_ENTRY', entityId: 'e1' })
    await db.outbox.put(sent)

    // When
    const result = await applyConflict(
      db,
      { entityType: 'SYMPTOM_ENTRY', entityId: 'e1', reason: 'UNRESOLVED_REFERENCE' },
      sent,
      '2026-09-23T10:05:00Z',
      PUSH,
    )

    // Then
    expect(result).toBe('retry')
    expect(await db.outbox.get(['SYMPTOM_ENTRY', 'e1'])).toMatchObject({
      waitingOn: 'UNRESOLVED_REFERENCE',
      waitingSince: '2026-09-23T10:05:00Z',
      inFlightSince: null,
    })
    expect(await db.deadLetters.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_dropQuietly_when_aDeleteMeetsARowThatIsAlreadyDeleted', async () => {
    // given: the delete reached the server and its answer was lost, so the retry meets the
    // tombstone its own first attempt left — or another device deleted the row first. Either way
    // the user wanted it gone and it is gone; there is nothing to choose between.
    const mutation = queued({ operation: 'DELETE', payload: undefined })
    await db.outbox.put(mutation)

    // when
    const routing = await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'DELETED', serverVersion: 3, serverPayload: { name: 'gone' } },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then
    expect(routing).toBe('drop')
    expect(await db.outbox.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(0)
    expect(await db.deadLetters.count()).toBe(0)
  })

  it('should_dropQuietlyWithoutADeadLetter_when_theRowNeverExisted', async () => {
    // given: a DELETE for a row that never existed is the inert case — the user wanted it gone
    // and it is gone, so NOT_FOUND here carries no server copy and nothing to ask about
    const mutation = queued({ operation: 'DELETE' })
    await db.outbox.put(mutation)

    // when
    const routing = await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'NOT_FOUND' },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then
    expect(routing).toBe('drop')
    expect(await db.outbox.count()).toBe(0)
    expect(await db.deadLetters.count()).toBe(0)
  })

  it('should_recordBothCopiesAndTheMomentItWasRaised_when_theUserMustChoose', async () => {
    // given: a VERSION_MISMATCH carries the server's copy and the version to re-fetch at — the
    // two things the user's choice is actually made from
    const pending = queued({ payload: { name: 'mine' } })
    await db.outbox.put(pending)

    // when
    await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 9,
        serverPayload: { name: 'theirs' },
      },
      pending,
      '2026-08-26T12:00:00Z',
      PUSH,
    )

    // then
    const record = await db.conflicts.get(['ROUTINE', 'r1'])
    expect(record?.serverVersion).toBe(9)
    expect(record?.serverPayload).toEqual({ name: 'theirs' })
    expect(record?.localPayload).toEqual({ name: 'mine' })
    expect(record?.raisedAt).toBe('2026-08-26T12:00:00Z')
    expect(record?.reason).toBe('VERSION_MISMATCH')
  })

  it('should_stampTheDeadLetterWithTheGivenTime_when_theRefusalIsPermanent', async () => {
    // given
    const pending = queued()
    await db.outbox.put(pending)

    // when
    await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'FORBIDDEN' },
      pending,
      '2026-08-26T13:30:00Z',
      PUSH,
    )

    // then
    const letters = await db.deadLetters.toArray()
    expect(letters).toHaveLength(1)
    expect(letters[0]?.raisedAt).toBe('2026-08-26T13:30:00Z')
    expect(letters[0]?.reason).toBe('FORBIDDEN')
  })

  it('should_recordNull_when_theServerRefusesWithoutNamingAVersion', async () => {
    // given: the API sends a serverVersion with both ask-user reasons, so reaching this branch
    // means the server sent something malformed. Record the conflict anyway — dropping it would
    // discard the user's edit — with null standing for "the server did not name a version",
    // because 0 is a real version and cannot double as "unknown".
    const pending = queued()
    await db.outbox.put(pending)

    // when
    await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'DELETED' },
      pending,
      '2026-08-26T12:00:00Z',
      PUSH,
    )

    // then
    const record = await db.conflicts.get(['ROUTINE', 'r1'])
    expect(record?.serverVersion).toBeNull()
    expect(record?.serverPayload).toBeNull()
  })

  it.each([
    ['VERSION_MISMATCH', 'UPSERT', 1, 0],
    ['DELETED', 'UPSERT', 1, 0],
    ['FORBIDDEN', 'UPSERT', 0, 1],
    ['MALFORMED', 'UPSERT', 0, 1],
    ['NOT_FOUND', 'UPSERT', 0, 1],
    ['NOT_FOUND', 'DELETE', 0, 0],
    ['APPLY_FAILED', 'UPSERT', 0, 0],
  ] as const)(
    'should_writeToExactlyOneTable_when_%s_meets_an_%s',
    async (reason, operation, expectedConflicts, expectedDeadLetters) => {
      // given
      const pending = queued({ operation })
      await db.outbox.put(pending)

      // when
      await applyConflict(
        db,
        { entityType: 'ROUTINE', entityId: 'r1', reason },
        pending,
        '2026-08-26T12:00:00Z',
        PUSH,
      )

      // then: the table that should be written, and just as importantly the one that should not
      expect(await db.conflicts.count()).toBe(expectedConflicts)
      expect(await db.deadLetters.count()).toBe(expectedDeadLetters)
    },
  )

  it('should_keepTheNewerEditAndAskNothing_when_theQueuedRecordIsNotTheOneThatWasSent', async () => {
    // given: the record this push sent, and the newer save that merged over it while the request
    // was on the wire. The merge cleared the in-flight token, which is what says "not yours".
    const sent = queued({ payload: { name: 'older' } })
    await db.outbox.put({ ...sent, payload: { name: 'newer' }, inFlightSince: null })

    // when: the server refuses the copy it was sent
    const routing = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 5,
        serverPayload: { name: 'theirs' },
      },
      sent,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then: the newer edit stays queued, and no conflict is raised over a payload the user has
    // already superseded — resolving it would restore the older copy and destroy the newer one
    expect(routing).toBe('superseded')
    expect(await db.conflicts.count()).toBe(0)
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.payload).toEqual({ name: 'newer' })
  })

  it('should_notMarkANewerEdit_when_anOlderRefusalArrives', async () => {
    // Given: a local edit replaced the sent row and cleared its token.
    const sent = queued({ entityType: 'SYMPTOM_ENTRY', entityId: 'e1' })
    await db.outbox.put({ ...sent, payload: { severity: 2 }, inFlightSince: null })

    // When
    const result = await applyConflict(
      db,
      { entityType: 'SYMPTOM_ENTRY', entityId: 'e1', reason: 'UNRESOLVED_REFERENCE' },
      sent,
      '2026-09-23T10:05:00Z',
      PUSH,
    )

    // Then
    expect(result).toBe('superseded')
    expect((await db.outbox.get(['SYMPTOM_ENTRY', 'e1']))?.waitingOn).toBeUndefined()
  })

  it('should_keepTheNewerEditAndWriteNoDeadLetter_when_aPermanentRefusalArrivesAfterANewerSave', async () => {
    // given
    const sent = queued({ payload: { name: 'older' } })
    await db.outbox.put({ ...sent, payload: { name: 'newer' }, inFlightSince: null })

    // when
    const routing = await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'MALFORMED' },
      sent,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then: the newer bytes have not been refused by anything yet, so they are still owed a push
    expect(routing).toBe('superseded')
    expect(await db.deadLetters.count()).toBe(0)
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.payload).toEqual({ name: 'newer' })
  })

  it('should_askNothing_when_theQueuedRecordIsGoneAltogether', async () => {
    // given: a create the user undid while it was in flight, which `mergeMutation` drops from the
    // queue outright. There is no longer a mutation to raise a conflict about.
    const sent = queued()

    // when
    const routing = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 5,
        serverPayload: { name: 'theirs' },
      },
      sent,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then
    expect(routing).toBe('superseded')
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_sayTheChangeIsOnlyOnThisDevice_when_itIsDeadLettered', async () => {
    // given
    const pending = queued({ payload: { name: 'my edit' } })
    await db.outbox.put(pending)

    // when
    await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'FORBIDDEN' },
      pending,
      '2026-08-26T12:00:00Z',
      PUSH,
    )

    // then: one contract for every dead letter — what happened, where the change now lives, and
    // the copy itself, so the two writers of this table do not read as two different products
    const letters = await db.deadLetters.toArray()
    expect(letters[0]?.detail).toContain('only on this device')
    expect(letters[0]?.detail).toContain('my edit')
  })

  it('should_deadLetterTheEditRatherThanDiscardIt_when_anUpsertNamesARowTheServerNeverHad', async () => {
    // given: an edit the user believes is saved, for a row whose tombstone aged past retention
    // and was purged. Nothing can make this mutation succeed, but silently dropping it is a lost
    // write the user finds out about much later, if ever.
    const pending = queued({ operation: 'UPSERT', payload: { name: 'my edit' } })
    await db.outbox.put(pending)

    // when
    const routing = await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'NOT_FOUND' },
      pending,
      '2026-08-26T12:00:00Z',
      PUSH,
    )

    // then
    expect(routing).toBe('dead-letter')
    const letters = await db.deadLetters.toArray()
    expect(letters).toHaveLength(1)
    expect(letters[0]?.reason).toBe('NOT_FOUND')
    expect(await db.outbox.count()).toBe(0)
  })
})


describe('applyConflict when the server copy is an earlier push from this device', () => {
  // The push was applied and its answer was lost. The retry carries the old baseVersion, the
  // server is one version on, and the "conflict" is between two writes from the same hand.

  it('should_rebaseOnTheServerVersionAndAskNothing_when_theServerHoldsAStampThisRowAlreadySent', async () => {
    // given: the row was sent once at 10:00:00, then edited at 10:02 before the retry. The server
    // prints a whole-second instant without the fraction the browser always writes.
    const mutation = queued({
      clientUpdatedAt: '2026-08-26T10:02:00.000Z',
      payload: { name: 'mine, edited' },
      sentStamps: ['2026-08-26T10:00:00.000Z', '2026-08-26T10:02:00.000Z'],
    })
    await db.outbox.put(mutation)

    // when
    const outcome = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 3,
        serverPayload: { name: 'mine', clientUpdatedAt: '2026-08-26T10:00:00Z' },
      },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then: the newer local edit stays queued, now against the version the server really holds
    expect(outcome).toBe('rebased')
    expect(await db.conflicts.count()).toBe(0)
    const pending = await db.outbox.get(['ROUTINE', 'r1'])
    expect(pending?.baseVersion).toBe(3)
    expect(pending?.payload).toEqual({ name: 'mine, edited' })
    expect(pending?.inFlightSince).toBeNull()
    // and: the stamp it matched is spent. Kept, it could match again after a write that brought no
    // stamp of its own (a PATCH through the API) left it standing on the row.
    expect(pending?.sentStamps).toBeUndefined()
  })

  it('should_dropTheQueuedRecordAndAskNothing_when_theServerAlreadyHoldsThisVeryRecord', async () => {
    // given: nothing was edited since. What is queued is exactly what the server applied.
    const mutation = queued({ sentStamps: ['2026-08-26T10:00:00.000Z'] })
    await db.outbox.put(mutation)

    // when
    const outcome = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 3,
        serverPayload: { name: 'mine', clientUpdatedAt: '2026-08-26T10:00:00Z' },
      },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then: sending it again would only write the same record a second time
    expect(outcome).toBe('already-applied')
    expect(await db.outbox.count()).toBe(0)
    expect(await db.conflicts.count()).toBe(0)
  })

  it('should_treatACreateAsApplied_when_theServerRowIsStillAtItsFirstVersion', async () => {
    // given: a create whose answer was lost. baseVersion null says "new"; the server row exists
    // at version 0, which is the create and nothing since.
    const mutation = queued({ baseVersion: null, sentStamps: ['2026-08-26T10:00:00.000Z'] })
    await db.outbox.put(mutation)

    // when
    const outcome = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 0,
        serverPayload: { name: 'mine', clientUpdatedAt: '2026-08-26T10:00:00Z' },
      },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then
    expect(outcome).toBe('already-applied')
  })

  it('should_resendTheDeleteAtTheCreatesVersion_when_itWasQueuedWhileTheCreateWasInFlight', async () => {
    // given: the user deleted a row while its create was in flight. The delete merged into the
    // create's queue entry, so it kept the create's null base and the create's stamp.
    const mutation = queued({
      operation: 'DELETE',
      payload: undefined,
      baseVersion: null,
      clientUpdatedAt: '2026-08-26T10:01:00Z',
      sentStamps: ['2026-08-26T10:00:00.000Z', '2026-08-26T10:01:00Z'],
    })
    await db.outbox.put(mutation)

    // when: the server holds the create, untouched since
    const outcome = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 0,
        serverPayload: { name: 'mine', clientUpdatedAt: '2026-08-26T10:00:00Z' },
      },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then: still a delete, now at the version the server holds, and nothing asked of the user
    expect(outcome).toBe('rebased')
    const stored = await db.outbox.get(['ROUTINE', 'r1'])
    expect(stored).toMatchObject({ operation: 'DELETE', baseVersion: 0, inFlightSince: null })
  })

  it.each([
    ['an update', 2, 4],
    ['a create', null, 1],
  ])(
    'should_stillAskTheUser_when_theServerIsMoreThanOneWriteAheadOf_%s',
    async (_label, baseVersion, serverVersion) => {
      // given: the stamp on the server copy is ours, and something else has been written since.
      // A write that brings no stamp (a PATCH through the API, an assistant completing the
      // session) leaves ours standing on the row, so the stamp alone proves nothing here.
      const mutation = queued({
        baseVersion,
        clientUpdatedAt: '2026-08-26T10:02:00.000Z',
        sentStamps: ['2026-08-26T10:00:00.000Z', '2026-08-26T10:02:00.000Z'],
      })
      await db.outbox.put(mutation)

      // when
      const outcome = await applyConflict(
        db,
        {
          entityType: 'ROUTINE',
          entityId: 'r1',
          reason: 'VERSION_MISMATCH',
          serverVersion,
          serverPayload: { name: 'theirs on mine', clientUpdatedAt: '2026-08-26T10:00:00Z' },
        },
        mutation,
        '2026-08-26T10:05:00Z',
        PUSH,
      )

      // then
      expect(outcome).toBe('ask-user')
      expect(await db.conflicts.count()).toBe(1)
    },
  )

  it('should_stillAskTheUser_when_theServerCopyCarriesAStampThisRowNeverSent', async () => {
    // given: the guard. Another device wrote the server copy, so its stamp is not one of ours.
    const mutation = queued({ sentStamps: ['2026-08-26T10:00:00.000Z'] })
    await db.outbox.put(mutation)

    // when
    const outcome = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'VERSION_MISMATCH',
        serverVersion: 3,
        serverPayload: { name: 'theirs', clientUpdatedAt: '2026-08-26T09:59:30Z' },
      },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then: a real disagreement still reaches the user with both copies
    expect(outcome).toBe('ask-user')
    expect(await db.outbox.count()).toBe(0)
    expect((await db.conflicts.get(['ROUTINE', 'r1']))?.serverPayload).toEqual({
      name: 'theirs',
      clientUpdatedAt: '2026-08-26T09:59:30Z',
    })
  })

  it.each([
    ['the server names no version', { serverPayload: { clientUpdatedAt: '2026-08-26T10:00:00Z' } }],
    ['the server copy carries no stamp', { serverVersion: 3, serverPayload: { name: 'mine' } }],
    ['the server copy is absent', { serverVersion: 3 }],
  ])('should_stillAskTheUser_when_%s', async (_label, refusal) => {
    // given: without both a version to rebase on and a stamp to recognise, nothing is assumed
    const mutation = queued({ sentStamps: ['2026-08-26T10:00:00.000Z'] })
    await db.outbox.put(mutation)

    // when
    const outcome = await applyConflict(
      db,
      { entityType: 'ROUTINE', entityId: 'r1', reason: 'VERSION_MISMATCH', ...refusal },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then
    expect(outcome).toBe('ask-user')
    expect(await db.conflicts.count()).toBe(1)
  })

  it('should_stillAskTheUser_when_theRowWasDeletedOnTheServerEvenIfTheStampIsOurs', async () => {
    // given: an edit against a tombstone is a different question — revive or let go — and only
    // the user can answer it, whoever wrote the last live copy
    const mutation = queued({ sentStamps: ['2026-08-26T10:00:00.000Z'] })
    await db.outbox.put(mutation)

    // when
    const outcome = await applyConflict(
      db,
      {
        entityType: 'ROUTINE',
        entityId: 'r1',
        reason: 'DELETED',
        serverVersion: 3,
        serverPayload: { name: 'mine', clientUpdatedAt: '2026-08-26T10:00:00Z' },
      },
      mutation,
      '2026-08-26T10:05:00Z',
      PUSH,
    )

    // then
    expect(outcome).toBe('ask-user')
  })
})

// The Android app runs these same files (contract/README.md): a rule changed here is changed there.
const contract = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../../contract/conflict-routing.json'), 'utf8'),
) as {
  routeConflict: { name: string; reason: string; operation: 'UPSERT' | 'DELETE'; expected: string }[]
  ownEarlierPush: {
    name: string
    conflict: Omit<PushConflict, 'entityType' | 'entityId'>
    queued: Pick<OutboxMutation, 'baseVersion' | 'clientUpdatedAt' | 'sentStamps' | 'mutationId' | 'sentMutationIds'>
    expected: { serverVersion: number; isThisRecord: boolean } | null
  }[]
}

describe('contract/conflict-routing.json', () => {
  it.each(contract.routeConflict)('should_route_when_$name', ({ reason, operation, expected }) => {
    // given / when / then
    expect(routeConflict(reason as ConflictReason, operation)).toBe(expected)
  })

  it.each(contract.ownEarlierPush)('should_recogniseOwnPush_when_$name', ({ conflict, queued, expected }) => {
    // given
    const refusal: PushConflict = { entityType: 'ROUTINE', entityId: 'r1', ...conflict }

    // when / then
    expect(ownEarlierPush(refusal, queued as OutboxMutation)).toEqual(expected)
  })
})
