import { useState } from 'react'
import type { UseFormRegisterReturn } from 'react-hook-form'
import Button from '../../components/ui/Button'
import Field from '../../components/ui/Field'

interface PasswordFieldProps {
  readonly label: string
  readonly autoComplete: 'current-password' | 'new-password'
  readonly hint?: string
  readonly error?: string
  readonly registration: UseFormRegisterReturn
}

export default function PasswordField({ label, autoComplete, hint, error, registration }: PasswordFieldProps) {
  const [shown, setShown] = useState(false)

  return (
    <Field label={label} hint={hint} error={error}>
      {({ id, describedBy }) => (
        <div className="flex gap-2">
          <input
            {...registration}
            id={id}
            type={shown ? 'text' : 'password'}
            autoComplete={autoComplete}
            aria-describedby={describedBy}
            aria-invalid={error !== undefined || undefined}
            className="min-h-touch min-w-0 flex-1 rounded-control border border-line-strong bg-surface px-3 py-2 text-ink aria-invalid:border-warn"
          />
          <Button
            variant="secondary"
            type="button"
            className="shrink-0"
            aria-label={`${shown ? 'Hide' : 'Show'} password`}
            aria-pressed={shown}
            aria-controls={id}
            onClick={() => setShown((value) => !value)}
          >
            {shown ? 'Hide' : 'Show'}
          </Button>
        </div>
      )}
    </Field>
  )
}
