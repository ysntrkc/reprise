import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import FailureNotice from './FailureNotice'

describe('FailureNotice', () => {
  it('should_separateNetworkSuffix_when_given', () => {
    // given / when
    render(<FailureNotice failure={{ kind: 'network' }} secondsLeft={0} networkSuffix="Your link still works." />)

    // then
    expect(screen.getByRole('alert')).toHaveTextContent('Could not connect. Check your connection and try again. Your link still works.')
  })

  it('should_formatMinutesAndSeconds_when_rateLimited', () => {
    // given / when
    render(<FailureNotice failure={{ kind: 'rate', retryAfterSeconds: 272 }} secondsLeft={272} />)

    // then
    expect(screen.getByRole('alert')).toHaveTextContent('Too many attempts. Try again in 4:32.')
  })

  it('should_renderNothing_when_problemHasFieldErrors', () => {
    // given / when
    const { container } = render(<FailureNotice failure={{ kind: 'problem', detail: 'Invalid', status: 422, fieldErrors: [{ field: 'email', message: 'Invalid email' }] }} secondsLeft={0} />)

    // then
    expect(container).toBeEmptyDOMElement()
  })
})
