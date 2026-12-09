import { useWeightUnit } from '../features/units/UnitProvider'
import { formatTonnage, formatWeight, formatWeightError } from '../features/units/units'
import { useLiveQuery } from 'dexie-react-hooks'
import { useEffect, useRef, useState } from 'react'
import { useParams } from 'react-router'
import SessionSummary from '../components/session/SessionSummary'
import { summarise } from '../features/session/summary'
import { formatDuration as formatSessionDuration } from '../features/session/history'
import CompletedSessionStrip from '../components/session/CompletedSessionStrip'
import SessionListActions from '../components/session/SessionListActions'
import SetLedger from '../components/session/SetLedger'
import FocusExercise from '../components/session/FocusExercise'
import FocusView from '../components/session/FocusView'
import ListView from '../components/session/ListView'
import RestBar from '../components/session/RestBar'
import RestScreen from '../components/session/RestScreen'
import ExerciseDetailSheet from '../components/session/ExerciseDetailSheet'
import ExercisePickerSheet from '../components/session/ExercisePickerSheet'
import SaveAsRoutineSheet from '../components/session/SaveAsRoutineSheet'
import UpdateRoutineSheet from '../components/session/UpdateRoutineSheet'
import SessionHeader from '../components/session/SessionHeader'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { useCorrectedClock } from '../lib/clock'
import { db, type MirroredRow } from '../db/schema'
import type { ExerciseChoice } from '../features/exercise/ExercisePicker'
import { addExercise, afterLog, firstCurrent, liveSetIndex, swapExercise } from '../features/session/edit'
import { useRestTimer } from '../features/session/hooks/useRestTimer'
import { useHoldTimer } from '../features/session/hooks/useHoldTimer'
import { useSessionDetail } from '../features/session/hooks/useSessionDetail'
import { useWakeLock } from '../features/session/hooks/useWakeLock'
import { groupAdjacent } from '../lib/supersets'
import { safeParseMirroredSession } from '../features/session/mirror'
import { unlockRestSound } from '../features/session/restSound'
import { restFor } from '../features/session/restTimer'
import { readRestDefaults } from '../theme/preferences'
import { uuidv7 } from '../lib/uuidv7'
import type { DraftUpdate, ExercisePatch, SessionDraft, SessionExerciseDraft, SetDraft } from '../features/session/types'
import { canReopen, completeSession, reopenSession, updateSession } from '../features/session/writes'
import SymptomSheet from '../features/symptom/SymptomSheet'
import { sessionPrefill } from '../features/symptom/prefill'
import type { SymptomEntryInput } from '../features/symptom/model'
import { useExerciseReminders } from '../features/symptom/useExerciseReminders'
import { formatTimerDuration } from '../features/stats/format'
import { exerciseHeading, useExerciseNames } from '../features/exercise/hooks/useExerciseNames'
import { lastTimeFor } from '../features/exercise/usage'
import { exerciseSets, poolFor, recordsForSet, type RecordBest } from '../features/session/records'
import { formatRecordValue } from '../features/session/recordFormat'
import { RECORD_LABELS, RECORD_ORDER } from '../features/stats/metrics'
import { useSessionHistory } from '../features/session/hooks/useSessionHistory'

const UNDO_CHANGED = 'This session changed since; undo is no longer available.'

export default function SessionPage() {
  const unit = useWeightUnit()
  const { id } = useParams()
  const row = useSessionDetail(id)
  const now = useCorrectedClock()
  const timer = useRestTimer(id)
  const [error, setError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  const [view, setView] = useState<'focus' | 'list'>('focus')
  const [current, setCurrent] = useState<string | null>(null)
  const [record, setRecord] = useState<{ setId: string; hit: RecordBest; exerciseName: string } | null>(null)
  const [note, setNote] = useState<string | null>(null)
  const [quickAdd, setQuickAdd] = useState<Partial<SymptomEntryInput> | null>(null)
  const [sheet, setSheet] = useState<{ mode: 'detail' | 'swap'; id: string } | { mode: 'add' } | null>(null)
  const [showRest, setShowRest] = useState(false)
  const [showSummary, setShowSummary] = useState(false)
  const summaryOpener = useRef<HTMLButtonElement>(null)
  const [showSaveRoutine, setShowSaveRoutine] = useState(false)
  // B2: the routine row as it was when the sheet opened, so a pull cannot pair new rows with an old version.
  const [updateFrom, setUpdateFrom] = useState<MirroredRow | null>(null)
  const opener = useRef<HTMLButtonElement>(null)
  const restOpener = useRef<HTMLButtonElement>(null)
  const saveRoutineOpener = useRef<HTMLButtonElement>(null)
  const updateRoutineOpener = useRef<HTMLButtonElement>(null)
  const [undo, setUndo] = useState<{
    draft: SessionDraft; current: string | null; label: string; version: number
  } | null>(null)
  const rowDraft = row ? safeParseMirroredSession(row.data) : undefined
  // The draft last handed to a write. The live row lags a write, so an edit made before it re-renders
  // would otherwise be built from a draft that is already out of date and drop the one in flight.
  const latest = useRef<SessionDraft | null>(null)
  const pendingWrites = useRef(0)
  // Writes run one after another, so a slow earlier write can never land after, and undo, a later one.
  const writeQueue = useRef<Promise<unknown>>(Promise.resolve())
  const readOnly = rowDraft?.status === 'COMPLETED'
  const exerciseIds = rowDraft?.exercises.map((exercise) => exercise.exerciseId)
    .filter((exerciseId): exerciseId is string => exerciseId != null) ?? []
  const { catalogue, loaded: namesLoaded } = useExerciseNames(exerciseIds)
  const placeId = rowDraft?.placeId ?? null
  const place = useLiveQuery(async () => placeId == null ? null : await db.places.get(placeId), [placeId])
  const routineId = rowDraft?.routineId ?? null
  const routine = useLiveQuery(async () => routineId == null ? null : await db.routines.get(routineId), [routineId])
  const holdSetIds = row === undefined ? null : readOnly ? [] : rowDraft?.exercises
    .filter((e) => e.kind === 'HOLD')
    .flatMap((e) => e.sets.filter((set) => !set.completed).map((set) => set.id)) ?? []
  const hold = useHoldTimer(holdSetIds)
  const reminderSession = rowDraft == null || id == null ? null
    : { id, performedOn: rowDraft.performedOn, exercises: rowDraft.exercises }
  const reminders = useExerciseReminders(reminderSession)
  const history = useSessionHistory()
  useWakeLock(rowDraft != null && !readOnly)
  // Once the row has caught up (or changed under us, e.g. a pull), it is the truth again.
  useEffect(() => { if (pendingWrites.current === 0) latest.current = null }, [row])
  useEffect(() => {
    if (record == null) return
    const handle = window.setTimeout(() => setRecord(null), 5000)
    return () => window.clearTimeout(handle)
  }, [record])
  useEffect(() => {
    if (undo == null) return
    const handle = window.setTimeout(() => setUndo(null), 6000)
    return () => window.clearTimeout(handle)
  }, [undo])
  useEffect(() => {
    if (undo == null || row?.version === undo.version) return
    setUndo(null)
    setNote(UNDO_CHANGED)
  }, [row?.version, undo])
  // Route changes reset transient view state; mirror emissions keep the user's current exercise.
  useEffect(() => {
    setShowSummary(false); setRecord(null); setCurrent(null); setView('focus'); setUndo(null); setSheet(null); setShowRest(false); setNote(null); setShowSaveRoutine(false); setUpdateFrom(null)
    latest.current = null
  }, [id])
  // A reopened session drops the update snapshot, so it cannot come back stale when completed again.
  useEffect(() => { if (!readOnly) setUpdateFrom(null) }, [readOnly])

  if (id == null || row === undefined) return <p className="p-4">Loading…</p>
  if (row === null) return <p className="p-4">Session not found.</p>
  if (rowDraft == null) return <p role="alert" className="p-4">
    This session could not be read. It may have been saved by a newer version of the app.
  </p>
  const draft = rowDraft
  const ordered = [...draft.exercises].sort((a, b) => a.orderIndex - b.orderIndex)
  const currentId = ordered.some((e) => e.id === current) ? current : firstCurrent(draft)
  const exercise = ordered.find((e) => e.id === currentId) ?? null
  const index = ordered.findIndex((e) => e.id === currentId)
  const liveIndex = exercise == null ? null : liveSetIndex(exercise)
  const live = exercise != null && liveIndex != null ? exercise.sets[liveIndex]! : null
  const name = (e: SessionExerciseDraft) => e.exerciseId == null ? null
    : namesLoaded ? catalogue[e.exerciseId]?.name ?? null : undefined
  const heading = (e: SessionExerciseDraft) => exerciseHeading(e, catalogue, namesLoaded)
  // With every set logged there is nothing to name, so the rest says no "next".
  const next = !draft.exercises.some((e) => liveSetIndex(e) != null) ? null
    : exercise == null ? 'Workout'
    : `${heading(exercise)}${live == null ? '' : ` · set ${live.setIndex + 1}`}`
  const restActive = timer.active
  const enqueue = (job: () => Promise<void>) => {
    const run = writeQueue.current.then(job)
    writeQueue.current = run.catch(() => undefined)
    return run
  }
  const save = async (updated: SessionDraft) => {
    setUndo(null)
    setNote(null)
    setRecord(null)
    setError(null)
    setSaving(true)
    latest.current = updated
    pendingWrites.current += 1
    const version = row.version
    try { await enqueue(() => updateSession(db, id, updated, now(), version)); return true }
    catch (e) {
      // Keep a newer queued draft when an earlier write is refused.
      if (latest.current === updated) latest.current = null
      setError(e instanceof Error ? formatWeightError(e.message, unit) : 'Could not save')
      return false
    }
    finally { pendingWrites.current -= 1; setSaving(pendingWrites.current > 0) }
  }
  // Every edit starts from the newest draft, never from what this render happened to receive.
  const base = () => latest.current ?? draft
  const edit = (update: DraftUpdate) => { void save(update(base())) }
  const changeExercise = (exerciseId: string, change: (e: SessionExerciseDraft) => SessionExerciseDraft) => {
    const from = base()
    return save({ ...from, exercises: from.exercises.map((e) => e.id === exerciseId ? change(e) : e) })
  }
  const onExerciseChange = (exerciseId: string, patch: ExercisePatch) => {
    void changeExercise(exerciseId, (e) => ({ ...e, ...(typeof patch === 'function' ? patch(e) : patch) }))
  }
  const onSetChange = (exerciseId: string, setId: string, patch: Partial<SetDraft>) => {
    void changeExercise(exerciseId, (e) => ({
      ...e, sets: e.sets.map((s) => s.id === setId ? { ...s, ...patch } : s),
    }))
  }
  const focus = (exerciseId: string) => { setCurrent(exerciseId); setView('focus') }
  const openSheet = (mode: 'detail' | 'swap' | 'add', button: HTMLButtonElement, e = exercise) => {
    opener.current = button
    setSheet(mode === 'add' ? { mode } : e == null ? null : { mode, id: e.id })
  }
  const earlier = history?.entries.filter((entry) => entry.id !== id) ?? []
  const earlierDrafts = earlier.map((entry) => entry.draft)
  const recordHits = (e: SessionExerciseDraft, set: SetDraft, session = draft) => {
    if (e.exerciseId == null) return []
    const sets = exerciseSets(session, e.exerciseId)
    const index = sets.findIndex((s) => s.id === set.id)
    return recordsForSet(set, e.exerciseId, poolFor(earlierDrafts, session, e.exerciseId, index))
  }
  const bestRecord = (hits: RecordBest[]) => RECORD_ORDER.map((type) => hits.find((hit) => hit.type === type)).find((hit) => hit != null)
  const setRecords = (e: SessionExerciseDraft) => new Map(e.sets.flatMap((set) => {
    const best = bestRecord(recordHits(e, set))
    return best == null ? [] : [[set.id, best] as const]
  }))
  const log = async (setId: string, patch: Partial<SetDraft> = {}) => {
    // iOS only lets audio start inside the tap, so this must run before the first await.
    unlockRestSound()
    if (exercise == null) return
    const from = base()
    // A second tap on the same set, before the first write has re-rendered, must not log it twice.
    const target = from.exercises.find((e) => e.id === exercise.id)?.sets.find((s) => s.id === setId)
    if (target == null || target.completed) return
    const logged = { ...target, ...patch, completed: true }
    const updated = { ...from, exercises: from.exercises.map((e) => e.id === exercise.id
      ? { ...e, sets: e.sets.map((s) => s.id === setId ? logged : s) } : e) }
    if (!await save(updated)) return
    const hits = recordHits(exercise, logged, updated)
    const best = bestRecord(hits)
    if (best != null) {
      const stored = exercise.exerciseId == null ? null : await db.exercises.get(exercise.exerciseId)
      const exerciseName = typeof stored?.data.name === 'string' ? stored.data.name : exercise.customName ?? 'Exercise'
      setRecord({ setId, hit: best, exerciseName })
    }
    const result = afterLog(updated, exercise.id)
    setCurrent(result.current)
    if (result.rest === 'done') {
      setView('list')
      setNote('Every set is logged. Complete the session when ready.')
    }
    if (result.rest !== 'none') {
      const seconds = restFor(result.rest === 'done' ? 'sets' : result.rest, logged, exercise, readRestDefaults())
      if (seconds != null) timer.start(seconds)
    }
    return true
  }
  const pick = async (choice: ExerciseChoice) => {
    const result = sheet?.mode === 'swap'
      ? swapExercise(base(), sheet.id, choice, uuidv7, choice.kind === 'catalogue' ? choice.equipment : null)
      : addExercise(base(), choice, uuidv7)
    if (await save(result.draft) && result.current != null) focus(result.current)
  }
  const remove = async (update: DraftUpdate, label: string) => {
    const before = base()
    const updated = update(before)
    const snapshot = { draft: before, current: currentId, label, version: row.version }
    if (!await save(updated)) return
    if (!updated.exercises.some((e) => e.id === currentId)) {
      setCurrent(updated.exercises[index]?.id ?? updated.exercises[index - 1]?.id ?? null)
    }
    setUndo(snapshot)
  }
  const shownSheetExercise = sheet != null && sheet.mode !== 'add' ? ordered.find((e) => e.id === sheet.id) : null
  const group = exercise == null ? null
    : groupAdjacent(draft.exercises).find((g) => g.exercises.some((e) => e.id === exercise.id))
  const superset = group != null && group.exercises.length > 1
    ? `Superset · ${group.exercises.findIndex((member) => member.id === exercise?.id) + 1}`
      + ` of ${group.exercises.length} · rest after ${heading(group.exercises[group.exercises.length - 1]!)}`
    : null
  const card = (e: SessionExerciseDraft) => <FocusExercise
    key={e.id} setRecords={setRecords(e)} exercise={e} session={row} readOnly={readOnly}
    sessionId={id} placeId={draft.placeId ?? ''}
    placeName={typeof place?.data.name === 'string' ? place.data.name : null}
    onSetChange={onSetChange} onExerciseChange={onExerciseChange} name={name(e)} reminder={reminders.get(e.id) ?? null}
    lastTime={e.exerciseId == null ? null : lastTimeFor(earlier, e.exerciseId)}
    equipment={e.exerciseId == null ? null : catalogue[e.exerciseId]?.equipment ?? null}
    elapsedSeconds={hold.setId === live?.id ? hold.elapsed : 0} superset={superset}
    onDetail={(button) => openSheet('detail', button, e)}
    onSwap={(button) => openSheet('swap', button, e)} />
  const ledger = (e: SessionExerciseDraft) => <SetLedger
    setRecords={setRecords(e)} compact exercise={e} exerciseName={heading(e)} readOnly sessionId={id}
    rack={null} observed={null} onSetChange={onSetChange} />
  const list = readOnly || view === 'list' || exercise == null
  const listTitle = routine?.deletedAt == null && typeof routine?.data.name === 'string'
    ? routine.data.name : 'Workout'
  const updatable = readOnly && routine != null && routine.deletedAt == null && typeof routine.data.name === 'string'
    ? routine : null
  const restNext = next == null ? null : next + (live?.weightKg == null ? '' : ` · ${formatWeight(live.weightKg, unit)}`)
    + (live?.reps == null ? '' : ` × ${live.reps}`)
  // Status changes read the stored row, so they queue behind any set write still in flight, and
  // drop the cached newest draft because the stored row, not it, now carries the new status.
  const changeStatus = (job: () => Promise<void>) => {
    pendingWrites.current += 1
    return enqueue(job).finally(() => { pendingWrites.current -= 1; latest.current = null })
  }
  const reopen = () => {
    setUndo(null)
    const version = row.version
    void changeStatus(() => reopenSession(db, id, now(), version))
      .then(() => { setShowSummary(false); setView('focus') })
      .catch((e: unknown) => setError(e instanceof Error ? formatWeightError(e.message, unit) : 'Could not reopen'))
  }
  const complete = () => {
    setUndo(null)
    const version = row.version
    const effort = base().perceivedEffort
    void changeStatus(() => completeSession(db, id, now(), version, effort))
      .then(() => { timer.stop(); setShowRest(false); setNote(null); setShowSummary(true) })
      .catch((e: unknown) => setError(e instanceof Error ? formatWeightError(e.message, unit) : 'Could not complete session'))
  }
  const restore = async () => {
    if (undo == null) return
    if (undo.version !== row.version) {
      setUndo(null)
      setNote(UNDO_CHANGED)
      return
    }
    const snapshot = undo
    if (await save(snapshot.draft)) setCurrent(snapshot.current)
  }
  const footerAction = (): { label: string; run: () => void } | null => {
    if (exercise == null) return null
    if (list) return {
      label: live == null ? `Back to ${heading(exercise)}` : `Back to set ${live.setIndex + 1} · ${heading(exercise)}`,
      run: () => focus(exercise.id),
    }
    if (live == null) {
      const nextExercise = ordered[index + 1]
      return {
        label: nextExercise == null ? 'Show all exercises' : `Next: ${heading(nextExercise)}`,
        run: () => { if (nextExercise) setCurrent(nextExercise.id); else setView('list') },
      }
    }
    if (exercise.kind === 'HOLD') {
      const holding = hold.setId === live.id
      return {
        label: holding ? `Stop at ${formatTimerDuration(hold.elapsed)}` : `Start hold, set ${live.setIndex + 1}`,
        run: () => {
          if (!holding) { hold.start(live.id); return }
          void log(live.id, { durationSeconds: Math.max(1, hold.elapsedNow()) })
            .then((saved) => { if (saved) hold.stop() })
        },
      }
    }
    return { label: `Log set ${live.setIndex + 1}`, run: () => { void log(live.id) } }
  }
  const primary = footerAction()
  const recordFigure = record == null ? '' : formatRecordValue(record.hit, unit)
  const previousFigure = record == null ? '' : formatRecordValue({ ...record.hit, value: record.hit.previous }, unit)
  const recordMetric = record == null ? '' : RECORD_LABELS[record.hit.type]
  const recordSymptom = () => setQuickAdd(sessionPrefill(id, draft.performedOn))
  const summary = readOnly ? summarise(draft, earlierDrafts, unit) : null
  // Share document scrolling with banners; a sticky footer fits the viewport without estimating banner heights.
  return <div className="relative flex min-h-dvh flex-col bg-ground text-ink">
    {error != null && <p role="alert" className="bg-raise p-3 text-sm text-warn">{error}</p>}
    {note != null && <p role="status" className="border-b border-line p-3 text-sm">{note}</p>}
    <div className="flex flex-1 flex-col" inert={showSummary && readOnly}>
    {list ? <ListView
      draft={draft} title={listTitle} current={currentId} heading={heading} onFocus={focus}
      onDetail={(e, button) => openSheet('detail', button, e)}
      onChange={edit}
      onRemove={(update, label) => { void remove(update, label) }} ledger={ledger}
      metadata={<>
        <SessionHeader key={id} draft={draft} readOnly={readOnly} onChange={edit} />
        {summary != null && <section aria-label="Session summary" className="my-4 border-y border-line py-3">
          <p className="text-xs uppercase tracking-widest text-ink-dim">Session complete</p>
          <p className="mt-2 font-condensed text-xl tabular-nums">{formatSessionDuration(summary.durationSeconds) ?? '—'} · {summary.workingSets} {summary.workingSets === 1 ? 'set' : 'sets'} · {formatTonnage(summary.volumeKg, unit)}</p>
          <button ref={summaryOpener} type="button" disabled={history == null} onClick={() => setShowSummary(true)}
            className={`${TOUCH_MIN_CLASS} text-sm text-accent-text`}>View summary</button>
        </section>}
        {readOnly && <CompletedSessionStrip completedAt={draft.completedAt}
          canReopen={canReopen(draft.completedAt, now())} onReopen={reopen} />}
      </>}>
      <SessionListActions sessionId={id} readOnly={readOnly} saving={saving}
        onAdd={(event) => openSheet('add', event.currentTarget)} onComplete={complete}
        onSymptom={recordSymptom} onDeleted={timer.stop}
        onSaveAsRoutine={readOnly ? (event) => { saveRoutineOpener.current = event.currentTarget; setShowSaveRoutine(true) } : undefined}
        updateRoutineName={updatable?.data.name as string | undefined}
        onUpdateRoutine={updatable ? (event) => { updateRoutineOpener.current = event.currentTarget; setUpdateFrom(updatable) } : undefined} />
    </ListView> : <FocusView
      position={index + 1} names={ordered.map(heading)}
      done={ordered.map((e) => e.sets.length > 0 && e.sets.every((set) => set.completed))}
      blocked={sheet != null || quickAdd != null || showRest}
      onMove={(delta) => { const e = ordered[index + delta]; if (e) setCurrent(e.id) }}
      onList={() => setView('list')} clock={draft}>
      {card(exercise)}
    </FocusView>}
    </div>
    {undo != null && !readOnly && <div role="status"
      className={"sticky bottom-24 z-10 mx-3 flex items-center justify-between "
        + "border border-line-strong bg-raise px-4 text-sm"}>
      <span>{undo.label} removed</span>
      <button type="button" disabled={saving} onClick={() => { void restore() }}
        className={`${TOUCH_MIN_CLASS} px-3 text-accent-text`}>Undo</button>
    </div>}
    {!readOnly && <footer className="sticky bottom-0 z-10 shrink-0 border-t border-line bg-surface">
      {record != null && <p key={record.setId} role="status" aria-live="polite" aria-label="New record"
        className="absolute inset-x-3 bottom-full mb-3 flex min-h-12 items-center gap-2.5 border border-line-strong bg-raise px-4 py-2 text-[13px] leading-[18px]">
        <span aria-hidden="true"><b className="font-semibold">New best on {record.exerciseName}:</b> {recordMetric} {recordFigure}, up from {previousFigure}.</span>
        <span className="sr-only">New record. {record.exerciseName}, {record.hit.type === 'EST_1RM' ? 'estimated one-rep max' : recordMetric.toLowerCase()} {recordFigure.replace(/ kg$/, ' kilograms').replace(/ lb$/, ' pounds')}, up from {previousFigure.replace(/ (kg|lb|km|reps?)$/, '')}.</span>
      </p>}
      {restActive ? <RestBar timer={timer} next={next}
        onOpen={(button) => { restOpener.current = button; setShowRest(true) }} />
        : <div className="px-5 pt-3 pb-[max(12px,env(safe-area-inset-bottom))]">
          {primary != null && <button type="button" onClick={primary.run}
            className="min-h-14 w-full bg-accent px-3 font-semibold text-accent-ink">{primary.label}</button>}
        </div>}
    </footer>}
    {showRest && !readOnly && <RestScreen timer={timer} next={restNext}
      setNumber={live == null ? null : live.setIndex + 1} returnFocus={restOpener}
      onClose={() => setShowRest(false)} />}
    {sheet?.mode === 'detail' && shownSheetExercise != null && <ExerciseDetailSheet
      exercise={shownSheetExercise} exerciseName={heading(shownSheetExercise)}
      catalogue={shownSheetExercise.exerciseId == null ? null : catalogue[shownSheetExercise.exerciseId] ?? null}
      readOnly={readOnly} returnFocus={opener} onExerciseChange={onExerciseChange} onClose={() => setSheet(null)}
      onRecordSymptom={(e) => { setSheet(null); setQuickAdd(sessionPrefill(id, draft.performedOn, e)) }} />}
    {sheet?.mode === 'add' && <ExercisePickerSheet mode="add" returnFocus={opener}
      onPick={(choice) => { void pick(choice) }} onClose={() => setSheet(null)} />}
    {sheet?.mode === 'swap' && shownSheetExercise != null && <ExercisePickerSheet
      mode="swap" exercise={shownSheetExercise} exerciseName={heading(shownSheetExercise)} returnFocus={opener}
      onPick={(choice) => { void pick(choice) }} onClose={() => setSheet(null)} />}
    {quickAdd != null && <SymptomSheet prefill={quickAdd} onClose={() => setQuickAdd(null)} />}
    {showSummary && summary != null && history != null && <SessionSummary
      session={draft} summary={summary} title={listTitle}
      placeName={typeof place?.data.name === 'string' ? place.data.name : null}
      exerciseName={(exerciseId) => catalogue[exerciseId]?.name ?? 'Exercise'} returnFocus={summaryOpener}
      onDone={() => setShowSummary(false)}
      onSaveAsRoutine={() => { setShowSummary(false); saveRoutineOpener.current = summaryOpener.current; setShowSaveRoutine(true) }} />}
    {showSaveRoutine && readOnly && <SaveAsRoutineSheet
      session={row.data} returnFocus={saveRoutineOpener}
      onClose={() => setShowSaveRoutine(false)} />}
    {updateFrom != null && updatable != null && <UpdateRoutineSheet
      session={row.data} routine={updateFrom} returnFocus={updateRoutineOpener}
      onClose={() => setUpdateFrom(null)} />}
  </div>
}
