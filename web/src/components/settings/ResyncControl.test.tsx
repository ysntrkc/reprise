import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { requestBundleUpdate } from '../../features/sync/bundleUpdate'
import ResyncControl from './ResyncControl'

const { runSync } = vi.hoisted(() => ({ runSync: vi.fn() }))
// `importOriginal`, not a bare object: the component narrows on `StaleBundleError`, and a mock
// that omits it makes `instanceof` throw against `undefined` inside the catch.
vi.mock('../../db/sync', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../db/sync')>()),
  runSync,
}))
vi.mock('../../features/sync/bundleUpdate', () => ({
  requestBundleUpdate: vi.fn().mockResolvedValue(true),
}))

beforeEach(() => {
  vi.clearAllMocks()
  runSync.mockResolvedValue({ pushed: 0, pulled: 3, omittedTypes: [] })
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('ResyncControl', () => {
  it('should_askForAFullWalkOfTheFeed_when_theUserRepairsSync', async () => {
    // given: the incremental cursor is the thing that is wrong, so an ordinary sync cannot help —
    // it would resume from exactly the position that skipped the rows.
    render(<ResyncControl />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /re-read everything/i }))

    // then
    await waitFor(() => expect(runSync).toHaveBeenCalledTimes(1))
    expect(runSync.mock.calls[0]?.[2]).toEqual({ full: true })
  })

  it('should_reportWhatArrived_when_theResyncSucceeds', async () => {
    // given: a silent success on a repair button reads as a button that does nothing
    render(<ResyncControl />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /re-read everything/i }))

    // then
    expect(await screen.findByText(/3 records/i)).toBeInTheDocument()
  })

  it('should_sayNothingWasMissing_when_theResyncBringsBackNoRows', async () => {
    // given: "0 records" phrased as a count reads like a failure; it is the healthy answer
    runSync.mockResolvedValue({ pushed: 0, pulled: 0, omittedTypes: [] })
    render(<ResyncControl />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /re-read everything/i }))

    // then
    expect(await screen.findByText(/already up to date/i)).toBeInTheDocument()
  })

  it('should_sayAnotherSyncHoldsTheLock_when_runSyncReturnsNull', async () => {
    // given: `runSync` answers null rather than throwing while the 60s poll holds the mutex.
    // Treating that as success would claim a repair that never ran.
    runSync.mockResolvedValue(null)
    render(<ResyncControl />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /re-read everything/i }))

    // then
    expect(await screen.findByText(/already running/i)).toBeInTheDocument()
  })

  it('should_sayTheAppIsTooOld_when_theServerWithheldTypesThisBundleCannotRead', async () => {
    // given: this is the screen a stuck user is sent to, and type negotiation turns the loud stall
    // it was built for into a *successful* run — the server quietly serves only what this bundle
    // named. Reporting that as a plain "finished" hands the user the opposite of a diagnosis on the
    // one screen that exists to give them one.
    runSync.mockResolvedValue({ pushed: 0, pulled: 3, omittedTypes: ['BODY_MEASUREMENT'] })
    render(<ResyncControl />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /re-read everything/i }))

    // then
    expect(await screen.findByText(/newer version of the app/i)).toBeInTheDocument()
  })

  it('should_askForANewBundle_when_theServerWithheldTypesThisBundleCannotRead', async () => {
    // given: whoever pressed this is actively trying to fix exactly this. Leaving the ask to the
    // next 60-second poll gives them the diagnosis without the remedy — the same argument the
    // StaleBundleError branch below already makes.
    runSync.mockResolvedValue({ pushed: 0, pulled: 3, omittedTypes: ['BODY_MEASUREMENT'] })
    render(<ResyncControl />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /re-read everything/i }))

    // then
    await waitFor(() => expect(vi.mocked(requestBundleUpdate)).toHaveBeenCalledTimes(1))
  })

  it('should_notAskForANewBundle_when_theResyncWithheldNothing', async () => {
    // given: the healthy case must not put a request for sw.js on the wire
    render(<ResyncControl />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /re-read everything/i }))

    // then
    expect(await screen.findByText(/3 records/i)).toBeInTheDocument()
    expect(vi.mocked(requestBundleUpdate)).not.toHaveBeenCalled()
  })

  it('should_surfaceTheReason_when_theResyncFails', async () => {
    // given
    runSync.mockRejectedValue(new Error('offline'))
    render(<ResyncControl />)

    // when
    await userEvent.click(screen.getByRole('button', { name: /re-read everything/i }))

    // then: the cause is shown, not swallowed — this is the button a stuck user is told to press
    expect(await screen.findByRole('alert')).toHaveTextContent(/offline/i)
  })

  it('should_notRunTwice_when_theButtonIsPressedWhileAlreadyWorking', async () => {
    // given: a full walk of the feed is the most expensive request this app makes
    let release = (): void => {}
    runSync.mockReturnValue(
      new Promise((resolve) => {
        release = () => resolve({ pushed: 0, pulled: 1, omittedTypes: [] })
      }),
    )
    render(<ResyncControl />)
    const button = screen.getByRole('button', { name: /re-read everything/i })

    // when
    await userEvent.click(button)
    await waitFor(() => expect(button).toBeDisabled())
    await userEvent.click(button)

    // then
    expect(runSync).toHaveBeenCalledTimes(1)
    release()
  })
})
