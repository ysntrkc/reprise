import { describe, expect, it } from 'vitest'
import type { components } from '../api/types.js'
import {
  formatCompletionPreview,
  formatMeasurementPreview,
  formatMeasurementWrite,
  formatRoutineDraftPreview,
  formatSessionPreview,
  formatSessionWrite,
  formatUpdatePreview,
  type ResolvedLabels,
} from './writes.js'

type Payload = components['schemas']['CreateSessionRequest']

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'
const EX1 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a01'
const EX2 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a02'
const PLACE = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a03'

const payload: Payload = {
  id: ID,
  performedOn: '2026-09-29',
  status: 'COMPLETED',
  completedAt: '2026-09-29T10:30:00.000Z',
  placeId: PLACE,
  exercises: [
    {
      exerciseId: EX1,
      orderIndex: 0,
      kind: 'STRENGTH',
      sets: [
        { setIndex: 0, setType: 'WARMUP', reps: 10, weightKg: 40 },
        { setIndex: 1, setType: 'WORKING', reps: 5, weightKg: 100, perSide: true, rir: 2, note: 'felt good' },
      ],
    },
    { exerciseId: EX2, orderIndex: 1, sets: [{ setIndex: 0, durationSeconds: 60, rpe: 8.5, restSeconds: 90 }] },
  ],
}
const labels: ResolvedLabels = {
  place: { id: PLACE, name: 'Home gym' },
  exercises: [{ id: EX1, name: 'Bench Press' }, { id: EX2, name: 'Plank' }],
}

describe('formatSessionPreview', () => {
  it('should_showEverythingTheWriteWillSend_when_previewing', () => {
    // Given / When
    const text = formatSessionPreview(payload, labels)
    // Then
    expect(text.startsWith('Preview — nothing has been saved.')).toBe(true)
    expect(text).toContain('2026-09-29')
    expect(text).toContain('COMPLETED')
    expect(text).toContain(`Home gym (id ${PLACE})`)
    expect(text).toContain(`Bench Press (id ${EX1})`)
    expect(text).toContain(`Plank (id ${EX2})`)
    expect(text).toContain('STRENGTH')
    expect(text).toContain('kind set by the server')
    expect(text).toContain('WARMUP')
    expect(text).toContain('10 x 40 kg')
    expect(text).toContain('5 x 100 kg per side')
    expect(text).toContain('RIR: 2')
    expect(text).toContain('RPE: 8.5')
    expect(text).toContain('felt good')
    expect(text).toContain('60 s')
    expect(text).toContain('rest 90 s')
    expect(text).toContain(`Session id: ${ID}`)
    expect(text).toContain('Completed at: 2026-09-29T10:30:00.000Z')
    expect(text).toContain('Version, timestamps and ordering are set by the server on write.')
  })

  it('should_endWithTheExactFollowUp_when_previewing', () => {
    // Given / When
    const text = formatSessionPreview({ ...payload, completedAt: undefined }, labels)
    // Then
    expect(text.trimEnd().endsWith(`To save, call create_workout_session again with the same arguments plus dryRun: false, id: "${ID}"`)).toBe(true)
  })

  it('should_carryCapturedCompletedAtInTheFollowUp_when_oneWasCaptured', () => {
    // Given / When
    const text = formatSessionPreview(payload, labels, '2026-09-29T10:30:00.000Z')
    // Then
    expect(text.trimEnd().endsWith(`dryRun: false, id: "${ID}", completedAt: "2026-09-29T10:30:00.000Z"`)).toBe(true)
  })

  it('should_sayNoPlace_when_noneIsGiven', () => {
    // Given / When
    const text = formatSessionPreview({ ...payload, placeId: undefined }, { exercises: labels.exercises })
    // Then
    expect(text).toContain('no place')
  })

  it('should_showIdOnly_when_aLabelIsNotResolved', () => {
    // Given / When
    const text = formatSessionPreview(payload, { place: { id: PLACE }, exercises: [{ id: EX1 }, { id: EX2 }] })
    // Then
    expect(text).toContain(`Place: id ${PLACE}`)
    expect(text).toContain(`Exercise: id ${EX1}`)
  })
})

describe('formatSessionWrite', () => {
  const response: components['schemas']['WorkoutSessionResponse'] = {
    id: ID,
    performedOn: '2026-09-29',
    status: 'COMPLETED',
    note: 'server-side note',
    version: 3,
    exercises: [{ exerciseId: EX1, customName: 'Bench Press', kind: 'STRENGTH', sets: [{ setIndex: 0, reps: 5, weightKg: 100 }] }],
  }

  it('should_formatOnlyFromTheResponse_when_saved', () => {
    // Given / When
    const text = formatSessionWrite(response)
    // Then
    expect(text.startsWith('Saved.')).toBe(true)
    expect(text).toContain(`id ${ID}`)
    expect(text).toContain('server-side note')
    expect(text).toContain('Bench Press')
    expect(text).toContain('Version 3.')
    expect(text).toContain('The Reprise app shows this after its next sync.')
  })

  it('should_omitVersion_when_theResponseHasNone', () => {
    // Given / When
    const text = formatSessionWrite({ ...response, version: undefined })
    // Then
    expect(text).not.toContain('Version')
  })
})

describe('formatRoutineDraftPreview', () => {
  const draft: components['schemas']['WorkoutSessionResponse'] = {
    id: ID,
    routineId: EX1,
    performedOn: '2026-09-29',
    status: 'DRAFT',
    note: 'from the server',
    exercises: [{ exerciseId: EX1, customName: 'Bench Press', sets: [{ setIndex: 0, reps: 5, weightKg: 100 }] }],
  }

  it('should_headTheServerDraftAndEndWithTheFollowUp_when_previewing', () => {
    // Given / When
    const text = formatRoutineDraftPreview(draft, 'FOLLOW UP')
    // Then
    expect(text.startsWith('Preview — nothing has been saved (composed by the server).')).toBe(true)
    expect(text).toContain('from the server')
    expect(text).toContain('5 x 100 kg')
    expect(text.trimEnd().endsWith('FOLLOW UP')).toBe(true)
  })
})

describe('formatCompletionPreview', () => {
  const session: components['schemas']['WorkoutSessionResponse'] = {
    id: ID,
    performedOn: '2026-09-29',
    status: 'DRAFT',
    version: 3,
    exercises: [{ exerciseId: EX1 }],
  }

  it('should_describeTheCompletionAndCarryTheFollowUp_when_aDraft', () => {
    // Given / When
    const text = formatCompletionPreview(session, 7, 'FOLLOW UP')
    // Then
    expect(text).toContain('2026-09-29')
    expect(text).toContain('DRAFT')
    expect(text).toContain('version 3')
    expect(text).toContain('1 exercise')
    expect(text).not.toContain('1 exercises')
    expect(text).toContain('Perceived effort: 7')
    expect(text.trimEnd().endsWith('FOLLOW UP')).toBe(true)
  })

  it('should_refuseWithoutFollowUp_when_alreadyCompleted', () => {
    // Given / When
    const text = formatCompletionPreview({ ...session, status: 'COMPLETED' }, undefined, 'FOLLOW UP')
    // Then
    expect(text).toContain('not possible')
    expect(text).not.toContain('FOLLOW UP')
  })

  it('should_showAnUnknownVersion_when_theServerOmitsIt', () => {
    // Given / When
    const text = formatCompletionPreview({ ...session, version: undefined, exercises: undefined }, undefined, 'FOLLOW UP')
    // Then
    expect(text).toContain('version unknown')
  })
})

describe('formatMeasurementPreview', () => {
  const measurement = { id: ID, measuredOn: '2026-09-29', weightKg: 80.5, bodyFatPercent: 18.5, waistCm: 82, note: 'morning' }

  it('should_listEveryGivenValueWithItsUnit_when_previewing', () => {
    // Given / When
    const text = formatMeasurementPreview(measurement)
    // Then
    expect(text.split('\n')[0]).toBe('Preview — nothing has been saved.')
    expect(text).toContain('2026-09-29')
    expect(text).toContain('80.5 kg')
    expect(text).toContain('18.5%')
    expect(text).toContain('82 cm')
    expect(text).toContain('morning')
    expect(text).not.toContain('chest')
    expect(text).toContain(`Measurement id: ${ID}`)
    expect(text).toContain('Version and timestamps are set by the server on write.')
    expect(text.split('\n').at(-1)).toBe(`To save, call log_body_measurement again with the same arguments plus dryRun: false, id: "${ID}"`)
  })
})

describe('formatMeasurementWrite', () => {
  it('should_buildOnlyFromTheResponse_when_saved', () => {
    // Given
    const response = { id: ID, measuredOn: '2026-09-29', weightKg: 80.4, thighCm: 55.5, neckCm: 38, version: 3 }
    // When
    const text = formatMeasurementWrite(response)
    // Then
    expect(text.split('\n')[0]).toBe('Saved.')
    expect(text).toContain(`2026-09-29 (id ${ID})`)
    expect(text).toContain('80.4 kg')
    expect(text).toContain('55.5 cm')
    expect(text).toContain('38 cm')
    expect(text).toContain('Version 3.')
    expect(text.split('\n').at(-1)).toBe('The Reprise app shows this after its next sync.')
  })

  it('should_omitTheVersionLine_when_theServerSendsNone', () => {
    // Given / When
    const text = formatMeasurementWrite({ id: ID, measuredOn: '2026-09-29', weightKg: 80 })
    // Then
    expect(text).not.toContain('Version')
  })
})

describe('formatUpdatePreview', () => {
  it('should_renderNoneForAMissingCurrentValue_when_previewing', () => {
    // Given
    const session = { id: ID, performedOn: '2026-09-29', status: 'COMPLETED' as const, version: 2 }
    // When
    const text = formatUpdatePreview(session, [{ label: 'Place', current: undefined, next: `Gym (id ${PLACE})` }], undefined)
    // Then
    expect(text).toContain(`Place: (none) → Gym (id ${PLACE})`)
    expect(text).toContain('version 2')
    expect(text).not.toContain('Nothing would change.')
  })
})
