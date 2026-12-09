import { useEffect, useEffectEvent, useId, useMemo, useRef, useState } from 'react'
import { imageUrl } from '../../features/exercise/images'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import ExercisePictureViewer, { type ExercisePicture } from './ExercisePictureViewer'

type PictureHistoryState = Record<string, unknown> & { exercisePictures?: string }

function pictureHistoryState() {
  return window.history.state as PictureHistoryState | null
}

export function ExerciseImages({ name, paths, source }: { name: string; paths: readonly string[]; source?: string | null }) {
  const [failed, setFailed] = useState<ReadonlySet<string>>(() => new Set())
  const [opened, setOpened] = useState<ExercisePicture | null>(null)
  const opener = useRef<HTMLButtonElement | null>(null)
  const entry = useRef<'open' | 'closing' | null>(null)
  const marker = useId()
  const pictures = useMemo(() => paths.flatMap((path) => imageUrl(path) ?? [])
    .map((url, index) => ({ url, position: index + 1 }))
    .filter(({ url }) => !failed.has(url)), [paths, failed])

  useEffect(() => {
    const onPopState = () => {
      entry.current = null
      setOpened(null)
    }
    window.addEventListener('popstate', onPopState)
    return () => {
      window.removeEventListener('popstate', onPopState)
      if (entry.current === 'open' && pictureHistoryState()?.exercisePictures === marker) window.history.back()
    }
  }, [marker])

  const open = (picture: ExercisePicture, button: HTMLButtonElement) => {
    if (entry.current !== null) return
    // Preserve the router's state so both history entries represent the same route.
    window.history.pushState({ ...pictureHistoryState(), exercisePictures: marker }, '')
    entry.current = 'open'
    opener.current = button
    setOpened(picture)
  }
  const close = () => {
    if (entry.current === 'closing') return
    if (pictureHistoryState()?.exercisePictures === marker) {
      entry.current = 'closing'
      window.history.back()
    } else {
      entry.current = null
      setOpened(null)
    }
  }
  const closeEmptyViewer = useEffectEvent(close)
  useEffect(() => {
    if (opened !== null && pictures.length === 0) closeEmptyViewer()
  }, [opened, pictures.length])

  const markFailed = (url: string) => setFailed((previous) => previous.has(url) ? previous : new Set(previous).add(url))
  if (pictures.length === 0) return null

  return (
    <>
      <div className="mb-3 grid grid-cols-2 gap-2">
        {pictures.map((picture) => {
          const alt = `${name}, position ${String(picture.position)}`
          return (
            <button key={picture.position} type="button" aria-label={`${alt}. Open full screen`}
              onClick={(event) => open(picture, event.currentTarget)}
              className={`${TOUCH_MIN_CLASS} relative self-start rounded-control`}>
              <img src={picture.url} alt={alt} loading="lazy" className="w-full rounded-control border border-line"
                onError={() => markFailed(picture.url)} />
              <span className="absolute right-2 bottom-2 grid size-7 place-items-center rounded-control bg-picture-backdrop/60 text-picture-foreground">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className="size-4">
                  <path d="M9 4H4v5m11-5h5v5M4 15v5h5m11-5v5h-5" />
                </svg>
              </span>
            </button>
          )
        })}
      </div>
      {opened !== null && (
        <ExercisePictureViewer name={name} source={source} pictures={pictures} initialPicture={opened}
          returnFocus={opener} onClose={close} onPictureError={markFailed} />
      )}
    </>
  )
}
