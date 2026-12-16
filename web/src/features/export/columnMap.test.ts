import { describe, expect, it } from 'vitest'
import {
  COLUMN_TARGETS,
  duplicateIndexes,
  initialChoices,
  missingRequirements,
  statusLine,
  toColumnMap,
} from './columnMap'

const columns = [
  { header: 'Day', samples: ['2026-12-12'], mappedColumn: 'performed_on' },
  { header: 'Lift', samples: ['Back squat'], mappedColumn: null },
  { header: 'Kilos', samples: ['80'], mappedColumn: 'weight_kg' },
]

describe('columnMap', () => {
  it('should_offerEveryTargetTheServerAccepts_andNoOther', () => {
    // The API reads the SUMMARY profile's columns; offering one it lacks would be a 400.
    expect(COLUMN_TARGETS.map((target) => target.value)).toEqual([
      'performed_on',
      'exercise_name',
      'set_index',
      'weight_kg',
      'reps',
      'set_duration_seconds',
      'distance_km',
      'per_side',
      'set_type',
      'rir',
      'rpe',
      'place',
      'is_completed',
      'session_note',
    ])
  })

  it('should_startFromTheServersAutoMap_withNoChoiceWhereItFoundNone', () => {
    expect(initialChoices(columns)).toEqual(['performed_on', '', 'weight_kg'])
  })

  it('should_listWhatIsStillNeeded_inTheOrderDateExerciseMeasure', () => {
    expect(missingRequirements([])).toEqual(['a date', 'an exercise name', 'one measure'])
    expect(missingRequirements(['performed_on', 'weight_kg'])).toEqual(['an exercise name'])
    expect(missingRequirements(['performed_on', 'exercise_name', 'set_duration_seconds'])).toEqual([])
  })

  it('should_notCountAnIgnoredOrUnchosenColumn_asAMeasure', () => {
    expect(missingRequirements(['performed_on', 'exercise_name', 'ignore', ''])).toEqual(['one measure'])
  })

  it('should_flagBothHeaders_when_oneTargetIsPickedTwice', () => {
    expect(duplicateIndexes(['performed_on', 'weight_kg', 'performed_on', ''])).toEqual([0, 2])
  })

  it('should_allowAnyNumberOfIgnoredAndUnchosenColumns', () => {
    expect(duplicateIndexes(['ignore', 'ignore', '', ''])).toEqual([])
  })

  it('should_leaveOutUnchosenColumns_butKeepIgnoredOnes_inTheMapItSends', () => {
    expect(toColumnMap(columns, ['performed_on', '', 'ignore'])).toEqual({
      Day: 'performed_on',
      Kilos: 'ignore',
    })
  })

  it('should_sayWhatIsNeeded_when_thePickersAreIncomplete', () => {
    expect(statusLine(columns, ['performed_on', '', 'weight_kg'])).toEqual({
      ready: false,
      text: 'Still needed: an exercise name.',
    })
  })

  it('should_namePickersAndWhatIsNeeded_when_aTargetIsDuplicated', () => {
    expect(statusLine(columns, ['performed_on', '', 'performed_on'])).toEqual({
      ready: false,
      text: 'Use different Reprise columns for Day and Kilos. Still needed: an exercise name and one measure.',
    })
  })

  it('should_beReady_when_dateExerciseAndAMeasureAreMappedOnce', () => {
    expect(statusLine(columns, ['performed_on', 'exercise_name', 'weight_kg'])).toEqual({
      ready: true,
      text: 'Ready to preview.',
    })
  })
})
