import { useEffect, useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation, useNavigate } from 'react-router'
import { z } from 'zod'
import { api } from '../../api/instance'
import { db } from '../../db/schema'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'
import { signIn } from '../../features/auth/api'
import AuthScreen from '../../features/auth/AuthScreen'
import PasswordField from '../../features/auth/PasswordField'
import FailureNotice from '../../features/auth/FailureNotice'
import { classifyAuthFailure, type AuthFailure } from '../../features/auth/authFailure'
import { clearPasswordChanged, peekPasswordChanged } from '../../features/auth/passwordChanged'
import { returnQuery } from '../../features/auth/returnQuery'
import { useRetryCountdown } from '../../features/auth/useRetryCountdown'

const schema = z.object({
  email: z.string().trim().min(1, 'Enter your email.'),
  password: z.string().refine((value) => value.trim().length > 0, 'Enter your password.'),
})
type Form = z.infer<typeof schema>

export default function LoginPage() {
  const navigate = useNavigate()
  const { register: field, handleSubmit, getValues, setError, setFocus, formState: { errors, isSubmitting } } = useForm<Form>()
  const { search } = useLocation()
  const query = returnQuery(search)
  const [failure, setFailure] = useState<AuthFailure | null>(null)
  const [passwordChanged] = useState(peekPasswordChanged)
  const notice = useRef<HTMLDivElement>(null)
  const pending = useRef(false)
  const { secondsLeft, start } = useRetryCountdown()

  useEffect(() => clearPasswordChanged(), [])
  useEffect(() => {
    // FailureNotice owns the alert; focus it after insertion without changing its shared API.
    const alert = notice.current?.querySelector<HTMLElement>('[role="alert"]')
    if (alert) {
      alert.tabIndex = -1
      alert.focus()
    }
  }, [failure])

  const onSubmit = handleSubmit(async (values) => {
    if (isSubmitting || secondsLeft > 0) return
    setFailure(null)
    const parsed = schema.safeParse(values)
    if (!parsed.success) {
      for (const issue of parsed.error.issues) {
        setError(issue.path[0] as keyof Form, { message: issue.message })
      }
      const first = parsed.error.issues[0]
      if (first) setFocus(first.path[0] as keyof Form)
      return
    }
    try {
      await signIn(db, api, parsed.data)
    } catch (caught) {
      const next = classifyAuthFailure(caught)
      if (next.kind === 'rate') start(next.retryAfterSeconds)
      if (next.kind === 'problem') {
        const fields = next.fieldErrors.filter((error) => error.field === 'email' || error.field === 'password')
        for (const error of fields) setError(error.field as keyof Form, { message: error.message })
        const first = fields.find((error) => error.field === 'email') ?? fields[0]
        if (first) setFocus(first.field as keyof Form)
        // Unknown fields still need a visible, focused refusal.
        next.fieldErrors = fields
      }
      setFailure(next)
    }
  })

  return (
    <AuthScreen>
      <div className="grid gap-2">
        <h1 className="font-condensed text-[36px] leading-10 font-bold">Sign in</h1>
        {query.startsWith('?share=') && <p className="text-[13px] leading-[18px] text-ink-dim">Sign in to add the shared routine. You’ll come back to it after.</p>}
      </div>
      {passwordChanged && <p role="status" className="border-l-2 border-line-strong px-3 py-2 text-[13px] leading-[18px] text-ink-dim">Password changed. Sign in with your new password.</p>}
      <form noValidate onSubmit={(event) => {
        event.preventDefault()
        if (pending.current || secondsLeft > 0) return
        pending.current = true
        void onSubmit(event).finally(() => { pending.current = false })
      }} className="grid gap-4">
        <Field label="Email" error={errors.email?.message}>
          {({ id, describedBy }) => <input {...field('email')} id={id} type="email" autoComplete="username" inputMode="email" autoCapitalize="off" aria-describedby={describedBy} aria-invalid={errors.email !== undefined || undefined} className="min-h-touch min-w-0 rounded-control border border-line-strong bg-surface px-3 py-2 text-ink aria-invalid:border-warn" />}
        </Field>
        <PasswordField label="Password" autoComplete="current-password" registration={field('password')} error={errors.password?.message} />
        <div ref={notice} className="empty:hidden"><FailureNotice failure={failure} secondsLeft={secondsLeft} /></div>
        <Button type="submit" size="lg" disabled={isSubmitting || secondsLeft > 0}>Sign in</Button>
        <Link
          to={'/forgot-password' + query}
          state={{ email: getValues('email') }}
          onClick={(event) => {
            event.preventDefault()
            void navigate('/forgot-password' + query, { state: { email: getValues('email') } })
          }}
          className="inline-flex min-h-touch min-w-touch items-center justify-self-start px-1 text-[13px] text-ink-dim underline underline-offset-3"
        >
          Forgot password?
        </Link>
      </form>
      <div className="grid gap-2 border-t border-line pt-5">
        <p className="text-[13px] leading-[18px] text-ink-dim">New here? You need an invite from someone already on Reprise.</p>
        <Link to={'/register' + query} className="inline-flex min-h-touch min-w-touch items-center justify-center rounded-control border border-line-strong px-4 font-semibold">Create account</Link>
      </div>
    </AuthScreen>
  )
}
