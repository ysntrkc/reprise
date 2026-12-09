import { createRef } from 'react'
import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { sheetChrome } from '../../test-utils/sheetChrome'
import BottomSheet from './BottomSheet'

const sheet = (props: Partial<Parameters<typeof BottomSheet>[0]> = {}) => (
  <BottomSheet title="Filter" returnFocus={createRef()} onClose={vi.fn()} action={<button type="button">Close</button>} {...props}>
    <input aria-label="Name" />
  </BottomSheet>
)

describe('BottomSheet', () => {
  it('should_capHeightAndFocusFirstControl_when_noOptionsAreGiven', () => {
    // Given / When
    render(sheet())
    // Then
    const dialog = screen.getByRole('dialog', { name: 'Filter' })
    expect(dialog).toHaveStyle({ maxHeight: '90dvh' })
    expect(sheetChrome(dialog)).toMatchObject({
      panel: 'div role="dialog" aria-modal="true" style="max-height: 90dvh;" class="absolute inset-x-0 bottom-0 flex flex-col border-t border-line-strong bg-raise text-ink"',
      body: 'div class="flex-1 overflow-y-auto px-5 pt-3 pb-5"',
      header: 'header class="mb-3 flex items-center justify-between gap-2"',
    })
    expect(screen.getByRole('button', { name: 'Close' })).toHaveFocus()
  })

  it('should_focusTheMatchingControl_when_initialFocusIsGiven', () => {
    // Given / When
    render(sheet({ initialFocus: 'input' }))
    // Then
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus()
  })

  it('should_fillBelowTheTopOffsetAndClearTheSafeArea_when_fullHeight', () => {
    // Given / When
    render(sheet({ fullHeight: true, maxHeight: '70dvh' }))
    // Then
    expect(sheetChrome(screen.getByRole('dialog', { name: 'Filter' }))).toMatchObject({
      panel: 'div role="dialog" aria-modal="true" class="absolute inset-x-0 bottom-0 top-16 flex flex-col border-t border-line-strong bg-raise text-ink"',
      body: 'div class="flex-1 overflow-y-auto px-5 pt-2 pb-[max(16px,env(safe-area-inset-bottom))]"',
      header: 'header class="mb-4 flex items-center justify-between gap-2"',
    })
  })

  it('should_spaceChildrenByGapRatherThanHeaderMargin_when_stacked', () => {
    // Given / When
    render(sheet({ fullHeight: true, stacked: true }))
    // Then
    expect(sheetChrome(screen.getByRole('dialog', { name: 'Filter' }))).toMatchObject({
      body: 'div class="flex flex-1 flex-col gap-4 overflow-y-auto px-5 pt-2 pb-[max(16px,env(safe-area-inset-bottom))]"',
      header: 'header class="flex items-center justify-between gap-2"',
    })
  })
})
