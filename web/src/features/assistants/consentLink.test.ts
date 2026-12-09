import { describe, expect, it } from 'vitest'
import { consentPath, loginPathFor } from './consentLink'

const ID = 'A'.repeat(22)

describe('consent links', () => {
  it('should_carryTheRequestId_when_buildingTheLoginPath', () => {
    expect(loginPathFor(ID)).toBe(`/login?consent=${ID}`)
  })

  it.each([['../evil'], ['A'.repeat(21)], ['A'.repeat(23)], [''], [null]])(
    'should_dropTheValue_when_%s_isNotAnId',
    (bad) => {
      expect(loginPathFor(bad)).toBe('/login')
    },
  )

  it('should_buildTheConsentPath_when_givenAnId', () => {
    expect(consentPath(ID)).toBe(`/oauth/consent?request=${ID}`)
  })
})
