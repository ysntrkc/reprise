import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerLogSymptom } from './logSymptom.js'

const CHOSEN_ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4aaa'
const SQUAT = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4bbb'
const UUIDV7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })
const CREATED = { id: CHOSEN_ID, occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 4, description: 'ache', version: 0 }
const base = { occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 4, description: 'ache' }

const setup = (respond: (url: string, init?: RequestInit) => Response = () => json(CREATED, 201), hasExercisesRead = true) =>
  harness((server, client) => { registerLogSymptom(server, client, hasExercisesRead) }, respond)

describe('log_symptom', () => {
  it('should_previewTheExactBodyAndSendNothing_when_dryRunIsDefault', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const text = textOf(await client.callTool({ name: 'log_symptom', arguments: base }))
    // Then
    expect(fetchFn).not.toHaveBeenCalled()
    expect(text.startsWith('Preview — nothing has been saved.')).toBe(true)
    expect(text).toContain('Symptom 2026-10-03, KNEE_LEFT, severity 4')
    expect(text).toContain('Description: ache')
    const generated = /Entry id: (\S+)/.exec(text)?.[1] ?? ''
    expect(generated).toMatch(UUIDV7)
    expect(text).toContain('This health record will be stored, encrypted, in your Reprise symptom diary, and your phone shows it after its next sync.')
    expect(text).toContain(`To save, call log_symptom again with the same arguments plus dryRun: false, id: "${generated}"`)
  })

  it('should_postOnceWithThePreviewedId_when_confirmed', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const text = textOf(await client.callTool({ name: 'log_symptom', arguments: { ...base, dryRun: false, id: CHOSEN_ID } }))
    // Then
    expect(posts()).toEqual([
      expect.objectContaining({
        url: 'http://localhost:8080/api/v1/symptoms',
        method: 'POST',
        body: { id: CHOSEN_ID, occurredOn: '2026-10-03', bodyRegion: 'KNEE_LEFT', severity: 4, description: 'ache' },
      }),
    ])
    expect(text).toContain('Saved.')
    expect(text).toContain(`2026-10-03 KNEE_LEFT severity 4 — ache (id ${CHOSEN_ID})`)
  })

  it('should_sendTheResolvedExerciseId_when_givenAUniqueName', async () => {
    // Given
    const { client, requested, posts } = await setup((url) =>
      url.includes('/exercises') ? json({ items: [{ id: SQUAT, name: 'Back Squat' }], hasMore: false }) : json(CREATED, 201),
    )
    // When
    const text = textOf(await client.callTool({ name: 'log_symptom', arguments: { ...base, exerciseName: 'back squat' } }))
    // Then: the preview names it; nothing was posted
    expect(text).toContain(`Exercise: Back Squat (id ${SQUAT})`)
    expect(text).toContain(`exerciseId: "${SQUAT}" in place of exerciseName`)
    expect(posts()).toEqual([])
    const id = /Entry id: (\S+)/.exec(text)?.[1] ?? ''
    // When: confirmed
    await client.callTool({ name: 'log_symptom', arguments: { ...base, exerciseId: SQUAT, dryRun: false, id } })
    // Then
    expect(posts()[0]?.body).toEqual(expect.objectContaining({ relatedExerciseId: SQUAT }))
    expect(requested().filter((u) => u.includes('/exercises'))).toHaveLength(1)
  })

  it('should_returnCandidatesAndSendNothing_when_theNameIsAmbiguous', async () => {
    // Given
    const { client, posts } = await setup((url) =>
      url.includes('/exercises') ? json({ items: [{ id: SQUAT, name: 'Squat' }, { id: CHOSEN_ID, name: 'Squat' }], hasMore: false }) : json(CREATED, 201),
    )
    // When
    const result = await client.callTool({ name: 'log_symptom', arguments: { ...base, exerciseName: 'Squat', dryRun: false, id: CHOSEN_ID } })
    // Then
    expect(textOf(result)).toContain('Several exercises are named "Squat"')
    expect(posts()).toEqual([])
  })

  it('should_sayItMayHaveBeenSaved_when_theIdIsADuplicate', async () => {
    // Given
    const { client } = await setup(() => json({ code: 'DUPLICATE_RESOURCE', status: 409, detail: 'The request conflicts with existing data' }, 409))
    // When
    const result = await client.callTool({ name: 'log_symptom', arguments: { ...base, dryRun: false, id: CHOSEN_ID } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may have been saved')
    expect(textOf(result)).toContain('list_symptoms')
  })

  it('should_showTheServersReason_when_aReferenceIsRefused', async () => {
    // Given
    const detail = 'A referenced session, exercise or issue does not exist or is not visible to this account'
    const { client } = await setup(() => json({ code: 'BUSINESS_RULE_VIOLATION', status: 422, detail }, 422))
    // When
    const result = await client.callTool({ name: 'log_symptom', arguments: { ...base, issueId: SQUAT, dryRun: false, id: CHOSEN_ID } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain(detail)
  })

  it('should_refuseDryRunFalse_when_idIsOmitted', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const isRejected = await rejected(client, 'log_symptom', { ...base, dryRun: false })
    // Then
    expect(isRejected).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_previewAndConfirmWithGeneratedId_when_roundTrip', async () => {
    // Given
    const issueId = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4ccc'
    const relatedSessionId = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4ddd'
    const args = { ...base, issueId, relatedSessionId, customExerciseName: 'Sled push' }
    const { client, posts } = await setup()
    // When
    const previewText = textOf(await client.callTool({ name: 'log_symptom', arguments: args }))
    const id = /Entry id: (\S+)/.exec(previewText)?.[1] ?? ''
    await client.callTool({ name: 'log_symptom', arguments: { ...args, dryRun: false, id } })
    // Then
    expect(posts()).toHaveLength(1)
    expect(posts()[0]?.body).toEqual({
      id,
      occurredOn: base.occurredOn,
      bodyRegion: base.bodyRegion,
      severity: base.severity,
      description: base.description,
      issueId,
      relatedSessionId,
      customExerciseName: 'Sled push',
    })
  })
})
