import { useEffect, useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link } from 'react-router'
import { api } from '../api/instance'
import { OfflineError } from '../api/offline'
import Button from '../components/ui/Button'
import SettingsInnerPage from '../components/settings/SettingsInnerPage'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { changePassword } from '../features/account/password'
import FailureNotice from '../features/auth/FailureNotice'
import PasswordField from '../features/auth/PasswordField'
import { classifyAuthFailure, type AuthFailure } from '../features/auth/authFailure'
import { useSession } from '../features/auth/hooks/useSession'
import { useRetryCountdown } from '../features/auth/useRetryCountdown'

type Form = { currentPassword: string; newPassword: string }

function newPasswordProblem(value: string): string | null {
  if (value.length < 12) return `Use at least 12 characters. This one has ${value.length}.`
  if (value.length > 200) return 'Use at most 200 characters.'
  return null
}

export default function SettingsPasswordPage() {
  const { user } = useSession()
  const [done, setDone] = useState(false)
  const [failure, setFailure] = useState<AuthFailure | null>(null)
  const [offline, setOffline] = useState<string | null>(null)
  const { register: field, handleSubmit, setError, setFocus, formState: { errors, isSubmitting } } = useForm<Form>()
  const notice = useRef<HTMLDivElement>(null)
  const pending = useRef(false)
  const { secondsLeft, start } = useRetryCountdown()
  const email = typeof user?.email === 'string' ? user.email : ''

  useEffect(() => {
    const alert = notice.current?.querySelector<HTMLElement>('[role="alert"]')
    if (alert) { alert.tabIndex = -1; alert.focus() }
  }, [failure, offline])

  const onSubmit = handleSubmit(async (values) => {
    if (isSubmitting || secondsLeft > 0) return
    setFailure(null)
    setOffline(null)
    const tooShort = newPasswordProblem(values.newPassword)
    if (tooShort !== null) {
      setError('newPassword', { message: tooShort })
      setFocus('newPassword')
      return
    }
    try {
      await changePassword(api, values)
      setDone(true)
    } catch (caught) {
      if (caught instanceof OfflineError) { setOffline(caught.message); return }
      const next = classifyAuthFailure(caught)
      if (next.kind === 'problem' && next.status === 403) {
        setError('currentPassword', { message: 'Current password is not right' })
        setFocus('currentPassword')
        return
      }
      if (next.kind === 'rate') start(next.retryAfterSeconds)
      if (next.kind === 'problem') {
        const fields = next.fieldErrors.filter((error) => error.field === 'newPassword')
        for (const error of fields) setError('newPassword', { message: error.message })
        if (fields.length > 0) setFocus('newPassword')
        next.fieldErrors = fields
      }
      setFailure(next)
    }
  })

  return (
    <SettingsInnerPage title="Change password">
      {done ? (
        <div className="grid gap-4">
          <p role="status" className="border-l-2 border-line-strong px-3 py-2 text-[13px] leading-[18px]"><b>Password changed.</b> Other devices will need to sign in again.</p>
          <Link to="/settings" className={`${TOUCH_MIN_CLASS} inline-flex items-center justify-center rounded-control border border-line-strong px-4 font-semibold`}>Back to Settings</Link>
        </div>
      ) : (
        <form noValidate onSubmit={(event) => {
          event.preventDefault()
          if (pending.current || secondsLeft > 0) return
          pending.current = true
          void onSubmit(event).finally(() => { pending.current = false })
        }} className="grid gap-4">
          <p className="text-[13px] leading-[18px] text-ink-dim">You need your current password. The new one needs at least 12 characters.</p>
          <input className="sr-only" type="email" autoComplete="username" value={email} readOnly tabIndex={-1} aria-hidden="true" />
          <PasswordField label="Current password" autoComplete="current-password" registration={field('currentPassword')} error={errors.currentPassword?.message} />
          <PasswordField label="New password" autoComplete="new-password" hint={errors.newPassword ? undefined : 'At least 12 characters. No other rules.'} registration={field('newPassword')} error={errors.newPassword?.message} />
          <div ref={notice} className="empty:hidden">
            {offline !== null
              ? <p role="alert" className="border-l-2 border-warn px-3 py-2 text-[13px] leading-[18px] text-warn">{offline}</p>
              : <FailureNotice failure={failure} secondsLeft={secondsLeft} />}
          </div>
          <Button type="submit" size="lg" disabled={isSubmitting || secondsLeft > 0}>Change password</Button>
        </form>
      )}
    </SettingsInnerPage>
  )
}
