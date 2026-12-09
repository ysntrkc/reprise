import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import 'fake-indexeddb/auto'
import App from './App'

// Source-text assertions, not computed-style ones: jsdom has no layout engine, so a test that
// rendered <App /> and read getComputedStyle/offsetHeight could never observe the real 79px vs
// 64px mismatch this guards — it would pass whether or not the two values agree. Reading the
// project's own files as text is the same idiom `src/theme/index.css.test.ts` uses, and for the
// same reason `import.meta.dirname` is used rather than `new URL(…, import.meta.url)`: Vite
// rewrites that literal into an http:// asset URL, which `readFileSync` then rejects.
const APP = readFileSync(join(import.meta.dirname, './App.tsx'), 'utf8')
const CSS = readFileSync(join(import.meta.dirname, './index.css'), 'utf8')

describe('App content padding clears the bottom tab bar', () => {
  it('should_deriveTheNavbarHeightFromTheTouchFloor_when_declared', () => {
    // The bar's height is min-h-touch (--reprise-touch-min) plus its 1px border-t. Declaring the
    // sum as its own token, in terms of the touch token, means a change to the touch floor carries
    // through without anyone having to remember to update this constant too.
    expect(CSS).toMatch(
      /--reprise-navbar-height\s*:\s*calc\(\s*var\(\s*--reprise-touch-min\s*\)\s*\+\s*1px\s*\)/,
    )
  })

  it('should_padContentByTheNavbarHeightPlusTheSafeAreaInset_when_read', () => {
    // The exact regression: `pb-16` (64px) no longer clears a 79px bar (44px touch floor + 1px
    // border + 34px home-indicator inset). The fix must be a calc() built from the same two
    // quantities the bar itself pads by — NavBar.tsx's own env(safe-area-inset-bottom) — so the
    // two cannot silently drift apart again the way the fixed px value did.
    expect(APP).toMatch(
      /pb-\[calc\(var\(--reprise-navbar-height\)\+env\(safe-area-inset-bottom\)\)\]/,
    )
  })

  it('should_notReintroduceAHardcodedPixelPadding_when_read', () => {
    // Guards against reverting to the fixed value this finding closed.
    expect(APP).not.toMatch(/\bpb-16\b/)
  })
})

describe('App loading state', () => {
  it('should_showTheSkeletonPrimitive_when_theSessionReadHasNotResolvedYet', () => {
    // given / when: useSession's underlying useLiveQuery reports its pending sentinel
    // synchronously on the very first render, before fake-indexeddb's own read resolves — the
    // same window SettingsPage's equivalent test asserts against. `user` is therefore still
    // `null` here, so `useSyncLoop`'s effect is a no-op and no network call happens.
    render(<App />)

    // then: the canonical `<p className="p-4">Loading…</p>` — the exact literal spec §4 names as
    // what Skeleton replaces — must not be what a cold launch shows.
    expect(screen.getByRole('status')).toHaveAccessibleName('Loading')
    expect(screen.queryByText('Loading…')).not.toBeInTheDocument()
  })
})

describe('App query scope', () => {
  it('should_scopeTheQueryCacheToTheSignedInUser_when_rendered', () => {
    // Source text, like the padding assertions above: rendering App signed in starts the sync loop
    // and its network calls. The expression must be the same identity decision the sign-in wipe
    // makes (`identityOf`), so "which user" is decided in one place.
    expect(APP).toMatch(/<QueryScope userId=\{identityOf\(user \?\? undefined\)\}>/)
  })
})

describe('App persistent storage', () => {
  it('should_askForPersistentStorageOnlyWhileSignedIn_when_rendered', () => {
    // Source text, like the assertions above: rendering App signed in starts the sync loop.
    expect(APP).toMatch(/usePersistentStorage\(user !== null\)/)
  })
})

describe('App stats route', () => {
  it('should_serveTheRecordsBoard_when_theStatsTabIsFollowed', () => {
    // Source text, like the assertions above: rendering App signed in starts the sync loop and
    // its network calls. The tab is dead without this route, and the catch-all would redirect
    // /stats to /routines in silence.
    expect(APP).toMatch(/<Route path="\/stats" element={<StatsPage \/>} \/>/)
  })
})

describe('App stats exercise route', () => {
  it('should_serveOneExercisesStats_when_aBoardRowIsFollowed', () => {
    // given / when: without this route the catch-all redirects every board row to /routines

    // then
    expect(APP).toMatch(/<Route path="\/stats\/:exerciseId" element={<StatsExercisePage \/>} \/>/)
  })
})

describe('App pending deletion banner', () => {
  it('should_mountPendingDeletionBannerBesideOfflineIndicator_when_rendered', () => {
    expect(APP).toMatch(/<OfflineIndicator \/>\s*\{user && <PendingDeletionBanner \/>\}/)
  })
})
