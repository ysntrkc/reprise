import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { expect, it, vi } from 'vitest'
import OpenSessionSheet from './OpenSessionSheet'

it('should_offerResumeAndStartAnyway_when_aSessionIsStillOpen', async () => {
  const onResume = vi.fn()
  const onStartAnyway = vi.fn()
  render(<OpenSessionSheet name="Push day" onResume={onResume} onStartAnyway={onStartAnyway} />)
  expect(screen.getByRole('dialog', { name: 'Push day is still open' })).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Resume Push day' }))
  expect(onResume).toHaveBeenCalledOnce()
  await userEvent.click(screen.getByRole('button', { name: 'Start anyway' }))
  expect(onStartAnyway).toHaveBeenCalledOnce()
})
