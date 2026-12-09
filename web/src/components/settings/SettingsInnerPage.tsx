import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { TOUCH_MIN_CLASS } from '../ui/touch'

export default function SettingsInnerPage({ title, children }: { title: string; children: ReactNode }) {
  return (
    <main className="px-5 py-4 text-ink">
      <Link to="/settings" className={`${TOUCH_MIN_CLASS} mb-3 inline-flex items-center gap-2 text-sm text-ink-dim`}><span aria-hidden="true">←</span>Settings</Link>
      <h1 className="mb-5 font-condensed text-[31px] leading-9 font-bold">{title}</h1>
      {children}
    </main>
  )
}
