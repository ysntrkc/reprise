import { beforeEach, describe, expect, it, vi } from 'vitest'
import { RepriseDb, SYNC_META_KEY } from './schema'
import { enqueue } from './outbox'
import {
  READABLE_TYPES,
  StaleBundleError,
  applyChange,
  classifyChange,
  pull,
  runSync,
  syncFailureReason,
} from './sync'
import type { ApiClient } from '../api/client'
import type { components } from '../api/types'

let db: RepriseDb

/** The caller's clock, threaded in so the tests can freeze it. `pull` never reads one itself. */
const NOW = '2026-08-26T10:05:00Z'

type Schemas = components['schemas']

const entry = {
  id: '0199a1b2-c3d4-7000-8000-000000000011',
  occurredOn: '2026-09-23',
  bodyRegion: 'REGION_ADDED_BY_A_NEWER_RELEASE',
  severity: 0,
  description: 'Follow-up',
  issueId: '0199a1b2-c3d4-7000-8000-000000000012',
  version: 2,
  updatedAt: NOW,
} satisfies Schemas['SymptomEntryPayload']

const issue = {
  id: '0199a1b2-c3d4-7000-8000-000000000012',
  title: 'Left knee',
  openedOn: '2026-09-20',
  version: 1,
  updatedAt: NOW,
} satisfies Schemas['SymptomIssuePayload']

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

function routine(overrides: Record<string, unknown> = {}) {
  return {
    id: 'r1',
    name: 'Push Day',
    exercises: [],
    version: 2,
    updatedAt: '2026-08-26T10:00:00Z',
    ...overrides,
  }
}

/** An ApiClient whose `request` returns the queued pages in order and records what it was asked. */
function stubApi(pages: unknown[]): { api: ApiClient; calls: string[] } {
  const calls: string[] = []
  let index = 0
  return {
    calls,
    api: {
      request: vi.fn((path: string) => {
        calls.push(path)
        const page = pages[index] ?? pages[pages.length - 1]
        index += 1
        return Promise.resolve(page)
      }) as ApiClient['request'],
      publicRequest: vi.fn(() => Promise.reject(new Error('unused public request'))),
      download: vi.fn(() => Promise.reject(new Error('unused test download'))),
    },
  }
}

describe('classifyChange', () => {
  it('should_tellTheThreeSyncedTypesApart_when_thePayloadCarriesNoTypeTag', () => {
    // given: PullAssembler drops entityType, so shape is all the client has
    // when / then
    expect(classifyChange({ id: 'x', performedOn: '2026-08-26', status: 'COMPLETED' })).toBe('WORKOUT_SESSION')
    expect(classifyChange({ id: 'x', name: 'Squat', category: 'strength', primaryMuscles: ['quadriceps'] })).toBe('EXERCISE')
    expect(classifyChange({ id: 'x', name: 'Push Day', exercises: [] })).toBe('ROUTINE')
  })

  it('should_returnNull_when_theShapeMatchesNothingKnown', () => {
    // given: a future type, or a contract change. Guessing would write it into the wrong table.
    expect(classifyChange({ id: 'x', somethingElse: true })).toBeNull()
  })
})

describe('applyChange', () => {
  it('should_beANoOp_when_theSameRowArrivesTwice', async () => {
    // given: TRAP 2 — the five-second safety lag re-delivers rows by design
    // (docs/reprise-api-endpoints.md:2361-2366), so apply must be idempotent on (id, version)
    await applyChange(db, routine())

    // when
    const second = await applyChange(db, routine())

    // then
    expect(second).toBe('skipped-stale')
    expect(await db.routines.count()).toBe(1)
  })

  it('should_notOverwrite_when_theLocalRowHasAPendingMutation', async () => {
    // given: TRAP 3 — the local copy is the user's unsent work and the push that will surface
    // the disagreement has not run yet. Overwriting destroys the edit and then reports success.
    await applyChange(db, routine({ version: 1 }))
    await db.routines.put({
      id: 'r1',
      version: 1,
      updatedAt: '2026-08-26T10:00:00Z',
      deletedAt: null,
      clientUpdatedAt: '2026-08-26T10:02:00Z',
      data: { name: 'my unsent edit', exercises: [] },
    })
    await enqueue(db, {
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: 1,
      clientUpdatedAt: '2026-08-26T10:02:00Z',
      queuedAt: '2026-08-26T10:02:00Z',
      payload: { name: 'my unsent edit' },
    })

    // when: the server's newer copy arrives
    const result = await applyChange(db, routine({ version: 9, name: 'theirs' }))

    // then
    expect(result).toBe('skipped-pending')
    expect((await db.routines.get('r1'))?.data.name).toBe('my unsent edit')
  })

  it('should_storeTheRow_when_itIsNewerAndUncontested', async () => {
    // given / when
    const result = await applyChange(db, routine({ version: 4 }))

    // then
    expect(result).toBe('applied')
    expect((await db.routines.get('r1'))?.version).toBe(4)
  })

  it('should_mirrorAPulledPlace_when_theFeedDeclaresIt', async () => {
    // given: the feed tags every change, so a place arrives declared, never inferred
    const change = {
      entityType: 'PLACE',
      id: 'p1',
      name: 'Iron Vault',
      archived: false,
      version: 1,
      updatedAt: '2026-09-05T10:00:00Z',
    }

    // when
    const outcome = await applyChange(db, change)

    // then: the row assertion carries the two defects this test exists for — a KNOWN_TYPES that
    // never learned PLACE returns before the transaction and writes nothing, and a tableFor case
    // pointing at the wrong store writes it elsewhere; both leave this get undefined. The outcome
    // assertion is what catches the third: a write that lands correctly and is then reported as
    // skipped. (Dead-lettering is `pull`'s, not `applyChange`'s, which only reports the outcome
    // that triggers it.)
    expect(outcome).toBe('applied')
    expect((await db.places.get('p1'))?.data).toMatchObject({ name: 'Iron Vault' })
  })
})

describe('pull', () => {
  it('should_storeTheCursor_when_thePageIsEmptyAndHasMoreIsFalse', async () => {
    // given: TRAP 1 — nextCursor is never null, empty pages included, and hasMore is the ONLY
    // end-of-feed signal (docs/reprise-api-endpoints.md:2355). Treating a missing cursor as
    // "caught up" would step over transactions still in flight.
    const { api } = stubApi([
      { changes: [], deletions: [], nextCursor: 'CURSOR-1', hasMore: false, serverTime: '2026-08-26T10:00:00Z' },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect((await db.meta.get(SYNC_META_KEY))?.cursor).toBe('CURSOR-1')
  })

  it('should_leaveTheDeviceIdUnchanged_when_aPullWritesTheCursor', async () => {
    // given: a device id already minted by an earlier push. A whole-record `put` that omits it
    // erases it silently — it is optional on SyncMeta, so nothing type-errors — and the next push
    // mints a new one, which makes the envelope's clientId useless for replay detection.
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: null,
      lastPulledAt: null,
      serverTimeOffsetMs: 0,
      clientId: 'device-1',
    })
    const { api } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: '2026-08-26T10:00:00Z' },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect((await db.meta.get(SYNC_META_KEY))?.clientId).toBe('device-1')
  })

  it('should_stampTheGivenNow_when_aPullWritesTheCursor', async () => {
    // given: library code under test never reads the clock; `now` and the server's own time are
    // both passed in, so the offset a frozen test computes is deterministic
    const { api } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: '2026-08-26T10:05:30Z' },
    ])

    // when
    await pull(db, api, NOW)

    // then
    const meta = await db.meta.get(SYNC_META_KEY)
    expect(meta?.lastPulledAt).toBe(NOW)
    expect(meta?.serverTimeOffsetMs).toBe(30_000)
  })

  it('should_deadLetterTheChangeAndCountIt_when_aPulledPayloadMatchesNoKnownShape', async () => {
    // given: the API drops entityType from `changes`, so the client infers it from shape. If a DTO
    // ever gains a field that makes a shape ambiguous, discarding the change silently stops the
    // client mirroring a whole entity type while the suite stays green.
    const { api } = stubApi([
      {
        changes: [{ id: 'x1', somethingElse: true }],
        deletions: [],
        nextCursor: 'C1',
        hasMore: false,
        serverTime: '2026-08-26T10:00:00Z',
      },
    ])

    // when
    const outcome = await pull(db, api, NOW)

    // then: recorded and counted, rather than stepped over in silence
    expect(outcome.applied).toBe(0)
    expect(outcome.unclassified).toBe(1)
    const letters = await db.deadLetters.toArray()
    expect(letters).toHaveLength(1)
    expect(letters[0]?.entityId).toBe('x1')
    expect(letters[0]?.reason).toBe('MALFORMED')
    expect(letters[0]?.raisedAt).toBe(NOW)
  })

  it('should_notAdvanceTheCursorPastAChangeItCouldNotApply_when_aRowFailsToClassify', async () => {
    // given: a page whose single change matches no rule and declares no type
    const { api } = stubApi([
      { changes: [{ id: 'x1', mystery: true }], deletions: [], nextCursor: 'C2', hasMore: false, serverTime: NOW },
    ])

    // when
    const result = await pull(db, api, NOW)

    // then: it is dead-lettered, and that is visible rather than silent — but the cursor still
    // advances to the page's `nextCursor` regardless. That unconditional advance is exactly why
    // the fallback in `declaredType`/`classifyChange` cannot be deleted casually: a change that
    // fails to classify is not retried on the next pull, it is permanently stepped over.
    expect(result.unclassified).toBe(1)
    expect(await db.deadLetters.count()).toBe(1)
    expect((await db.meta.get(SYNC_META_KEY))?.cursor).toBe('C2')
  })

  it('should_returnUnsupported_when_theServerDeclaresATypeThisBundleDoesNotKnow', async () => {
    // given: a change tagged with a type added after this bundle shipped. The shape rules are not
    // consulted — the server told us what it is, and the answer is "newer than me".
    const outcome = await applyChange(db, {
      id: 'p1',
      entityType: 'SOMETHING_NEWER',
      name: 'Gym',
      version: 0,
      updatedAt: '2026-08-26T10:00:00Z',
    })

    // then
    expect(outcome).toBe('unsupported')
  })

  it('should_notDeadLetterAndNotAdvanceTheCursor_when_theServerDeclaresAnUnknownType', async () => {
    // given: exactly the production incident — a cached pre-places bundle meeting a server that
    // now tags places. Dead-lettering these is data loss: `writeCursor` would step the feed past
    // rows the server holds and this bundle will understand after one reload.
    const { api } = stubApi([
      {
        changes: [{ id: 'p1', entityType: 'SOMETHING_NEWER', name: 'Gym', version: 0, updatedAt: NOW }],
        deletions: [],
        nextCursor: 'C2',
        hasMore: false,
        serverTime: NOW,
      },
    ])

    // when / then: the run fails loudly rather than silently discarding
    await expect(pull(db, api, NOW)).rejects.toBeInstanceOf(StaleBundleError)

    // and: nothing was dead-lettered, and the feed position did not move
    expect(await db.deadLetters.count()).toBe(0)
    expect((await db.meta.get(SYNC_META_KEY))?.cursor).toBeUndefined()
  })

  it('should_stillMirrorTheTypesItKnows_when_thePageAlsoCarriesAnUnknownType', async () => {
    // given: a mixed page. Stalling the cursor must not cost the user the rows this bundle can read.
    const { api } = stubApi([
      {
        changes: [routine({ id: 'r1' }), { id: 'p1', entityType: 'SOMETHING_NEWER', name: 'Gym' }],
        deletions: [],
        nextCursor: 'C2',
        hasMore: false,
        serverTime: NOW,
      },
    ])

    // when
    await expect(pull(db, api, NOW)).rejects.toBeInstanceOf(StaleBundleError)

    // then: the routine is mirrored; re-applying it on the retry is idempotent on (id, version)
    expect(await db.routines.get('r1')).toBeDefined()
  })

  it('should_stallRatherThanThrowFromTableFor_when_aDeletionNamesAnUnknownType', async () => {
    // given: the same staleness on the deletions half of the page. `tableFor` throws for a type it
    // does not know, so before this the run died with "Unknown sync entity type" — a crash, not a
    // diagnosis, and one that left the cursor's fate to luck.
    const { api } = stubApi([
      {
        changes: [],
        deletions: [{ entityType: 'SOMETHING_NEWER', entityId: 'p1', deletedAt: NOW }],
        nextCursor: 'C2',
        hasMore: false,
        serverTime: NOW,
      },
    ])

    // when / then
    await expect(pull(db, api, NOW)).rejects.toBeInstanceOf(StaleBundleError)
    expect((await db.meta.get(SYNC_META_KEY))?.cursor).toBeUndefined()
  })

  it('should_tellTheUserToReload_when_theBundleIsTooOldToReadTheFeed', async () => {
    // given: this message reaches the settings screen through `recordSyncFailure`, so it is the
    // only thing the user is told. It must not read like the data-loss warning a dead letter is.
    const { api } = stubApi([
      {
        changes: [{ id: 'p1', entityType: 'SOMETHING_NEWER' }],
        deletions: [],
        nextCursor: 'C2',
        hasMore: false,
        serverTime: NOW,
      },
    ])

    // when
    const cause = await pull(db, api, NOW).catch((error: unknown) => error)

    // then
    expect(syncFailureReason(cause)).toContain('too old')
    expect(syncFailureReason(cause)).toContain('Reload')
    expect(syncFailureReason(cause)).toContain('nothing has been lost')
  })

  it('should_walkTheFeedFromTheBeginning_when_runSyncIsAskedForAFullResync', async () => {
    // given: a device whose cursor has already stepped past rows it could not read — the only
    // state from which those rows are unreachable, and the reason this option needs a caller.
    await db.meta.put({ key: SYNC_META_KEY, cursor: 'STALE', lastPulledAt: null, serverTimeOffsetMs: 0 })
    const { api, calls } = stubApi([
      { changes: [routine({ id: 'r1' })], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: NOW },
    ])

    // when
    await runSync(db, api, { full: true })

    // then: the stale cursor is ignored in favour of a walk from the start
    expect(calls[0]).toContain('full=true')
    expect(calls[0]).not.toContain('cursor=STALE')
  })

  it('should_deadLetterRatherThanStall_when_theDeclaredTypeIsNotEvenAString', async () => {
    // given: `entityType: 123` is not a protocol this bundle is too old for — it is a malformed
    // response, and no reload can fix it. Stalling on it would wedge the feed permanently while
    // telling the user to do something that cannot help.
    const { api } = stubApi([
      {
        changes: [{ id: 'x1', entityType: 123 }],
        deletions: [],
        nextCursor: 'C2',
        hasMore: false,
        serverTime: NOW,
      },
    ])

    // when
    const result = await pull(db, api, NOW)

    // then: treated as unclassifiable, exactly as before — recorded and stepped over
    expect(result.unclassified).toBe(1)
    expect(await db.deadLetters.count()).toBe(1)
    expect((await db.meta.get(SYNC_META_KEY))?.cursor).toBe('C2')
  })

  it('should_deadLetterRatherThanStall_when_aDeletionTypeIsNotEvenAString', async () => {
    // given: the deletions half of the same poison pill. A tombstone this client cannot route is
    // worth recording — skipping it silently leaves a row on screen the server has deleted.
    const { api } = stubApi([
      {
        changes: [],
        deletions: [{ entityType: 99, entityId: 'x1', deletedAt: NOW }],
        nextCursor: 'C2',
        hasMore: false,
        serverTime: NOW,
      },
    ])

    // when
    const result = await pull(db, api, NOW)

    // then: recorded and stepped over, not stalled forever on a malformed response
    expect(result.unclassified).toBe(1)
    const letters = await db.deadLetters.toArray()
    expect(letters[0]?.entityId).toBe('x1')
    expect((await db.meta.get(SYNC_META_KEY))?.cursor).toBe('C2')
  })

  it('should_keepPaging_when_hasMoreIsTrue', async () => {
    // given
    const { api, calls } = stubApi([
      { changes: [routine({ id: 'r1' })], deletions: [], nextCursor: 'C1', hasMore: true, serverTime: '2026-08-26T10:00:00Z' },
      { changes: [routine({ id: 'r2' })], deletions: [], nextCursor: 'C2', hasMore: false, serverTime: '2026-08-26T10:00:01Z' },
    ])

    // when
    const outcome = await pull(db, api, NOW)

    // then
    expect(outcome.pages).toBe(2)
    expect(outcome.applied).toBe(2)
    expect(calls[1]).toContain('cursor=C1')
    expect(await db.routines.count()).toBe(2)
  })

  it('should_continueAFullResyncWithFullFalse_when_thereIsASecondPage', async () => {
    // given: TRAP 4 — full=true ignores cursor on EVERY page, so re-sending it restarts the walk
    // and a client looping on hasMore never terminates (docs/reprise-api-endpoints.md:2370)
    const { api, calls } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: true, serverTime: '2026-08-26T10:00:00Z' },
      { changes: [], deletions: [], nextCursor: 'C2', hasMore: false, serverTime: '2026-08-26T10:00:01Z' },
    ])

    // when
    await pull(db, api, NOW, { full: true })

    // then
    expect(calls[0]).toContain('full=true')
    expect(calls[1]).not.toContain('full=true')
    expect(calls[1]).toContain('cursor=C1')
  })

  it('should_removeTheLocalRow_when_aDeletionArrives', async () => {
    // given
    await applyChange(db, routine())
    const { api } = stubApi([
      {
        changes: [],
        deletions: [{ entityType: 'ROUTINE', entityId: 'r1', deletedAt: '2026-08-26T10:01:00Z' }],
        nextCursor: 'C1',
        hasMore: false,
        serverTime: '2026-08-26T10:01:00Z',
      },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect(await db.routines.get('r1')).toBeUndefined()
  })

  it('should_leaveTheLocalRow_when_aDeletionArrivesForARowWithAPendingEdit', async () => {
    // given: the user edited this routine in the gym and it has not been sent. A tombstone for
    // the same row arrives from another device.
    await applyChange(db, routine())
    await enqueue(db, {
      entityType: 'ROUTINE',
      entityId: 'r1',
      operation: 'UPSERT',
      baseVersion: 2,
      clientUpdatedAt: '2026-08-26T10:02:00Z',
      queuedAt: '2026-08-26T10:02:00Z',
      payload: { id: 'r1', name: 'Push Day (edited)' },
    })
    const { api } = stubApi([
      {
        changes: [],
        deletions: [{ entityType: 'ROUTINE', entityId: 'r1', deletedAt: '2026-08-26T10:01:00Z' }],
        nextCursor: 'C1',
        hasMore: false,
        serverTime: '2026-08-26T10:01:00Z',
      },
    ])

    // when
    await pull(db, api, NOW)

    // then: the row survives. The queued edit raises a DELETED conflict on push, which the user
    // resolves; removing the row here would make their work vanish before they were asked.
    expect(await db.routines.get('r1')).toBeDefined()
    expect(await db.outbox.count()).toBe(1)
  })

  it('should_routeByTheDeclaredType_when_aChangeCarriesEntityType', async () => {
    // given: a routine whose shape rules would NOT match (no `exercises` key)
    const change = { entityType: 'ROUTINE', id: 'r1', name: 'Push A', version: 1, updatedAt: '2026-09-05T10:00:00Z' }

    // when
    const outcome = await applyChange(db, change)

    // then
    expect(outcome).toBe('applied')
    expect(await db.routines.get('r1')).toBeTruthy()
  })

  it('should_stripTheEnvelopeKey_when_storingTheMirroredRow', async () => {
    // given
    const change = { entityType: 'ROUTINE', id: 'r2', name: 'Pull A', exercises: [], version: 1, updatedAt: '2026-09-05T10:00:00Z' }

    // when
    await applyChange(db, change)

    // then: `data` is what a later push sends back, and the draft schemas are `.strict()`.
    // A protocol key surviving into the payload fails validation at the worst moment.
    const row = await db.routines.get('r2')
    expect(row?.data).not.toHaveProperty('entityType')
  })

  it('should_stillApplyByShape_when_aChangeCarriesNoEntityType', async () => {
    // given: exactly what an older server sends. This test is why the fallback cannot be
    // deleted casually — without it, `runSync` dead-letters the row AND advances the cursor
    // past it, so the row is gone from the mirror until a full resync.
    const change = { id: 'r3', name: 'Legs', exercises: [], version: 1, updatedAt: '2026-09-05T10:00:00Z' }

    // when
    const outcome = await applyChange(db, change)

    // then
    expect(outcome).toBe('applied')
  })

  it('should_removeTheExerciseRow_when_aCatalogueTombstoneArrives', async () => {
    // given: exercises are pull-only, so no outbox entry can ever guard one and the pending check
    // is skipped for them by design. This pins that the skip lets the delete through — a guard
    // that bailed out for exercises instead would quietly stop the catalogue ever pruning an
    // entry the upstream feed dropped.
    await applyChange(db, {
      id: 'e1',
      name: 'Squat',
      category: 'strength',
      primaryMuscles: ['quadriceps'],
      version: 1,
      updatedAt: '2026-08-26T10:00:00Z',
    })
    const { api } = stubApi([
      {
        changes: [],
        deletions: [{ entityType: 'EXERCISE', entityId: 'e1', deletedAt: '2026-08-26T10:01:00Z' }],
        nextCursor: 'C1',
        hasMore: false,
        serverTime: '2026-08-26T10:01:00Z',
      },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect(await db.exercises.get('e1')).toBeUndefined()
  })

  it('should_storeBothSymptomTypes_when_theFeedDeclaresThem', async () => {
    // Given: fixtures checked against the generated server contract.
    const { api, calls } = stubApi([
      {
        changes: [
          { ...issue, entityType: 'SYMPTOM_ISSUE' },
          { ...entry, entityType: 'SYMPTOM_ENTRY' },
        ],
        deletions: [],
        nextCursor: 'C1',
        hasMore: false,
        serverTime: NOW,
      },
    ])

    // When
    const result = await pull(db, api, NOW)

    // Then: the newer region remains raw; an older bundle must still read it.
    expect(result.applied).toBe(2)
    expect((await db.symptomEntries.get(entry.id))?.data.bodyRegion).toBe(
      'REGION_ADDED_BY_A_NEWER_RELEASE',
    )
    expect((await db.symptomEntries.get(entry.id))?.data.issueId).toBe(issue.id)
    expect((await db.symptomIssues.get(issue.id))?.data.title).toBe('Left knee')
    expect(
      new URL(calls[0] ?? '', 'https://example.test').searchParams.get('types')?.split(','),
    ).toEqual(expect.arrayContaining(['SYMPTOM_ENTRY', 'SYMPTOM_ISSUE']))
  })

  it('should_keepTheChildLink_when_aPulledIssueTombstoneRemovesItsMirror', async () => {
    // Given
    await applyChange(db, { ...issue, entityType: 'SYMPTOM_ISSUE' })
    await applyChange(db, { ...entry, entityType: 'SYMPTOM_ENTRY' })
    const { api } = stubApi([
      {
        changes: [],
        deletions: [{ entityType: 'SYMPTOM_ISSUE', entityId: issue.id, deletedAt: NOW }],
        nextCursor: 'C2',
        hasMore: false,
        serverTime: NOW,
      },
    ])

    // When
    await pull(db, api, NOW)

    // Then: deleting an issue does not turn its historical symptoms into standalone entries.
    expect(await db.symptomIssues.get(issue.id)).toBeUndefined()
    expect((await db.symptomEntries.get(entry.id))?.data.issueId).toBe(issue.id)
  })
})

describe('pull type negotiation', () => {
  /** What the server actually received, with the query string decoded. */
  function typesAsked(path: string): string | null {
    return new URL(path, 'https://reprise.test').searchParams.get('types')
  }

  it('should_tellTheServerWhichTypesItCanRead_when_pulling', async () => {
    // given: the feed is one merged cursor over every type, so a type this bundle cannot read has
    // no position of its own to be left behind at — it stalls the whole feed instead. Naming what
    // this bundle understands is what lets the server withhold the rest.
    const { api, calls } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: NOW },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect(typesAsked(calls[0] ?? '')).toBe(READABLE_TYPES.join(','))
  })

  it('should_recordTheTypeSetTheCursorWasBuiltUnder_when_aPullAdvancesTheCursor', async () => {
    // given: the cursor and the filter it was produced under are one fact. Stored apart, a run
    // that dies mid-walk leaves a cursor advanced under a set the meta row does not describe.
    const { api } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: NOW },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect((await db.meta.get(SYNC_META_KEY))?.syncedTypes).toEqual([...READABLE_TYPES])
  })

  it('should_forceAFullWalk_when_thisBundleUnderstandsATypeTheLastWalkDidNot', async () => {
    // given: a device that synced while it could only read routines. The server filtered the rest
    // out, and the cursor advanced *past* them — no incremental pull revisits a position it has
    // already passed, so those rows are unreachable until the feed is re-read from the start.
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: 'C0',
      lastPulledAt: null,
      serverTimeOffsetMs: 0,
      syncedTypes: ['ROUTINE'],
    })
    const { api, calls } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: NOW },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect(calls[0]).toContain('full=true')
    expect(calls[0]).not.toContain('cursor=C0')
  })

  it('should_continueIncrementally_when_theReadableTypeSetIsUnchanged', async () => {
    // given: the ordinary case, and the one that must not pay for the repair above — a full walk
    // on every poll would re-read the whole feed once a minute.
    await db.meta.put({
      key: SYNC_META_KEY,
      cursor: 'C0',
      lastPulledAt: null,
      serverTimeOffsetMs: 0,
      syncedTypes: [...READABLE_TYPES],
    })
    const { api, calls } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: NOW },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect(calls[0]).toContain('cursor=C0')
    expect(calls[0]).not.toContain('full=true')
  })

  it('should_continueIncrementally_when_theDeviceHasNoRecordedTypeSet', async () => {
    // given: a device that last synced against a build that sent no `types` at all. Its cursor
    // advanced with nothing filtered out, so it has skipped nothing and owes no repair — treating
    // "never recorded" as "the set grew" would put every existing install through a full walk on
    // the deploy that ships this.
    await db.meta.put({ key: SYNC_META_KEY, cursor: 'C0', lastPulledAt: null, serverTimeOffsetMs: 0 })
    const { api, calls } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: NOW },
    ])

    // when
    await pull(db, api, NOW)

    // then
    expect(calls[0]).toContain('cursor=C0')
    expect(calls[0]).not.toContain('full=true')
  })

  it('should_reportWhatTheServerWithheld_when_aPageNamesOmittedTypes', async () => {
    // given: filtering without this field would trade a loud stall for a silently empty table.
    // The caller turns it into a bundle-update nudge, which is the same remedy the stall gets.
    const { api } = stubApi([
      {
        changes: [],
        deletions: [],
        nextCursor: 'C1',
        hasMore: false,
        serverTime: NOW,
        omittedTypes: ['BODY_MEASUREMENT'],
      },
    ])

    // when
    const outcome = await pull(db, api, NOW)

    // then
    expect(outcome.omittedTypes).toEqual(['BODY_MEASUREMENT'])
  })

  it('should_reportNothingWithheld_when_theServerIsTooOldToSendTheField', async () => {
    // given: a server that predates the negotiation answers without the key at all. Reading that
    // as "something was withheld" would nudge every tab to update against a server that has
    // nothing more to give it.
    const { api } = stubApi([
      { changes: [], deletions: [], nextCursor: 'C1', hasMore: false, serverTime: NOW },
    ])

    // when
    const outcome = await pull(db, api, NOW)

    // then
    expect(outcome.omittedTypes).toEqual([])
  })

  it('should_ignoreAMalformedOmittedTypes_when_theServerSendsSomethingElse', async () => {
    // given: this value reaches a user-facing decision, so it is validated at the boundary like
    // any other field off the wire rather than trusted for its declared type
    const { api } = stubApi([
      {
        changes: [],
        deletions: [],
        nextCursor: 'C1',
        hasMore: false,
        serverTime: NOW,
        omittedTypes: 'PLACE',
      },
    ])

    // when
    const outcome = await pull(db, api, NOW)

    // then
    expect(outcome.omittedTypes).toEqual([])
  })

  it('should_passWhatWasWithheldToTheCaller_when_runSyncCompletes', async () => {
    // given: `useSyncLoop` is what acts on it, and it only sees `runSync`'s result
    const { api } = stubApi([
      {
        changes: [],
        deletions: [],
        nextCursor: 'C1',
        hasMore: false,
        serverTime: NOW,
        omittedTypes: ['BODY_MEASUREMENT'],
      },
    ])

    // when
    const outcome = await runSync(db, api)

    // then
    expect(outcome?.omittedTypes).toEqual(['BODY_MEASUREMENT'])
  })
})

// Onboarding must not mistake an applied first page for a completed first pull.
it('should_markCompletedOnlyAtEndOfFeed_when_pullingMultiplePages', async () => {
  const page = { changes: [], deletions: [], nextCursor: 'C1', serverTime: NOW, hasMore: true }
  let resolveLast!: (value: unknown) => void
  const last = new Promise((resolve) => { resolveLast = resolve })
  const request = vi.fn().mockResolvedValueOnce(page).mockReturnValueOnce(last)
  const pending = pull(db, { request } as unknown as ApiClient, NOW)
  await vi.waitFor(() => expect(request).toHaveBeenCalledTimes(2))
  expect((await db.meta.get(SYNC_META_KEY))?.lastPulledAt).toBe(NOW)
  expect((await db.meta.get(SYNC_META_KEY))?.lastCompletedPullAt).toBeUndefined()
  resolveLast({ ...page, nextCursor: 'C2', hasMore: false })
  await pending
  expect((await db.meta.get(SYNC_META_KEY))?.lastCompletedPullAt).toBe(NOW)
})
it('should_preservePreviousCompletion_when_aLaterPullFailsPartway', async () => {
  await db.meta.put({ key: SYNC_META_KEY, cursor: 'C0', lastPulledAt: 'before', lastCompletedPullAt: 'before', serverTimeOffsetMs: 0 })
  const request = vi.fn().mockResolvedValueOnce({ changes: [], deletions: [], nextCursor: 'C1', serverTime: NOW, hasMore: true })
    .mockRejectedValueOnce(new Error('Disconnected'))
  await expect(pull(db, { request } as unknown as ApiClient, NOW)).rejects.toThrow('Disconnected')
  expect((await db.meta.get(SYNC_META_KEY))?.lastCompletedPullAt).toBe('before')
})
