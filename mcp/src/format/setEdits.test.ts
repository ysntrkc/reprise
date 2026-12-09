import { describe, expect, it } from 'vitest'
import type { components } from '../api/types.js'
import { composeSetEdit } from '../tools/setEdit.js'
import type { SetEditArgs } from '../tools/setEditSchemas.js'
import { formatSetEditPreview } from './setEdits.js'

type Session = components['schemas']['WorkoutSessionResponse']

const S = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e01'
const NOW = Date.parse('2026-10-02T10:00:00Z')
const CONFIRM = 'To apply, call edit_session_sets again with dryRun: false and expectedVersion: 7'
const DRAFT_LINE =
  'This session is still a draft. If it is being logged on a phone, let the phone sync first: unsynced phone edits and this change will conflict, and the app will ask which copy to keep.'

const session = (over: Partial<Session> = {}): Session => ({
  id: S, performedOn: '2026-10-01', status: 'COMPLETED', version: 7,
  exercises: [
    {
      id: 'x1', customName: 'Bench press', orderIndex: 0,
      sets: [
        { id: 'a', setIndex: 0, setType: 'WORKING', reps: 8, weightKg: 80, perSide: false, rir: 2, completed: true },
        { id: 'b', setIndex: 1, setType: 'WORKING', reps: 8, weightKg: 80, perSide: false, repsLabel: '?', completed: true },
        { id: 'c', setIndex: 2, setType: 'WORKING', reps: 5, weightKg: 90, perSide: false, completed: true },
      ],
    },
    { id: 'x2', exerciseId: 'cat-9', orderIndex: 1, sets: [{ id: 'd', setIndex: 0, setType: 'WORKING', reps: 5, weightKg: 120, perSide: false, completed: true }] },
    { id: 'x3', customName: 'Untouched', orderIndex: 2, sets: [{ id: 'e', setIndex: 0, setType: 'WORKING', reps: 1, completed: true }] },
  ],
  ...over,
})

function preview(edit: Omit<SetEditArgs, 'sessionId' | 'dryRun'>, s: Session = session(), confirm: string | null = CONFIRM): string {
  const args: SetEditArgs = { sessionId: S, dryRun: true, ...edit }
  const body = composeSetEdit({ session: s, args, newId: () => 'new-id', now: () => NOW })
  return formatSetEditPreview(s, body, args, confirm ?? undefined)
}

describe('formatSetEditPreview', () => {
  it('should_showHeaderAndBeforeAfterLine_when_aSetTextChanges', () => {
    // Given / When
    const text = preview({ changeSets: [{ exercise: 1, set: 3, weightKg: 95 }] })
    // Then
    expect(text.split('\n').slice(0, 4)).toEqual([
      'Preview — nothing has been changed.',
      `Session 2026-10-01 (id ${S}), version 7, COMPLETED`,
      '#1 Bench press',
      '  set 3: WORKING, 5 x 90 kg → WORKING, 5 x 95 kg',
    ])
    expect(text).not.toContain('Untouched')
  })

  it('should_showRirToRpe_when_rirIsClearedAndRpeAdded', () => {
    // Given / When
    const text = preview({ changeSets: [{ exercise: 1, set: 1, rir: null, rpe: 8 }] })
    // Then
    expect(text).toContain('  set 1: WORKING, 8 x 80 kg, RIR: 2 → WORKING, 8 x 80 kg, RPE: 8')
  })

  it('should_markUnchanged_when_aNamedChangeEqualsTheRead', () => {
    // Given / When
    const text = preview({ changeSets: [{ exercise: 1, set: 3, weightKg: 90 }], addSets: [{ exercise: 2, reps: 3 }] })
    // Then
    expect(text).toContain('  set 3: WORKING, 5 x 90 kg (unchanged)')
  })

  it('should_nameChangedFields_when_textsRenderAlike', () => {
    // Given the stored repsLabel is invisible while reps is set
    const text = preview({ changeSets: [{ exercise: 1, set: 2, repsLabel: null }] })
    // When / Then
    expect(text).toContain('  set 2: WORKING, 8 x 80 kg | changes repsLabel')
  })

  it('should_numberNewSetsAfterKeptOnes_when_setsAreAddedAndRemoved', () => {
    // Given / When
    const text = preview({ addSets: [{ exercise: 1, setType: 'WORKING', reps: 6, weightKg: 85 }], removeSets: [{ exercise: 1, set: 1 }] })
    // Then new set follows the two kept sets
    expect(text).toContain('  set 1 (removed): WORKING, 8 x 80 kg, RIR: 2')
    expect(text).toContain('  set 3 (new): WORKING, 6 x 85 kg')
  })

  it('should_listChangedBeforeNewSetsInSetOrder_when_exerciseHasBoth', () => {
    // Given / When
    const lines = preview({ addSets: [{ exercise: 1, reps: 6 }], changeSets: [{ exercise: 1, set: 3, reps: 4 }], removeSets: [{ exercise: 1, set: 1 }] }).split('\n')
    // Then
    const at = (t: string) => lines.findIndex((l) => l.includes(t))
    expect(at('set 1 (removed)')).toBeLessThan(at('set 3: '))
    expect(at('set 3: ')).toBeLessThan(at('(new)'))
  })

  it('should_labelByExerciseId_when_noCustomName', () => {
    // Given / When
    const text = preview({ removeSets: [{ exercise: 2, set: 1 }] })
    // Then
    expect(text).toContain('#2 exercise (exerciseId cat-9)')
  })

  it('should_warnAboutRemoval_only_whenSetsAreRemoved', () => {
    // Given / When
    const removing = preview({ removeSets: [{ exercise: 2, set: 1 }] })
    const changing = preview({ changeSets: [{ exercise: 1, set: 3, reps: 4 }] })
    // Then
    expect(removing).toContain('Removed sets are deleted with the change; nothing in Reprise restores them.')
    expect(changing).not.toContain('Removed sets are deleted')
  })

  it('should_sayNothingWouldChangeWithoutConfirm_when_everyChangeEqualsTheRead', () => {
    // Given / When
    const text = preview({ changeSets: [{ exercise: 1, set: 3, reps: 5 }] })
    // Then
    expect(text).toContain('Nothing would change.')
    expect(text).not.toContain('To apply')
  })

  it('should_showDraftLineBeforeConfirm_when_statusIsDraft', () => {
    // Given / When
    const lines = preview({ changeSets: [{ exercise: 1, set: 3, reps: 4 }] }, session({ status: 'DRAFT' })).split('\n')
    // Then
    expect(lines.slice(-2)).toEqual([DRAFT_LINE, CONFIRM])
  })

  it('should_showDraftLineAfterNothingWouldChange_when_draftHasNoChange', () => {
    // Given / When
    const lines = preview({ changeSets: [{ exercise: 1, set: 3, reps: 5 }] }, session({ status: 'DRAFT' })).split('\n')
    // Then
    expect(lines.slice(-2)).toEqual(['Nothing would change.', DRAFT_LINE])
  })

  it('should_omitDraftLine_when_statusIsCompleted', () => {
    // Given / When
    const text = preview({ changeSets: [{ exercise: 1, set: 3, reps: 4 }] })
    // Then
    expect(text).not.toContain('still a draft')
  })

  it('should_endWithConfirm_when_givenAndSomethingChanges', () => {
    // Given / When
    const text = preview({ changeSets: [{ exercise: 1, set: 3, reps: 4 }] })
    // Then
    expect(text.split('\n').at(-1)).toBe(CONFIRM)
  })

  it('should_omitConfirmAndShowUnknownVersion_when_sessionHasNoVersion', () => {
    // Given / When
    const text = preview({ changeSets: [{ exercise: 1, set: 3, reps: 4 }] }, session({ version: undefined }), null)
    // Then
    expect(text).toContain('version unknown, COMPLETED')
    expect(text).not.toContain('To apply')
  })

  it('should_notReportOmittedDefaults_when_onlyWeightIsChanged', () => {
    // Given a read set that omits setType, perSide and completed
    const bare = session({ exercises: [{ id: 'x1', customName: 'Bench press', orderIndex: 0, sets: [{ id: 'a', setIndex: 0, reps: 8, weightKg: 80 }] }] })
    // When
    const text = preview({ changeSets: [{ exercise: 1, set: 1, weightKg: 85 }] }, bare)
    // Then
    expect(text).toContain('  set 1: 8 x 80 kg (per hand if a dumbbell exercise) → WORKING, 8 x 85 kg')
    expect(text).not.toContain('changes')
  })

  it('should_printUnchanged_when_noteIsNamedWithTheSameValue', () => {
    // Given
    const noted = session({ exercises: [{ id: 'x1', customName: 'Bench press', orderIndex: 0, sets: [{ id: 'a', setIndex: 0, reps: 8, note: 'easy' }] }] })
    // When
    const text = preview({ changeSets: [{ exercise: 1, set: 1, note: 'easy' }] }, noted)
    // Then
    expect(text).toContain('  set 1: 8, easy (unchanged)')
    expect(text).toContain('Nothing would change.')
  })
})
