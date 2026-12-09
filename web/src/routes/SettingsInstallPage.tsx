import { useEffect, useState, type ReactNode } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import SettingsInnerPage from '../components/settings/SettingsInnerPage'
import { AddSquareIcon, ShareIcon, Steps } from '../components/InstallSteps'
import { db } from '../db/schema'
import { inHomeScreenApp } from '../lib/installState'
import { readStorageStatus, type StorageStatus } from '../lib/storagePersistence'

function Row({ name, detail, value }: { name: string; detail?: ReactNode; value: ReactNode }) {
  return (
    <div className="grid min-h-[60px] grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-0.5 border-b border-line bg-surface py-2.5">
      <span className="font-semibold">{name}</span>
      {detail && <span className="col-start-1 text-[13px] leading-[18px] text-ink-dim">{detail}</span>}
      <span className="col-start-2 row-span-2 row-start-1 text-right font-condensed text-xl font-semibold tabular-nums">{value}</span>
    </div>
  )
}

const STORED_DETAIL: Record<StorageStatus, string> = {
  persisted: 'iPhone keeps it.',
  'not-persisted': 'iPhone may clear it. Anything already synced is safe on the server.',
  unsupported: 'This browser does not say whether it will keep it.',
}

export default function SettingsInstallPage() {
  const installed = inHomeScreenApp()
  const [stored, setStored] = useState<StorageStatus | null>(null)
  const waiting = useLiveQuery(() => db.outbox.count(), [])
  useEffect(() => { void readStorageStatus().then(setStored) }, [])

  return (
    <SettingsInnerPage title="Install on this phone">
      <p className="mb-3 text-[13px] leading-[18px] text-ink-dim">Safari can clear a website’s stored data when it has not been opened for 7 days. Reprise on your Home Screen is exempt.</p>
      <div className="-mx-5 border-t border-line px-5">
        <Row name="Opened from Home Screen" value={installed ? 'Yes' : 'No'} />
        {stored && <Row name="Stored data kept" detail={STORED_DETAIL[stored]} value={stored === 'persisted' ? 'Yes' : stored === 'unsupported' ? 'Unknown' : 'No'} />}
        <Row name="Waiting to sync" value={waiting ?? ''} />
      </div>
      {installed ? (
        <p className="mt-4 text-sm">You are using the Home Screen app. Nothing else to do.</p>
      ) : (
        <>
          <h2 className="mt-6 mb-3 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">How to add it</h2>
          <Steps large items={[
            <>In Safari, tap Share <ShareIcon />. On some iPhones it sits under ⋯ first.</>,
            <>Scroll down and tap <b className="font-semibold">Add to Home Screen</b> <AddSquareIcon />, then <b className="font-semibold">Add</b>.</>,
            'Open Reprise from the new icon and sign in there.',
          ]} />
          <p className="mt-4 text-sm">The Home Screen app keeps its own copy, apart from Safari. Let Safari finish syncing first (<b className="font-semibold">Waiting to sync: 0</b>), then sign in there.</p>
        </>
      )}
    </SettingsInnerPage>
  )
}
