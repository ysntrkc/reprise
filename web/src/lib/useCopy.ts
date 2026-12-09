import { useEffect, useRef, useState } from 'react'

/** How long "Copied" stays on the button. */
export const COPIED_MS = 2000

/**
 * Copy to the clipboard, or say it could not: the API is absent outside a secure context and may be
 * refused, and then the caller shows the text for a manual copy instead.
 */
export function useCopy() {
  const [copied, setCopied] = useState(false)
  const [copyError, setCopyError] = useState(false)
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null)

  useEffect(() => () => { if (timer.current !== null) clearTimeout(timer.current) }, [])

  async function copy(text: string) {
    if (navigator.clipboard?.writeText == null) { setCopyError(true); return }
    try {
      await navigator.clipboard.writeText(text)
      setCopied(true)
      setCopyError(false)
      if (timer.current !== null) clearTimeout(timer.current)
      timer.current = setTimeout(() => setCopied(false), COPIED_MS)
    } catch {
      setCopyError(true)
    }
  }

  function reset() {
    setCopied(false)
    setCopyError(false)
  }

  return { copied, copyError, copy, reset }
}
