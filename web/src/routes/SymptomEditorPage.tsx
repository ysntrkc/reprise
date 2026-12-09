import { useLiveQuery } from 'dexie-react-hooks'
import { Link, useNavigate, useParams } from 'react-router'
import { db } from '../db/schema'
import SymptomForm from '../features/symptom/SymptomForm'
import { toSymptomEntryRow } from '../features/symptom/queries'

export default function SymptomEditorPage() {
  const { id } = useParams()
  const navigate = useNavigate()
  const row = useLiveQuery(
    async () => {
      if (id === undefined) return null
      const mirrored = await db.symptomEntries.get(id)
      return mirrored == null || mirrored.deletedAt != null ? null : toSymptomEntryRow(mirrored)
    },
    [id],
  )

  if (id !== undefined && row === undefined) return <p className='p-4'>Loading…</p>
  if (id !== undefined && row == null) return <p className='p-4'>Symptom not found.</p>

  return (
    <main className='px-5 pt-1 pb-32'>
      <header className='mb-4 flex min-h-13 items-center gap-2'>
        <Link to='/stats/symptoms' aria-label='Back to symptom diary' className='inline-flex min-h-11 min-w-11 items-center justify-center text-2xl text-ink-dim'>×</Link>
        <h1 className='text-[20px] font-semibold'>{id === undefined ? 'Add symptom' : 'Edit symptom'}</h1>
      </header>
      <SymptomForm fullScreen
        initial={row ?? undefined}
        onSaved={() => void navigate('/stats/symptoms')}
        onCancel={() => void navigate('/stats/symptoms')}
      />
    </main>
  )
}
