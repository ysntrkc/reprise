import { useState, type RefObject } from 'react'
import { Link } from 'react-router'
import { readInstallDismissed, setInstallDismissed, shouldShowInstallGuide } from '../lib/installState'
import { AddSquareIcon, ShareIcon, Steps } from './InstallSteps'
import { TOUCH_MIN_CLASS } from './ui/touch'

/** Today's nudge to put Reprise on the Home Screen, where iPhone does not clear its data. */
export default function InstallNotice({ returnFocus }: { returnFocus?: RefObject<HTMLElement | null> }) {
  const [dismissed, setDismissed] = useState(readInstallDismissed)
  if (dismissed || !shouldShowInstallGuide()) return null

  return (
    <section aria-labelledby="install-notice" className="mx-5 mt-1 mb-2 grid grid-cols-[minmax(0,1fr)_44px] gap-2 border border-line-strong bg-surface py-3 pr-1 pl-4">
      <p id="install-notice" className="pt-2.5 leading-[22px] font-semibold">Add Reprise to your Home Screen so iPhone keeps your logged sets.</p>
      {/* A failed write (private mode) still hides it for this launch. */}
      <button type="button" aria-label="Not now" onClick={() => { setInstallDismissed(); setDismissed(true); returnFocus?.current?.focus() }} className="flex h-11 w-11 items-center justify-center text-ink-dim">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="square" aria-hidden="true" className="h-5 w-5"><path d="M6 6l12 12M18 6L6 18" /></svg>
      </button>
      <div className="col-span-2 pr-3">
        <Steps items={[
          <>In Safari, tap Share <ShareIcon />.</>,
          <>Tap <b className="font-semibold">Add to Home Screen</b> <AddSquareIcon />.</>,
          'Open Reprise from the new icon and sign in.',
        ]} />
      </div>
      <div className="col-span-2 pr-3">
        <Link to="/settings/install" className={`${TOUCH_MIN_CLASS} inline-flex items-center rounded-control border border-line-strong px-4 text-sm font-semibold`}>Why and how</Link>
      </div>
    </section>
  )
}
