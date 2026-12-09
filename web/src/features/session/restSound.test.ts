import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

type Mock = ReturnType<typeof vi.fn>
type Tone = { start: Mock; stop: Mock; disconnect: Mock; gain: { disconnect: Mock } }
// 'sync': resume() makes the clock run at once; 'never': it stays suspended (a backgrounded iPhone);
// 'later': it runs only when the test calls `finishResume()`.
type ResumeMode = 'sync' | 'never' | 'later'

// One shared context lives in the module, so each test loads a fresh copy of it.
const load = () => import('./restSound')

function installAudio(name: 'AudioContext' | 'webkitAudioContext' = 'AudioContext', mode: ResumeMode = 'sync') {
  const tones: Tone[] = []
  const created = vi.fn()
  const contexts: { state: string }[] = []
  let finish = () => {}
  class FakeContext {
    currentTime = 0
    state = 'suspended'
    destination = {}
    resume = vi.fn(() => {
      if (mode === 'sync') { this.state = 'running'; return Promise.resolve() }
      if (mode === 'never') return Promise.resolve()
      return new Promise<void>((resolve) => { finish = () => { this.state = 'running'; resolve() } })
    })
    constructor() { created(); contexts.push(this) }
    createOscillator() {
      const tone = {
        frequency: { value: 0 }, type: 'sine', connect: vi.fn(), start: vi.fn(), stop: vi.fn(), disconnect: vi.fn(),
        gain: { disconnect: vi.fn() },
      }
      tones.push(tone)
      return tone
    }
    createGain() {
      const gain = { gain: { setValueAtTime: vi.fn(), exponentialRampToValueAtTime: vi.fn() }, connect: vi.fn(), disconnect: vi.fn() }
      // play() creates the oscillator first, so this gain belongs to the newest tone.
      tones.at(-1)!.gain = gain
      return gain
    }
  }
  vi.stubGlobal(name, FakeContext)
  return { tones, created, contexts, finishResume: () => { finish(); return Promise.resolve() } }
}

beforeEach(() => {
  vi.resetModules()
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(0))
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('restSound', () => {
  it('should_startOneToneAtTheEndInstantAndStopItOnCancel_when_unlocked', async () => {
    // Given an unlocked context
    const { tones } = installAudio()
    const { unlockRestSound, scheduleRestSound } = await load()
    unlockRestSound()

    // When a tone is scheduled ten seconds out
    const cancel = scheduleRestSound(10_000, 0)

    // Then one oscillator starts at currentTime + 10
    expect(tones).toHaveLength(1)
    expect(tones[0]!.start).toHaveBeenCalledExactlyOnceWith(10)
    expect(tones[0]!.stop).toHaveBeenCalledTimes(1)
    expect(tones[0]!.stop.mock.calls[0]![0]).toBeGreaterThan(10)

    // And cancelling stops it right away
    cancel()
    expect(tones[0]!.stop).toHaveBeenCalledTimes(2)
    expect(tones[0]!.stop).toHaveBeenLastCalledWith()
    expect(tones[0]!.disconnect).toHaveBeenCalled()
  })

  it('should_silenceACancelledTone_when_stopThrowsOnTheSecondCall', async () => {
    // Given a scheduled tone, and an engine whose second stop() throws, as older WebKit does
    const { tones } = installAudio()
    const { unlockRestSound, scheduleRestSound } = await load()
    unlockRestSound()
    const cancel = scheduleRestSound(10_000, 0)
    tones[0]!.stop.mockImplementationOnce(() => { throw new Error('InvalidStateError') })

    // When it is cancelled
    expect(() => cancel()).not.toThrow()

    // Then the gain is disconnected anyway, so the oscillator cannot be heard at the old end
    expect(tones[0]!.gain.disconnect).toHaveBeenCalled()
    expect(tones[0]!.disconnect).toHaveBeenCalled()
  })

  it('should_waitForARunningClock_when_theContextIsSuspended', async () => {
    // Given a context that stays suspended, as after an app switch on iOS: its clock is frozen
    const { tones, contexts } = installAudio('AudioContext', 'never')
    const { unlockRestSound, scheduleRestSound } = await load()
    unlockRestSound()

    // When a tone is requested for 10 s out
    scheduleRestSound(10_000, 0)

    // Then nothing is scheduled against the frozen clock
    expect(tones).toHaveLength(0)

    // And once the clock runs, the next gesture schedules it from the real time left
    vi.setSystemTime(new Date(4_000))
    contexts[0]!.state = 'running'
    unlockRestSound()
    expect(tones).toHaveLength(1)
    expect(tones[0]!.start).toHaveBeenCalledExactlyOnceWith(6)
  })

  it('should_scheduleWhenResumeFinishes_when_theClockWasNotRunningAtTheRequest', async () => {
    // Given a tap whose resume() has not finished when the rest asks for its tone
    const { tones, finishResume } = installAudio('AudioContext', 'later')
    const { unlockRestSound, scheduleRestSound } = await load()
    unlockRestSound()
    scheduleRestSound(10_000, 0)
    expect(tones).toHaveLength(0)

    // When the clock starts running
    await finishResume()
    await Promise.resolve()

    // Then the tone is scheduled once, with no second tap needed
    expect(tones).toHaveLength(1)
    expect(tones[0]!.start).toHaveBeenCalledExactlyOnceWith(10)
  })

  it('should_playNothing_when_theRestEndedWhileTheClockWasNotRunning', async () => {
    // Given a suspended context and a parked tone
    const { tones, contexts } = installAudio('AudioContext', 'never')
    const { unlockRestSound, scheduleRestSound } = await load()
    unlockRestSound()
    scheduleRestSound(10_000, 0)

    // When the clock runs again only after the end instant
    vi.setSystemTime(new Date(12_000))
    contexts[0]!.state = 'running'
    unlockRestSound()

    // Then no late tone sounds in the middle of the next set
    expect(tones).toHaveLength(0)
  })

  it('should_createOneContextAndResumeIt_when_unlockedRepeatedly', async () => {
    // Given / When
    const { created } = installAudio()
    const { unlockRestSound } = await load()
    unlockRestSound()
    unlockRestSound()

    // Then
    expect(created).toHaveBeenCalledTimes(1)
  })

  it('should_playOnceAfterTheFirstGesture_when_scheduledBeforeAnyGesture', async () => {
    // Given a rest restored after a reload: scheduled with no gesture yet, so no context exists
    const { tones, created } = installAudio()
    const { unlockRestSound, scheduleRestSound } = await load()
    scheduleRestSound(10_000, 0)
    expect(created).not.toHaveBeenCalled()
    expect(tones).toHaveLength(0)

    // When the first tap unlocks audio, and later taps do too
    unlockRestSound()
    unlockRestSound()

    // Then exactly one tone was started, for the original end instant
    expect(tones).toHaveLength(1)
    expect(tones[0]!.start).toHaveBeenCalledExactlyOnceWith(10)
  })

  it('should_neverPlay_when_cancelledBeforeAnyGesture', async () => {
    // Given
    const { tones } = installAudio()
    const { unlockRestSound, scheduleRestSound } = await load()
    const cancel = scheduleRestSound(10_000, 0)

    // When
    cancel()
    unlockRestSound()

    // Then
    expect(tones).toHaveLength(0)
  })

  it('should_playNothing_when_theEndInstantHasPassed', async () => {
    // Given an unlocked context and a rest whose end is already behind us
    const { tones } = installAudio()
    const { unlockRestSound, scheduleRestSound } = await load()
    unlockRestSound()

    // When
    scheduleRestSound(5_000, 5_000)

    // Then
    expect(tones).toHaveLength(0)
  })

  it('should_playNothing_when_theEndPassesBeforeTheFirstGesture', async () => {
    // Given a rest waiting for a gesture
    const { tones } = installAudio()
    const { unlockRestSound, scheduleRestSound } = await load()
    scheduleRestSound(10_000, 0)

    // When the first tap comes after the end instant
    vi.setSystemTime(new Date(11_000))
    unlockRestSound()

    // Then a late tone would only be noise
    expect(tones).toHaveLength(0)
  })

  it('should_useThePrefixedConstructor_when_onlyWebkitAudioContextExists', async () => {
    // Given Safari exposing only the prefixed name
    const { tones } = installAudio('webkitAudioContext')
    const { unlockRestSound, scheduleRestSound } = await load()
    unlockRestSound()

    // When / Then
    scheduleRestSound(10_000, 0)
    expect(tones).toHaveLength(1)
  })

  it('should_doNothing_when_webAudioIsMissing', async () => {
    // Given no Web Audio at all
    const { unlockRestSound, scheduleRestSound } = await load()

    // When / Then none of it throws, and cancel is still callable
    expect(() => unlockRestSound()).not.toThrow()
    const cancel = scheduleRestSound(10_000, 0)
    expect(() => cancel()).not.toThrow()
  })

  it('should_doNothing_when_theContextCannotBeCreated', async () => {
    // Given a constructor that throws, as when the browser refuses audio
    vi.stubGlobal('AudioContext', class { constructor() { throw new Error('refused') } })
    const { unlockRestSound, scheduleRestSound } = await load()

    // When / Then
    expect(() => unlockRestSound()).not.toThrow()
    expect(() => scheduleRestSound(10_000, 0)()).not.toThrow()
  })
})
