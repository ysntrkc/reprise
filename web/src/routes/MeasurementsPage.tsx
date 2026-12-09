import { useRef, useState } from 'react'
import Button from '../components/ui/Button'
import EmptyState from '../components/ui/EmptyState'
import Skeleton from '../components/ui/Skeleton'
import MeasurementChart from '../features/measurement/MeasurementChart'
import MeasurementForm from '../features/measurement/MeasurementForm'
import MeasurementList from '../features/measurement/MeasurementList'
import { useMeasurementList } from '../features/measurement/queries'
import { StaleNotice } from '../components/stats/StatsNotices'
import { useStatsView } from '../features/stats/status'
import type { BodyMeasurement } from '../features/measurement/schema'

const PAGE_SIZE = 50

export default function MeasurementsPage() {
  const header = useRef<HTMLDivElement | null>(null)
  const returnFocus = useRef<HTMLButtonElement | null>(null)
  const measurements = useMeasurementList(PAGE_SIZE)
  const state = useStatsView(measurements)
  const items = state.kind === 'ready' ? state.data.pages.flatMap((page) => page.items) : undefined
  const [editing, setEditing] = useState<BodyMeasurement | undefined>()
  const [showForm, setShowForm] = useState(false)
  const close = () => { setEditing(undefined); setShowForm(false) }
  const edit = (measurement: BodyMeasurement, trigger: HTMLButtonElement) => {
    returnFocus.current = trigger
    setEditing(measurement)
    setShowForm(true)
  }

  return (
    <main className="px-5 py-4">
      <div ref={header} className="mb-4 flex items-center justify-between gap-3">
        <h1 className="font-condensed text-[31px] font-bold">Body measurements</h1>
        <Button aria-label="Add measurement" className="shrink-0"
          onClick={(event) => {
            returnFocus.current = event.currentTarget
            setEditing(undefined)
            setShowForm(true)
          }}
        >
          + Add
        </Button>
      </div>

      {showForm && <MeasurementForm key={editing?.id ?? 'new'} initial={editing} returnFocus={returnFocus} onSaved={close} onDeleted={() => { returnFocus.current = header.current?.querySelector('button') ?? null; close() }} onCancel={close} />}

      <MeasurementChart />

      {state.kind === 'loading' && <Skeleton label="Loading measurements" rows={3} />}
      {state.kind === 'needs-connection' && <p className="mb-3 border border-line bg-surface p-3 text-sm text-ink-dim">Measurements need a connection.</p>}
      {state.kind === 'ready' && state.staleSince !== null && <StaleNotice since={state.staleSince} failed={state.refreshFailed} onRetry={() => void measurements.refetch()} />}
      {state.kind === 'failed' && (
        <p role="alert" className="text-sm text-warn">
          {measurements.error?.message}
        </p>
      )}
      {items?.length === 0 && (
        <EmptyState
          title="No measurements yet. Add your first."
        />
      )}
      {items !== undefined && items.length > 0 && (
        <section className={state.kind === 'ready' && state.refreshing ? 'opacity-60' : undefined}>
          <div className="mb-3 flex items-center justify-between"><h2 className="text-xs uppercase tracking-widest text-ink-dim">Measurements</h2><span className="font-condensed text-sm text-ink-dim">Newest first</span></div>
          <MeasurementList items={items} onEdit={edit} />
        </section>
      )}
      {measurements.hasNextPage && (
        <Button
          variant="secondary"
          className="mt-3"
          disabled={measurements.isFetchingNextPage}
          onClick={() => void measurements.fetchNextPage()}
        >
          Load older measurements
        </Button>
      )}
    </main>
  )
}
