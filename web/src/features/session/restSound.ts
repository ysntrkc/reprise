type AudioScope = { AudioContext?: typeof AudioContext; webkitAudioContext?: typeof AudioContext }

// One tone waiting to be scheduled. `stop` exists once it has been handed to the audio clock.
type Tone = { endsAtMs: number; stop: (() => void) | null }

const TONE_HZ = 880
const TONE_SECONDS = 0.4

let context: AudioContext | null = null
// A rest restored after a reload asks for its tone before any tap has made audio possible; it waits here.
let waiting: Tone | null = null

function play(audio: AudioContext, tone: Tone, nowMs: number): void {
  const delay = (tone.endsAtMs - nowMs) / 1000
  // A rest that is already over gets no late tone.
  if (delay <= 0) return
  try {
    const at = audio.currentTime + delay
    const oscillator = audio.createOscillator()
    const gain = audio.createGain()
    oscillator.type = 'sine'
    oscillator.frequency.value = TONE_HZ
    gain.gain.setValueAtTime(0.3, at)
    gain.gain.exponentialRampToValueAtTime(0.001, at + TONE_SECONDS)
    oscillator.connect(gain)
    gain.connect(audio.destination)
    oscillator.start(at)
    oscillator.stop(at + TONE_SECONDS)
    // Each step has its own guard: older WebKit throws on a second stop(), and that must not skip the
    // disconnects. The gain goes first, because with it cut the oscillator is silent whatever else fails.
    tone.stop = () => {
      for (const cut of [() => gain.disconnect(), () => oscillator.stop(), () => oscillator.disconnect()]) {
        try { cut() } catch { /* Already ended. */ }
      }
    }
  } catch { /* A tone is optional; the vibration and the screen still say the rest is over. */ }
}

// Schedules the parked tone once the clock is running. While it is suspended or interrupted (an app
// switch on iOS) `currentTime` stands still, so a tone booked then would sound late; it is booked
// from the real time left instead, and one whose end has passed stays silent.
function flush(): void {
  if (waiting == null || context?.state !== 'running') return
  const tone = waiting
  waiting = null
  play(context, tone, Date.now())
}

/**
 * Creates or resumes the one shared audio context. iOS only allows that inside a user gesture, so it
 * runs synchronously in the tap handlers that start or change a rest. Where Web Audio is missing
 * (older browsers; iOS Safari may expose only the prefixed name) it does nothing.
 */
export function unlockRestSound(): void {
  const scope = globalThis as unknown as AudioScope
  const Context = scope.AudioContext ?? scope.webkitAudioContext
  if (Context == null) return
  try {
    context ??= new Context()
    // resume() settles later; the parked tone is booked as soon as it does.
    if (context.state !== 'running') void Promise.resolve(context.resume()).then(flush, () => undefined)
  } catch { return }
  flush()
}

/** Schedules one short tone at `endsAtMs`; the returned function cancels it, and is safe to call twice. */
export function scheduleRestSound(endsAtMs: number, nowMs: number): () => void {
  const tone: Tone = { endsAtMs, stop: null }
  if (context?.state === 'running') play(context, tone, nowMs)
  else waiting = tone
  return () => {
    if (waiting === tone) waiting = null
    tone.stop?.()
    tone.stop = null
  }
}
