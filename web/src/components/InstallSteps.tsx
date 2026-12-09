import type { ReactNode } from 'react'

function Icon({ children }: { children: ReactNode }) {
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="square" strokeLinejoin="miter" aria-hidden="true" className="inline h-4 w-4 align-[-3px]">{children}</svg>
}

export const ShareIcon = () => <Icon><path d="M8 9H5v11h14V9h-3M12 3v12M8 7l4-4 4 4" /></Icon>
export const AddSquareIcon = () => <Icon><rect x="4" y="4" width="16" height="16" /><path d="M12 8v8M8 12h8" /></Icon>

/** The numbered list the notice and the install page share. */
export function Steps({ items, large = false }: { items: ReactNode[]; large?: boolean }) {
  return (
    <ol className={`grid gap-2 ${large ? 'text-[15px] leading-[22px]' : 'text-sm'}`}>
      {items.map((item, index) => (
        <li key={index} className="grid grid-cols-[24px_minmax(0,1fr)] gap-2">
          <span aria-hidden="true" className="font-condensed text-[17px] leading-5 font-bold text-ink-dim">{index + 1}</span>
          <span>{item}</span>
        </li>
      ))}
    </ol>
  )
}
