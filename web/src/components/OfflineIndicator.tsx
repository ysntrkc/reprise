import { useLiveQuery } from 'dexie-react-hooks'
import { useOnline } from '../api/online'
import { db } from '../db/schema'

export default function OfflineIndicator() {
  const online = useOnline()
  // No default: reporting 0 before the read resolves would tell an offline user their work is
  // safe before that is actually known, which is precisely wrong at precisely the moment they
  // are most anxious about it (C4).
  const pending = useLiveQuery(() => db.outbox.count(), [])

  if (pending === undefined) return null
  if (online && pending === 0) return null

  // The count is the honest signal: "offline" alone does not tell the user whether their work
  // is safe, and the answer is that it is — it is in IndexedDB and queued.
  return (
    <div className="bg-raise p-2 text-center text-sm text-ink">
      {online ? 'Syncing' : 'Offline'} · {pending} change{pending === 1 ? '' : 's'} saved on this
      device
    </div>
  )
}
