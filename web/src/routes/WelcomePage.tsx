import { QueryClientContext } from '@tanstack/react-query'
import { useContext, useRef } from 'react'
import { setWelcomeDone } from '../theme/preferences'
import { useState } from 'react'
import { useNavigate } from 'react-router'
import { api } from '../api/instance'
import { useOnline } from '../api/online'
import { db } from '../db/schema'
import OpenSessionSheet from '../components/session/OpenSessionSheet'
import Button from '../components/ui/Button'
import Field from '../components/ui/Field'
import Icon from '../components/ui/Icon'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { usePlaces } from '../features/place/usePlaces'
import type { Place } from '../features/place/types'
import { renamePlace } from '../features/place/writes'
import { useStartSession } from '../features/session/useStartSession'
import { updateWeightUnit } from '../features/units/api'
import { useWeightUnit } from '../features/units/UnitProvider'
import type { WeightUnit } from '../features/units/units'
import { useCorrectedClock } from '../lib/clock'

export default function WelcomePage() {
  const queryClient = useContext(QueryClientContext)
  const navigate = useNavigate()
  const now = useCorrectedClock()
  const places = usePlaces()
  const [gym, setGym] = useState<Place | null | undefined>(undefined)
  const [name, setName] = useState('Gym')
  // Keep the form's original place/version even after its rename updates the live mirror.
  if (gym === undefined && places !== undefined) setGym(places.find((place) => place.name === 'Gym') ?? null)
  const deviceUnit = useWeightUnit()
  const [chosenUnit, setChosenUnit] = useState<WeightUnit | null>(null)
  const online = useOnline()
  // A unit chosen before the connection dropped is not sent later: offline, the device's unit stands.
  if (!online && chosenUnit !== null) setChosenUnit(null)
  const unit = online ? chosenUnit ?? deviceUnit : deviceUnit
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const session = useStartSession()
  const startTrigger = useRef<HTMLButtonElement>(null)

  const finish = async (action: 'routine' | 'session' | 'skip') => {
    setSaving(true)
    setError(null)
    try {
      if (unit !== deviceUnit) await updateWeightUnit(api, unit, queryClient)
      if (gym && name.trim() && name.trim() !== gym.name) {
        await renamePlace(db, gym.id, name.trim(), now(), gym.version)
        setGym({ ...gym, name: name.trim() })
      }
      const id = action === 'session' ? await session.startBlank(gym?.id ?? null) : null
      if (action === 'session' && id === null) return
      setWelcomeDone()
      void navigate(id ? `/sessions/${id}` : action === 'routine' ? '/routines/new' : '/routines')
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not finish setup')
    } finally { setSaving(false) }
  }

  return <main className="mx-auto flex min-h-[calc(100dvh-var(--reprise-navbar-height))] max-w-lg flex-col gap-5 px-5 pb-[calc(20px+env(safe-area-inset-bottom))] pt-6">
    <div className="flex size-12 items-center justify-center bg-accent-bg text-accent-ink" aria-hidden="true"><Icon name="train" className="size-8" /></div>
    <h1 className="text-balance font-condensed text-[49px] font-bold leading-[52px]">Log what you lift. Nothing else.</h1>
    <ol className="grid gap-3 text-[15px] leading-5 text-ink-dim">
      <li className="grid grid-cols-[28px_1fr] gap-2"><span className="font-condensed text-xl font-bold text-accent-text">1</span><span><strong className="text-ink">Type any weight.</strong> There's no equipment to set up first.</span></li>
      <li className="grid grid-cols-[28px_1fr] gap-2"><span className="font-condensed text-xl font-bold text-accent-text">2</span><span><strong className="text-ink">Reprise learns each place.</strong> After a few sessions it offers the weights your gym can actually load.</span></li>
      <li className="grid grid-cols-[28px_1fr] gap-2"><span className="font-condensed text-xl font-bold text-accent-text">3</span><span><strong className="text-ink">No signal needed.</strong> It syncs when you're back online.</span></li>
    </ol>
    <fieldset disabled={!online || saving}>
      <legend className="mb-2 font-condensed text-xs font-semibold uppercase tracking-widest text-ink-dim">Weights in</legend>
      <div className="flex border border-line-strong">
        {(['kg', 'lb'] as const).map((value) => <button key={value} type="button" aria-pressed={unit === value}
          onClick={() => setChosenUnit(value)} className={`${TOUCH_MIN_CLASS} flex-1 px-4 ${unit === value ? 'bg-raise text-ink' : 'text-ink-dim'}`}>
          {value === 'kg' ? 'Kilograms' : 'Pounds'}
        </button>)}
      </div>
    </fieldset>
    {!online && <p className="text-xs text-ink-dim">Needs a connection</p>}
    {gym && <Field label="Where do you train most?" hint={'Renames your "Gym" place. Add or rename places later in Settings.'}>
      {({ id, describedBy }) => <input id={id} aria-describedby={describedBy} value={name} disabled={saving} maxLength={60}
        autoComplete="off" onChange={(event) => setName(event.target.value)} className={`${TOUCH_MIN_CLASS} min-h-12 rounded-control border border-line-strong bg-ground px-3 text-base text-ink`} />}
    </Field>}
    {(error ?? session.error) && <p role="alert" className="text-sm text-warn">{error ?? session.error}</p>}
    <div className="mt-auto grid gap-3 pt-6">
      <Button size="lg" disabled={saving || gym === undefined} onClick={() => void finish('routine')}>Build a routine</Button>
      <Button variant="secondary" disabled={saving || gym === undefined || !session.ready} onClick={event => { startTrigger.current = event.currentTarget; void finish('session') }}>Start an empty session</Button>
      <Button variant="ghost" disabled={saving || gym === undefined} onClick={() => void finish('skip')}>Skip</Button>
    </div>
    {session.openSession && <OpenSessionSheet name={session.openSession.name} onResume={session.resumeOpen}
      onStartAnyway={session.startAnyway} onClose={session.cancelOpen} returnFocus={startTrigger} />}
  </main>
}
