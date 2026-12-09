import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { db } from '../../db/schema'
import PlacePicker from './PlacePicker'

const NOW = '2026-09-08T10:00:00Z'

async function seedPlace(overrides: { id: string; name: string; archived: boolean }): Promise<void> {
  await db.places.put({
    id: overrides.id,
    version: 0,
    updatedAt: NOW,
    deletedAt: null,
    clientUpdatedAt: NOW,
    data: { name: overrides.name, archived: overrides.archived },
  })
}

beforeEach(async () => {
  await db.places.clear()
})

describe('PlacePicker', () => {
  // RULING 3, behaviour 1: resolving a name is not the same as offering a choice. A session
  // logged at an archived place must still render its name.
  it('should_resolveTheNameOfAnArchivedPlace_when_theValueReferencesOne', async () => {
    // given
    await seedPlace({ id: 'p1', name: 'Iron Vault', archived: false })
    await seedPlace({ id: 'p2', name: 'Old Gym', archived: true })

    // when
    render(
      <PlacePicker
        label="Place"
        value="p2"
        onChange={vi.fn()}
        allowEmpty
        emptyOptionLabel="No place"
      />,
    )

    // then: the archived place's name is resolved, not a blank and not the raw id
    expect(await screen.findByText('Old Gym (archived)')).toBeInTheDocument()
  })

  // RULING 3, behaviour 2: a selected archived place must not be silently dropped. If the picker
  // built its option list from active places alone, a `<select>` given a `value` matching none of
  // its `<option>`s would render with nothing selected — indistinguishable, to a caller that reads
  // the DOM value back, from the user having cleared the field themselves.
  it('should_keepTheArchivedPlaceSelectable_when_openingWithAnArchivedValue', async () => {
    // given
    await seedPlace({ id: 'p1', name: 'Old Gym', archived: true })
    const onChange = vi.fn()

    // when
    render(
      <PlacePicker
        label="Place"
        value="p1"
        onChange={onChange}
        allowEmpty
        emptyOptionLabel="No place"
      />,
    )

    // then: the select still reports the archived id as its value once the row has loaded...
    await waitFor(() => expect(screen.getByLabelText('Place')).toHaveValue('p1'))
    // ...and nothing about rendering it ever called onChange on the caller's behalf
    expect(onChange).not.toHaveBeenCalled()
  })

  it('should_offerOnlyActivePlaces_when_noValueIsSelected', async () => {
    // given
    await seedPlace({ id: 'p1', name: 'Iron Vault', archived: false })
    await seedPlace({ id: 'p2', name: 'Old Gym', archived: true })

    // when
    render(
      <PlacePicker label="Place" value={null} onChange={vi.fn()} allowEmpty emptyOptionLabel="No place" />,
    )

    // then
    expect(await screen.findByRole('option', { name: 'Iron Vault' })).toBeInTheDocument()
    expect(screen.queryByRole('option', { name: /old gym/i })).not.toBeInTheDocument()
  })

  it('should_offerTheEmptyOption_when_allowEmptyIsTrue', () => {
    // when
    render(
      <PlacePicker label="Place" value={null} onChange={vi.fn()} allowEmpty emptyOptionLabel="Any place" />,
    )

    // then
    expect(screen.getByRole('option', { name: 'Any place' })).toBeInTheDocument()
  })

  it('should_omitTheEmptyOption_when_allowEmptyIsFalse', () => {
    // when
    render(<PlacePicker label="Place" value={null} onChange={vi.fn()} allowEmpty={false} />)

    // then
    expect(screen.queryByRole('option', { name: /any place|no place/i })).not.toBeInTheDocument()
  })

  it('should_callOnChangeWithTheId_when_aPlaceIsSelected', async () => {
    // given
    await seedPlace({ id: 'p1', name: 'Iron Vault', archived: false })
    const onChange = vi.fn()
    render(
      <PlacePicker label="Place" value={null} onChange={onChange} allowEmpty emptyOptionLabel="No place" />,
    )
    await screen.findByRole('option', { name: 'Iron Vault' })

    // when
    await userEvent.selectOptions(screen.getByLabelText('Place'), 'p1')

    // then
    expect(onChange).toHaveBeenCalledWith('p1')
  })

  it('should_callOnChangeWithNull_when_theEmptyOptionIsChosen', async () => {
    // given
    await seedPlace({ id: 'p1', name: 'Iron Vault', archived: false })
    const onChange = vi.fn()
    render(
      <PlacePicker label="Place" value="p1" onChange={onChange} allowEmpty emptyOptionLabel="No place" />,
    )
    await screen.findByRole('option', { name: 'Iron Vault' })

    // when
    await userEvent.selectOptions(screen.getByLabelText('Place'), 'No place')

    // then
    expect(onChange).toHaveBeenCalledWith(null)
  })
})
