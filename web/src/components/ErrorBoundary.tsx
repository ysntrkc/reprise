import { Component, type ErrorInfo, type ReactNode } from 'react'
import { useCopy } from '../lib/useCopy'
import Button from './ui/Button'
import { TOUCH_MIN_CLASS } from './ui/touch'

interface ErrorBoundaryProps {
  readonly children: ReactNode
  /** Injected so a test can observe it; the app reloads the page. */
  readonly reload?: () => void
}

interface ErrorBoundaryState {
  readonly details: string | null
}

/** What "Copy details" hands over: enough to find the fault, and nothing the user logged. */
function describe(error: unknown, componentStack?: string | null): string {
  const cause = error instanceof Error ? (error.stack ?? `${error.name}: ${error.message}`) : String(error)
  return [
    cause,
    componentStack ? `Component stack:${componentStack}` : null,
    // A share link's path is its secret, and this text is meant to be sent to someone.
    `Path: ${window.location.pathname.replace(/^\/share\/.+/, '/share/…')}`,
    `Browser: ${navigator.userAgent}`,
  ]
    .filter((line) => line !== null)
    .join('\n\n')
}

function Fallback({ details, reload }: { details: string; reload: () => void }) {
  const { copied, copyError, copy } = useCopy()
  return (
    <main role="alert" className="flex min-h-[85dvh] flex-col justify-center gap-6 px-5 py-8">
      <span aria-hidden="true" className="h-0.5 w-10 bg-accent" />
      <h1 className="text-balance font-condensed text-[39px] font-bold leading-10">
        Something broke on this screen
      </h1>
      <p className="max-w-[32ch] text-ink-dim">
        <b className="font-semibold text-ink">Your workouts are still saved on this phone.</b> Reload to
        carry on.
      </p>
      <div className="grid gap-3">
        <Button size="lg" className="w-full" onClick={reload}>
          Reload
        </Button>
        <Button variant="secondary" className="w-full" onClick={() => void copy(details)}>
          Copy details
        </Button>
        <p role="status" className="min-h-[18px] text-[13px] leading-[18px] text-ink-dim">
          {copied && 'Copied. Send it to whoever runs your Reprise.'}
          {copyError && 'Select and copy it manually.'}
        </p>
        {copyError && (
          <pre className="max-h-40 overflow-auto whitespace-pre-wrap break-words border border-line p-3 text-[13px] leading-[18px] text-ink-dim select-text">
            {details}
          </pre>
        )}
        {/*
          For the page that throws every time: Reload reopens the same address, and an installed
          app has no address bar to leave it by. A plain link, not a router one, so following it
          loads the app again and this boundary starts clean.
        */}
        <a href="/" className={`${TOUCH_MIN_CLASS} flex items-center justify-center font-semibold text-ink-dim`}>
          Back to the start
        </a>
      </div>
    </main>
  )
}

/**
 * Replaces a page that threw while rendering with a way out.
 *
 * Without one React unmounts the whole tree, which in an installed PWA is a blank screen with no
 * reload control. Everything a session needs is already in IndexedDB and `localStorage`, so a reload
 * restores it; the fallback says so, because that is the question someone mid-workout has. When the
 * same page fails again after the reload, "Back to the start" opens the app at its first screen.
 *
 * A class because React offers no hook for this. It catches render-time errors only: one thrown in
 * an event handler or a rejected promise never reaches it.
 */
export default class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  override state: ErrorBoundaryState = { details: null }

  static getDerivedStateFromError(error: unknown): ErrorBoundaryState {
    return { details: describe(error) }
  }

  override componentDidCatch(error: unknown, info: ErrorInfo): void {
    this.setState({ details: describe(error, info.componentStack) })
  }

  override render(): ReactNode {
    if (this.state.details === null) return this.props.children
    return (
      <Fallback details={this.state.details} reload={this.props.reload ?? (() => window.location.reload())} />
    )
  }
}
