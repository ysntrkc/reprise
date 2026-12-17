import { describe, expect, it } from 'vitest'
import { rejected, setup, textOf } from '../testing/harness.js'
import { registerDeleteSymptom, registerUpdateSymptom } from './editSymptoms.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'
const PATH = `http://localhost:8080/api/v1/symptoms/${ID}`
const ROW = { id: ID, version: 3, occurredOn: '2020-03-01', bodyRegion: 'KNEE_LEFT', severity: 4, description: 'sore on stairs' }

describe.each([
  { name: 'update_symptom', register: registerUpdateSymptom, patch: { severity: 0, clearFields: ['description'] }, method: 'PATCH', change: 'Severity: 4 → 0', outcome: 'Updated' },
  { name: 'delete_symptom', register: registerDeleteSymptom, patch: {}, method: 'DELETE', change: 'nothing has been deleted', outcome: 'Deleted' },
])('$name', ({ name, register, patch, method, change, outcome }) => {
  const args = { id: ID, ...patch }
  const confirmArgs = { ...args, dryRun: false, expectedVersion: 3 }

  it('should_showTheCurrentEntryWithoutWriting_when_previewing', async () => {
    const { client, requested, posts } = await setup(register, () => Response.json(ROW))

    const result = await client.callTool({ name, arguments: args })

    expect(result.isError).not.toBe(true)
    expect(textOf(result)).toContain(ROW.description)
    expect(textOf(result)).toContain(change)
    expect(textOf(result)).toContain('expectedVersion: 3')
    expect(requested()).toEqual([PATH])
    expect(posts()).toEqual([])
  })

  it('should_sendOneConditionalWrite_when_confirming', async () => {
    const reply = () => method === 'PATCH' ? Response.json({ ...ROW, version: 4 }) : new Response(null, { status: 204 })
    const { client, requested, posts } = await setup(register, reply)

    const result = await client.callTool({ name, arguments: confirmArgs })

    expect(result.isError).not.toBe(true)
    expect(textOf(result)).toContain(outcome)
    expect(requested()).toEqual([PATH])
    expect(posts()).toEqual([expect.objectContaining({ method, body: method === 'PATCH' ? patch : undefined })])
    expect(posts()[0]?.headers['if-match']).toBe('3')
  })

  it('should_refuseWithoutExpectedVersion_when_confirming', async () => {
    const { client, requested } = await setup(register)
    expect(await rejected(client, name, { ...args, dryRun: false })).toBe(true)
    expect(requested()).toEqual([])
  })

  it('should_nameTheMissingWriteScope_when_theApiRefuses', async () => {
    const { client, requested } = await setup(register, () => Response.json({ code: 'INSUFFICIENT_SCOPE' }, { status: 403 }))

    const result = await client.callTool({ name, arguments: confirmArgs })

    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('symptoms:write')
    expect(requested()).toEqual([PATH])
  })

  it('should_notRetry_when_aWriteReturnsAnUncertainFailure', async () => {
    const { client, requested } = await setup(register, () => Response.json({}, { status: 500 }))

    const result = await client.callTool({ name, arguments: confirmArgs })

    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
    expect(requested()).toEqual([PATH])
  })

  it('should_requireANewPreview_when_confirmingAStaleVersion', async () => {
    const { client, requested, posts } = await setup(register, (_url, init) => init?.method === 'GET'
      ? Response.json({ ...ROW, version: 4 })
      : Response.json({ code: 'VERSION_CONFLICT' }, { status: 409 }))

    const result = await client.callTool({ name, arguments: confirmArgs })

    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('It is now version 4. Preview again')
    expect(requested()).toEqual([PATH, PATH])
    expect(posts()).toHaveLength(1)
  })
})
describe('update_symptom checks', () => {
  it('should_refuseAnEmptyDescription_when_updating', async () => {
    const { client, requested } = await setup(registerUpdateSymptom)

    expect(await rejected(client, 'update_symptom', { id: ID, description: '' })).toBe(true)
    expect(requested()).toEqual([])
  })

  it('should_nameTheFieldToClearWithoutOfferingToApply_when_theMergeWouldLinkBothExerciseKinds', async () => {
    const linked = { ...ROW, relatedExerciseId: '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c' }
    const { client, posts } = await setup(registerUpdateSymptom, () => Response.json(linked))

    const result = await client.callTool({ name: 'update_symptom', arguments: { id: ID, customExerciseName: 'Band pull' } })

    expect(textOf(result)).toContain('clearFields: ["relatedExerciseId"]')
    expect(textOf(result)).not.toContain('expectedVersion: 3')
    expect(posts()).toEqual([])
  })

  it('should_offerToApply_when_theExerciseLinkIsClearedInTheSameCall', async () => {
    const linked = { ...ROW, relatedExerciseId: '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c' }
    const { client } = await setup(registerUpdateSymptom, () => Response.json(linked))

    const result = await client.callTool({
      name: 'update_symptom',
      arguments: { id: ID, customExerciseName: 'Band pull', clearFields: ['relatedExerciseId'] },
    })

    expect(textOf(result)).toContain('expectedVersion: 3')
  })
})
