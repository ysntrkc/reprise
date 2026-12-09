import { useEffectEvent, useLayoutEffect, useRef, useState, type RefObject } from 'react'
import { createPortal } from 'react-dom'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import { useModalDialog } from '../ui/useModalDialog'

export type ExercisePicture = { url: string; position: number }

type Props = {
  name: string
  source: string | null | undefined
  pictures: readonly ExercisePicture[]
  initialPicture: ExercisePicture
  returnFocus: RefObject<HTMLButtonElement | null>
  onClose: () => void
  onPictureError: (url: string) => void
}

const ICON_BUTTON = `${TOUCH_MIN_CLASS} grid shrink-0 place-items-center rounded-control disabled:text-picture-foreground/30`

export default function ExercisePictureViewer({
  name, source, pictures, initialPicture, returnFocus, onClose, onPictureError,
}: Props) {
  const dialog = useRef<HTMLDivElement>(null)
  const strip = useRef<HTMLDivElement>(null)
  const close = useRef<HTMLButtonElement>(null)
  const previous = useRef<HTMLButtonElement>(null)
  const next = useRef<HTMLButtonElement>(null)
  const [active, setActive] = useState(initialPicture)
  const onKeyDown = useModalDialog(dialog, { onClose, returnFocus })
  const following = pictures.findIndex((picture) => picture.position >= active.position)
  const index = following === -1 ? pictures.length - 1 : following
  const multiple = pictures.length > 1

  function alignPicture(target: number) {
    const track = strip.current
    if (track !== null) track.scrollLeft = target * track.clientWidth
  }
  const alignCurrentPicture = useEffectEvent(() => {
    alignPicture(index)
    const focused = document.activeElement
    if (!dialog.current?.contains(focused) || focused?.matches(':disabled')) close.current?.focus()
  })
  useLayoutEffect(() => {
    alignCurrentPicture()
  }, [pictures])

  function selectPicture(target: number) {
    const picture = pictures[target]
    if (picture === undefined) return
    // Keep focus in the trap when the currently focused arrow becomes disabled.
    if ((target === 0 && document.activeElement === previous.current)
      || (target === pictures.length - 1 && document.activeElement === next.current)) close.current?.focus()
    setActive(picture)
  }

  function goToPicture(target: number) {
    const track = strip.current
    if (track === null) return
    const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    track.scrollTo({ left: target * track.clientWidth, behavior: reduceMotion ? 'instant' : 'smooth' })
  }

  return createPortal(
    <div ref={dialog} role="dialog" aria-modal="true" aria-label={`${name} pictures`} onKeyDown={onKeyDown}
      className="fixed inset-0 z-[60] grid grid-rows-[auto_minmax(0,1fr)_auto] bg-picture-backdrop pt-[env(safe-area-inset-top)] text-picture-foreground">
      <header className="flex items-center justify-between gap-3 px-4 py-2">
        <div className="min-w-0">
          <h2 className="text-base font-semibold">{name}</h2>
          <p role="status" className="text-sm text-picture-foreground/70">
            {index + 1} / {pictures.length}{source === 'FREE_EXERCISE_DB' && ' · From free-exercise-db'}
          </p>
        </div>
        <button ref={close} type="button" aria-label="Close" className={ICON_BUTTON} onClick={onClose}>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className="size-5">
            <path d="m6 6 12 12M18 6 6 18" />
          </svg>
        </button>
      </header>
      <div ref={strip} className="flex min-w-0 snap-x snap-mandatory overflow-x-auto overflow-y-hidden [scrollbar-width:none]"
        onScroll={({ currentTarget }) => {
          if (currentTarget.clientWidth > 0) {
            const nearest = Math.round(currentTarget.scrollLeft / currentTarget.clientWidth)
            selectPicture(Math.max(0, Math.min(nearest, pictures.length - 1)))
          }
        }}>
        {pictures.map((picture, position) => (
          <img key={picture.position} src={picture.url} alt={`${name}, position ${String(picture.position)}`}
            aria-hidden={position !== index} draggable={false} className="h-full w-full shrink-0 snap-start object-contain"
            onError={() => onPictureError(picture.url)} />
        ))}
      </div>
      <footer className="px-4 pt-2 pb-[max(16px,env(safe-area-inset-bottom))] text-center">
        {multiple && (
          <div role="group" aria-label="Picture navigation" className="mx-auto flex max-w-56 items-center justify-between gap-2">
            <button ref={previous} type="button" aria-label="Previous picture" className={ICON_BUTTON}
              disabled={index === 0} onClick={() => goToPicture(index - 1)}>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className="size-5">
                <path d="m14 5-7 7 7 7" />
              </svg>
            </button>
            <div aria-hidden="true" className="flex items-center gap-2">
              {pictures.map((picture, position) => (
                <span key={picture.position} className={`h-2 rounded-full ${position === index ? 'w-5 bg-accent' : 'w-2 bg-picture-foreground/40'}`} />
              ))}
            </div>
            <button ref={next} type="button" aria-label="Next picture" className={ICON_BUTTON}
              disabled={index === pictures.length - 1} onClick={() => goToPicture(index + 1)}>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className="size-5">
                <path d="m10 5 7 7-7 7" />
              </svg>
            </button>
          </div>
        )}
        <p className="text-xs text-picture-foreground/70">{multiple && 'Swipe or use the arrows. '}Esc, back or Close returns.</p>
      </footer>
    </div>,
    document.body,
  )
}
