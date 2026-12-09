import { useRef, useState, type RefObject } from 'react'
import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatWeight, fromDisplay, toDisplay } from '../../features/units/units'
import { unitOf, type RackEntry } from '../../features/equipment/model'
import { baseOf, perEndPlates, kgToUnit } from '../../features/equipment/ladder'
import { platesPerSide } from '../../lib/plates'
import { inSessionDomain } from '../../features/equipment/storable'
import type { WarmupRung } from '../../features/session/warmups'
import BottomSheet from '../ui/BottomSheet'
import Button from '../ui/Button'

type Props = {
  rungs: WarmupRung[]; workingKg: number; barKg: number | null; placeName: string | null
  rack: RackEntry | null; maxSets: number; returnFocus: RefObject<HTMLButtonElement | null>
  onClose: () => void; onAdd: (rungs: WarmupRung[]) => void
}

export default function WarmupSheet({ rungs, workingKg, barKg, placeName, rack, maxSets, returnFocus, onClose, onAdd }: Props) {
  const unit = useWeightUnit()
  const nextId = useRef(rungs.length)
  const [rows, setRows] = useState<{ id: number; weightKg: number | null; weight: string; reps: string }[]>(() => rungs.map((rung, id) => ({ id, weightKg: rung.weightKg, weight: String(toDisplay(rung.weightKg, unit)), reps: String(rung.reps) })))
  // Keep an untouched tier rung exact when the display unit rounds it.
  const values = rows.map(row => ({ weightKg: row.weightKg ?? fromDisplay(Number(row.weight), unit), reps: Number(row.reps) }))
  const valid = rows.length > 0 && rows.length <= maxSets && rows.every((row, i) => row.weight.trim() !== '' && row.reps.trim() !== ''
    && Number.isFinite(Number(row.weight)) && values[i]!.weightKg >= 0 && inSessionDomain(values[i]!.weightKg)
    && (unit !== 'kg' || Math.abs(Number(row.weight) * 100 - Math.round(Number(row.weight) * 100)) < 1e-8)
    && Number.isSafeInteger(values[i]!.reps) && values[i]!.reps >= 0)
  const patch = (id: number, key: 'weight' | 'reps', value: string) => setRows(rows.map(row => row.id === id ? { ...row, [key]: value, weightKg: key === 'weight' ? null : row.weightKg } : row))
  const perSide = (weightKg: number) => {
    if (rack == null || barKg == null || !Number.isFinite(weightKg)) return null
    if (weightKg === barKg) return 'Empty bar'
    const rackUnit = unitOf(rack)
    const plates = platesPerSide(kgToUnit(weightKg, rackUnit), baseOf(rack), perEndPlates(rack))
    return plates.remainderKg === 0 && plates.perSide.length > 0 ? `${plates.perSide.map(mass => Math.round(mass * 1000) / 1000).join(' · ')} per side` : null
  }
  return <BottomSheet title="Add warm-ups" returnFocus={returnFocus} onClose={onClose}
    action={<Button variant="ghost" aria-label="Close" onClick={onClose}>×</Button>}
    footer={<div className="flex gap-3"><Button variant="secondary" onClick={onClose}>Cancel</Button>
      <Button size="lg" className="flex-1" disabled={!valid} onClick={() => onAdd(values)}>{rows.length === 0 ? 'Add warm-up sets' : `Add ${rows.length} warm-up set${rows.length === 1 ? '' : 's'}`}</Button></div>}>
    <p className="text-sm text-ink-dim">From your first working set, <b>{formatWeight(workingKg, unit)}</b>{barKg == null ? '' : `, on the ${formatWeight(barKg, unit)} bar`}{placeName == null ? '' : ` at ${placeName}`}.</p>
    <ul aria-label="Warm-up sets" className="my-4 border-t border-line">
      {rows.map((row, i) => <li key={row.id} className="grid grid-cols-[32px_minmax(0,1fr)_96px_44px] items-center gap-x-2 gap-y-1 border-b border-line py-2">
        <span className="grid size-8 place-items-center rounded-control border border-line-strong font-condensed text-base font-semibold">W</span>
        <label className="flex items-center gap-2"><span className="sr-only">Warm-up {i + 1} weight</span><input className="min-h-touch w-full min-w-0 border border-line-strong bg-surface px-2" inputMode="decimal" aria-label={`Warm-up ${i + 1} weight`} value={row.weight} onChange={event => patch(row.id, 'weight', event.target.value)} /><span>{unit}</span></label>
        <label className="flex items-center gap-2"><span className="sr-only">Warm-up {i + 1} reps</span><input className="min-h-touch w-full min-w-0 border border-line-strong bg-surface px-2" inputMode="numeric" aria-label={`Warm-up ${i + 1} reps`} value={row.reps} onChange={event => patch(row.id, 'reps', event.target.value)} /><span>reps</span></label>
        <Button variant="ghost" aria-label={`Remove warm-up ${i + 1}`} onClick={() => setRows(rows.filter(other => other.id !== row.id))}>×</Button>
        {perSide(values[i]!.weightKg) != null && <span className="col-start-2 col-end-4 text-xs text-ink-dim">{perSide(values[i]!.weightKg)}</span>}
      </li>)}
    </ul>
    <Button variant="secondary" className="w-full border-dashed" disabled={rows.length >= maxSets} onClick={() => setRows([...rows, { id: nextId.current++, weightKg: rows.at(-1)?.weightKg ?? null, weight: rows.at(-1)?.weight ?? '', reps: rows.at(-1)?.reps ?? '5' }])}>Add a warm-up set</Button>
    <p className="mt-4 text-sm text-ink-dim">Weights come from your working weight and the plates at this place. Nothing is prescribed beyond that.</p>
  </BottomSheet>
}
