import { useEffect, useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { useLocation } from 'react-router'
import { z } from 'zod'
import { api } from '../../api/instance'
import { db } from '../../db/schema'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'
import { register as registerUser } from '../../features/auth/api'
import AuthScreen from '../../features/auth/AuthScreen'
import PasswordField from '../../features/auth/PasswordField'
import FailureNotice from '../../features/auth/FailureNotice'
import { classifyAuthFailure, type AuthFailure } from '../../features/auth/authFailure'
import { returnQuery } from '../../features/auth/returnQuery'
import { useRetryCountdown } from '../../features/auth/useRetryCountdown'

const schema = z.object({
  inviteCode: z.string().trim().min(1, 'Enter your invite code.').max(120, 'Use at most 120 characters.'),
  displayName: z.string().trim().min(1, 'Enter your display name.').max(80, 'Use at most 80 characters.'),
  email: z.string().trim().min(1, 'Enter your email.').email('Enter a valid email address.').max(255, 'Use at most 255 characters.'),
  password: z.string().superRefine((value, context) => {
    if (value.length < 12) context.addIssue({ code: 'custom', message: `Use at least 12 characters. This one has ${value.length}.` })
    else if (value.length > 200) context.addIssue({ code: 'custom', message: 'Use at most 200 characters.' })
    else if (value.trim().length === 0) context.addIssue({ code: 'custom', message: 'Enter your password.' })
  }),
})
type Form = z.infer<typeof schema>
const fieldNames: (keyof Form)[] = ['inviteCode', 'displayName', 'email', 'password']

export default function RegisterPage() {
  const { search, hash } = useLocation()
  // An invite link carries the code after `#`, which the browser never sends to a server.
  const linkedCode = new URLSearchParams(hash.slice(1)).get('code') ?? ''
  const { register: field, handleSubmit, setError, setFocus, formState: { errors, isSubmitting } } = useForm<Form>({ defaultValues: { inviteCode: linkedCode } })
  const [failure, setFailure] = useState<AuthFailure | null>(null)
  const notice = useRef<HTMLDivElement>(null)
  const pending = useRef(false)
  const { secondsLeft, start } = useRetryCountdown()

  useEffect(() => {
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
      for (const issue of parsed.error.issues) setError(issue.path[0] as keyof Form, { message: issue.message })
      const first = parsed.error.issues[0]
      if (first) setFocus(first.path[0] as keyof Form)
      return
    }
    try {
      await registerUser(db, api, parsed.data)
    } catch (caught) {
      const next = classifyAuthFailure(caught)
      if (next.kind === 'rate') start(next.retryAfterSeconds)
      if (next.kind === 'problem') {
        const fields = next.fieldErrors.filter((error) => fieldNames.includes(error.field as keyof Form))
        for (const error of fields) setError(error.field as keyof Form, { message: error.message })
        const first = fieldNames.find((name) => fields.some((error) => error.field === name))
        if (first) setFocus(first)
        next.fieldErrors = fields
      }
      setFailure(next)
    }
  })

  return (
    <AuthScreen showMark={false} back={{ to: '/login' + returnQuery(search), label: 'Sign in' }}>
      <div className="grid gap-2">
        <h1 className="font-condensed text-[36px] leading-10 font-bold">Create account</h1>
        <p className="text-[13px] leading-[18px] text-ink-dim">Reprise is invite-only. Use the code from the person who invited you.</p>
      </div>
      <form noValidate onSubmit={(event) => {
        event.preventDefault()
        if (pending.current || secondsLeft > 0) return
        pending.current = true
        void onSubmit(event).finally(() => { pending.current = false })
      }} className="grid gap-4">
        <Field label="Invite code" hint="Starts with rpi_. Paste it as you got it." error={errors.inviteCode?.message}>
          {({ id, describedBy }) => <input {...field('inviteCode')} id={id} autoComplete="off" autoCapitalize="off" spellCheck={false} aria-describedby={describedBy} aria-invalid={errors.inviteCode !== undefined || undefined} className="min-h-touch min-w-0 rounded-control border border-line-strong bg-surface px-3 py-2 text-ink aria-invalid:border-warn" />}
        </Field>
        <Field label="Display name" hint="Shown to people you share routines with." error={errors.displayName?.message}>
          {({ id, describedBy }) => <input {...field('displayName')} id={id} autoComplete="nickname" aria-describedby={describedBy} aria-invalid={errors.displayName !== undefined || undefined} className="min-h-touch min-w-0 rounded-control border border-line-strong bg-surface px-3 py-2 text-ink aria-invalid:border-warn" />}
        </Field>
        <Field label="Email" error={errors.email?.message}>
          {({ id, describedBy }) => <input {...field('email')} id={id} type="email" autoComplete="email" inputMode="email" autoCapitalize="off" aria-describedby={describedBy} aria-invalid={errors.email !== undefined || undefined} className="min-h-touch min-w-0 rounded-control border border-line-strong bg-surface px-3 py-2 text-ink aria-invalid:border-warn" />}
        </Field>
        <PasswordField label="Password" autoComplete="new-password" hint={errors.password ? undefined : 'At least 12 characters. No other rules.'} registration={field('password')} error={errors.password?.message} />
        <div ref={notice} className="empty:hidden">
          <FailureNotice failure={failure} secondsLeft={secondsLeft} />
          {failure?.kind === 'problem' && failure.status === 401 && <p className="border-l-2 border-warn px-3 pb-2 text-[13px] leading-[18px] text-ink-dim">Check the code, and use the email it was sent to. If it still fails, ask for a new invite.</p>}
        </div>
        <Button type="submit" size="lg" disabled={isSubmitting || secondsLeft > 0}>Create account</Button>
      </form>
    </AuthScreen>
  )
}
