import { useWeightUnit } from '../units/UnitProvider'
import { toDisplay, type WeightUnit } from '../units/units'
import { useEffect, useId, useMemo, useRef, useState, type RefObject } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { useForm, type FieldErrors } from 'react-hook-form'
import type { ApiClient } from '../../api/client'
import { useOnline } from '../../api/online'
import { api } from '../../api/instance'
import { ProblemError } from '../../api/problem'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'
import BottomSheet from '../../components/ui/BottomSheet'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { formatIsoDay, todayIn, toIsoDate } from '../stats/dates'
import {
  createMeasurement,
  getMeasurement,
  getMeasurementOn,
  updateMeasurement,
  removeMeasurement,
} from './api'
import { draftOf, keptWeightKg, typedOverExisting } from './draft'
import { MEASUREMENT_FIELDS } from './fields'
import { measurementKeys } from './queries'
import {
  measurementDraftSchema,
  type BodyMeasurement,
  type MeasurementDraft,
} from './schema'

type Props = {
  initial?: BodyMeasurement
  apiClient?: ApiClient
  today?: string
  onSaved?: (measurement: BodyMeasurement) => void
  onCancel?: () => void
  onDeleted?: (measurement: BodyMeasurement) => void
  returnFocus?: RefObject<HTMLButtonElement | null>
}

function displayDraft(draft: MeasurementDraft, unit: WeightUnit): MeasurementDraft {
  return { ...draft, weightKg: draft.weightKg == null ? undefined : toDisplay(draft.weightKg, unit) }
}

function emptyDraft(today: string): MeasurementDraft {
  return {
    measuredOn: today,
    ...Object.fromEntries(MEASUREMENT_FIELDS.map(({ key }) => [key, undefined])),
    note: undefined,
  }
}

function endsWithType(cause: unknown, suffix: string): cause is ProblemError {
  return (
    cause instanceof ProblemError &&
    cause.problem.status === 409 &&
    cause.problem.type?.endsWith(suffix) === true
  )
}

function errorFor(
  errors: FieldErrors<MeasurementDraft>,
  key: keyof MeasurementDraft | 'root',
): string | undefined {
  if (key === 'root') return errors.root?.message
  return errors[key]?.message
}

export default function MeasurementForm({
  initial,
  apiClient = api,
  today = toIsoDate(todayIn(new Date())),
  onSaved,
  onCancel,
  onDeleted,
  returnFocus,
}: Props) {
  const formId = useId()
  const deleteOpened = useRef(false)
  const unit = useWeightUnit()
  // Keep the exact kg draft: an untouched rounded pound readout must never rewrite stored weight.
  const weightKg = useRef(initial?.weightKg)
  const previousUnit = useRef(unit)
  const queryClient = useQueryClient()
  const schema = useMemo(() => measurementDraftSchema(today, unit), [today, unit])
  const [editing, setEditing] = useState<BodyMeasurement | undefined>(initial)
  const online = useOnline()
  const [saving, setSaving] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [saveError, setSaveError] = useState<string | null>(null)

  const {
    register,
    handleSubmit,
    reset,
    setError,
    setValue,
    formState: { dirtyFields, errors },
  } = useForm<MeasurementDraft>({
    defaultValues: initial === undefined ? emptyDraft(today) : displayDraft(draftOf(initial), unit),
  })

  const resetKg = (draft: MeasurementDraft) => {
    weightKg.current = draft.weightKg
    reset(displayDraft(draft, unit))
  }
  useEffect(() => {
    if (previousUnit.current !== unit) {
      setValue('weightKg', weightKg.current == null ? undefined : toDisplay(weightKg.current, unit))
      previousUnit.current = unit
    }
  }, [unit, setValue])

  const submit = handleSubmit(async (draft) => {
    if (!online || saving || deleting) return
    const parsed = schema.safeParse({ ...draft, weightKg: weightKg.current })
    if (!parsed.success) {
      for (const issue of parsed.error.issues) {
        const field = issue.path[0]
        setError(
          typeof field === 'string' && field !== 'root'
            ? (field as keyof MeasurementDraft)
            : 'root',
          { message: issue.message },
        )
      }
      return
    }

    setSaving(true)
    setNotice(null)
    setSaveError(null)
    try {
      const saved =
        editing === undefined
          ? await createMeasurement(apiClient, parsed.data)
          : await updateMeasurement(
              apiClient,
              editing.id,
              editing.version,
              parsed.data,
            )
      setEditing(saved)
      resetKg(draftOf(saved))
      await queryClient.invalidateQueries({ queryKey: measurementKeys.all })
      onSaved?.(saved)
    } catch (cause) {
      if (endsWithType(cause, 'duplicate-resource')) {
        const existing = await getMeasurementOn(apiClient, parsed.data.measuredOn)
        if (existing === undefined) {
          setSaveError('The existing measurement could not be loaded. Try again.')
        } else {
          const merged = typedOverExisting(existing, parsed.data, dirtyFields)
          setEditing(existing)
          resetKg(merged)
          setNotice(
            'A measurement already existed for this date. You are editing it now.',
          )
        }
      } else if (
        editing !== undefined &&
        endsWithType(cause, 'version-conflict')
      ) {
        const server = await getMeasurement(apiClient, editing.id)
        setEditing(server)
        resetKg(draftOf(server))
        setNotice(
          'This measurement changed elsewhere. The server values are shown.',
        )
      } else {
        setSaveError(
          cause instanceof Error ? cause.message : 'The measurement could not be saved.',
        )
      }
    } finally {
      setSaving(false)
    }
  })

  const remove = async () => {
    if (editing === undefined || !online || saving || deleting) return
    setDeleting(true)
    setDeleteError(null)
    try {
      await removeMeasurement(apiClient, editing.id, editing.version)
      await queryClient.invalidateQueries({ queryKey: measurementKeys.all })
      setConfirmDelete(false)
      onDeleted?.(editing)
    } catch (cause) {
      if (endsWithType(cause, 'version-conflict')) {
        try {
          const server = await getMeasurement(apiClient, editing.id)
          setEditing(server)
          resetKg(draftOf(server))
          setNotice('This measurement changed elsewhere. The server values are shown.')
        } catch (readError) {
          setDeleteError(readError instanceof Error ? readError.message : 'The measurement could not be loaded. Try again.')
        }
      } else {
        setDeleteError(cause instanceof Error ? cause.message : 'The measurement could not be deleted.')
      }
    } finally {
      setDeleting(false)
    }
  }
  const inSheet = returnFocus !== undefined && onCancel !== undefined
  const actions = (
    <div className="flex gap-2">
      {onCancel !== undefined && <Button variant="secondary" size="lg" disabled={saving || deleting} onClick={onCancel}>Cancel</Button>}
      <Button type="submit" form={formId} size="lg" className="flex-1" disabled={!online || saving || deleting}>
        {saving ? 'Saving…' : 'Save measurement'}
      </Button>
    </div>
  )
  const form = (
    <form id={formId} onSubmit={(event) => void submit(event)} className="flex flex-col gap-3">
      {editing !== undefined && (
        <p className="text-xs text-ink-dim">
          Editing measurement from {formatIsoDay(editing.measuredOn)}
        </p>
      )}

      <Field label="Date" error={errorFor(errors, 'measuredOn')}>
        {({ id, describedBy }) => (
          <input
            id={id}
            type="date"
            max={today}
            aria-describedby={describedBy}
            {...register('measuredOn')}
            className={`${TOUCH_MIN_CLASS} rounded-control border border-line bg-surface px-3 text-ink`}
          />
        )}
      </Field>

      <div className="grid grid-cols-2 gap-3">
        {MEASUREMENT_FIELDS.map((field) => (
          <Field
            key={field.key}
            label={`${field.label} (${field.key === 'weightKg' ? unit : field.unit})`}
            error={errorFor(errors, field.key)}
          >
            {({ id, describedBy }) => (
              <input
                id={id}
                aria-describedby={describedBy}
                type="number"
                inputMode="decimal"
                min={field.key === 'weightKg' ? toDisplay(field.min, unit) : field.min}
                max={field.key === 'weightKg' ? toDisplay(field.max, unit) : field.max}
                step={field.key === 'weightKg' && unit === 'lb' ? 0.1 : field.step}
                {...register(field.key, {
                  setValueAs: (value: string | number) =>
                    typeof value === 'string' && value.trim() === ''
                      ? undefined
                      : Number(value),
                })}
                onInput={(event) => {
                  if (field.key !== 'weightKg') return
                  weightKg.current = keptWeightKg(weightKg.current, unit, event.currentTarget.value)
                }}
                className={`${TOUCH_MIN_CLASS} rounded-control border border-line bg-surface px-3 font-condensed text-xl tabular-nums text-ink`}
              />
            )}
          </Field>
        ))}
      </div>

      <Field label="Note" error={errorFor(errors, 'note')}>
        {({ id, describedBy }) => (
          <textarea
            id={id}
            maxLength={1000}
            aria-describedby={describedBy}
            {...register('note', {
              setValueAs: (value: string) =>
                value.trim() === '' ? undefined : value,
            })}
            className="min-h-24 rounded-control border border-line bg-surface p-3 text-ink"
          />
        )}
      </Field>

      {errorFor(errors, 'root') !== undefined && (
        <p role="alert" className="text-xs text-warn">
          {errorFor(errors, 'root')}
        </p>
      )}
      {!online && (
        <p className="text-xs text-ink-dim">Measurements need a connection.</p>
      )}
      {notice !== null && (
        <p role="status" className="text-xs text-ink-dim">{notice}</p>
      )}
      {saveError !== null && (
        <p role="alert" className="text-xs text-warn">{saveError}</p>
      )}

      {editing !== undefined && (
        confirmDelete ? (
          <div className="border border-warn p-3">
            <p className="mb-2 text-sm text-ink">Delete this measurement?</p>
            <div className="flex gap-2">
              <Button autoFocus variant="secondary" disabled={deleting} onClick={() => { setConfirmDelete(false); setDeleteError(null) }}>Keep</Button>
              <Button variant="secondary" className="border-warn text-warn" disabled={!online || saving || deleting} onClick={() => void remove()}>{deleting ? 'Deleting…' : 'Delete'}</Button>
            </div>
          </div>
        ) : <Button autoFocus={deleteOpened.current} variant="ghost" className="self-start text-warn" disabled={saving || deleting} onClick={() => { deleteOpened.current = true; setConfirmDelete(true) }}>Delete measurement</Button>
      )}
      {deleteError !== null && <p role="alert" className="text-sm text-warn">{deleteError}</p>}
      {!inSheet && actions}
    </form>
  )
  return inSheet ? (
    <BottomSheet title={editing === undefined ? 'Add measurement' : 'Edit measurement'} returnFocus={returnFocus} onClose={() => { if (!saving && !deleting) onCancel() }} action={<Button variant="ghost" aria-label="Close" disabled={saving || deleting} onClick={onCancel}>×</Button>} footer={actions}>
      {form}
    </BottomSheet>
  ) : form
}
