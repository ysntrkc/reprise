import { useEffect, useRef } from 'react'
import { createPortal } from 'react-dom'
import type { SymptomEntryInput } from './model'
import SymptomForm from './SymptomForm'

type Props = {
  prefill: Partial<SymptomEntryInput>
  onClose: () => void
}

const PANEL_CLASS =
  'max-h-[90dvh] w-full overflow-y-auto rounded-t-strip bg-ground ' +
  'p-4 pb-[calc(1rem+env(safe-area-inset-bottom))] text-ink'

const CONTROLS_SELECTOR =
  'button:not([disabled]), input:not([disabled]), ' +
  'select:not([disabled]), textarea:not([disabled]), a[href]'

export default function SymptomSheet({ prefill, onClose }: Props) {
  const closeRef = useRef(onClose)
  const cancelRef = useRef<HTMLButtonElement>(null)
  const panelRef = useRef<HTMLDivElement>(null)
  closeRef.current = onClose

  useEffect(() => {
    const focused = document.activeElement instanceof HTMLElement
      ? document.activeElement
      : null
    const overflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    cancelRef.current?.focus()

    const keydown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault()
        closeRef.current()
      }
      if (event.key !== 'Tab') return
      const controls = panelRef.current?.querySelectorAll<HTMLElement>(CONTROLS_SELECTOR)
      if (controls == null || controls.length === 0) return
      const first = controls[0]
      const last = controls[controls.length - 1]
      if (event.shiftKey && document.activeElement === first) {
        event.preventDefault()
        last?.focus()
      } else if (!event.shiftKey && document.activeElement === last) {
        event.preventDefault()
        first?.focus()
      }
    }

    document.addEventListener('keydown', keydown)
    return () => {
      document.removeEventListener('keydown', keydown)
      document.body.style.overflow = overflow
      focused?.focus()
    }
  }, [])

  return createPortal(
    <div
      className='fixed inset-0 z-50 flex items-end bg-ground/80'
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) onClose()
      }}
    >
      <div
        ref={panelRef}
        role='dialog'
        aria-modal='true'
        aria-label='Record symptom'
        className={PANEL_CLASS}
      >
        <div className='mb-3 flex items-center justify-between'>
          <h2 className='text-lg font-semibold'>Record symptom</h2>
          <button
            ref={cancelRef}
            type='button'
            onClick={onClose}
            className='min-h-touch min-w-touch rounded-control px-3 text-ink'
          >
            Close
          </button>
        </div>
        <SymptomForm prefill={prefill} onSaved={onClose} onCancel={onClose} />
      </div>
    </div>,
    document.body,
  )
}
