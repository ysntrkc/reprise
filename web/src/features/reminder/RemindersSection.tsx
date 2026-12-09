import { useEffect, useRef, useState, type ReactNode, type Ref } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { useOnline } from '../../api/online'
import { ProblemError } from '../../api/problem'
import Button from '../../components/ui/Button'
import Skeleton from '../../components/ui/Skeleton'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import {
  REMINDER_NEEDS_CONNECTION,
  createOrReuseReminder,
  fetchAccountTimeZone,
  isFeatureDisabled,
  patchReminder,
  removeSubscription,
  sendTestNotification,
  type Reminder,
  type ReminderPatch,
} from './api'
import { REMINDERS_KEY, SUBSCRIPTIONS_KEY, useReminders, useSubscriptions } from './queries'
import { DAYS, DEFAULT_DAYS, DEFAULT_TIME, placeOf, toggleDay } from './schedule'
import SwitchRow from './SwitchRow'
import { onIosDevice } from '../../lib/installState'
import {
  deviceSupport,
  isThisDeviceSubscribed,
  storedSubscriptionId,
  subscribeThisDevice,
  unsubscribeBrowserPush,
  unsubscribeThisDevice,
} from './subscribe'

const TEST_SENT = 'Sent. It can take a few seconds to arrive.'
const browserDate = (value: string) => new Date(value).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })

const messageOf = (cause: unknown): string => {
  if (cause instanceof ProblemError) return cause.problem.errors[0]?.message ?? cause.problem.detail
  return cause instanceof Error ? cause.message : 'That could not be saved.'
}

function Notice({ children, status = false, noticeRef }: { children: ReactNode; status?: boolean; noticeRef?: Ref<HTMLParagraphElement> }) {
  return <p role={status ? 'status' : undefined} ref={noticeRef} tabIndex={noticeRef === undefined ? undefined : -1} className="mb-3 border border-line p-3 text-[13px] leading-[18px] text-ink-dim">{children}</p>
}

function DayPicker({ days, disabled, onToggle }: { days: number[]; disabled: boolean; onToggle: (day: number) => void }) {
  return (
    <>
      <h2 id="reminder-days" className="bg-surface px-5 pt-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Days</h2>
      <div role="group" aria-labelledby="reminder-days" className="grid grid-cols-7 gap-1 border-b border-line bg-surface px-5 py-3">
        {DAYS.map((day) => (
          <button
            key={day.value}
            type="button"
            aria-label={day.long}
            aria-pressed={days.includes(day.value)}
            aria-disabled={disabled}
            onClick={() => { if (!disabled) onToggle(day.value) }}
            className={`min-h-touch min-w-0 rounded-control border font-condensed text-sm font-semibold tracking-wide aria-disabled:opacity-60 ${days.includes(day.value) ? 'border-ink bg-ink text-ground' : 'border-line-strong text-ink-dim'}`}
          >
            {day.short}
          </button>
        ))}
      </div>
    </>
  )
}

/**
 * The account's one weekly reminder, and this phone's own opt-in to receive it. The two are
 * separate on purpose: the schedule belongs to the account and is shared by every device, while
 * permission and the push subscription belong to one browser. Turning this phone on never saves the
 * schedule, and a second device opens to the schedule that already exists.
 */
export default function RemindersSection({ apiClient = api }: { apiClient?: ApiClient }) {
  const queryClient = useQueryClient()
  const online = useOnline()
  const { data, error } = useReminders(apiClient, online)
  const subscriptions = useSubscriptions(apiClient, online)
  const browsers = online && subscriptions.isSuccess ? subscriptions.data.browsers : undefined
  const listedFor = subscriptions.data?.storedId
  const listRefreshed = subscriptions.isFetchedAfterMount && subscriptions.fetchStatus === 'idle'
  const support = deviceSupport()
  const [blocked, setBlocked] = useState(() => support === 'supported' && Notification.permission === 'denied')
  const [deviceOn, setDeviceOn] = useState(false)
  const [busy, setBusy] = useState(false)
  const [reconciling, setReconciling] = useState(false)
  const [failure, setFailure] = useState<string | null>(null)
  const [testNote, setTestNote] = useState('')
  const [timeRevision, setTimeRevision] = useState(0)
  const [serverDisabled, setServerDisabled] = useState(false)
  const disabledNotice = useRef<HTMLParagraphElement>(null)
  const setupMissing = serverDisabled || isFeatureDisabled(error)

  useEffect(() => {
    if (setupMissing && data !== undefined) disabledNotice.current?.focus()
  }, [setupMissing, data])

  useEffect(() => {
    let current = true
    const id = storedSubscriptionId()
    void isThisDeviceSubscribed().then((on) => {
      if (current && storedSubscriptionId() === id) setDeviceOn(on)
    })
    return () => { current = false }
  }, [])

  useEffect(() => {
    if (browsers === undefined || !listRefreshed || busy || reconciling) return
    const id = storedSubscriptionId()
    // Another tab may have stored an id after this list was requested: only that list's id can be judged.
    if (id === null || id !== listedFor || browsers.some((browser) => browser.id === id)) return

    setReconciling(true)
    void unsubscribeBrowserPush().then(() => {
      setDeviceOn(false)
      setReconciling(false)
    })
  }, [browsers, listedFor, listRefreshed, busy, reconciling])

  async function refreshSubscriptions() {
    // An in-flight GET may have read the list before the write, even on the first load.
    const filter = { queryKey: SUBSCRIPTIONS_KEY }
    await queryClient.cancelQueries(filter)
    await queryClient.invalidateQueries(filter)
  }

  async function run(work: () => Promise<void>) {
    setFailure(null)
    setBusy(true)
    try {
      await work()
    } catch (cause) {
      setFailure(messageOf(cause))
      setTimeRevision((revision) => revision + 1)
      // a 404 or a stale view: show the server's truth rather than the one just contradicted
      void queryClient.invalidateQueries({ queryKey: REMINDERS_KEY })
    } finally {
      setBusy(false)
    }
  }

  const store = (saved: Reminder): void => {
    queryClient.setQueryData<Reminder[]>(REMINDERS_KEY, [saved])
  }

  if (setupMissing) {
    return <Notice status noticeRef={disabledNotice}><b className="text-ink">Reminders are not set up on this server.</b> Whoever runs it has to switch them on before any can be sent.</Notice>
  }
  if (data === undefined) {
    if (!online) return <p className="text-[13px] text-ink-dim">{REMINDER_NEEDS_CONNECTION}.</p>
    if (error !== null) return <p role="alert" className="text-[13px] text-warn">{error.message}</p>
    return <Skeleton label="Loading reminders" rows={3} />
  }

  const reminder = data[0]
  const locked = busy || !online
  const phoneUnavailable = support !== 'supported' || blocked

  const setWeekly = (next: boolean) => void run(async () => {
    if (reminder !== undefined) {
      store(await patchReminder(apiClient, reminder.id, { enabled: next }))
      return
    }
    // The account's own zone, because that is the one the server schedules in; the browser's is a fallback.
    const timeZone = (await fetchAccountTimeZone(apiClient).catch(() => null)) ?? Intl.DateTimeFormat().resolvedOptions().timeZone
    store(await createOrReuseReminder(apiClient, { daysOfWeek: DEFAULT_DAYS, timeOfDay: DEFAULT_TIME, timeZone }))
  })

  const save = (patch: ReminderPatch) => {
    if (reminder !== undefined) void run(async () => store(await patchReminder(apiClient, reminder.id, patch)))
  }

  const pressDay = (day: number) => {
    const days = reminder === undefined ? null : toggleDay(reminder.daysOfWeek, day)
    if (days === null) setFailure('Keep at least one day.')
    else save({ daysOfWeek: days })
  }

  async function turnPhoneOn() {
    // Called before anything is awaited or set: iOS honours the permission prompt only inside the tap.
    const pending = subscribeThisDevice(apiClient)
    setFailure(null)
    setBusy(true)
    try {
      const outcome = await pending
      if (outcome === 'subscribed') {
        setDeviceOn(true)
        await refreshSubscriptions()
      } else if (outcome === 'denied') setBlocked(true)
      else if (outcome === 'disabled') setServerDisabled(true)
      else setFailure('This device cannot receive notifications.')
    } catch (cause) {
      setFailure(messageOf(cause))
    } finally {
      setBusy(false)
    }
  }

  const setPhone = (next: boolean) => {
    if (next) return void turnPhoneOn()
    void run(async () => {
      await unsubscribeThisDevice(apiClient)
      setDeviceOn(false)
      await refreshSubscriptions()
    })
  }

  const removeBrowser = (id: string) => {
    if (id === storedSubscriptionId()) return setPhone(false)
    void run(async () => {
      await removeSubscription(apiClient, id)
      await refreshSubscriptions()
    })
  }

  const sendTest = () => void run(async () => {
    setTestNote('')
    await sendTestNotification(apiClient)
    setTestNote(TEST_SENT)
  })

  return (
    <div>
      {support === 'needs-install' && (
        <Notice>
          <b className="text-ink">On iPhone, reminders only work in Reprise on your Home Screen</b>, with iOS 16.4 or later.{' '}
          <Link to="/settings/install" className={`${TOUCH_MIN_CLASS} mt-2 flex w-fit items-center rounded-control border border-line-strong px-3 text-[15px] font-semibold text-ink`}>Install on this phone</Link>
        </Notice>
      )}
      {support === 'unsupported' && (
        <Notice><b className="text-ink">This browser cannot show notifications from Reprise.</b> Reminders work in Chrome, Edge, Firefox and Safari, and in Reprise on an iPhone Home Screen.</Notice>
      )}
      {blocked && (
        <Notice status>
          <b className="text-ink">Notifications are blocked for Reprise.</b>{' '}
          {onIosDevice()
            ? 'Turn them on in your iPhone’s Settings → Notifications → Reprise, then come back here.'
            : 'Turn them on in this browser’s site settings for Reprise, then come back here.'}
        </Notice>
      )}
      <div className="-mx-5 border-t border-line">
        <SwitchRow
          name="Weekly reminders"
          description={reminder?.enabled === true ? 'Sent to every phone that has notifications on.' : 'Nothing is sent while this is off.'}
          checked={reminder?.enabled === true}
          disabled={locked}
          onToggle={setWeekly}
        />
        <SwitchRow
          name="Notify this phone"
          description={phoneUnavailable ? 'Not available here' : deviceOn ? 'On for this phone' : 'Turning this on asks to allow notifications.'}
          checked={deviceOn}
          disabled={phoneUnavailable || busy || reconciling || (!deviceOn && !online)}
          onToggle={setPhone}
        />
        {reminder?.enabled === true && (
          <div>
            <DayPicker days={reminder.daysOfWeek} disabled={locked} onToggle={pressDay} />
            <div className="grid grid-cols-[minmax(0,1fr)_minmax(120px,150px)] items-center gap-3 border-b border-line bg-surface px-5 py-2">
              <label htmlFor="reminder-time" className="text-base font-semibold text-ink">Time</label>
              <input
                id="reminder-time"
                key={`${reminder.timeOfDay}-${timeRevision}`}
                type="time"
                defaultValue={reminder.timeOfDay}
                disabled={locked}
                onBlur={(event) => {
                  const value = event.currentTarget.value
                  if (value !== '' && value !== reminder.timeOfDay) save({ timeOfDay: value })
                }}
                className="min-h-touch w-full rounded-control border border-line-strong bg-ground px-2 font-condensed text-xl font-semibold tabular-nums text-ink"
              />
            </div>
            <p className="bg-surface px-5 pb-3 pt-2 text-[13px] text-ink-dim">{placeOf(reminder.timeZone)} time, from your account.</p>
          </div>
        )}
      </div>
      <div className="pt-4">
        {!online && <p className="mb-2 text-[13px] text-ink-dim">{REMINDER_NEEDS_CONNECTION}.</p>}
        {failure !== null && <p role="alert" className="mb-2 text-[13px] text-warn">{failure}</p>}
        {deviceOn && (
          <>
            <Button variant="secondary" aria-disabled={locked} className="aria-disabled:opacity-60" onClick={() => { if (!locked) sendTest() }}>Send a test notification</Button>
            <p role="status" className="mt-2 text-[13px] text-ink-dim">{testNote}</p>
          </>
        )}
        <p className="mt-2 text-[13px] text-ink-dim">Reminders come to this phone only. Turn them on on each device you want them on.</p>
      </div>
      {browsers !== undefined && browsers.length > 0 && (
        <section aria-labelledby="reminder-browsers" className="-mx-5 mt-4">
          <h2 id="reminder-browsers" className="px-5 pb-2 pt-4 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">
            Browsers that get reminders
          </h2>
          <ul className="border-b border-line bg-surface">
            {browsers.map(({ id, label, createdAt, lastSuccessAt }) => (
              <li key={id} className="flex min-h-16 items-center justify-between gap-3 border-t border-line py-2 pl-5 pr-3">
                <div className="min-w-0">
                  <p className="font-semibold text-ink">{label}</p>
                  <p className="text-[13px] text-ink-dim">
                    {id === storedSubscriptionId() && 'This browser · '}
                    Added {browserDate(createdAt)} · {lastSuccessAt == null ? 'Never sent' : `Last sent ${browserDate(lastSuccessAt)}`}
                  </p>
                </div>
                <Button variant="secondary" className="shrink-0" disabled={locked || reconciling}
                  aria-label={`Remove ${label}`} onClick={() => removeBrowser(id)}>Remove</Button>
              </li>
            ))}
          </ul>
        </section>
      )}
    </div>
  )
}
