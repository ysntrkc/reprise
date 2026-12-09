import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'

interface AuthScreenProps {
  readonly back?: { to: string; label: string }
  readonly showMark?: boolean
  readonly children: ReactNode
}

function Mark() {
  return (
    <svg aria-hidden="true" viewBox="0 0 64 64" className="size-7 fill-current">
      <g>
        <rect x="6" y="30" width="52" height="4" />
        <rect x="12" y="16" width="7" height="32" rx="1.5" />
        <rect x="21" y="22" width="5" height="20" rx="1.5" />
        <rect x="38" y="22" width="5" height="20" rx="1.5" />
        <rect x="45" y="16" width="7" height="32" rx="1.5" />
      </g>
    </svg>
  )
}

export default function AuthScreen({ back, showMark = true, children }: AuthScreenProps) {
  return (
    <main className="grid min-h-dvh content-start gap-5 bg-ground px-5 pt-6 pb-8 text-ink">
      {back !== undefined && <Link to={back.to} aria-label={back.label} className={`${TOUCH_MIN_CLASS} inline-flex items-center justify-self-start gap-0.5 px-2 text-[13px] text-ink-dim`}>← {back.label}</Link>}
      <div className="grid content-start gap-5">
        {showMark && <div className="flex items-center gap-2.5 font-condensed text-[22px] leading-none font-bold tracking-[0.02em]"><Mark />Reprise</div>}
        {children}
      </div>
    </main>
  )
}
