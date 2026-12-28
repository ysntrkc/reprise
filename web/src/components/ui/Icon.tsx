import type { ReactNode } from 'react'

/**
 * The design system and session glyphs, drawn inline so they take `currentColor` and ship in the offline
 * shell with no request. The base glyphs are copied from `docs/design-system/assets/Icons/*.svg`.
 */
const GLYPHS = {
  balance: <><circle cx="12" cy="4" r="1" /><path d="M4 7l8 3 8-3M12 10v5m0 0-4 6m4-6 4 6" /></>,
  check: (
    <>
      <path d="M4 12.5l5 5L20 6.5" />
    </>
  ),
  exercises: (
    <>
      <rect x="4" y="4" width="16" height="16" /><path d="M8 9h8" /><path d="M8 13h8" /><path d="M8 17h4" />
    </>
  ),
  history: (
    <>
      <path d="M4 5h16" /><path d="M4 10h16" /><path d="M4 15h10" /><path d="M4 20h6" />
    </>
  ),
  chevron: <><path d="M5 9l7 7 7-7" /></>,
  clock: <><circle cx="12" cy="12" r="9" /><path d="M12 7v5l3 2" /></>,
  info: <><circle cx="12" cy="12" r="9" /><path d="M12 11v6M12 7v1" /></>,
  swap: <><path d="M4 8h16l-4-4M20 16H4l4 4" /></>,
  warn: <><path d="M12 3L2 20h20L12 3Z" /><path d="M12 9v5M12 16.4v.6" /></>,
  offline: (
    <>
      <path d="M2 8.5a15 15 0 0 1 20 0" /><path d="M5.5 12.5a10 10 0 0 1 13 0" /><path d="M9 16.5a5 5 0 0 1 6 0" /><path d="M3 3l18 18" />
    </>
  ),
  plates: (
    <>
      <rect x="3" y="4" width="5" height="16" /><rect x="10" y="7" width="4" height="10" /><path d="M14 12h8" />
    </>
  ),
  settings: (
    <>
      <path d="M4 6h10" /><path d="M18 6h2" /><path d="M14 3v6" /><path d="M4 12h2" /><path d="M10 12h10" /><path d="M6 9v6" /><path d="M4 18h12" /><path d="M20 18h0" /><path d="M16 15v6" />
    </>
  ),
  stats: (
    <>
      <path d="M4 20V14" /><path d="M10 20V9" /><path d="M16 20V12" /><path d="M22 20H2" /><path d="M20 20V4" />
    </>
  ),
  timer: (
    <>
      <circle cx="12" cy="13" r="8" /><path d="M12 13V8" /><path d="M9 2h6" />
    </>
  ),
  train: (
    <>
      <path d="M2 12h20" /><path d="M5 7v10" /><path d="M8 9v6" /><path d="M16 9v6" /><path d="M19 7v10" />
    </>
  ),
} as const satisfies Record<string, ReactNode>

export type IconName = keyof typeof GLYPHS
export const ICON_NAMES = Object.keys(GLYPHS) as IconName[]

export default function Icon({ name, className }: { readonly name: IconName; readonly className?: string }) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="square"
      strokeLinejoin="miter"
      aria-hidden="true"
      className={className}
    >
      {GLYPHS[name]}
    </svg>
  )
}
