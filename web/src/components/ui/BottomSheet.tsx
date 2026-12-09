import { useId, useRef, type ReactNode, type RefObject } from 'react'
import { createPortal } from 'react-dom'
import { useModalDialog } from './useModalDialog'

type SheetProps = {
  title?: string
  ariaLabel?: string
  maxHeight?: string
  /** The session screen's sheets: open to 4rem below the top edge, footerless, the body clearing the safe area. */
  fullHeight?: boolean
  /** Spaces the body's children 1rem apart, the header included, instead of a header margin. */
  stacked?: boolean
  /** The selector of the control focused on open (`useModalDialog`); the first control by default. */
  initialFocus?: string
  returnFocus: RefObject<HTMLElement | null>
  onClose: () => void
  action?: ReactNode
  footer?: ReactNode
  children: ReactNode
}

/** Shared phase 4 sheet chrome, with the existing focus trap and safe-area footer. */
export default function BottomSheet({
  title, ariaLabel, maxHeight = '90dvh', fullHeight = false, stacked = false, initialFocus, returnFocus, onClose, action, footer, children,
}: SheetProps) {
  const dialog = useRef<HTMLDivElement>(null)
  const titleId = useId()
  const onKeyDown = useModalDialog(dialog, { onClose, returnFocus, initialFocus })
  return createPortal(
    <div className="fixed inset-0 z-50 bg-ground/80">
      <div ref={dialog} role="dialog" aria-modal="true" aria-label={ariaLabel} aria-labelledby={ariaLabel ? undefined : titleId} onKeyDown={onKeyDown}
        style={fullHeight ? undefined : { maxHeight }}
        className={`absolute inset-x-0 bottom-0 ${fullHeight ? 'top-16 ' : ''}flex flex-col border-t border-line-strong bg-raise text-ink`}>
        <div aria-hidden="true" className="mx-auto mt-2 h-1 w-9 shrink-0 bg-line-strong" />
        <div className={`${stacked ? 'flex flex-1 flex-col gap-4' : 'flex-1'} overflow-y-auto px-5 ${fullHeight ? 'pt-2 pb-[max(16px,env(safe-area-inset-bottom))]' : 'pt-3 pb-5'}`}>
          <header className={`${stacked ? '' : fullHeight ? 'mb-4 ' : 'mb-3 '}flex items-center justify-between gap-2`}>
            {title && <h2 id={titleId} className="font-condensed text-3xl font-semibold">{title}</h2>}
            {action}
          </header>
          {children}
        </div>
        {footer && <footer className="border-t border-line px-5 pt-3 pb-[max(16px,env(safe-area-inset-bottom))]">{footer}</footer>}
      </div>
    </div>,
    document.body,
  )
}

