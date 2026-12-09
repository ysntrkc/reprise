import { createRef } from 'react'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import { PRESETS } from '../../theme/presets'
import { setWeightUnit } from '../../theme/preferences'
import type { SessionDraft, SessionExerciseDraft } from '../session/types'
import type { RackEntry } from '../equipment/model'
import SetLedger from '../../components/session/SetLedger'
import ListView from '../../components/session/ListView'
import FocusExercise from '../../components/session/FocusExercise'
import LoadVisual from '../../components/session/LoadVisual'
import PlateCalculator from '../../components/session/PlateCalculator'
import WeightSheet from '../../components/session/WeightSheet'
import RackEditor from '../../components/place/RackEditor'
import PlacesPage from '../../routes/PlacesPage'
import ProgressionPanel from '../../components/stats/ProgressionPanel'
import RecordList from '../../components/stats/RecordList'
import PrescriptionReason from '../../components/session/PrescriptionReason'

vi.mock('../progression/usePrescriptionReason', () => ({ usePrescriptionReason: () => ({ status: 'UNAVAILABLE' }) }))
const set = { id: 'set', setIndex: 0, setType: 'WORKING' as const, weightKg: 60, reps: 8, repsLabel: null,
  perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: 90, completed: false, note: null }
const exercise: SessionExerciseDraft = { id: 'entry', exerciseId: null, customName: 'Bench', orderIndex: 0,
  kind: 'STRENGTH', bodyweight: false, supersetGroup: null, targetSets: 3, targetReps: 8, targetWeightKg: 60,
  targetDurationSeconds: null, targetRestSeconds: 90, note: null, sets: [set] }
const draft: SessionDraft = { performedOn: '2026-10-09', placeId: 'gym', status: 'DRAFT', startedAt: null,
  completedAt: null, durationSeconds: null, perceivedEffort: null, note: null, routineId: null, exercises: [exercise] }
const rack: RackEntry = { kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1,
  stepKg: null, minKg: null, maxKg: null, plates: [{ sizeKg: 20, count: 2 }], additions: [], exclusions: [] }
const row = { id: 'session', version: 0, updatedAt: '2026-10-09T00:00:00Z', deletedAt: null, clientUpdatedAt: null, data: { ...draft } }
const noKg = () => expect(document.body.innerHTML).not.toMatch(/\bkg\b/)
// Equipment is hardware in its own unit: a kg bar stays "20 kg bar" for a pound account.
const noKgBeyondHardware = () => expect(document.body.innerHTML.replace(/\d[\d.]* kg bar/g, '')).not.toMatch(/\bkg\b/)

beforeEach(async () => { localStorage.clear(); setWeightUnit('lb'); await db.open(); await db.places.clear(); await db.exercises.clear(); await db.workoutSessions.clear() })
afterEach(() => { localStorage.clear(); vi.restoreAllMocks() })

it('should_showPoundsEverywhere_when_sessionPiecesRender', async () => {
  render(<MemoryRouter>
    <SetLedger exercise={exercise} exerciseName="Bench" sessionId="session" rack={rack} observed={null} readOnly={false} onSetChange={vi.fn()} />
    <ListView draft={draft} title="Session" current="entry" heading={() => 'Bench'} onFocus={vi.fn()} onDetail={vi.fn()} onChange={vi.fn()} onRemove={vi.fn()} ledger={() => null}>{null}</ListView>
    <FocusExercise exercise={exercise} session={row} sessionId="session" placeId="gym" name="Bench" reminder={null} equipment="barbell" readOnly={false} onSetChange={vi.fn()} onExerciseChange={vi.fn()} onDetail={vi.fn()} onSwap={vi.fn()} />
    <PrescriptionReason placeId="gym" result={{ status: 'DRIFT', storedWeightKg: 60, storedReps: 8, storedDurationSeconds: null, prescription: { rule: 'LINEAR', weightKg: 62.5, setWeightsKg: null, reps: 8, durationSeconds: null, reason: { code: 'FIRST_TIME' }, evidence: null } }} />
  </MemoryRouter>)
  await waitFor(() => expect(screen.getAllByText(/132.3 lb/).length).toBeGreaterThan(0))
  noKgBeyondHardware()
  await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
  noKgBeyondHardware()
})

it.each(['barbell', 'dumbbell', 'machine', 'body only'])('should_showAccountFigureAndKgRackFigure_when_loadVisualIs%s', (equipment) => {
  render(<LoadVisual equipment={equipment} weightKg={60} perSide={false} bodyweight={equipment === 'body only'} kind="STRENGTH" rack={rack} />)
  expect(screen.getAllByText(/132.3 lb/).length).toBeGreaterThan(0)
  // Decision 4: a described kg rack shows its own figure beside the pound total (not for bodyweight).
  if (equipment !== 'body only') expect(screen.getByText('60 kg')).toBeInTheDocument()
  if (equipment === 'barbell') expect(screen.getByText(/^20 kg bar · per side/)).toBeInTheDocument()
})

it('should_labelKgHardwareInKgAndKeepKgColours_when_accountIsPounds', async () => {
  const pick = vi.fn()
  render(<PlateCalculator targetKg={60} rack={rack} onPick={pick} />)
  expect(screen.getByRole('heading', { name: 'Load the bar · 20 kg bar' })).toBeInTheDocument()
  const loaded = screen.getByRole('button', { name: 'Strip a 20 kg plate' })
  expect(loaded.querySelector('span')).toHaveStyle({ backgroundColor: PRESETS.night.plates['20'] })
  await userEvent.click(loaded)
  expect(pick).toHaveBeenCalledWith(20)
})

it('should_store61Point23Kg_when_typing135PoundsInTheSheet', async () => {
  const change = vi.fn()
  render(<WeightSheet exerciseName="Bench" setNumber={1} label="Weight (lb)" value={60} kind="STRENGTH" bodyweight={false} sessionId="session" observed={null} rack={rack} returnFocus={createRef()} onChange={change} onClose={vi.fn()} />)
  const input = screen.getByRole('textbox', { name: 'Weight (lb)' })
  await userEvent.clear(input)
  await userEvent.type(input, '135')
  // The kg rack's own figure sits beside the pound total.
  await userEvent.click(screen.getByRole('button', { name: 'Use 135 lb · 61.23 kg' }))
  expect(change).toHaveBeenCalledWith(61.23)
})

it('should_keepKgHardwareInKilograms_when_aPoundAccountEditsTheRack', async () => {
  // The hardware decides the unit, never the account: a kg rack is edited, previewed and stored in kg.
  const change = vi.fn()
  render(<RackEditor entry={rack} onChange={change} />)
  const input = screen.getByRole('spinbutton', { name: 'Bar weight (Barbell) (kg)' })
  expect(input).toHaveValue(20)
  await userEvent.clear(input)
  await userEvent.type(input, '25')
  expect(change).toHaveBeenLastCalledWith(expect.objectContaining({ baseKg: 25 }))
  expect(document.body.innerHTML).not.toMatch(/\blb\b/)
})

it('should_convertDescribedAndLearnedPlaces_when_poundsAreSelected', async () => {
  await db.places.bulkPut([
    { ...row, id: 'gym', data: { name: 'Gym', archived: false, mode: 'DESCRIBED', equipment: [rack] } },
    { ...row, id: 'home', data: { name: 'Home', archived: false, mode: 'INFERRED' } },
  ])
  await db.exercises.put({ ...row, id: 'bench', data: { name: 'Bench', equipment: 'barbell' } })
  await db.workoutSessions.put({ ...row, data: { ...draft, placeId: 'home', exercises: [{ exerciseId: 'bench', sets: [{ weightKg: 60 }] }] } })
  render(<MemoryRouter><PlacesPage /></MemoryRouter>)
  await screen.findByRole('link', { name: 'Edit equipment at Gym' })
  await waitFor(() => expect(screen.getByText(/132.3 lb Barbells/)).toBeInTheDocument())
  noKg()
})

it('should_convertStatsValuesTrendProducingSetsAndAxes_when_poundsAreSelected', () => {
  render(<MemoryRouter>
    <ProgressionPanel progression={{ exerciseId: 'bench', exerciseName: 'Bench', metric: 'TOP_SET_WEIGHT', unit: 'kg', points: [{ date: '2026-10-09', value: 60, sessionId: 'session', changePercent: null }], trend: { direction: 'UP', totalChange: 2.5, totalChangePercent: 4 } }} metricLabel="Top weight" selectedIndex={0} onSelect={vi.fn()} dimmed={false} />
    <RecordList records={[{ exerciseId: 'bench', exerciseName: 'Bench', recordType: 'MAX_WEIGHT', value: 60, unit: 'kg', achievedOn: '2026-10-09', sessionId: 'session', producingSet: { weightKg: 60, perSide: false, reps: 8, durationSeconds: null, distanceKm: null } }]} />
  </MemoryRouter>)
  expect(screen.getByRole('img', { name: 'Top weight, 1 session, 132.3 lb' })).toBeInTheDocument()
  expect(screen.getByRole('img').querySelectorAll('text')[0]).toHaveTextContent('110')
  noKg()
  act(() => { setWeightUnit('kg') })
  expect(screen.getByRole('img', { name: 'Top weight, 1 session, 60 kg' })).toBeInTheDocument()
})

it.each(['RANGE', 'PLENTIFUL'] as const)('should_keepKgHardwareFieldsInKilograms_when_modeIs%s', async (mode) => {
  const change = vi.fn()
  render(<RackEditor entry={{ ...rack, mode, minKg: 10, maxKg: 50, stepKg: 2.5 }} onChange={change} />)
  const step = screen.getByRole('spinbutton', { name: mode === 'RANGE' ? 'Step (kg)' : 'Smallest jump (kg)' })
  expect(step).toHaveValue(2.5)
  await userEvent.clear(step)
  await userEvent.type(step, '5.5')
  expect(change).toHaveBeenLastCalledWith(expect.objectContaining({ stepKg: 5.5 }))
  expect(document.body.innerHTML).not.toMatch(/\blb\b/)
})

it('should_convertTheReasonAndExpandedEvidence_when_aPrescriptionMatches', async () => {
  render(<MemoryRouter><PrescriptionReason placeId="gym" result={{ status: 'MATCH', prescription: {
    rule: 'LINEAR', weightKg: 62.5, setWeightsKg: null, reps: 8, durationSeconds: null,
    reason: { code: 'LINEAR_UP', fromKg: 60, toKg: 62.5, reps: 8, date: '2026-10-09', source: { tier: 'RACK', placeName: 'Gym' } },
    evidence: { lastSessionDate: '2026-10-09', countedSets: [{ reps: 8, weightKg: 60, durationSeconds: null, completed: true }], stepSource: { tier: 'RACK', placeName: 'Gym' }, missStreak: 0 },
  } }} /></MemoryRouter>)
  expect(screen.getByText('+5.5 lb — all 8 reps at 132.3 lb on 9 Oct')).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'why' }))
  expect(screen.getByText('8 @ 132.3 lb')).toBeInTheDocument()
  noKg()
})
