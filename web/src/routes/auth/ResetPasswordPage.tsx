import { useContext, useEffect, useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, Navigate, useLocation, useNavigate } from 'react-router'
import { z } from 'zod'
import { api } from '../../api/instance'
import { db } from '../../db/schema'
import Button from '../../components/ui/Button'
import { endLocalSession, resetPassword } from '../../features/auth/api'
import AuthScreen from '../../features/auth/AuthScreen'
import PasswordField from '../../features/auth/PasswordField'
import FailureNotice from '../../features/auth/FailureNotice'
import { classifyAuthFailure, type AuthFailure } from '../../features/auth/authFailure'
import { markPasswordChanged, peekPasswordChanged } from '../../features/auth/passwordChanged'
import { ResetTokenContext } from '../../features/auth/resetToken'
import { useSession } from '../../features/auth/hooks/useSession'
import { useRetryCountdown } from '../../features/auth/useRetryCountdown'

const schema = z.object({
  newPassword: z.string().superRefine((value, context) => {
    if (value.length < 12) context.addIssue({ code: 'custom', message: `Use at least 12 characters. This one has ${value.length}.` })
    else if (value.length > 200) context.addIssue({ code: 'custom', message: 'Use at most 200 characters.' })
    else if (value.trim().length === 0) context.addIssue({ code: 'custom', message: 'Enter your password.' })
  }),
})
type Form = z.infer<typeof schema>

export default function ResetPasswordPage() {
  const location = useLocation()
  const navigate = useNavigate()
  const token = useContext(ResetTokenContext)
  const [dead, setDead] = useState(false)
  const [done, setDone] = useState(false)
  const [failure, setFailure] = useState<AuthFailure | null>(null)
  const { user } = useSession()
  const { register: field, handleSubmit, setError, setFocus, formState: { errors, isSubmitting } } = useForm<Form>()
  const notice = useRef<HTMLDivElement>(null)
  const deadTitle = useRef<HTMLHeadingElement>(null)
  const pending = useRef(false)
  const { secondsLeft, start } = useRetryCountdown()

  useEffect(() => {
    if (new URLSearchParams(location.search).has('token')) {
      const state: unknown = location.state
      void navigate({ pathname: location.pathname, search: '' }, { replace: true, state })
    }
  }, [location.pathname, location.search, location.state, navigate])
  useEffect(() => {
    const alert = notice.current?.querySelector<HTMLElement>('[role="alert"]')
    if (alert) { alert.tabIndex = -1; alert.focus() }
  }, [failure])
  useEffect(() => { if (dead) deadTitle.current?.focus() }, [dead])

  const onSubmit = handleSubmit(async (values) => {
    if (isSubmitting || secondsLeft > 0 || !token) return
    setFailure(null)
    const parsed = schema.safeParse(values)
    if (!parsed.success) {
      setError('newPassword', { message: parsed.error.issues[0]?.message })
      setFocus('newPassword')
      return
    }
    try {
      await resetPassword(api, token, parsed.data.newPassword)
      markPasswordChanged()
      await endLocalSession(db)
      setDone(true)
    } catch (caught) {
      const next = classifyAuthFailure(caught)
      if (next.kind === 'problem' && next.status === 401) { setDead(true); return }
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

  if (user === null && (done || peekPasswordChanged())) return <Navigate to="/login" replace />

  return (
    <AuthScreen>
      {!token || dead ? <>
        <div className="grid gap-2">
          <h1 ref={deadTitle} tabIndex={-1} className="font-condensed text-[36px] leading-10 font-bold">This link can’t be used</h1>
          <p className="text-[13px] leading-[18px] text-ink-dim">It is invalid, has expired, or was already used. Ask for a new one.</p>
        </div>
        <Link to="/forgot-password" className="inline-flex min-h-14 min-w-touch items-center justify-center rounded-control bg-accent-bg px-4 font-semibold text-accent-ink">Send a new link</Link>
        <Link to="/login" className="inline-flex min-h-touch min-w-touch items-center justify-center rounded-control border border-line-strong px-4 font-semibold">Back to sign in</Link>
      </> : <>
        <div className="grid gap-2">
          <h1 className="font-condensed text-[36px] leading-10 font-bold">Choose a new password</h1>
          <p className="text-[13px] leading-[18px] text-ink-dim">This signs you out everywhere and disconnects your API tokens and AI assistants.</p>
        </div>
        {user && <p className="border-l-2 border-line-strong px-3 py-2 text-[13px] leading-[18px] text-ink-dim">You’re signed in on this phone. It will be signed out too. Sets that haven’t synced stay here and send once you sign in again.</p>}
        <form noValidate onSubmit={(event) => {
          event.preventDefault()
          if (pending.current || secondsLeft > 0) return
          pending.current = true
          void onSubmit(event).finally(() => { pending.current = false })
        }} className="grid gap-4">
          <PasswordField label="New password" autoComplete="new-password" hint={errors.newPassword ? undefined : 'At least 12 characters. No other rules.'} registration={field('newPassword')} error={errors.newPassword?.message} />
          <div ref={notice} className="empty:hidden"><FailureNotice failure={failure} secondsLeft={secondsLeft} networkSuffix="Your link still works." /></div>
          <Button type="submit" size="lg" disabled={isSubmitting || secondsLeft > 0}>Set new password</Button>
        </form>
      </>}
    </AuthScreen>
  )
}
