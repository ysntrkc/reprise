import { beforeEach, describe, expect, it } from 'vitest'
import { RepriseDb } from '../../db/schema'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { parseMirroredSession, safeParseMirroredSession } from './mirror'
import { createSession, updateSession } from './writes'

let db: RepriseDb

beforeEach(async () => {
  db = new RepriseDb(`test-${crypto.randomUUID()}`)
  await db.open()
})

const NOW = '2026-08-31T10:00:00Z'
const SESSION_ID = '018f0000-0000-7000-8000-000000000001'
const EXERCISE_ID = '018f0000-0000-7000-8000-000000000002'
const SET_ID = '018f0000-0000-7000-8000-000000000003'
const PLACE_ID = '018f0000-0000-7000-8000-0000000000aa'

/**
 * A `WorkoutSessionResponse` exactly as it reaches the mirror: `db/sync.ts`'s `toRow` stores the
 * server payload verbatim as `data`, and `default-property-inclusion: non_null` means every null
 * field is simply *absent* rather than present-and-null. So this fixture omits keys instead of
 * setting them to null — that omission is the whole defect, and a fixture that spelled them
 * `null` would test nothing.
 *
 * It also carries `id`, `version` and `updatedAt`, which the response has and `SessionDraft` does
 * not: those three live on the row envelope the mirror maintains, not in the draft.
 */
const pulledPayload = (): Record<string, unknown> => ({
  id: SESSION_ID,
  version: 3,
  updatedAt: '2026-08-31T09:00:00Z',
  performedOn: '2026-08-31',
  status: 'DRAFT',
  exercises: [
    {
      id: EXERCISE_ID,
      // A by-name entry: `exerciseId` is null server-side and so is simply absent here. BR-01
      // requires one of the two names, so an entry carrying neither is a shape the server can
      // never send — the CHECK constraint refuses it — and a fixture built that way would be
      // testing the parse against data that does not exist.
      customName: 'Pull-up',
      orderIndex: 0,
      kind: 'STRENGTH',
      bodyweight: false,
      sets: [
        {
          id: SET_ID,
          setIndex: 0,
          setType: 'WORKING',
          perSide: false,
          completed: false,
        },
      ],
    },
  ],
})

describe('parseMirroredSession', () => {
  it('should_keepThePlaceId_when_aPulledSessionCarriesOne', () => {
    // The server sends placeId since the enum cutover. A non-strict parse drops what it does not
    // model, so an unmodelled placeId does not fail — it vanishes, and the session comes back
    // looking like one logged nowhere.
    const draft = parseMirroredSession({ ...pulledPayload(), placeId: PLACE_ID })
    expect(draft.placeId).toBe(PLACE_ID)
  })

  it('should_coerceEveryOmittedNullableToNull_when_theRowCameFromTheServer', () => {
    // given: a pulled payload whose nullable fields are absent, not null
    // when
    const draft = parseMirroredSession(pulledPayload())

    // then: absent becomes null, so every `=== null` guard downstream reads what it expects
    expect(draft.placeId).toBeNull()
    expect(draft.startedAt).toBeNull()
    expect(draft.completedAt).toBeNull()
    expect(draft.durationSeconds).toBeNull()
    expect(draft.perceivedEffort).toBeNull()
    expect(draft.note).toBeNull()
    expect(draft.routineId).toBeNull()
  })

  it('should_dropTheEnvelopeKeys_when_theRowCameFromTheServer', () => {
    // given / when
    const draft = parseMirroredSession(pulledPayload())

    // then: `id`, `version` and `updatedAt` belong to the row, not the draft. Left in, they are
    // written straight back into the outbox payload as fields the write DTO never declared.
    expect('id' in draft).toBe(false)
    expect('version' in draft).toBe(false)
    expect('updatedAt' in draft).toBe(false)
  })

  it('should_coerceTheNestedNullables_when_theRowCameFromTheServer', () => {
    // given / when
    const exercise = parseMirroredSession(pulledPayload()).exercises[0]!
    const set = exercise.sets[0]!

    // then: the same omission runs all the way down the aggregate
    expect(exercise.exerciseId).toBeNull()
    // The name it does carry survives — a by-name entry is the case that rendered blank before.
    expect(exercise.customName).toBe('Pull-up')
    expect(exercise.supersetGroup).toBeNull()
    expect(exercise.targetSets).toBeNull()
    expect(exercise.targetSetReps).toBeNull()
    expect(exercise.targetRestSeconds).toBeNull()
    // Both effort fields absent means the set carries neither — not "carries both", which is what
    // `validate.ts`'s refinement concluded when it compared two `undefined`s against `null`.
    expect(set.rir).toBeNull()
    expect(set.rpe).toBeNull()
    expect(set.reps).toBeNull()
    expect(set.weightKg).toBeNull()
  })

  it('should_preserveTargetSetReps_when_presentInMirroredRowAndWrittenBack', async () => {
    const payload = pulledPayload()
    ;(payload.exercises as Array<Record<string, unknown>>)[0]!.targetSetReps = ['12', '10', '8']
    await db.workoutSessions.put({
      id: SESSION_ID,
      version: 3,
      updatedAt: '2026-08-31T09:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: payload,
    })
    const row = (await db.workoutSessions.get(SESSION_ID))!
    const draft = parseMirroredSession(row.data)
    expect(draft.exercises[0]?.targetSetReps).toEqual(['12', '10', '8'])

    await updateSession(db, SESSION_ID, draft, NOW, row.version)
    const queued = await db.outbox.get(['WORKOUT_SESSION', SESSION_ID])
    expect(queued).toBeDefined()
    const savedExercise = (queued!.payload as { exercises: Array<{ targetSetReps: string[] }> }).exercises[0]!
    expect(savedExercise.targetSetReps).toEqual(['12', '10', '8'])
  })

  it('should_beAcceptedByTheWritePath_when_aPulledSessionIsEditedAndSaved', async () => {
    // given: the pulled row in the mirror, exactly as `toRow` would have stored it
    await db.workoutSessions.put({
      id: SESSION_ID,
      version: 3,
      updatedAt: '2026-08-31T09:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: pulledPayload(),
    })
    const row = (await db.workoutSessions.get(SESSION_ID))!

    // when: the screen reads it and saves an edit, which is what a user editing a session
    // synced from another device actually does
    const draft = parseMirroredSession(row.data)
    await updateSession(db, SESSION_ID, { ...draft, note: 'edited' }, NOW, row.version)

    // then: it reached the outbox. Before this fix `parseSessionDraft` threw first —
    // `startedAt: undefined` against a `.nullable()` field is "Required" — so a session pulled from
    // the server could not be edited or completed at all.
    const queued = await db.outbox.get(['WORKOUT_SESSION', SESSION_ID])
    expect(queued).toBeDefined()
    expect((queued!.payload as { note: string }).note).toBe('edited')
  })

  it('should_leaveALocallyWrittenDraftUnchanged_when_theRowNeverLeftThisDevice', async () => {
    // given: a row this device wrote itself, whose `data` is already a well-formed draft
    const id = await createSession(
      db,
      {
        performedOn: '2026-08-31',
        placeId: PLACE_ID,
        status: 'DRAFT',
        startedAt: null,
        completedAt: null,
        durationSeconds: null,
        perceivedEffort: null,
        note: 'local',
        routineId: null,
        exercises: [],
      },
      NOW,
    )
    const row = (await db.workoutSessions.get(id))!

    // when
    const draft = parseMirroredSession(row.data)

    // then: the read projection is a no-op on the shape the client already writes, so one
    // parse serves both origins and no caller has to know which it is holding
    expect(draft.placeId).toBe(PLACE_ID)
    expect(draft.note).toBe('local')
    expect(draft.performedOn).toBe('2026-08-31')
  })

  it('should_carryAPendingReopenStamp_when_theRowHasOne', () => {
    // given: a local row written by reopenSession
    const row = { ...pulledPayload(), status: 'DRAFT', completedAt: null, reopenedAt: '2026-08-27T10:00:00Z' }

    // when / then
    expect(parseMirroredSession(row).reopenedAt).toBe('2026-08-27T10:00:00Z')
  })
})

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
const mirrorContract = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../../../contract/session-validation.json'), 'utf8'),
) as { mirror: { name: string; row: Record<string, unknown>; expected: unknown }[] }

describe('contract/session-validation.json mirror cases', () => {
  it.each(mirrorContract.mirror)('$name', ({ row, expected }) => {
    // Given / When
    const parsed = safeParseMirroredSession(row)

    // Then
    expect(parsed).toEqual(expected)
  })
})
