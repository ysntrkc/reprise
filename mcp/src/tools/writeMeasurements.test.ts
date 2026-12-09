import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerLogBodyMeasurement } from './writeMeasurements.js'

const CHOSEN_ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4aaa'
const UUIDV7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

type Responder = (url: string, init?: RequestInit) => Response
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

const CREATED = { id: CHOSEN_ID, measuredOn: '2026-09-29', weightKg: 80.4, waistCm: 82, note: 'server note', version: 1 }

const setup = (respond: Responder = () => json(CREATED, 201)) =>
  harness((server, client) => { registerLogBodyMeasurement(server, client) }, respond)

const call = (client: Awaited<ReturnType<typeof setup>>['client'], args: Record<string, unknown>) =>
  client.callTool({ name: 'log_body_measurement', arguments: args })

const base = { measuredOn: '2026-09-29', weightKg: 80.5, waistCm: 82 }

describe('log_body_measurement schema', () => {
  it.each([
    ['weightKg below range', { weightKg: 19.99 }],
    ['weightKg above range', { weightKg: 500.01 }],
    ['weightKg with three decimals', { weightKg: 80.123 }],
    ['bodyFatPercent below range', { bodyFatPercent: 0.9 }],
    ['bodyFatPercent above range', { bodyFatPercent: 75.1 }],
    ['bodyFatPercent with two decimals', { bodyFatPercent: 20.15 }],
    ['waistCm below range', { waistCm: 9.9 }],
    ['waistCm above range', { waistCm: 300.1 }],
    ['waistCm with two decimals', { waistCm: 80.15 }],
    ['chestCm below range', { chestCm: 9.9 }],
    ['chestCm above range', { chestCm: 300.1 }],
    ['chestCm with two decimals', { chestCm: 100.15 }],
    ['hipCm below range', { hipCm: 9.9 }],
    ['hipCm above range', { hipCm: 300.1 }],
    ['hipCm with two decimals', { hipCm: 100.15 }],
    ['armCm below range', { armCm: 9.9 }],
    ['armCm above range', { armCm: 300.1 }],
    ['armCm with two decimals', { armCm: 35.15 }],
    ['thighCm below range', { thighCm: 9.9 }],
    ['thighCm above range', { thighCm: 300.1 }],
    ['thighCm with two decimals', { thighCm: 55.15 }],
    ['neckCm below range', { neckCm: 9.9 }],
    ['neckCm above range', { neckCm: 300.1 }],
    ['neckCm with two decimals', { neckCm: 38.15 }],
    ['note too long', { note: 'x'.repeat(1001) }],
    ['unknown field', { heightCm: 180 }],
    ['bad id', { id: 'not-a-uuid' }],
  ])('should_rejectWithZeroFetch_when_%s', async (_name, extra) => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const failed = await rejected(client, 'log_body_measurement', { ...base, ...extra })
    // Then
    expect(failed).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it.each([
    ['a note alone', { measuredOn: '2026-09-29', note: 'felt lean' }],
    ['no value at all', { measuredOn: '2026-09-29' }],
    ['a missing date', { weightKg: 80 }],
    ['an impossible date', { measuredOn: '2026-02-30', weightKg: 80 }],
  ])('should_rejectWithZeroFetch_when_%s', async (_name, args) => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const failed = await rejected(client, 'log_body_measurement', args)
    // Then
    expect(failed).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_acceptBoundaryValuesAndAllowedPrecision_when_previewing', async () => {
    // Given
    const { client, posts } = await setup()
    const args = {
      measuredOn: '2026-09-29', weightKg: 80.12, bodyFatPercent: 75, waistCm: 10, chestCm: 300, hipCm: 100.5, armCm: 35.1, thighCm: 55, neckCm: 38.9,
      note: 'x'.repeat(1000),
    }
    // When
    const result = await call(client, args)
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(0)
  })

  it('should_acceptTheLowerBounds_when_previewing', async () => {
    // Given
    const { client } = await setup()
    // When
    const weight = await call(client, { measuredOn: '2026-09-29', weightKg: 20 })
    const fat = await call(client, { measuredOn: '2026-09-29', bodyFatPercent: 1 })
    const weightMax = await call(client, { measuredOn: '2026-09-29', weightKg: 500 })
    // Then
    expect([weight.isError, fat.isError, weightMax.isError]).not.toContain(true)
  })

  it('should_notRejectAFutureDateLocally_when_previewing', async () => {
    // Given
    const { client } = await setup()
    // When
    const result = await call(client, { measuredOn: '2999-01-01', weightKg: 80 })
    // Then
    expect(result.isError).not.toBe(true)
  })
})

describe('log_body_measurement preview', () => {
  it('should_sendNoPostAndHandOffAnId_when_dryRunIsDefault', async () => {
    // Given
    const { client, posts, fetchFn } = await setup()
    // When
    const result = await call(client, { ...base, note: 'morning' })
    // Then
    const text = textOf(result)
    expect(result.isError).not.toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
    expect(posts()).toHaveLength(0)
    expect(text).toContain('Preview — nothing has been saved.')
    expect(text).toContain('2026-09-29')
    expect(text).toContain('80.5 kg')
    expect(text).toContain('82 cm')
    expect(text).toContain('morning')
    const id = /Measurement id: (\S+)/.exec(text)?.[1] ?? ''
    expect(id).toMatch(UUIDV7)
    expect(text).toContain(`To save, call log_body_measurement again with the same arguments plus dryRun: false, id: "${id}"`)
  })

  it('should_keepTheGivenId_when_previewingWithOne', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { ...base, id: CHOSEN_ID }))
    // Then
    expect(text).toContain(`Measurement id: ${CHOSEN_ID}`)
    expect(text).toContain(`id: "${CHOSEN_ID}"`)
  })
})

describe('log_body_measurement confirmation', () => {
  it('should_postOnceWithTheExactPayloadAndReuseTheId_when_confirmed', async () => {
    // Given
    const { client, posts } = await setup()
    const preview = textOf(await call(client, { ...base, bodyFatPercent: 18.5, note: 'morning' }))
    const id = /Measurement id: (\S+)/.exec(preview)?.[1] ?? ''
    // When
    const result = await call(client, { ...base, bodyFatPercent: 18.5, note: 'morning', dryRun: false, id })
    // Then
    expect(result.isError).not.toBe(true)
    const sent = posts()
    expect(sent).toHaveLength(1)
    expect(sent[0]?.method).toBe('POST')
    expect(new URL(sent[0]?.url ?? '').pathname).toBe('/api/v1/body-measurements')
    expect(sent[0]?.body).toEqual({ id, measuredOn: '2026-09-29', weightKg: 80.5, bodyFatPercent: 18.5, waistCm: 82, note: 'morning' })
  })

  it('should_generateAnIdAndOmitAbsentValues_when_confirmedWithoutOne', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    await call(client, { measuredOn: '2026-09-29', neckCm: 38, dryRun: false })
    // Then
    const body = posts()[0]?.body as Record<string, unknown>
    expect(body.id).toMatch(UUIDV7)
    expect(body).toEqual({ id: body.id, measuredOn: '2026-09-29', neckCm: 38 })
  })

  it('should_showTheServerValuesVersionAndSyncCue_when_saved', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { ...base, dryRun: false, id: CHOSEN_ID }))
    // Then
    expect(text).toContain('Saved.')
    expect(text).toContain('80.4 kg')
    expect(text).not.toContain('80.5')
    expect(text).toContain('server note')
    expect(text).toContain('Version 1.')
    expect(text).toContain('The Reprise app shows this after its next sync.')
  })

  it('should_neverSayItSaved_when_serverRefusesAFutureDate', async () => {
    // Given
    const { client, posts } = await setup(() => json({ code: 'VALIDATION_FAILED', detail: 'measuredOn must not be in the future' }, 400))
    // When
    const result = await call(client, { measuredOn: '2999-01-01', weightKg: 80, dryRun: false })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).not.toContain('Saved')
    expect(posts()).toHaveLength(1)
  })

  it('should_reportADuplicateId_when_serverAnswers409', async () => {
    // Given
    const { client } = await setup(() => json({ code: 'DUPLICATE_RESOURCE', detail: 'The request conflicts with existing data' }, 409))
    // When
    const result = await call(client, { ...base, dryRun: false, id: CHOSEN_ID })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may have been saved')
  })

  it('should_pointAtTheScope_when_serverAnswers403', async () => {
    // Given
    const { client } = await setup(() => json({ code: 'FORBIDDEN' }, 403))
    // When
    const result = await call(client, { ...base, dryRun: false })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('measurements:write')
  })
})
