import { useState, type ReactNode } from 'react'
import { useLocation } from 'react-router'
import { ResetTokenContext } from './resetToken'

/** Keep the scrubbed token in memory above QueryScope's identity remount; discard it on departure. */
export default function ResetTokenScope({ children }: { children: ReactNode }) {
  const { pathname, search } = useLocation()
  const incoming = new URLSearchParams(search).get('token')
  const [token, setToken] = useState<string | null>(null)
  const current = /^\/reset-password\/?$/.test(pathname) ? incoming ?? token : null
  if (current !== token) setToken(current)
  return <ResetTokenContext value={current}>{children}</ResetTokenContext>
}
