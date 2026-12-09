import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { LoginReturn, SignedOutConsent, SignedOutShare } from './ConsentRedirects'

const ID = 'AbC-_123456789012345xy'.slice(0, 22)
const SHARE_TOKEN = '1234567890123456789012345678901234567890123'

function Where() {
  const { pathname, search } = useLocation()
  return <p data-testid="where">{pathname + search}</p>
}

function renderAt(path: string, element: React.ReactNode, route: string) {
  render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path={route} element={element} />
        <Route path="*" element={<Where />} />
      </Routes>
    </MemoryRouter>,
  )
}

describe('SignedOutConsent', () => {
  it('should_sendToLoginWithTheRequest_when_signedOut', () => {
    renderAt(`/oauth/consent?request=${ID}`, <SignedOutConsent />, '/oauth/consent')
    expect(screen.getByTestId('where')).toHaveTextContent(`/login?consent=${ID}`)
  })

  it('should_sendToPlainLogin_when_theIdIsMalformed', () => {
    renderAt('/oauth/consent?request=https://evil.example', <SignedOutConsent />, '/oauth/consent')
    expect(screen.getByTestId('where')).toHaveTextContent(/^\/login$/)
  })
})

describe('SignedOutShare', () => {
  it('should_sendToLoginWithShareToken_when_signedOut', () => {
    renderAt(`/share/${SHARE_TOKEN}`, <SignedOutShare />, '/share/:token')
    expect(screen.getByTestId('where')).toHaveTextContent(`/login?share=${SHARE_TOKEN}`)
  })

  it('should_sendToPlainLogin_when_shareTokenIsMalformed', () => {
    renderAt('/share/bad', <SignedOutShare />, '/share/:token')
    expect(screen.getByTestId('where')).toHaveTextContent(/^\/login$/)
  })
})

describe('LoginReturn', () => {
  it('should_returnToTheConsentRequest_when_signedIn', () => {
    renderAt(`/login?consent=${ID}`, <LoginReturn />, '/login')
    expect(screen.getByTestId('where')).toHaveTextContent(`/oauth/consent?request=${ID}`)
  })

  it('should_returnToTheSharedRoutine_when_signedInWithShareToken', () => {
    renderAt(`/login?share=${SHARE_TOKEN}`, <LoginReturn />, '/login')
    expect(screen.getByTestId('where')).toHaveTextContent(`/share/${SHARE_TOKEN}`)
  })

  it('should_prioritizeConsentDestination_when_bothConsentAndShareArePresent', () => {
    renderAt(`/login?consent=${ID}&share=${SHARE_TOKEN}`, <LoginReturn />, '/login')
    expect(screen.getByTestId('where')).toHaveTextContent(`/oauth/consent?request=${ID}`)
  })

  it.each([['/login'], ['/login?consent=../evil'], ['/login?consent=https://evil.example'], ['/login?share=bad'], ['/login?share=short']])(
    'should_goToRoutines_when_consentOrShareIsMissingOrBad_%s',
    (path) => {
      renderAt(path, <LoginReturn />, '/login')
      expect(screen.getByTestId('where')).toHaveTextContent(/^\/routines$/)
    },
  )
})

