import { useOnline } from '../api/online'
import ShareSheet from '../features/share/ShareSheet'
import { Fragment, useEffect, useRef, useState } from 'react'
import {
  Controller,
  useFieldArray,
  useForm,
  type FieldArrayWithId,
  type UseFormRegister,
} from 'react-hook-form'
import { useLocation, useNavigate, useParams } from 'react-router'
import { db, type MirroredRow } from '../db/schema'
import { formatDay } from '../features/stats/dates'
import PlacePicker from '../features/place/PlacePicker'
import { useDefaultPlaceId } from '../features/place/useDefaultPlace'
import { useRoutines } from '../features/routine/hooks/useRoutines'
import {
  createRoutine,
  deleteRoutine,
  duplicateRoutine,
  updateRoutine,
  type RoutineDraft,
  type RoutineExerciseDraft,
} from '../features/routine/writes'
import { type ExerciseChoice } from '../features/exercise/ExercisePicker'
import ExercisePickerSheet from '../components/session/ExercisePickerSheet'
import Button from '../components/ui/Button'
import Field from '../components/ui/Field'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { useModalDialog } from '../components/ui/useModalDialog'
import { usePointerReorder } from '../lib/usePointerReorder'
import type { LoggingKind } from '../features/session/types'
import { draftFromRowData, clearRoutineDraft, draftSignature, readRoutineDraft, writeRoutineDraft, type StoredRoutineDraft } from '../features/routine/draft'
import ExerciseListItem from '../components/routine/ExerciseListItem'
import SupersetLink from '../components/routine/SupersetLink'
import { LOGGING_KINDS } from '../features/session/kinds'
import { isLinkedAt, linkAt, unlinkAt } from '../lib/supersets'
import { uuidv7 } from '../lib/uuidv7'
import { removeExerciseAt, reorderExercises, withOrderIndex } from '../features/routine/editor'
import { missingRepsSet } from '../features/routine/setRows'

const EMPTY_DRAFT: RoutineDraft = { name: '', description: '', placeId: '', archived: false, exercises: [] }

/**
 * The catalogue ids in a routine's entries that there is a name to resolve for. A by-name entry
 * (BR-01: null `exerciseId`, non-null `customName`) has none — asking the mirror for its name is
 * meaningless — so this names exactly the set the name-prefill effect wants to look up.
 *
 * The filter is not load-bearing against a crash: Dexie's `getMany` (`dexie/dist/dexie.js`, the
 * `if (key != null)` guard) skips null keys itself before IndexedDB is called, in a real browser
 * as under the test harness, so a stray null would be silently ignored either way. It is here to
 * make the intent legible, and to keep the effect honest if it is ever refactored to a per-key
 * `.get()`, which has no such tolerance. Extracted and exported so that intent has a direct test.
 *
 * `!= null` (loose) is deliberate, the same convention `web/src/lib/supersets.ts` documents: a
 * by-name entry is `exerciseId: null` server-side, and `default-property-inclusion: non_null`
 * (`api/src/main/resources/application.yml`) drops the field from the response entirely, so a
 * pulled row carries `undefined`. A strict `!== null` let that `undefined` through a predicate
 * declared `exerciseId is string` — a lie the type system cannot catch, since
 * `exercisesFromRowData`'s own cast is what produced it.
 */
export function catalogueExerciseIds(exercises: RoutineExerciseDraft[]): string[] {
  return exercises
    .map((exercise) => exercise.exerciseId)
    .filter((exerciseId): exerciseId is string => exerciseId != null)
}

type ExerciseField = FieldArrayWithId<RoutineDraft, 'exercises', 'fieldKey'>

type ExerciseListProps = {
  fields: ExerciseField[]
  /** Current field-array values, kept separate from `fields` so link state reflects `orderIndex`
   *  and `supersetGroup` as the user has them now, not react-hook-form's defaults. */
  exercises: RoutineExerciseDraft[]
  names: Record<string, string>
  register: UseFormRegister<RoutineDraft>
  onMove: (from: number, to: number) => void
  onRemove: (index: number) => void
  onToggle: (gap: number) => void
  onBodyweightChange: (index: number, bodyweight: boolean) => void
  onKindChange: (index: number, kind: LoggingKind) => void
  onSetsChange: (index: number, next: RoutineExerciseDraft) => void
  openId: string | null
  onOpen: (id: string | null) => void
}

/**
 * The `name` prop below compares `field.exerciseId` with `== null` (loose), the convention
 * `web/src/lib/supersets.ts` documents and `de1e36c` established: a by-name entry is
 * `exerciseId: null` server-side and `default-property-inclusion: non_null` drops the field from
 * the response, so a pulled row carries `undefined`. A strict `=== null` was false for it and the
 * row fell through to `names[undefined] ?? undefined`, rendering a blank label.
 */
function ExerciseList({
  fields,
  exercises,
  names,
  register,
  onMove,
  onRemove,
  onToggle,
  onBodyweightChange, onKindChange, onSetsChange, openId, onOpen,
}: ExerciseListProps) {
  const { drag, elements, handleProps } = usePointerReorder(fields.length, onMove)
  if (fields.length === 0) return <p className="px-5 py-3 text-ink-dim">No exercises yet.</p>

  return (
    <ul className="border-t border-line">
      {fields.map((field, index) => (
        <Fragment key={field.fieldKey}>
          <ExerciseListItem
            field={field}
            index={index}
            count={fields.length}
            name={field.exerciseId == null ? null : (names[field.exerciseId] ?? null)}
            register={register}
            kind={exercises[index]?.kind ?? 'STRENGTH'}
            kinds={LOGGING_KINDS}
            onMove={onMove}
            onRemove={onRemove}
            onBodyweightChange={onBodyweightChange}
            onKindChange={onKindChange}
            onSetsChange={onSetsChange}
            exercise={exercises[index] ?? field}
            open={openId === field.id}
            onOpen={() => onOpen(openId === field.id ? null : field.id)}
            rowRef={(element) => { elements.current[index] = element }}
            dragHandle={handleProps(index)}
            dragging={drag?.from === index}
            insertion={drag?.insertion === index}
          />
          {index < fields.length - 1 && (
            <SupersetLink gap={index} linked={isLinkedAt(exercises, index)} onToggle={onToggle} />
          )}
        </Fragment>
      ))}
    </ul>
  )
}

function DraftDialog({ title, changed, restore, onClose, onDiscard, returnFocus }: {
  title: string; changed?: boolean; restore?: () => void; onClose: () => void; onDiscard: () => void
  returnFocus: React.RefObject<HTMLButtonElement | null>
}) {
  const dialog = useRef<HTMLDivElement>(null)
  const onKeyDown = useModalDialog(dialog, { onClose, returnFocus })
  return <div className="fixed inset-0 z-50 flex items-end bg-ground/80">
    <div ref={dialog} role="dialog" aria-modal="true" aria-label={title} onKeyDown={onKeyDown}
      className="w-full border-t border-line-strong bg-raise p-5 pb-[max(20px,env(safe-area-inset-bottom))]">
      <h2 className="font-condensed text-2xl font-semibold">{title}</h2>
      {changed && <p className="my-3 text-sm text-ink-dim">The routine changed since these edits. Saving the restored draft will check its original version.</p>}
      <div className="mt-4 flex gap-2">
        <Button variant="secondary" onClick={onDiscard}>Discard</Button>
        <Button variant="secondary" onClick={restore ?? onClose}>{restore ? 'Restore' : 'Keep editing'}</Button>
      </div>
    </div>
  </div>
}

function sessionNotice(state: unknown): { verb: 'Saved' | 'Updated'; day: string } | null {
  const { savedFromSession, updatedFromSession } = (state ?? {}) as { savedFromSession?: unknown; updatedFromSession?: unknown }
  if (typeof savedFromSession === 'string') return { verb: 'Saved', day: savedFromSession }
  if (typeof updatedFromSession === 'string') return { verb: 'Updated', day: updatedFromSession }
  return null
}

function RoutineEditor({ id }: { id: string | undefined }) {
  const navigate = useNavigate()
  const location = useLocation()
  // B1 saves a new routine from a session, B2 updates this one; either leaves a one-time notice.
  const [fromSessionNotice] = useState<{ verb: 'Saved' | 'Updated'; day: string } | null>(() => sessionNotice(location.state))

  useEffect(() => {
    if (sessionNotice(location.state) != null) {
      void navigate({ pathname: location.pathname, search: location.search, hash: location.hash }, { replace: true, state: null })
    }
  }, [location.pathname, location.search, location.hash, location.state, navigate])

  const isNew = id === 'new'
  // includeArchived: an archived routine must still be reachable by its own edit link.
  const routines = useRoutines(true)
  const existing = isNew ? undefined : routines?.find((routine) => routine.id === id)
  const defaultPlace = useDefaultPlaceId()

  const { register, control, handleSubmit, reset, getValues, setValue, watch } = useForm<RoutineDraft>({
    defaultValues: EMPTY_DRAFT,
  })
  const watchedExercises = watch('exercises')
  const archived = watch('archived')
  const [openId, setOpenId] = useState<string | null>(null)
  const [pickerOpen, setPickerOpen] = useState(false)
  const [descriptionOpen, setDescriptionOpen] = useState(false)
  const online = useOnline()
  const [shareOpen, setShareOpen] = useState(false)
  const [menuOpen, setMenuOpen] = useState(false)
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [confirmDiscard, setConfirmDiscard] = useState(false)
  const [restoreDraft, setRestoreDraft] = useState<StoredRoutineDraft | null>(null)
  const [dirty, setDirty] = useState(false)
  const [busy, setBusy] = useState(false)
  const addButton = useRef<HTMLButtonElement>(null)
  const backButton = useRef<HTMLButtonElement>(null)
  const baseline = useRef(draftSignature(EMPTY_DRAFT))
  const pendingRestore = useRef(false)
  const draftId = id ?? 'new' 
  // keyName renamed: RoutineExerciseDraft already has its own `id`, which would otherwise collide
  // with react-hook-form's default field key of the same name.
  const { fields, append, replace } = useFieldArray({ control, name: 'exercises', keyName: 'fieldKey' })
  const [names, setNames] = useState<Record<string, string>>({})
  const [saveError, setSaveError] = useState<string | null>(null)
  // Reset the form from the loaded row exactly once — the live query can re-emit later (e.g. a
  // background sync), and that must not clobber an edit already in progress.
  const initialised = useRef(false)
  // The version the form was actually filled from — captured once, alongside `reset(...)`, in the
  // same effect the `initialised` guard protects. `updateRoutine` must assert this version, not
  // whatever the mirror row holds at submit time: a pull landing between mount and submit can move
  // the row past what the user was shown, and asserting the newer version would overwrite that
  // pulled change silently instead of raising the conflict Key Decision 2 requires.
  const basedOnVersion = useRef<number | null>(null)

  useEffect(() => {
    if (initialised.current || (!isNew && !existing)) return
    // A new routine waits for the place default, so it lands in the baseline and the form is not dirty.
    if (isNew && defaultPlace === undefined) return
    initialised.current = true
    const values = existing ? draftFromRowData(existing.data) : { ...EMPTY_DRAFT, placeId: defaultPlace ?? '' }
    baseline.current = draftSignature(values)
    basedOnVersion.current = existing?.version ?? null
    const stored = readRoutineDraft(draftId)
    if (stored && (isNew ? stored.basedOnVersion === null : stored.basedOnVersion !== null) && draftSignature(stored.values) !== baseline.current) {
      pendingRestore.current = true
      setRestoreDraft(stored)
    } else {
      clearRoutineDraft(draftId)
    }
    // A new routine's form is usable before the two queries answer; keep what was already typed.
    reset(values, { keepDirtyValues: isNew })
  }, [existing, isNew, defaultPlace, draftId, reset])

  useEffect(() => {
    const subscription = watch(() => {
      if (!initialised.current || pendingRestore.current) return
      const values = getValues()
      const changed = draftSignature(values) !== baseline.current
      setDirty(changed)
      if (changed) writeRoutineDraft(draftId, { values, basedOnVersion: basedOnVersion.current })
      else clearRoutineDraft(draftId)
    })
    return () => subscription.unsubscribe()
  }, [draftId, watch, getValues])

  const exerciseIdsKey = JSON.stringify(catalogueExerciseIds(watchedExercises))
  useEffect(() => {
    const exerciseIds = JSON.parse(exerciseIdsKey) as string[]
    void db.exercises
      .bulkGet(exerciseIds)
      .then((rows) => {
        const found = rows.filter((row): row is MirroredRow => row !== undefined)
        setNames((current) => ({ ...current, ...Object.fromEntries(found.map((row) => [row.id, String(row.data.name)])) }))
      })
      .catch((cause: unknown) => {
        // The names fall back to raw ids — degraded, not broken — so log rather than surface, the
        // house pattern in useSyncLoop and SignOutControl. A rejection here (db closed by a
        // sign-out mid-render, a quota error) must not escape as an unhandled rejection.
        console.error('Could not load exercise names for the routine editor:', cause)
      })
  }, [exerciseIdsKey])

  if (!isNew && !routines) return <p className="p-4">Loading…</p>
  if (!isNew && !existing) return <p className="p-4">Routine not found.</p>

  const onSubmit = handleSubmit(async (draft) => {
    if (busy) return
    const unfinished = draft.exercises.find((exercise) => (exercise.kind ?? 'STRENGTH') === 'STRENGTH' && missingRepsSet(exercise) != null)
    if (unfinished) {
      // The row error inside the entry names the set; opening it shows that error.
      setOpenId(unfinished.id)
      setSaveError('Not saved: some sets have no reps.')
      return
    }
    setBusy(true)
    setSaveError(null)
    const now = new Date().toISOString()
    try {
      // Inside the try on purpose: `withOrderIndex` calls `sanitizeRoutine`, which throws on an
      // id that is not a place, and the catch below is what turns that into a message the user
      // sees rather than an unhandled rejection.
      const ordered = withOrderIndex(draft)
      if (isNew) {
        await createRoutine(db, { name: ordered.name, description: ordered.description, placeId: ordered.placeId, exercises: ordered.exercises }, now)
      } else if (id && basedOnVersion.current !== null) {
        await updateRoutine(db, id, ordered, now, basedOnVersion.current)
      } else {
        // Not reachable through the rendered form — the early returns above guarantee the row is
        // loaded and the effect captures its version before a submit button exists. Kept explicit
        // so that if a refactor ever breaks that guarantee, the user is told the save did not
        // happen rather than being navigated away as though it did.
        setSaveError('Could not save — the routine is still loading. Try again.')
        return
      }
      // react-router 8's NavigateFunction is typed `void | Promise<void>`; `void` marks the
      // possible promise deliberately unawaited rather than left floating. Navigate only on
      // success — on failure the user must stay on the form, with their input intact.
      clearRoutineDraft(draftId)
      void navigate('/routines')
    } catch {
      setSaveError('Could not save. Your changes are still here — try again.')
    } finally {
      setBusy(false)
    }
  })

  const onDelete = async () => {
    if (!id || isNew || busy) return
    setBusy(true)
    try {
      await deleteRoutine(db, id, new Date().toISOString())
      clearRoutineDraft(draftId)
      void navigate('/routines')
    } catch {
      setSaveError('Could not delete. Try again.')
    } finally {
      setBusy(false)
    }
  }

  const addExercise = (choice: ExerciseChoice) => {
    const entryId = uuidv7()
    setOpenId(entryId)
    append({
      id: entryId,
      // BR-01: the picker sets exactly one of these, and the CHECK constraint accepts either.
      exerciseId: choice.kind === 'catalogue' ? choice.exerciseId : null,
      customName: choice.kind === 'custom' ? choice.customName : null,
      orderIndex: fields.length,
      // A freshly added entry is appended at the end, never between an existing pair, so it never
      // starts linked.
      supersetGroup: null,
      // The entry owns its kind. It starts with the picked exercise's default, and a later change
      // to that exercise default cannot rewrite this stored entry.
      //
      // `bodyweight` is deliberately NOT seeded beside it. Absent and `false` are different
      // requests: `RoutineExerciseResolver.withSeededBodyweight` seeds the flag from the
      // catalogue's `equipment` value only when `entry.bodyweight() == null`, so an explicit
      // `false` on a freshly added pull-up suppresses that seed permanently and the entry is
      // stored `is_bodyweight = false`. `SetRow`'s `offerPlates` then offers a barbell plate
      // calculator for it, and `weightKg` silently means *total moved* instead of *added* load.
      kind: choice.kind === 'catalogue' ? choice.defaultKind : 'STRENGTH',
    })
    if (choice.kind === 'catalogue') {
      setNames((current) => ({ ...current, [choice.exerciseId]: choice.name }))
    }
  }

  // Every one of these reads current VALUES rather than `fields`: `fields` holds react-hook-form's
  // default values for the array, and rebuilding from it would silently drop the user's typing.
  const currentExercises = () =>
    getValues('exercises').map((exercise, index) => ({ ...exercise, orderIndex: index }))

  /**
   * The checkbox field written by `setValue` rather than `register`. `register` on a checkbox seeds form
   * state from the DOM's `checked` the moment the input mounts, which would put an explicit
   * `bodyweight: false` on every entry nobody has touched — the value that permanently suppresses
   * the server's catalogue seed. Writing it only from this handler is what keeps "nobody has said"
   * expressible as an absent key, and it keeps an explicit un-tick expressible as `false`.
   */
  const setBodyweight = (index: number, bodyweight: boolean) =>
    setValue(`exercises.${index}.bodyweight`, bodyweight)

  /** A lift's committed rows, written field by field so an absent form stays an absent key. */
  const setSets = (index: number, next: RoutineExerciseDraft) => {
    setValue(`exercises.${index}.targetSets`, next.targetSets)
    setValue(`exercises.${index}.targetReps`, next.targetReps)
    setValue(`exercises.${index}.targetSetReps`, next.targetSetReps)
    setValue(`exercises.${index}.targetWeightKg`, next.targetWeightKg)
    setValue(`exercises.${index}.targetSetWeightsKg`, next.targetSetWeightsKg)
  }

  const moveExercise = (from: number, to: number) => replace(reorderExercises(currentExercises(), from, to))
  const removeExercise = (index: number) => replace(removeExerciseAt(currentExercises(), index))
  const toggleSuperset = (gap: number) => {
    const exercises = currentExercises()
    replace(isLinkedAt(exercises, gap) ? unlinkAt(exercises, gap) : linkAt(exercises, gap))
  }

  const discardRestore = () => {
    pendingRestore.current = false
    setRestoreDraft(null)
    clearRoutineDraft(draftId)
  }
  const restore = () => {
    if (!restoreDraft) return
    basedOnVersion.current = restoreDraft.basedOnVersion
    pendingRestore.current = false
    reset(restoreDraft.values)
    setDirty(true)
    setRestoreDraft(null)
  }
  const duplicate = async () => {
    if (!id || busy) return
    setBusy(true)
    try {
      const copiedId = await duplicateRoutine(db, id, new Date().toISOString())
      void navigate(`/routines/${copiedId}`)
    } catch {
      setSaveError('Could not duplicate. Try again.')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="flex min-h-dvh flex-col bg-ground text-ink">
      <header ref={(element) => { backButton.current = element?.querySelector('button') ?? null }} className="flex min-h-16 items-center px-2">
        <Button variant="ghost" aria-label="Back to Today" disabled={busy}
          onClick={() => { if (dirty) setConfirmDiscard(true); else { clearRoutineDraft(draftId); void navigate('/routines') } }}>←</Button>
        <h1 className="flex-1 pl-2 font-condensed text-xs uppercase tracking-widest text-ink-dim">Routine</h1>
        {!isNew && <Button variant="ghost" aria-label="More" aria-expanded={menuOpen} onClick={() => setMenuOpen(!menuOpen)}>⋯</Button>}
      </header>
      {/* Blur first: a row typed into but not yet committed (Safari does not blur it on a button tap) commits before Save reads it. */}
      <form onSubmit={(event) => { (document.activeElement as HTMLElement | null)?.blur(); void onSubmit(event) }} className="flex flex-1 flex-col">
        {!isNew && menuOpen && <div className="flex flex-col border-y border-line bg-surface px-5">
          <Button variant="ghost" disabled={busy} onClick={() => void duplicate()}>Duplicate</Button>
          <Button variant="ghost" disabled={busy || !online} onClick={() => setShareOpen(true)}>Share</Button>
          {!online && <p className="text-xs text-warn">Sharing needs a connection</p>}
        {/*
          Edit only. `CreateRoutineRequest`'s own javadoc states the rule: "`archived` and
          `originRoutineId` are not accepted: a new routine is active, and the origin is set only by
          `RoutineService.duplicate`. The server owns both." A create that carried `archived: true`
          therefore recorded an archived row in the mirror and an active one on the server, and the
          next pull silently un-archived it — no conflict, no error, no dead letter. A routine you
          are creating has no state to archive, so the control belongs only on the edit route, where
          `ReplaceRoutineRequest` does accept the field.
        */}
          <Button variant="ghost" aria-label="Archived" aria-pressed={archived === true} disabled={busy}
            onClick={() => setValue('archived', !archived)}>{archived ? 'Unarchive' : 'Archive'}</Button>
          {confirmDelete ? <div className="py-3">
            <p className="mb-2 text-sm">Delete this routine?</p>
            <Button variant="secondary" disabled={busy} onClick={() => setConfirmDelete(false)}>Cancel delete</Button>
            <Button variant="ghost" className="text-warn" disabled={busy} onClick={() => void onDelete()}>Delete routine</Button>
          </div> : <Button variant="ghost" className="text-warn" onClick={() => setConfirmDelete(true)}>Delete…</Button>}
        </div>}
        {fromSessionNotice != null && (
          <p role="status" className="mx-5 mb-3 border-l-2 border-line-strong px-3 py-2 text-[13px] leading-[18px] text-ink-dim">
            {fromSessionNotice.verb} from your session on {formatDay(fromSessionNotice.day)}. Check the targets, then use it from Today.
          </p>
        )}
        <div className="px-5">
          <label className="sr-only" htmlFor="routine-name">Name</label>
          <input id="routine-name" {...register('name', { required: true })} placeholder="Routine name" maxLength={120}
            className={`${TOUCH_MIN_CLASS} w-full border-b border-line bg-transparent py-2 font-condensed text-4xl font-semibold`} />
          <div className="my-3 flex flex-wrap items-center gap-3">
            <Controller control={control} name="placeId" render={({ field }) => (
              <PlacePicker label="Place" quiet value={field.value === undefined || field.value === '' ? null : field.value}
                onChange={(value) => field.onChange(value ?? '')} allowEmpty emptyOptionLabel="No place" />
            )} />
            <Button variant="ghost" aria-expanded={descriptionOpen} onClick={() => setDescriptionOpen(!descriptionOpen)}>
              {watch('description') ? `${watch('description')} · edit description` : 'Add description'}
            </Button>
          </div>
          {descriptionOpen && <div className="mb-4"><Field label="Description">{({ id }) => (
            <textarea id={id} {...register('description')} className={`${TOUCH_MIN_CLASS} w-full border border-line-strong bg-surface p-3`} />
          )}</Field></div>}
        </div>
        <section aria-label="Exercises">
          <ExerciseList fields={fields} exercises={watchedExercises} names={names} register={register}
            onMove={moveExercise} onRemove={removeExercise} onToggle={toggleSuperset}
            onBodyweightChange={setBodyweight} onKindChange={(index, kind) => {
              setValue(`exercises.${index}.kind`, kind)
              if (kind !== 'STRENGTH') {
                setValue(`exercises.${index}.targetWeightKg`, undefined)
                // A8: the arrays are refused on HOLD and CARDIO, so they go with the kind.
                setValue(`exercises.${index}.targetSetReps`, undefined)
                setValue(`exercises.${index}.targetSetWeightsKg`, undefined)
              }
            }}
            onSetsChange={setSets}
            openId={openId} onOpen={setOpenId} />
        </section>
        <div ref={(element) => { addButton.current = element?.querySelector('button') ?? null }} className="p-5"><Button variant="secondary" className="w-full border-dashed"
          onClick={() => setPickerOpen(true)}>+ Add exercise</Button></div>
        {saveError && <p role="alert" className="px-5 pb-4 text-sm text-warn">{saveError}</p>}
        <footer className="sticky bottom-0 mt-auto border-t border-line bg-surface p-4 pb-[max(16px,env(safe-area-inset-bottom))]">
          <Button type="submit" size="lg" className="w-full" disabled={busy}>Save</Button>
        </footer>
      </form>
      {shareOpen && id && <ShareSheet routineId={id} returnFocus={backButton} onClose={() => setShareOpen(false)} />}
      {pickerOpen && <ExercisePickerSheet mode="add" returnFocus={addButton} onPick={addExercise} onClose={() => setPickerOpen(false)} />}
      {confirmDiscard && <DraftDialog title="Discard changes?" returnFocus={backButton} onClose={() => setConfirmDiscard(false)}
        onDiscard={() => { clearRoutineDraft(draftId); void navigate('/routines') }} />}
      {restoreDraft && <DraftDialog title="Restore unsaved changes?" returnFocus={backButton}
        changed={restoreDraft.basedOnVersion !== (existing?.version ?? null)} restore={restore} onClose={() => void navigate('/routines')} onDiscard={discardRestore} />}
    </div>
  )
}

export default function RoutineEditorPage() {
  const { id } = useParams<{ id: string }>()
  // `key` on the id, so switching routines remounts rather than reusing the instance. The form's
  // one-shot `initialised` guard and the version it captured are both per-mount state; without the
  // key they survive a param change and the editor renders one routine's values while saving
  // against another's row.
  return <RoutineEditor key={id ?? 'new'} id={id} />
}
