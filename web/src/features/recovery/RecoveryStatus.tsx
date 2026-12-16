import type { MuscleState } from './recovery'

export const STATE_LABELS: Record<MuscleState, string> = {
  RECOVERED: 'Recovered', RECOVERING: 'Recovering', FATIGUED: 'Fatigued',
}

const TEXTURE: Record<MuscleState, string> = {
  RECOVERED: 'bg-line-strong',
  RECOVERING: 'bg-raise bg-[repeating-linear-gradient(135deg,var(--reprise-ink-dim)_0_1px,transparent_1px_4px)]',
  FATIGUED: 'bg-ink-dim bg-[radial-gradient(var(--reprise-ground)_1px,transparent_1px)] bg-size-[4px_4px]',
}

export default function RecoveryStatus({ state }: { state: MuscleState }) {
  return <span className="inline-flex items-center gap-1">
    <span aria-hidden="true" className={`size-3 shrink-0 border border-line-strong ${TEXTURE[state]}`} />
    {STATE_LABELS[state]}
  </span>
}
