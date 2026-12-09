import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { BrowserRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ExerciseImages } from './ExerciseImages'

const paths = ['S/0.jpg', 'S/1.jpg']
const detailPath = '/exercises/squat'
const detailState = { idx: 1, key: 'exercise', usr: { from: 'library' } }
const pictureButton = (position: number) => screen.getByRole('button', {
  name: `Squat, position ${String(position)}. Open full screen`,
})
const viewer = () => screen.getByRole('dialog', { name: 'Squat pictures' })
const closeButton = () => within(viewer()).getByRole('button', { name: 'Close' })
const waitForClose = () => waitFor(() => {
  expect(screen.queryByRole('dialog', { name: 'Squat pictures' })).not.toBeInTheDocument()
})

describe('ExerciseImages', () => {
  beforeEach(() => {
    window.history.replaceState(detailState, '', detailPath)
  })

  afterEach(() => {
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
  })

  it('should_showBothPositions_when_twoNamesAreGiven', () => {
    // Given / When
    render(<ExerciseImages name="Barbell Squat" paths={['Barbell_Squat/0.jpg', 'Barbell_Squat/1.jpg']} />)
    // Then
    const first = screen.getByAltText('Barbell Squat, position 1')
    expect(first).toHaveAttribute('src', '/media/exercises/Barbell_Squat/0.jpg')
    expect(first).toHaveAttribute('loading', 'lazy')
    expect(screen.getByAltText('Barbell Squat, position 2')).toBeInTheDocument()
  })

  it('should_removeAnImage_when_itFailsToLoad', () => {
    // Given
    render(<ExerciseImages name="Squat" paths={['S/0.jpg', 'S/1.jpg']} />)
    // When
    fireEvent.error(screen.getByAltText('Squat, position 1'))
    // Then — position 2 keeps its own number
    expect(screen.queryByAltText('Squat, position 1')).not.toBeInTheDocument()
    expect(screen.getByAltText('Squat, position 2')).toBeInTheDocument()
  })

  it('should_renderNothing_when_everyImageFails', () => {
    // Given
    const { container } = render(<ExerciseImages name="Squat" paths={['S/0.jpg']} />)
    // When
    fireEvent.error(screen.getByAltText('Squat, position 1'))
    // Then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_renderNothing_when_noNameIsUsable', () => {
    // Given / When
    const { container } = render(<ExerciseImages name="Squat" paths={['../x/0.jpg']} />)
    // Then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_openAtTheTappedPositionAndRestoreFocus_when_CloseConsumesTheHistoryEntry', async () => {
    // Given
    const push = vi.spyOn(window.history, 'pushState')
    const back = vi.spyOn(window.history, 'back')
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(320)
    render(<ExerciseImages name="Squat" paths={paths} />)
    const opener = pictureButton(2)

    // When
    await userEvent.click(opener)

    // Then
    expect(viewer()).toHaveAttribute('aria-modal', 'true')
    expect(within(viewer()).getByRole('status')).toHaveTextContent(/^2 \/ 2$/)
    const picture = within(viewer()).getByRole('img', { name: 'Squat, position 2' })
    expect(picture.parentElement?.scrollLeft).toBe(320)
    expect(closeButton()).toHaveFocus()
    expect(push).toHaveBeenCalledTimes(1)
    expect(window.location.pathname).toBe(detailPath)

    await userEvent.click(closeButton())
    await waitForClose()
    expect(back).toHaveBeenCalledTimes(1)
    expect(window.history.state).toEqual(detailState)
    expect(window.location.pathname).toBe(detailPath)
    expect(opener).toHaveFocus()
  })

  it('should_trapFocusAndRestoreTheOpener_when_EscapeCloses', async () => {
    // Given
    render(<ExerciseImages name="Squat" paths={paths} />)
    const opener = pictureButton(1)
    await userEvent.click(opener)

    // When
    await userEvent.tab({ shift: true })
    expect(within(viewer()).getByRole('button', { name: 'Next picture' })).toHaveFocus()
    await userEvent.tab()
    expect(closeButton()).toHaveFocus()
    await userEvent.keyboard('{Escape}')

    // Then
    await waitForClose()
    expect(opener).toHaveFocus()
    expect(window.history.state).toEqual(detailState)
  })

  it.each([
    { reducedMotion: false, behavior: 'smooth' },
    { reducedMotion: true, behavior: 'instant' },
  ])('should_scrollWith $behavior motionAndDisableArrowsAtTheEnds_when_arrowButtonsAreUsed', async ({ reducedMotion, behavior }) => {
    // Given
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(320)
    render(<ExerciseImages name="Squat" paths={paths} />)
    await userEvent.click(pictureButton(1))
    const previous = within(viewer()).getByRole('button', { name: 'Previous picture' })
    const next = within(viewer()).getByRole('button', { name: 'Next picture' })
    const strip = within(viewer()).getByRole('img', { name: 'Squat, position 1' }).parentElement!
    const matchMedia = vi.fn(() => ({ matches: reducedMotion }))
    vi.stubGlobal('matchMedia', matchMedia)
    const scrollTo = vi.fn(({ left = 0 }: ScrollToOptions) => {
      strip.scrollLeft = left
      fireEvent.scroll(strip)
    })
    Object.defineProperty(strip, 'scrollTo', { value: scrollTo })
    expect(previous).toBeDisabled()
    expect(next).toBeEnabled()
    expect(within(viewer()).getByText('Swipe or use the arrows. Esc, back or Close returns.')).toBeInTheDocument()

    // When
    await userEvent.click(next)

    // Then
    expect(matchMedia).toHaveBeenCalledWith('(prefers-reduced-motion: reduce)')
    expect(scrollTo).toHaveBeenLastCalledWith({ left: 320, behavior })
    const picture = within(viewer()).getByRole('img', { name: 'Squat, position 2' })
    expect(picture.parentElement?.scrollLeft).toBe(320)
    expect(within(viewer()).getByRole('status')).toHaveTextContent(/^2 \/ 2$/)
    expect(next).toBeDisabled()
    expect(previous).toBeEnabled()
    expect(viewer().contains(document.activeElement)).toBe(true)

    await userEvent.click(previous)
    expect(scrollTo).toHaveBeenLastCalledWith({ left: 0, behavior })
    expect(picture.parentElement?.scrollLeft).toBe(0)
    expect(within(viewer()).getByRole('status')).toHaveTextContent(/^1 \/ 2$/)
    expect(previous).toBeDisabled()
    expect(next).toBeEnabled()
    await userEvent.click(closeButton())
    await waitForClose()
  })

  it('should_updateTheCounterAndAvailableArrows_when_theStripScrolls', async () => {
    // Given
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(320)
    render(<ExerciseImages name="Squat" paths={paths} />)
    await userEvent.click(pictureButton(1))
    const strip = within(viewer()).getByRole('img', { name: 'Squat, position 1' }).parentElement!

    // When
    strip.scrollLeft = 235
    fireEvent.scroll(strip)

    // Then
    expect(strip.scrollLeft).toBe(235)
    expect(within(viewer()).getByRole('status')).toHaveTextContent(/^2 \/ 2$/)
    expect(within(viewer()).getByRole('button', { name: 'Next picture' })).toBeDisabled()
    await userEvent.click(closeButton())
    await waitForClose()
  })

  it('should_showOnlyCloseAndCredit_when_oneGridPictureSurvives', async () => {
    // Given
    render(<ExerciseImages name="Squat" paths={paths} source="FREE_EXERCISE_DB" />)
    fireEvent.error(screen.getByAltText('Squat, position 1'))

    // When
    await userEvent.click(pictureButton(2))

    // Then
    expect(within(viewer()).getByRole('status')).toHaveTextContent(/^1 \/ 1 · From free-exercise-db$/)
    expect(within(viewer()).getByText('Esc, back or Close returns.')).toBeInTheDocument()
    expect(within(viewer()).getAllByRole('button')).toEqual([closeButton()])
    expect(within(viewer()).queryByRole('group', { name: 'Picture navigation' })).not.toBeInTheDocument()
    expect(within(viewer()).getAllByRole('img')).toEqual([within(viewer()).getByAltText('Squat, position 2')])
    expect(within(viewer()).queryByAltText('Squat, position 1')).not.toBeInTheDocument()
    await userEvent.click(closeButton())
    await waitForClose()
  })

  it('should_leaveTheExerciseRouteOpen_when_browserBackClosesTheViewer', async () => {
    // Given
    window.history.replaceState({ idx: 0, key: 'library' }, '', '/exercises')
    window.history.pushState(detailState, '', detailPath)
    render(<BrowserRouter>
      <Routes>
        <Route path={detailPath} element={<ExerciseImages name="Squat" paths={paths} source="WGER" />} />
        <Route path="/exercises" element={<p>Library</p>} />
      </Routes>
    </BrowserRouter>)
    const opener = pictureButton(1)
    await userEvent.click(opener)
    expect(within(viewer()).getByRole('status')).toHaveTextContent(/^1 \/ 2$/)

    // When
    window.history.back()

    // Then
    await waitForClose()
    expect(opener).toHaveFocus()
    expect(window.location.pathname).toBe(detailPath)
    expect(window.history.state).toEqual(detailState)

    window.history.back()
    expect(await screen.findByText('Library')).toBeInTheDocument()
  })

  it('should_skipThePictureAndUpdateTheCount_when_anImageFailsInTheViewer', async () => {
    // Given
    render(<ExerciseImages name="Squat" paths={paths} />)
    await userEvent.click(pictureButton(2))
    within(viewer()).getByRole('button', { name: 'Previous picture' }).focus()

    // When
    fireEvent.error(within(viewer()).getByAltText('Squat, position 2'))

    // Then
    expect(within(viewer()).queryByAltText('Squat, position 2')).not.toBeInTheDocument()
    expect(within(viewer()).getByRole('status')).toHaveTextContent(/^1 \/ 1$/)
    expect(within(viewer()).getByRole('img', { name: 'Squat, position 1' })).toBeInTheDocument()
    expect(closeButton()).toHaveFocus()
    await userEvent.click(closeButton())
    await waitForClose()
  })

  it('should_consumeOnlyOneHistoryEntry_when_closeIsRequestedTwice', async () => {
    // Given
    const back = vi.spyOn(window.history, 'back')
    render(<ExerciseImages name="Squat" paths={paths} />)
    await userEvent.click(pictureButton(1))

    // When
    const close = closeButton()
    fireEvent.click(close)
    fireEvent.keyDown(close, { key: 'Escape' })

    // Then
    await waitForClose()
    expect(back).toHaveBeenCalledTimes(1)
    expect(window.history.state).toEqual(detailState)
  })
})
