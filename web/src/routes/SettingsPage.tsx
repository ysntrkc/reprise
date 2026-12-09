import { useQueryClient } from '@tanstack/react-query'
import { useLiveQuery } from 'dexie-react-hooks'
import { Link } from 'react-router'
import AppearanceSection from '../components/settings/AppearanceSection'
import LoggingSection from '../components/settings/LoggingSection'
import ResyncControl from '../components/settings/ResyncControl'
import Skeleton from '../components/ui/Skeleton'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db, SYNC_META_KEY } from '../db/schema'
import { useSession } from '../features/auth/hooks/useSession'
import { API_TOKENS_KEY } from '../features/apitoken/queries'
import type { ApiToken } from '../features/apitoken/api'
import { GRANTS_KEY } from '../features/assistants/queries'
import type { Grant } from '../features/assistants/api'
import type { InviteSummary } from '../features/invite/api'
import { INVITES_KEY } from '../features/invite/queries'
import { inviteStatus } from '../features/invite/status'
import { inHomeScreenApp, onIosDevice } from '../lib/installState'
import type { Reminder } from '../features/reminder/api'
import { REMINDERS_KEY } from '../features/reminder/queries'
import { describeSchedule } from '../features/reminder/schedule'
import { SignOutControl } from './SignOutControl'

/**
 * `lastSyncError` is a server-influenced string with no length bound — the cap was deliberately
 * parked at this, the only reader, so storage keeps the full detail. Bounded on render, not for
 * safety (React escapes the text) but so one runaway message cannot take over the screen.
 */
export const MAX_SYNC_ERROR_LENGTH = 200

/** The signed-in identity, or a generic label when the session row carries no email string. */
function emailOf(user: Record<string, unknown>): string {
  return typeof user.email === 'string' ? user.email : 'Signed in'
}

/** One instant, rendered in the viewer's own locale and zone so the stored UTC stamp reads right. */
function formatInstant(iso: string): string {
  return new Date(iso).toLocaleString()
}

function truncate(text: string, max: number): string {
  return text.length > max ? `${text.slice(0, max)}…` : text
}

export default function SettingsPage() {
  const { user, loading } = useSession()
  const queryClient = useQueryClient()
  const tokens = queryClient.getQueryData<ApiToken[]>(API_TOKENS_KEY)
  const grants = queryClient.getQueryData<Grant[]>(GRANTS_KEY)
  const invites = queryClient.getQueryData<InviteSummary[]>(INVITES_KEY)
  const now = new Date()
  const pendingInvites = invites?.filter((invite) => inviteStatus(invite, now) === 'PENDING').length
  const reminders = queryClient.getQueryData<Reminder[]>(REMINDERS_KEY)
  // `?? null` so `undefined` means "the read has not resolved" and `null` means "no meta row" —
  // the same disambiguation `useSession` applies, and for the same reason: a bare `db.meta.get`
  // resolves to `undefined` for a missing row, indistinguishable from `useLiveQuery`'s own
  // pre-emission `undefined`. Without it a device that has synced flashes "Never" for a frame
  // while this query trails the session read — wrong information on the one screen about sync.
  const meta = useLiveQuery(async () => (await db.meta.get(SYNC_META_KEY)) ?? null, [])

  // A resolved `null` (no meta row) must fall through to "Never" — that is the honest answer for
  // a device that has never synced, not a reason to keep spinning.
  if (loading || meta === undefined) return <Skeleton label="Loading settings" rows={3} />

  const lastPulledAt = meta?.lastPulledAt ?? null
  const failureError = meta?.lastSyncError ?? null
  const failureAt = meta?.lastSyncFailedAt ?? null

  return (
    <main className="py-4 text-ink">
      <h1 className="mb-5 px-5 font-condensed text-[31px] leading-9 font-bold">Settings</h1>

      <section className={`mx-5 mb-6 border bg-surface p-4 ${failureError !== null ? 'border-warn' : 'border-line'}`}>
        <h2 className="mb-1 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Account</h2>
        <p className="text-base text-ink">{user === null ? 'Not signed in' : emailOf(user)}</p>
        {user !== null && (
          <Link to="/settings/password" aria-label="Change password" className={`${TOUCH_MIN_CLASS} mt-2 flex items-center justify-between gap-3 border-t border-line pt-2`}>
            <span><span className="block font-semibold">Change password</span><span className="block text-xs text-ink-dim">Signs out your other devices</span></span>
            <span aria-hidden="true" className="text-ink-dim">›</span>
          </Link>
        )}
        {/* The role is the one the server sent at sign-in; the server refuses a non-administrator anyway. */}
        {user?.role === 'ADMIN' && (
          <Link to="/settings/invites" aria-label="Invites" aria-describedby={pendingInvites === undefined ? undefined : 'settings-detail-invites'} className={`${TOUCH_MIN_CLASS} flex items-center justify-between gap-3 border-t border-line pt-2`}>
            <span>
              <span className="block font-semibold">Invites <span className="border border-line-strong px-1 text-xs font-normal uppercase tracking-wide text-ink-dim">Admin</span></span>
              <span id="settings-detail-invites" className="block text-xs text-ink-dim">{pendingInvites === undefined ? undefined : `${pendingInvites} pending`}</span>
            </span>
            <span aria-hidden="true" className="text-ink-dim">›</span>
          </Link>
        )}
        <h2 className="mt-4 mb-1 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Sync</h2>
        <p data-testid="last-synced" className="font-condensed text-xl font-semibold text-ink">
          Last synced: {lastPulledAt === null ? 'Never' : formatInstant(lastPulledAt)}
        </p>
        {/*
          A failing pull used to leave nothing on screen: the outbox count covers a failing push,
          but a pull that fails with an empty outbox showed stale data with no tell at all. Task 10
          records the reason and the instant; both are shown here so neither column is written and
          never read.
        */}
        {failureError !== null && (
          <div
            role="alert"
            className="mt-2 rounded-strip border border-warn bg-surface p-2 text-xs text-ink"
          >
            <p>The last sync did not complete: {truncate(failureError, MAX_SYNC_ERROR_LENGTH)}</p>
            {failureAt !== null && (
              <p data-testid="last-sync-failed" className="mt-1 text-xs text-ink-dim">
                {formatInstant(failureAt)}
              </p>
            )}
          </div>
        )}
        <ResyncControl />
      </section>

      <LoggingSection />
      <AppearanceSection />
      <h2 className="px-5 pb-2 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">More</h2>
      <ul className="border-t border-line">
        {[
          { title: 'Reminders', to: '/settings/reminders', detail: describeSchedule(reminders) },
          ...(onIosDevice() ? [{ title: 'Install on this phone', to: '/settings/install', detail: inHomeScreenApp() ? 'On your Home Screen' : 'Not on your Home Screen yet' }] : []),
          { title: 'Places', to: '/settings/places', detail: 'Where you train · racks and plates' },
          { title: 'Export and import', to: '/settings/export', detail: 'CSV, JSON, PDF · bring history in' },
          { title: 'Your data and account', to: '/settings/data', detail: 'Download an archive · delete account' },
          { title: 'API tokens', to: '/settings/tokens', detail: tokens === undefined ? undefined : `${tokens.length} active` },
          { title: 'AI assistants', to: '/settings/assistants', detail: grants === undefined ? undefined : `${grants.length} connected` },
        ].map(({ title, to, detail }) => (
          <li key={to} className="border-b border-line">
            <Link to={to} aria-label={title} aria-describedby={detail === undefined ? undefined : `settings-detail-${to.split('/').at(-1)}`} className={`${TOUCH_MIN_CLASS} flex items-center justify-between gap-3 px-5 py-3`}>
              <span><span className="block font-semibold">{title}</span><span id={`settings-detail-${to.split('/').at(-1)}`} className="block text-xs text-ink-dim">{detail}</span></span>
              <span aria-hidden="true" className="text-ink-dim">›</span>
            </Link>
          </li>
        ))}
      </ul>
      <div className="px-5 pt-5"><SignOutControl /></div>
    </main>
  )
}
