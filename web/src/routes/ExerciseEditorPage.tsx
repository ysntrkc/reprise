import { useEffect, useRef, useState } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { Link, useNavigate, useParams } from 'react-router'
import { api } from '../api/instance'
import { useOnline } from '../api/online'
import Button from '../components/ui/Button'
import Field from '../components/ui/Field'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db } from '../db/schema'
import { pullAfterWrite } from '../db/sync'
import { parseExercise } from '../features/exercise/catalogue'
import { createExercise, updateExercise, type ExerciseDraft } from '../features/exercise/writes'
import { LOGGING_KINDS, asLoggingKind } from '../features/session/kinds'

const EMPTY: ExerciseDraft = {
  name: '', defaultKind: 'STRENGTH', force: null, level: null, mechanic: null, equipment: null, category: null,
  primaryMuscles: [], secondaryMuscles: [], instructions: [],
}

/**
 * Muscle lists are comma-separated in the form: the names are short tokens that never contain a
 * comma, so a comma is an unambiguous separator.
 *
 * Neither half trims or drops blanks, for the same reason `textToLines` does not — the field is
 * controlled, so every keystroke round-trips through both. An earlier version trimmed and filtered
 * here, which meant the comma the user had just typed produced an empty trailing part, that part
 * was dropped, and the comma disappeared from the field before the next character arrived. Typing
 * "lats, middle back" left "latsmiddleback" and a second muscle could not be entered at all.
 * Cleaning happens once, on save, via `cleanLines`.
 */
const toList = (text: string): string[] => text.split(',')
const fromList = (values: string[]): string => values.join(',')

/**
 * Instructions are one step per line in a textarea: a step is prose and routinely contains a
 * comma, so `\n` is the only separator that cannot occur inside the data. A comma split silently
 * tore "Keeping your back straight, lower the bar." in two the moment the field was touched, and
 * compounded on every later edit.
 *
 * Blank lines are dropped only by `cleanLines`, on save — never on keystroke, or a freshly typed
 * newline would collapse before the next character reached it.
 */
const linesToText = (values: string[]): string => values.join('\n')
const textToLines = (text: string): string[] => text.split('\n')
const cleanLines = (values: string[]): string[] =>
  values.map((line) => line.trim()).filter((line) => line.length > 0)

const CONTROL = `${TOUCH_MIN_CLASS} w-full rounded-control border border-line bg-surface px-3 text-ink`

function TextField({ label, value, onChange, maxLength, hint }: {
  label: string; value: string; onChange: (value: string) => void; maxLength: number; hint?: string
}) {
  return (
    <Field label={label} hint={hint}>
      {({ id, describedBy }) => <input id={id} aria-describedby={describedBy} value={value} maxLength={maxLength} onChange={(event) => onChange(event.target.value)} className={`${CONTROL} ${label === 'Name' ? 'font-condensed text-2xl font-semibold' : ''}`} />}
    </Field>
  )
}

function TextAreaField({ label, value, onChange, hint }: {
  label: string; value: string; onChange: (value: string) => void; hint: string
}) {
  return (
    <Field label={label} hint={hint}>
      {({ id, describedBy }) => <textarea id={id} aria-describedby={describedBy} value={value} rows={6} onChange={(event) => onChange(event.target.value)} className={`${CONTROL} min-h-36 p-3`} />}
    </Field>
  )
}

function ExerciseEditor({ id }: { id: string | undefined }) {
  const navigate = useNavigate()
  const editing = id !== undefined

  const mirrored = useLiveQuery(async () => {
    if (id === undefined) return null
    const row = await db.exercises.get(id)
    return row === undefined ? null : parseExercise(row)
  }, [id])

  const [draft, setDraft] = useState<ExerciseDraft>(EMPTY)
  const [error, setError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  // Kept current, not read once: a control that is disabled forever because the device happened to
  // be offline when the page opened is its own bug.
  const online = useOnline()

  // Seed the form from the mirrored row exactly once. The live query re-emits on any later change
  // to that row — a background pull from the 60-second sync loop is enough — and re-running the
  // populate step would overwrite an edit already in progress.
  const initialised = useRef(false)
  // The version the form was actually populated from, captured in the same guarded step. `save`
  // asserts this, not `mirrored.version`: a pull landing between mount and Save moves the row past
  // what the user was shown, and sending the newer version would let the server accept the write
  // and silently drop the pulled change instead of raising the 409 Key Decision 2 requires.
  const basedOnVersion = useRef<number | null>(null)

  useEffect(() => {
    if (!mirrored || initialised.current) return
    initialised.current = true
    const { name, defaultKind, force, level, mechanic, equipment, category, primaryMuscles, secondaryMuscles, instructions } = mirrored
    setDraft({ name, defaultKind: asLoggingKind(defaultKind), force, level, mechanic, equipment, category, primaryMuscles, secondaryMuscles, instructions })
    basedOnVersion.current = mirrored.version
  }, [mirrored])

  const set = <K extends keyof ExerciseDraft>(key: K, value: ExerciseDraft[K]) =>
    setDraft((current) => ({ ...current, [key]: value }))

  const save = async () => {
    if (!online || saving || draft.name.trim().length === 0) return
    setSaving(true)
    setError(null)
    // Blank entries and stray whitespace are dropped here, not while typing — see `cleanLines`.
    // All three list fields, because all three are controlled and so must stay lossless per keystroke.
    const payload: ExerciseDraft = {
      ...draft,
      primaryMuscles: cleanLines(draft.primaryMuscles),
      secondaryMuscles: cleanLines(draft.secondaryMuscles),
      instructions: cleanLines(draft.instructions),
    }
    try {
      if (editing) {
        if (id === undefined || basedOnVersion.current === null) {
          throw new Error('This exercise is not on this device.')
        }
        await updateExercise(api, id, payload, basedOnVersion.current)
      } else {
        await createExercise(api, payload)
      }
    } catch (cause) {
      // Only a failure of the write itself lands here. Keep the user on the form so they can fix
      // the input or retry.
      setError(cause instanceof Error ? cause.message : 'The exercise could not be saved.')
      setSaving(false)
      return
    }
    // The write succeeded. Nothing from here on may be reported as its failure: a retry from this
    // form mints a fresh UUIDv7 (`writes.ts`) and would create a duplicate row. `pullAfterWrite`
    // brings the new row through the mirror's one read path, waits out an in-flight poll, and
    // records (never throws) a pull it cannot complete (§4.3). The `.catch` is belt-and-braces:
    // a regression that made it throw still could not report a failed save here.
    await pullAfterWrite(db, api).catch(() => {})
    void navigate(id === undefined ? '/exercises' : `/exercises/${id}`, { replace: true })
  }

  // Edit route only: `/exercises/new` has no row to load and keeps rendering its blank form at once.
  if (editing && mirrored === undefined) {
    return <main className="px-5 py-4"><p>Loading…</p></main>
  }
  if (editing && mirrored === null) {
    return (
      <main className="px-5 py-4">
        <p>This exercise is not on this device.</p>
        <Link to="/exercises" className="inline-flex min-h-11 items-center border border-line px-3">Back to exercises</Link>
      </main>
    )
  }
  // BR-05: a catalogue row (null ownerId) is immutable and the server answers 403. Deep links to
  // `/exercises/<catalogue-id>/edit` reach here — refuse with the reason on screen rather than
  // render a savable form. Spec §3.3 rules out a control that is always shown and sometimes refused.
  if (editing && mirrored && mirrored.ownerId === null) {
    return (
      <main className="px-5 py-4">
        <h1 className="mb-4 text-[20px] font-semibold">Edit exercise</h1>
        <p className="mb-2">
          This is a catalogue exercise. Catalogue exercises are shared and cannot be edited — only
          exercises you added yourself can be changed.
        </p>
        <Link to={`/exercises/${id ?? ''}`} className="inline-flex min-h-11 items-center border border-line px-3">Back to the exercise</Link>
      </main>
    )
  }

  return (
    <main className="px-5 pt-1 pb-32">
      <header className="mb-4 flex min-h-13 items-center gap-2">
        <Link replace to={id === undefined ? "/exercises" : `/exercises/${id}`} aria-label="Back to exercises" className="inline-flex min-h-11 min-w-11 items-center justify-center text-2xl text-ink-dim">×</Link>
        <h1 className="text-[20px] font-semibold">{editing ? 'Edit exercise' : 'New exercise'}</h1>
      </header>

      {!online && (
        <p className="mb-3 border border-warn bg-surface p-3 text-sm">
          Creating or changing an exercise needs a connection. In a session you can log it by name
          instead — that works offline.
        </p>
      )}
      {error !== null && (
        <p role="alert" className="mb-3 border border-warn bg-surface p-3 text-sm">{error}</p>
      )}

      {/* Bounds match CreateExerciseRequest exactly. */}
      <div className="flex flex-col gap-4">
        <div className="grid grid-cols-[minmax(0,1fr)_auto] items-end gap-3">
          <TextField label="Name" value={draft.name} maxLength={160} onChange={(value) => set('name', value)} />
          <div>
            <span className="mb-1 block font-condensed text-xs font-semibold uppercase tracking-wider text-ink-dim">Kind</span>
            <div role="group" aria-label="Kind" className="flex border border-line">
              {LOGGING_KINDS.map((kind) => <Button key={kind.value} variant="ghost" className={`px-2! text-sm ${draft.defaultKind === kind.value ? 'border-b-2 border-accent bg-accent-tint! text-ink!' : ''}`} disabled={saving} aria-pressed={draft.defaultKind === kind.value} onClick={() => set('defaultKind', kind.value)}>{kind.label}</Button>)}
            </div>
          </div>
        </div>
        <h2 className="mt-1 text-xs uppercase tracking-widest text-ink-dim">Details · optional</h2>
        <TextField label="Equipment" value={draft.equipment ?? ''} maxLength={40} onChange={(value) => set('equipment', value || null)} />
        <TextField label="Category" value={draft.category ?? ''} maxLength={30} onChange={(value) => set('category', value || null)} />
        <div className="grid grid-cols-2 gap-3">
          <TextField label="Level" value={draft.level ?? ''} maxLength={20} onChange={(v) => set('level', v || null)} />
          <TextField label="Mechanic" value={draft.mechanic ?? ''} maxLength={20} onChange={(v) => set('mechanic', v || null)} />
        </div>
        <TextField label="Force" value={draft.force ?? ''} maxLength={20} onChange={(v) => set('force', v || null)} />
        <TextField label="Primary muscles" hint="Separate with commas." value={fromList(draft.primaryMuscles)} maxLength={400} onChange={(v) => set('primaryMuscles', toList(v))} />
        <TextField label="Secondary muscles" value={fromList(draft.secondaryMuscles)} maxLength={400} onChange={(v) => set('secondaryMuscles', toList(v))} />
        <TextAreaField label="Instructions" value={linesToText(draft.instructions)} hint="One step per line." onChange={(v) => set('instructions', textToLines(v))} />
      </div>
      <footer className="fixed inset-x-0 bottom-0 z-40 flex gap-2 border-t border-line bg-ground px-5 pt-3 pb-[max(16px,env(safe-area-inset-bottom))]">
        <Button variant="secondary" size="lg" disabled={saving} onClick={() => void navigate(id === undefined ? '/exercises' : `/exercises/${id}`, { replace: true })}>Cancel</Button>
        <Button size="lg" className="flex-1" onClick={() => void save()} disabled={!online || saving || draft.name.trim().length === 0}>{saving ? 'Saving…' : 'Save'}</Button>
      </footer>
    </main>
  )
}

export default function ExerciseEditorPage() {
  const { id } = useParams()
  // `key` on the id, so moving between `/exercises/:id/edit` links (or to `/exercises/new`)
  // remounts rather than reusing the instance. The one-shot `initialised` guard and the version
  // it captured are per-mount; without the key they survive a param change and the form would
  // save one exercise's edits against another's row.
  return <ExerciseEditor key={id ?? 'new'} id={id} />
}
