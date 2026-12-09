import { beforeEach, describe, expect, it } from 'vitest'
import { RepriseDb } from '../../db/schema'
import type { SessionDraft } from './types'
import {
  canReopen,
  completeSession,
  createSession,
  deleteSession,
  leftCompleted,
  reopenSession,
  updateSession,
} from './writes'

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

const NOW = '2026-08-27T10:00:00Z'

const PLACE_ID = '018f0000-0000-7000-8000-0000000000f2'

const draft = (overrides: Partial<SessionDraft> = {}): SessionDraft => ({
  performedOn: '2026-08-27',
  placeId: PLACE_ID,
  status: 'DRAFT',
  startedAt: null,
  completedAt: null,
  durationSeconds: null,
  perceivedEffort: null,
  note: null,
  routineId: null,
  exercises: [],
  ...overrides,
})

// A third decimal: numeric(6,2) would round it, so the server refuses it and so must the draft.
const overPreciseWeight = (): SessionDraft =>
  draft({
    exercises: [
      {
        id: '018f0000-0000-7000-8000-00000000e8e5',
        exerciseId: null,
        customName: 'Squat',
        orderIndex: 0,
        kind: 'STRENGTH',
        bodyweight: false,
        supersetGroup: null,
        targetSets: null,
        targetReps: null,
        targetWeightKg: null,
        targetDurationSeconds: null,
        targetRestSeconds: null,
        note: null,
        sets: [
          {
            id: '018f0000-0000-7000-8000-0000000005e7',
            setIndex: 0,
            setType: 'WORKING',
            reps: 5,
            repsLabel: null,
            weightKg: 20.251,
            perSide: false,
            durationSeconds: null,
            distanceKm: null,
            rpm: null,
            rir: null,
            rpe: null,
            restSeconds: null,
            completed: false,
            note: null,
          },
        ],
      },
    ],
  })

describe('createSession', () => {
  it('should_writeTheMirrorAndTheOutboxTogether_when_creatingOffline', async () => {
    // given / when
    const id = await createSession(db, draft(), NOW)

    // then: both, or the session is a silent loss that looked like a successful save
    expect(await db.workoutSessions.get(id)).toBeDefined()
    expect(await db.outbox.get(['WORKOUT_SESSION', id])).toBeDefined()
  })

  it('should_assertTheRowIsNew_when_itHasNeverBeenSynced', async () => {
    // given / when
    const id = await createSession(db, draft(), NOW)

    // then: null, never 0 — a 0 claims a server version the client never saw
    expect((await db.outbox.get(['WORKOUT_SESSION', id]))?.baseVersion).toBeNull()
  })

  it('should_writeNothingAtAll_when_theDraftIsInvalid', async () => {
    // given a draft that breaks BR-02
    const invalid = draft({ status: 'COMPLETED', completedAt: null })

    // when / then
    await expect(createSession(db, invalid, NOW)).rejects.toThrow()

    // and: neither table was touched. Reaching push with this earns MALFORMED, which is permanent.
    expect(await db.workoutSessions.count()).toBe(0)
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_writeNothingAtAll_when_aSetWeightCannotBeStored', async () => {
    // given a draft whose weight carries a third decimal numeric(6,2) cannot store
    const bad = overPreciseWeight()
    const sessionsBefore = await db.workoutSessions.toArray()
    const outboxBefore = await db.outbox.toArray()

    // when / then
    await expect(createSession(db, bad, NOW)).rejects.toThrow(/weight/)
    expect(await db.workoutSessions.toArray()).toEqual(sessionsBefore)
    expect(await db.outbox.toArray()).toEqual(outboxBefore)
  })
})

describe('updateSession', () => {
  it('should_sendTheVersionTheFormWasFilledFrom_when_editing', async () => {
    // given a session the client believes the server holds at version 4
    const id = await createSession(db, draft(), NOW)
    await db.outbox.clear()
    await db.workoutSessions.update(id, { version: 9 })

    // when the user submits a form they opened when it was version 4
    await updateSession(db, id, draft({ note: 'edited' }), NOW, 4)

    // then: 4, not 9. Reading the row's current version would assert the user based their edit on
    // data they were never shown, which is exactly how a pulled change gets silently overwritten.
    expect((await db.outbox.get(['WORKOUT_SESSION', id]))?.baseVersion).toBe(4)
  })

  it('should_refuse_when_theSessionIsNotInTheMirror', async () => {
    // given / when / then: an edit to a row that is not there means the caller is confused
    await expect(updateSession(db, crypto.randomUUID(), draft(), NOW, 0)).rejects.toThrow()
  })

  it('should_writeNothingAtAll_when_aLegacyDraftStillCarriesAnUnstorableWeight', async () => {
    // given a session already in the mirror, and a form still holding a weight typed before the
    // precision rule shipped
    const id = await createSession(db, draft(), NOW)
    await db.outbox.clear()
    const sessionsBefore = await db.workoutSessions.toArray()

    // when / then: saving is blocked until the user corrects it; nothing is rounded for them
    await expect(updateSession(db, id, overPreciseWeight(), NOW, 0)).rejects.toThrow(/weight/)
    expect(await db.workoutSessions.toArray()).toEqual(sessionsBefore)
    expect(await db.outbox.count()).toBe(0)
  })
})

describe('completeSession', () => {
  it('should_setTheStatusAndTheCompletionInstant_when_completingOffline', async () => {
    // given
    const id = await createSession(db, draft(), NOW)

    // when
    await completeSession(db, id, '2026-08-27T11:30:00Z', 0, 7)

    // then: the outbox carries an ordinary aggregate UPSERT. There is no way to express a call to
    // POST /workout-sessions/{id}/complete in a queue whose unit is the aggregate.
    const row = await db.workoutSessions.get(id)
    expect(row?.data.status).toBe('COMPLETED')
    expect(row?.data.completedAt).toBe('2026-08-27T11:30:00Z')
    expect(row?.data.perceivedEffort).toBe(7)
    expect((await db.outbox.get(['WORKOUT_SESSION', id]))?.operation).toBe('UPSERT')
  })

  it('should_leaveTheExistingEffort_when_noneIsSupplied', async () => {
    // given
    const id = await createSession(db, draft({ perceivedEffort: 5 }), NOW)

    // when
    await completeSession(db, id, NOW, 0, null)

    // then: matching the governed route, where an omitted perceivedEffort leaves what is there
    expect((await db.workoutSessions.get(id))?.data.perceivedEffort).toBe(5)
  })

  it('should_keepTheExerciseNoteAndTheSessionDuration_when_completingASessionThatCarriesThem', async () => {
    // given a session that reached this device already carrying fields the client only ever
    // reads back, never edits itself: an exercise note (written by the create route or the MCP
    // server) and a session duration
    const withServerFields = draft({
      durationSeconds: 1800,
      exercises: [
        {
          id: '018f0000-0000-7000-8000-00000000e8e5',
          exerciseId: '018f0000-0000-7000-8000-00000000bea1',
          customName: null,
          orderIndex: 0,
          kind: 'STRENGTH',
          bodyweight: false,
          supersetGroup: null,
          targetSets: null,
          targetReps: null,
          targetWeightKg: null,
          targetDurationSeconds: null,
          targetRestSeconds: null,
          note: 'left shoulder felt tight',
          sets: [],
        },
      ],
    })
    const id = await createSession(db, withServerFields, NOW)

    // when the session is completed, which reads the mirror, spreads it and writes it back
    await completeSession(db, id, '2026-08-27T11:30:00Z', 0, 7)

    // then: neither field vanished from the mirror or from the queued payload. A stripped payload
    // reaches the server's replace path and destroys the note permanently, with no error anywhere.
    const row = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
    expect(row.durationSeconds).toBe(1800)
    expect(row.exercises[0]?.note).toBe('left shoulder felt tight')

    const queued = await db.outbox.get(['WORKOUT_SESSION', id])
    const payload = queued?.payload as SessionDraft
    expect(payload.durationSeconds).toBe(1800)
    expect(payload.exercises[0]?.note).toBe('left shoulder felt tight')
  })

  it('should_keepTheExerciseNoteAndTheSessionDuration_when_reopeningASessionThatCarriesThem', async () => {
    // given a completed session carrying the same server-only fields
    const withServerFields = draft({
      status: 'COMPLETED',
      completedAt: '2026-08-27T09:00:00Z',
      durationSeconds: 2400,
      exercises: [
        {
          id: '018f0000-0000-7000-8000-00000000e8e5',
          exerciseId: '018f0000-0000-7000-8000-00000000bea1',
          customName: null,
          orderIndex: 0,
          kind: 'STRENGTH',
          bodyweight: false,
          supersetGroup: null,
          targetSets: null,
          targetReps: null,
          targetWeightKg: null,
          targetDurationSeconds: null,
          targetRestSeconds: null,
          note: 'form broke down on the last set',
          sets: [],
        },
      ],
    })
    const id = await createSession(db, withServerFields, NOW)

    // when
    await reopenSession(db, id, NOW, 0)

    // then
    const row = (await db.workoutSessions.get(id))?.data as unknown as SessionDraft
    expect(row.durationSeconds).toBe(2400)
    expect(row.exercises[0]?.note).toBe('form broke down on the last set')

    const queued = await db.outbox.get(['WORKOUT_SESSION', id])
    const payload = queued?.payload as SessionDraft
    expect(payload.durationSeconds).toBe(2400)
    expect(payload.exercises[0]?.note).toBe('form broke down on the last set')
  })

  it('should_keepAPendingReopenStamp_when_reCompletingBeforeSync', async () => {
    // given
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-27T09:00:00Z' }),
      NOW,
    )
    await reopenSession(db, id, NOW, 0)

    // when
    await completeSession(db, id, '2026-08-27T11:00:00Z', 0, null)

    // then: the coalesced reopen + re-completion still carries the instant it must be judged at
    expect((await db.outbox.get(['WORKOUT_SESSION', id]))?.payload).toMatchObject({
      status: 'COMPLETED',
      reopenedAt: NOW,
    })
  })
})

describe('canReopen', () => {
  it('should_allow_when_theSessionCompletedFortySevenHoursAgo', () => {
    // given / when / then
    expect(canReopen('2026-08-25T11:00:00Z', '2026-08-27T10:00:00Z')).toBe(true)
  })

  it('should_refuse_when_theSessionCompletedFortyNineHoursAgo', () => {
    // given / when / then: BR-03. The server enforces the same window; the client checks it first
    // so the affordance is absent rather than refused.
    expect(canReopen('2026-08-25T09:00:00Z', '2026-08-27T10:00:00Z')).toBe(false)
  })

  it('should_refuse_when_thereIsNoCompletionInstantAtAll', () => {
    // given a session with no completion instant at all
    // when / then: refused. Note this assertion does not on its own prove the explicit null guard
    // in canReopen is doing the work — Date.parse(null) is NaN, and NaN <= REOPEN_WINDOW_MS is
    // false too, so it would hold with the guard deleted. The guard stays because a business rule
    // resting on an incidental NaN comparison is one refactor away from silently inverting.
    expect(canReopen(null, '2026-08-27T10:00:00Z')).toBe(false)
  })
})

describe('reopenSession', () => {
  it('should_clearTheCompletionInstant_when_reopeningInsideTheWindow', async () => {
    // given
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-27T09:00:00Z' }),
      NOW,
    )

    // when
    await reopenSession(db, id, NOW, 0)

    // then: cleared, not left standing. A DRAFT carrying a completion instant records something
    // that is simply false.
    const row = await db.workoutSessions.get(id)
    expect(row?.data.status).toBe('DRAFT')
    expect(row?.data.completedAt).toBeNull()
  })

  it('should_stampTheReopenInstant_when_reopeningInsideTheWindow', async () => {
    // given
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-27T09:00:00Z' }),
      NOW,
    )

    // when
    await reopenSession(db, id, NOW, 0)

    // then: the server judges BR-03 at this instant, not at the push's arrival
    expect((await db.outbox.get(['WORKOUT_SESSION', id]))?.payload).toMatchObject({
      reopenedAt: NOW,
    })
  })

  it('should_keepTheFirstUnsyncedReopen_when_reopeningAgainBeforeSync', async () => {
    // given: reopened at 47 h, re-completed at 49 h, all offline — the server still holds c0
    const c0 = '2026-08-25T09:00:00Z'
    const first = '2026-08-27T08:00:00Z'
    const recompleted = '2026-08-27T10:00:00Z'
    const second = '2026-08-28T09:00:00Z'
    const id = await createSession(db, draft({ status: 'COMPLETED', completedAt: c0 }), c0)
    await reopenSession(db, id, first, 0)
    await completeSession(db, id, recompleted, 0, null)

    // when: reopened again, inside the window of the local re-completion
    await reopenSession(db, id, second, 0)

    // then: the first stamp survives — it is the one the server must judge against c0
    expect((await db.outbox.get(['WORKOUT_SESSION', id]))?.payload).toMatchObject({
      reopenedAt: first,
    })
  })

  it('should_refuseAndQueueNothing_when_theWindowHasPassed', async () => {
    // given
    const id = await createSession(
      db,
      draft({ status: 'COMPLETED', completedAt: '2026-08-20T09:00:00Z' }),
      NOW,
    )
    await db.outbox.clear()

    // when / then
    await expect(reopenSession(db, id, NOW, 0)).rejects.toThrow(/48/)
    expect(await db.outbox.count()).toBe(0)
  })
})

describe('deleteSession', () => {
  it('should_queueTheDeleteWithTheRowsOwnVersion_when_deletingASyncedSession', async () => {
    // given
    const id = await createSession(db, draft(), NOW)
    await db.workoutSessions.update(id, { version: 3 })
    await db.outbox.clear()

    // when
    await deleteSession(db, id, NOW)

    // then: a DELETE carrying no baseVersion is MALFORMED and never retried, which loses the
    // delete permanently rather than surfacing it
    const queued = await db.outbox.get(['WORKOUT_SESSION', id])
    expect(queued?.operation).toBe('DELETE')
    expect(queued?.baseVersion).toBe(3)
    expect(await db.workoutSessions.get(id)).toBeUndefined()
  })

  it('should_doNothing_when_theSessionIsAlreadyGone', async () => {
    // given / when / then: a delete against a missing row may simply have already been applied
    await expect(deleteSession(db, crypto.randomUUID(), NOW)).resolves.toBeUndefined()
  })
})

describe('leftCompleted', () => {
  it('should_keepMyChangesWithTheServersCompletion_when_theReopenWasRefused', () => {
    // given: my reopened, edited copy and the server's completed one
    const mine = { ...draft({ status: 'DRAFT', completedAt: null, note: 'extra set' }), reopenedAt: NOW }
    const theirs = { ...draft({ status: 'COMPLETED', completedAt: '2026-08-20T09:00:00Z' }), version: 4 }

    // when
    const result = leftCompleted(mine, theirs)

    // then: an edit of a completed session, not a reopen — so the server cannot refuse it again
    expect(result).toMatchObject({
      status: 'COMPLETED',
      completedAt: '2026-08-20T09:00:00Z',
      reopenedAt: null,
      note: 'extra set',
    })
  })

  it('should_throw_when_theServerCopyCarriesNoCompletionTime', () => {
    // given: a malformed refusal
    const mine = draft({ status: 'DRAFT' })

    // when / then: surfaced by the banner as "could not save your choice", never guessed
    expect(() => leftCompleted(mine, { status: 'COMPLETED' })).toThrow()
  })
})

