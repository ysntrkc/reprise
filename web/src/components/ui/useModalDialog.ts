import { useLayoutEffect, type KeyboardEvent, type RefObject } from 'react'

const CONTROLS = 'button, input:not([type="hidden"]), select, textarea, a[href], [tabindex]'

let openDialogs = 0
let bodyOverflow = ''

type Options = {
  onClose: () => void
  returnFocus: RefObject<HTMLElement | null>
  initialFocus?: string
}

function focusable(root: HTMLElement | null, selector: string) {
  return [...(root?.querySelectorAll<HTMLElement>(selector) ?? [])]
    .filter((control) => control.tabIndex >= 0 && !control.matches(':disabled, [hidden], [aria-hidden="true"]'))
}

export function useModalDialog(ref: RefObject<HTMLElement | null>, {
  onClose, returnFocus, initialFocus = CONTROLS,
}: Options) {
  useLayoutEffect(() => {
    if (openDialogs === 0) {
      bodyOverflow = document.body.style.overflow
      document.body.style.overflow = 'hidden'
    }
    openDialogs += 1
    focusable(ref.current, initialFocus)[0]?.focus()
    return () => {
      openDialogs -= 1
      if (openDialogs === 0) document.body.style.overflow = bodyOverflow
      returnFocus.current?.focus()
    }
  }, [ref, returnFocus, initialFocus])

  return (event: KeyboardEvent<HTMLElement>) => {
    if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      onClose()
    }
    if (event.key !== 'Tab') return
    const controls = focusable(ref.current, CONTROLS)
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
}
