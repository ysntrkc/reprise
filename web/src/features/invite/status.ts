import type { InviteSummary } from './api'

export type InviteStatus = 'PENDING' | 'ACCEPTED' | 'EXPIRED'

/** Accepted wins over expired: a used invite stays used after its date passes. */
export function inviteStatus(invite: Pick<InviteSummary, 'expiresAt' | 'acceptedAt'>, now: Date): InviteStatus {
  if (invite.acceptedAt != null) return 'ACCEPTED'
  return invite.expiresAt != null && new Date(invite.expiresAt).getTime() <= now.getTime() ? 'EXPIRED' : 'PENDING'
}

/** The code goes after `#`, so it is read by the page and never sent to a server or its logs. */
export function inviteLink(origin: string, code: string): string {
  return `${origin}/register#code=${code}`
}
