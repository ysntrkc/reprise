import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import NavBar from './NavBar'
import { TOUCH_MIN_CLASS } from './ui/touch'

const renderAt = (path: string) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <NavBar />
    </MemoryRouter>,
  )

describe('NavBar', () => {
  it('should_linkToEveryTopLevelDestination_when_rendered', () => {
    // given / when
    renderAt('/routines')

    // then
    expect(screen.getByRole('link', { name: 'Train' })).toHaveAttribute('href', '/routines')
    expect(screen.getByRole('link', { name: 'History' })).toHaveAttribute('href', '/sessions')
    expect(screen.getByRole('link', { name: 'Exercises' })).toHaveAttribute('href', '/exercises')
    expect(screen.getByRole('link', { name: 'Stats' })).toHaveAttribute('href', '/stats')
    expect(screen.getByRole('link', { name: 'Settings' })).toHaveAttribute('href', '/settings')
  })

  it('should_renderNothing_when_onASessionScreen', () => {
    // given / when: RestTimerBar already owns the bottom edge there, and two bottom bars collide.
    const { container } = renderAt('/sessions/018f0000-0000-7000-8000-000000000001')

    // then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_renderNothing_when_aSessionScreenPathCarriesATrailingSlash', () => {
    // given / when: react-router 8 ignores a trailing slash when matching, so `SessionPage` and its
    // sticky `RestTimerBar` render at this path exactly as they do without one. A path-matching
    // exclusion that does not agree puts both bottom bars on screen together — the one collision
    // this whole exclusion exists to prevent.
    const { container } = renderAt('/sessions/018f0000-0000-7000-8000-000000000001/')

    // then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_renderNothing_when_onTheConsentScreen', () => {
    // given / when
    const { container } = renderAt('/oauth/consent')

    // then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_render_when_onTheSessionsList', () => {
    // given / when: the list is a destination; only the single-session screen is the exception.
    renderAt('/sessions')

    // then
    expect(screen.getByRole('link', { name: 'History' })).toBeInTheDocument()
  })

  it('should_render_when_startingANewSession', () => {
    // given / when: /sessions/new redirects to Train — no rest timer bar there.
    renderAt('/sessions/new')

    // then
    expect(screen.getByRole('link', { name: 'History' })).toBeInTheDocument()
  })

  it('should_markOnlyTheCurrentDestinationAsActive_when_rendered', () => {
    // given / when: NavLink sets aria-current="page" on the matched link, which is what a screen
    // reader announces and what distinguishes the active link from the rest.
    renderAt('/exercises')

    // then
    expect(screen.getByRole('link', { name: 'Exercises' })).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('link', { name: 'Train' })).not.toHaveAttribute('aria-current')
    expect(screen.getByRole('link', { name: 'History' })).not.toHaveAttribute('aria-current')
    expect(screen.getByRole('link', { name: 'Settings' })).not.toHaveAttribute('aria-current')
  })

  it('should_styleTheCurrentDestinationDistinctly_when_rendered', () => {
    // given / when: `aria-current` alone does not pin the visible indicator — `NavLink` sets that
    // attribute whatever the `className` callback returns, so deleting the active style leaves the
    // attribute test green and the sighted user with no way to tell where they are.
    renderAt('/exercises')

    // then
    // Re-pointed from `toHaveClass('font-bold')` to the semantic tokens: `text-ink` vs
    // `text-ink-dim` is a meaning — "this is where you are" — not a Tailwind name chosen for looks.
    // `aria-current` alone (see the Given) can't catch a deleted active style; this can.
    expect(screen.getByRole('link', { name: 'Exercises' })).toHaveClass('text-ink')
    expect(screen.getByRole('link', { name: 'History' })).not.toHaveClass('text-ink')
  })

  it('should_payTheSafeAreaInset_when_pinnedToTheBottomEdge', () => {
    // given / when: on an iPhone the home indicator sits on top of a bar that does not pay this.
    // index.html already declares viewport-fit=cover, so env() resolves to a real value today.
    renderAt('/routines')

    // then
    expect(screen.getByRole('navigation').className).toContain('env(safe-area-inset-bottom)')
  })

  it('should_meetTheTouchFloor_when_renderingEachDestination', () => {
    // given / when
    renderAt('/routines')

    // then: every tab is a touch target, held to the shared floor via the token, not an inline size.
    for (const link of screen.getAllByRole('link')) {
      expect(link).toHaveClass(TOUCH_MIN_CLASS)
    }
  })

  it('should_nameTheFiveDestinations_when_rendered', () => {
    // given / when
    renderAt('/routines')

    // then: Train is the routine library you start from, History is the session log.
    expect(screen.getAllByRole('link').map((link) => link.textContent)).toEqual([
      'Train',
      'History',
      'Exercises',
      'Stats',
      'Settings',
    ])
  })

  it('should_markStatsAsActive_when_onOneExercisesStats', () => {
    // given / when: NavLink matches a parent path, so the tab stays lit on the detail screen
    renderAt('/stats/018f0000-0000-7000-8000-000000000001')

    // then
    expect(screen.getByRole('link', { name: 'Stats' })).toHaveAttribute('aria-current', 'page')
  })

  it.each(['/settings/places/p1/equipment', '/settings/places/p1/equipment/'])(
    'should_renderNothing_when_onTheRackEditor_%s',
    (path) => {
      const { container } = renderAt(path)
      expect(container).toBeEmptyDOMElement()
    },
  )

  it('should_render_when_onThePlacesList', () => {
    renderAt('/settings/places')
    expect(screen.getByRole('link', { name: 'Settings' })).toBeInTheDocument()
  })

  it('should_stand56TallWithAnIconOverTheLabel_when_rendered', () => {
    renderAt('/routines')
    for (const link of screen.getAllByRole('link')) {
      expect(link).toHaveClass('h-14', 'flex-col')
      expect(link.querySelector('svg')).toHaveClass('size-5')
    }
  })

  it('should_ruleTheActiveTabWithTheAccent_when_current', () => {
    renderAt('/exercises')
    expect(screen.getByRole('link', { name: 'Exercises' })).toHaveClass('border-t-2', 'border-accent')
    expect(screen.getByRole('link', { name: 'Train' })).toHaveClass('border-transparent')
  })
})

it.each(['/welcome', '/welcome/', '/routines/new', '/routines/new/', '/routines/r1', '/routines/r1/'])(
  'should_hideTabs_when_onFocusedPhase4Screen_%s', (path) => {
    expect(renderAt(path).container).toBeEmptyDOMElement()
  },
)

it.each(['/stats/symptoms/new', '/stats/symptoms/new/', '/stats/symptoms/s1', '/stats/symptoms/s1/', '/exercises/new', '/exercises/new/', '/exercises/e1/edit', '/exercises/e1/edit/'])(
  'should_hideTabs_when_onPhase5Editor_%s', (path) => {
    expect(renderAt(path).container).toBeEmptyDOMElement()
  },
)
it.each(['/stats/symptoms', '/exercises/e1', '/settings/export', '/settings/data', '/settings/tokens'])(
  'should_keepTabs_when_onPhase5ListOrInnerPage_%s', (path) => {
    renderAt(path)
    expect(screen.getByRole('navigation')).toBeInTheDocument()
  },
)

it.each(['/share/abc', '/share/abc/'])(
  'should_hideTabs_when_onSharePage_%s', (path) => {
    expect(renderAt(path).container).toBeEmptyDOMElement()
  },
)


it.each(['/reset-password', '/reset-password/'])(
  'should_hideBar_when_onResetPassword_%s', (path) => {
    // Given / When
    const { container } = renderAt(path)
    // Then
    expect(container).toBeEmptyDOMElement()
  },
)
