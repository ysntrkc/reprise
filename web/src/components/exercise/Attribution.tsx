import type { CatalogueExercise } from '../../features/exercise/catalogue'

/** Deeds for the licences `exercises.license_code` admits (V22). */
const LICENCES: Record<string, { label: string; url: string }> = {
  'CC-BY-SA-3.0': { label: 'CC BY-SA 3.0', url: 'https://creativecommons.org/licenses/by-sa/3.0/' },
  'CC-BY-SA-4.0': { label: 'CC BY-SA 4.0', url: 'https://creativecommons.org/licenses/by-sa/4.0/' },
  'CC0-1.0': { label: 'CC0 1.0', url: 'https://creativecommons.org/publicdomain/zero/1.0/' },
}

/** Source credit renders from the mirror so it is visible offline. */
export function Attribution({ exercise }: { exercise: CatalogueExercise }) {
  if (exercise.source === 'FREE_EXERCISE_DB') {
    return (
      <p className="mt-4 text-sm text-ink-dim">
        From <a href="https://github.com/yuhonas/free-exercise-db" target="_blank" rel="noreferrer" className="underline">free-exercise-db</a>
        {' · '}<a href="https://unlicense.org/" target="_blank" rel="noreferrer" className="underline">Public domain (Unlicense)</a>
        {' · Pictures from the same collection.'}
      </p>
    )
  }
  if (exercise.source !== 'WGER') return null
  const licence = exercise.licenseCode === null ? undefined : LICENCES[exercise.licenseCode]
  return (
    <p className="mt-4 text-sm text-ink-dim">
      From{' '}
      {exercise.sourceUrl === null ? 'wger.de' : <a href={exercise.sourceUrl} target="_blank" rel="noreferrer" className="underline">wger.de</a>}
      {exercise.licenseCode !== null && (
        <>
          {' · Licence '}
          {licence === undefined ? exercise.licenseCode : <a href={licence.url} target="_blank" rel="noreferrer" className="underline">{licence.label}</a>}
        </>
      )}
      {exercise.licenseAuthor !== null && <>{' · '}<span>By {exercise.licenseAuthor}</span></>}
      {' · '}
      <span>Formatting converted to plain text.</span>
    </p>
  )
}
