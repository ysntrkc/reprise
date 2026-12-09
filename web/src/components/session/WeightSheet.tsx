import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatWeight } from '../../features/units/units'
import { useId, useRef, useState, type RefObject } from 'react'
import { useModalDialog } from '../ui/useModalDialog'
import { createPortal } from 'react-dom'
import type { Observed } from '../../features/equipment/inference'
import { rackFigure } from '../../features/equipment/ladder'
import type { RackEntry } from '../../features/equipment/model'
import type { LoggingKind } from '../../features/session/types'
import Button from '../ui/Button'
import PlateCalculator from './PlateCalculator'
import WeightEntry from './WeightEntry'

type WeightSheetProps = {
  exerciseName: string
  setNumber: number
  label: string
  value: number | null
  kind: LoggingKind
  bodyweight: boolean
  sessionId: string
  observed: Observed | null
  rack: RackEntry | null
  /** Two same-kind entries at this place: no plate tray. */
  rackOff?: boolean
  /** 2 when a dumbbell weight is a total: the rack's rungs are each hand's. */
  hands?: 1 | 2
  returnFocus: RefObject<HTMLButtonElement | null>
  onChange: (value: number | null) => void
  onClose: () => void
}

export default function WeightSheet({
  exerciseName, setNumber, label, value, kind, bodyweight, sessionId, observed, rack, rackOff = false,
  hands = 1, returnFocus, onChange, onClose,
}: WeightSheetProps) {
  const unit = useWeightUnit()
  const [draft, setDraft] = useState(value)
  const titleId = useId()
  const dialog = useRef<HTMLDivElement>(null)
  // Decision 4: beside the account-unit total, the figure on the rack's own scale (only when they differ).
  const onRack = draft == null ? null : rackFigure(draft, rack, unit)
  const dumbbell = rack?.kind === 'LOADABLE_DUMBBELL' || rack?.kind === 'FIXED_DUMBBELL'
  const offerPlates = kind === 'STRENGTH' && !bodyweight && draft != null && draft > 0 && !dumbbell && !rackOff

  const onKeyDown = useModalDialog(dialog, { onClose, returnFocus, initialFocus: 'input' })

  return createPortal(
    <div className="fixed inset-0 z-50 bg-ground/80">
      <div
        ref={dialog}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        className="absolute inset-x-0 bottom-0 top-16 flex flex-col border-t border-line-strong bg-raise text-ink"
        onKeyDown={onKeyDown}
      >
        <div aria-hidden="true" className="mx-auto mt-2 h-1 w-9 shrink-0 bg-line-strong" />
        <div className="flex-1 overflow-y-auto px-5 pb-4 pt-2">
          <div className="mb-4 flex items-center justify-between gap-2">
            <h2 id={titleId} className="text-xs font-semibold uppercase tracking-widest text-ink-dim">
              Weight · {exerciseName} · set {setNumber}
            </h2>
            <Button variant="ghost" onClick={onClose}>Cancel</Button>
          </div>
          <WeightEntry
            label={label} value={draft} sessionId={sessionId} observed={observed} rack={rack} hands={hands}
            readOnly={false} onChange={setDraft}
          />
          {onRack != null && <p className="mt-2 text-sm text-ink-dim tabular-nums">{onRack} on this rack.</p>}
          {offerPlates && <PlateCalculator targetKg={draft} rack={rack} onPick={setDraft} />}
        </div>
        <footer className="shrink-0 border-t border-line px-5 pt-3 pb-[max(16px,env(safe-area-inset-bottom))]">
          <Button size="lg" className="w-full" onClick={() => { onChange(draft); onClose() }}>
            {draft == null ? 'Clear weight' : `Use ${formatWeight(draft, unit)}${onRack == null ? '' : ` · ${onRack}`}`}
          </Button>
        </footer>
      </div>
    </div>,
    document.body,
  )
}
