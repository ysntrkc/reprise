import { describe, expect, it } from 'vitest'
import { notificationClickAction, parsePushPayload, targetUrl } from './swPush'

const ORIGIN = 'https://app.reprise.fyi'

describe('parsePushPayload', () => {
  it('should_readTitleBodyAndUrl_when_thePayloadIsComplete', () => {
    // given
    const data = JSON.stringify({ title: 'Leg day', body: 'Squats are next', url: '/sessions/1' })

    // when / then
    expect(parsePushPayload(data)).toEqual({ title: 'Leg day', body: 'Squats are next', url: '/sessions/1' })
  })

  it('should_useTheDefaults_when_thereIsNoPayload', () => {
    expect(parsePushPayload(null)).toEqual({
      title: 'Time to train',
      body: 'Open Reprise to start your next session',
      url: '/routines',
    })
  })

  it('should_useTheDefaults_when_thePayloadIsNotJson', () => {
    expect(parsePushPayload('not json').title).toBe('Time to train')
  })

  it('should_useTheDefaults_when_thePayloadIsNotAnObject', () => {
    expect(parsePushPayload('"just a string"').body).toBe('Open Reprise to start your next session')
    expect(parsePushPayload('null').url).toBe('/routines')
  })

  it('should_defaultEachField_when_itIsMissingBlankOrNotText', () => {
    // given
    const data = JSON.stringify({ title: '  ', body: 42, url: null })

    // when / then
    expect(parsePushPayload(data)).toEqual({
      title: 'Time to train',
      body: 'Open Reprise to start your next session',
      url: '/routines',
    })
  })
})

describe('targetUrl', () => {
  it('should_resolveAPathAgainstTheOrigin_when_itIsRelative', () => {
    expect(targetUrl('/sessions/1?tab=sets#top', ORIGIN)).toBe(`${ORIGIN}/sessions/1?tab=sets#top`)
  })

  it('should_keepAnAbsoluteUrl_when_itIsOnTheSameOrigin', () => {
    expect(targetUrl(`${ORIGIN}/routines`, ORIGIN)).toBe(`${ORIGIN}/routines`)
  })

  it('should_fallBackToRoutines_when_theUrlIsOnAnotherOrigin', () => {
    expect(targetUrl('https://evil.example/phish', ORIGIN)).toBe(`${ORIGIN}/routines`)
  })

  it('should_fallBackToRoutines_when_theUrlIsProtocolRelative', () => {
    expect(targetUrl('//evil.example/phish', ORIGIN)).toBe(`${ORIGIN}/routines`)
  })

  it('should_fallBackToRoutines_when_theUrlIsNotNavigable', () => {
    expect(targetUrl('javascript:alert(1)', ORIGIN)).toBe(`${ORIGIN}/routines`)
    expect(targetUrl('http://[bad', ORIGIN)).toBe(`${ORIGIN}/routines`)
  })
})

describe('notificationClickAction', () => {
  it('should_focusTheOpenWindowWithoutNavigating_when_oneIsOnThisOrigin', () => {
    const open = { url: `${ORIGIN}/sessions/active` }
    expect(notificationClickAction([open], '/routines', ORIGIN)).toEqual({ type: 'focus', client: open })
  })

  it('should_openTheSafeTarget_when_noWindowIsOnThisOrigin', () => {
    expect(notificationClickAction([{ url: `${ORIGIN}.evil.example/` }], '/routines', ORIGIN))
      .toEqual({ type: 'open', url: `${ORIGIN}/routines` })
    expect(notificationClickAction([], 'https://evil.example/', ORIGIN))
      .toEqual({ type: 'open', url: `${ORIGIN}/routines` })
  })
})
