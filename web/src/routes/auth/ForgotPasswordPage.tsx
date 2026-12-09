import { useEffect, useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation } from 'react-router'
import { z } from 'zod'
import { api } from '../../api/instance'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'
import { forgotPassword } from '../../features/auth/api'
import AuthScreen from '../../features/auth/AuthScreen'
import FailureNotice from '../../features/auth/FailureNotice'
import { classifyAuthFailure, type AuthFailure } from '../../features/auth/authFailure'
import { returnQuery } from '../../features/auth/returnQuery'
import { useRetryCountdown } from '../../features/auth/useRetryCountdown'

const schema = z.object({
  email: z.string().trim().min(1, 'Enter your email.').email('Enter a valid email address.').max(255, 'Use at most 255 characters.'),
})
type Form = z.infer<typeof schema>

export default function ForgotPasswordPage() {
  const location = useLocation()
  const { search } = location
  const initial: unknown = location.state
  const email = initial && typeof initial === 'object' && 'email' in initial && typeof initial.email === 'string' ? initial.email : ''
  const { register: field, handleSubmit, setError, setFocus, formState: { errors, isSubmitting } } = useForm<Form>({ defaultValues: { email } })
  const [sentEmail, setSentEmail] = useState<string | null>(null)
  const [failure, setFailure] = useState<AuthFailure | null>(null)
  const notice = useRef<HTMLDivElement>(null)
  const pending = useRef(false)
  const { secondsLeft, start } = useRetryCountdown()
  const login = '/login' + returnQuery(search)

  useEffect(() => {
    const alert = notice.current?.querySelector<HTMLElement>('[role="alert"]')
    if (alert) { alert.tabIndex = -1; alert.focus() }
  }, [failure])

  const onSubmit = handleSubmit(async (values) => {
    if (isSubmitting || secondsLeft > 0) return
    setFailure(null)
    const parsed = schema.safeParse({ email: sentEmail ?? values.email })
    if (!parsed.success) {
      setError('email', { message: parsed.error.issues[0]?.message })
      setFocus('email')
      return
    }
    try {
      await forgotPassword(api, parsed.data.email)
      setSentEmail(parsed.data.email)
    } catch (caught) {
      const next = classifyAuthFailure(caught)
      if (next.kind === 'rate') start(next.retryAfterSeconds)
      if (next.kind === 'problem') {
        const fields = next.fieldErrors.filter((error) => error.field === 'email')
        for (const error of fields) setError('email', { message: error.message })
        if (fields.length > 0) setFocus('email')
        next.fieldErrors = fields
      }
      setFailure(next)
    }
  })

  return (
    <AuthScreen showMark={false} back={{ to: login, label: 'Sign in' }}>
      <div className="grid gap-2">
        <h1 className="font-condensed text-[36px] leading-10 font-bold">Forgot password</h1>
        <p className="text-[13px] leading-[18px] text-ink-dim">Enter your email and we’ll send a link to choose a new password.</p>
      </div>
      <form noValidate onSubmit={(event) => {
        event.preventDefault()
        if (pending.current || secondsLeft > 0) return
        pending.current = true
        void onSubmit(event).finally(() => { pending.current = false })
      }} className="grid gap-4">
        <Field label="Email" error={errors.email?.message}>
          {({ id, describedBy }) => <input {...field('email')} id={id} type="email" autoComplete="username" inputMode="email" autoCapitalize="off" readOnly={sentEmail !== null} aria-describedby={describedBy} aria-invalid={errors.email !== undefined || undefined} className="min-h-touch min-w-0 rounded-control border border-line-strong bg-surface px-3 py-2 text-ink aria-invalid:border-warn" />}
        </Field>
        {sentEmail !== null && failure === null && <p role="status" className="border-l-2 border-line-strong px-3 py-2 text-[13px] leading-[18px] text-ink-dim">If an account uses this email, we’ll send a reset link. Check your inbox, and the spam folder. The link works once.</p>}
        <div ref={notice} className="empty:hidden"><FailureNotice failure={failure} secondsLeft={secondsLeft} /></div>
        {sentEmail === null ? <Button type="submit" size="lg" disabled={isSubmitting || secondsLeft > 0}>Send reset link</Button> : <>
          <Link to={login} className="inline-flex min-h-14 min-w-touch items-center justify-center rounded-control bg-accent-bg px-4 font-semibold text-accent-ink">Back to sign in</Link>
          <Button type="submit" variant="secondary" disabled={isSubmitting || secondsLeft > 0}>Send again</Button>
        </>}
      </form>
    </AuthScreen>
  )
}
