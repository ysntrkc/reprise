import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { CatalogueExercise } from './catalogue'
import ExercisePicker from './ExercisePicker'

const results = vi.hoisted(() => ({ current: undefined as CatalogueExercise[] | undefined }))
const sessions = vi.hoisted(() => ({ current: new Map<string, number>() }))

vi.mock('./hooks/useExerciseSearch', () => ({
  useExerciseSearch: () => results.current,
}))
vi.mock('./hooks/useExerciseUsage', () => ({
  useExerciseUsage: () => ({ ids: [...sessions.current.keys()], lastDone: new Map(), sessions: sessions.current }),
}))

beforeEach(() => {
  results.current = undefined
  sessions.current = new Map()
})

const row = (id: string, name: string, defaultKind: CatalogueExercise['defaultKind'] = 'STRENGTH'): CatalogueExercise => ({
  id,
  name,
  force: null,
  level: null,
  mechanic: null,
  equipment: null,
  category: null,
  primaryMuscles: [],
  secondaryMuscles: [],
  instructions: [],
  source: null,
  ownerId: null,
  defaultKind,
  licenseCode: null,
  licenseAuthor: null,
  sourceUrl: null,
  imagePaths: [],
  version: 0,
})

describe('ExercisePicker', () => {
  it('should_showNothing_when_theUserHasNotTypedYet', () => {
    // given

    // when
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // then: "no matches" before anything is typed is a lie about an empty catalogue
    expect(screen.queryByText(/no exercises match/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/searching/i)).not.toBeInTheDocument()
  })

  it('should_saySearching_when_theQueryHasNotResolvedYet', async () => {
    // given
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // when
    await userEvent.type(screen.getByLabelText(/add exercise/i), 'bench')

    // then: undefined is "not resolved", which is a different state than "resolved and empty"
    expect(screen.getByText(/searching/i)).toBeInTheDocument()
  })

  it('should_reportNoMatches_when_theSearchResolvedEmpty', async () => {
    // given
    results.current = []
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // when
    await userEvent.type(screen.getByLabelText(/add exercise/i), 'zzz')

    // then
    expect(screen.getByText(/no exercises match/i)).toBeInTheDocument()
  })

  it('should_emitTheCataloguesDefaultKindAndEquipment_when_aResultIsChosen', async () => {
    // given
    results.current = [{ ...row('018f0000-0000-7000-8000-00000000bench', 'Dead Hang', 'HOLD'), equipment: 'pull-up bar' }]
    const onPick = vi.fn()
    render(<ExercisePicker label="Add exercise" onPick={onPick} />)

    // when
    await userEvent.type(screen.getByLabelText(/add exercise/i), 'hang')
    await userEvent.click(screen.getByRole('button', { name: 'Dead Hang' }))

    // then: a tagged 'catalogue' choice, not a bare (id, name) pair — the union is what makes a
    // call site that forgets the custom case fail to compile
    expect(onPick).toHaveBeenCalledWith({
      kind: 'catalogue',
      exerciseId: '018f0000-0000-7000-8000-00000000bench',
      name: 'Dead Hang',
      defaultKind: 'HOLD',
      equipment: 'pull-up bar',
    })
  })

  it('should_rankShorterNamesFirstAndUsedFirst_when_searching', async () => {
    // given: the hook hands over A-Z; the picker ranks what it receives
    results.current = [row('full', 'Barbell Full Squat'), row('plain', 'Barbell Squat')]
    const { unmount } = render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // when
    await userEvent.type(screen.getByLabelText(/add exercise/i), 'squat')

    // then
    expect(screen.getAllByRole('button').map((b) => b.textContent).slice(0, 2)).toEqual(['Barbell Squat', 'Barbell Full Squat'])

    // when: the longer one has been used
    unmount()
    sessions.current = new Map([['full', 1]])
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)
    await userEvent.type(screen.getByLabelText(/add exercise/i), 'squat')

    // then
    expect(screen.getAllByRole('button').map((b) => b.textContent).slice(0, 2)).toEqual(['Barbell Full Squat', 'Barbell Squat'])
  })

  it('should_clearTheQuery_when_aResultIsChosen', async () => {
    // given
    results.current = [row('018f0000-0000-7000-8000-00000000bench', 'Bench Press')]
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // when
    await userEvent.type(screen.getByLabelText(/add exercise/i), 'bench')
    await userEvent.click(screen.getByRole('button', { name: 'Bench Press' }))

    // then: adding a second exercise starts from an empty box, not from the last search
    expect(screen.getByLabelText(/add exercise/i)).toHaveValue('')
  })
})

describe('ExercisePicker log-by-name', () => {
  it('should_offerToAddByName_when_textHasBeenTyped', async () => {
    // given: the offline answer to an uncatalogued exercise — no catalogue row, no network. The
    // button is offered whenever non-blank text within the length bound is typed, alongside any
    // catalogue matches — not only when the search comes up empty.
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // when
    await userEvent.type(screen.getByLabelText('Add exercise'), 'Zercher Carry')

    // then
    expect(
      await screen.findByRole('button', { name: 'Add "Zercher Carry" by name' }),
    ).toBeInTheDocument()
  })

  it('should_offerToAddByName_when_theCatalogueAlsoHasMatches', async () => {
    // given: a catalogue hit is showing
    results.current = [row('018f0000-0000-7000-8000-00000000bench', 'Bench Press')]
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // when
    await userEvent.type(screen.getByLabelText('Add exercise'), 'bench')

    // then: the by-name button sits alongside the match — a user may want a free-text name even
    // when the catalogue has near-matches
    expect(screen.getByRole('button', { name: 'Bench Press' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Add "bench" by name' })).toBeInTheDocument()
  })

  it('should_emitACustomChoice_when_addByNameIsPressed', async () => {
    // given
    const onPick = vi.fn()
    render(<ExercisePicker label="Add exercise" onPick={onPick} />)
    await userEvent.type(screen.getByLabelText('Add exercise'), 'Zercher Carry')

    // when
    await userEvent.click(
      await screen.findByRole('button', { name: 'Add "Zercher Carry" by name' }),
    )

    // then
    expect(onPick).toHaveBeenCalledWith({ kind: 'custom', customName: 'Zercher Carry' })
  })

  it('should_trimTheCustomName_when_addByNameIsPressed', async () => {
    // given: surrounding whitespace is not part of the name the server stores
    const onPick = vi.fn()
    render(<ExercisePicker label="Add exercise" onPick={onPick} />)
    await userEvent.type(screen.getByLabelText('Add exercise'), '  Zercher Carry  ')

    // when
    await userEvent.click(
      await screen.findByRole('button', { name: 'Add "Zercher Carry" by name' }),
    )

    // then
    expect(onPick).toHaveBeenCalledWith({ kind: 'custom', customName: 'Zercher Carry' })
  })

  it('should_notOfferToAddByName_when_nothingHasBeenTyped', () => {
    // given / when
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // then
    expect(screen.queryByRole('button', { name: /by name/ })).not.toBeInTheDocument()
  })

  it('should_notOfferToAddByName_when_onlyWhitespaceHasBeenTyped', async () => {
    // given / when
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)
    await userEvent.type(screen.getByLabelText('Add exercise'), '   ')

    // then
    expect(screen.queryByRole('button', { name: /by name/ })).not.toBeInTheDocument()
  })

  it('should_refuseANameOver160Characters_when_addingByName', async () => {
    // given: the bound on both custom_name columns and on the server's @Size(max = 160).
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)

    // when
    await userEvent.type(screen.getByLabelText('Add exercise'), 'x'.repeat(161))

    // then
    expect(screen.queryByRole('button', { name: /by name/ })).not.toBeInTheDocument()
  })

  it('should_offerToAddByName_when_theNameIsExactly160Characters', async () => {
    // given / when: 160 is inside the bound, not over it
    render(<ExercisePicker label="Add exercise" onPick={vi.fn()} />)
    await userEvent.type(screen.getByLabelText('Add exercise'), 'x'.repeat(160))

    // then
    expect(screen.getByRole('button', { name: /by name/ })).toBeInTheDocument()
  })
})
