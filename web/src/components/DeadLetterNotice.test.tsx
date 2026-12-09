import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { db, type DeadLetter } from '../db/schema'
import DeadLetterNotice from './DeadLetterNotice'

function letter(overrides: Partial<DeadLetter> = {}): DeadLetter {
  return {
    entityType: 'ROUTINE',
    entityId: 'r1',
    reason: 'MALFORMED',
    detail:
      'The server permanently refused this change. It was not saved to the server and exists only on this device. Your copy: {"name":"leg day"}',
    raisedAt: '2026-08-26T10:00:00Z',
    ...overrides,
  }
}

beforeEach(async () => {
  await db.open()
  await db.deadLetters.clear()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('DeadLetterNotice', () => {
  it('should_renderNothing_when_theReadHasNotResolvedYet', async () => {
    // given: a refusal is already recorded, so a resolved read would render something
    await db.deadLetters.add(letter())

    // when: the very first render, before the live query settles
    const { container } = render(<DeadLetterNotice />)

    // then: an empty state here would tell the user nothing was lost at the one moment that is
    // not yet known. "Not resolved" and "resolved to nothing" are different states.
    expect(container).toBeEmptyDOMElement()
  })

  it('should_renderNothing_when_nothingWasRefused', async () => {
    // given / when
    const { container } = render(<DeadLetterNotice />)

    // then: give the live query a chance to resolve, and it should still render nothing
    await waitFor(() => expect(container).toBeEmptyDOMElement())
  })

  it('should_sayTheChangeIsOnlyOnThisDevice_when_aChangeWasPermanentlyRefused', async () => {
    // given: the outbox row is gone, so the offline indicator now reports everything synced
    await db.deadLetters.add(letter())

    // when
    render(<DeadLetterNotice />)

    // then: the app must not affirmatively report success over work that exists on one device
    expect(await screen.findByText(/could not be saved/i)).toBeInTheDocument()
    // The notice says it, and so does the detail the refusal was recorded with
    expect(screen.getAllByText(/only on this device/i).length).toBeGreaterThan(0)
  })

  it('should_countTheEntries_when_moreThanOneWasRefused', async () => {
    // given
    await db.deadLetters.bulkAdd([letter(), letter({ entityId: 'r2' })])

    // when
    render(<DeadLetterNotice />)

    // then
    expect(await screen.findByText(/2 changes could not be saved/i)).toBeInTheDocument()
  })

  it('should_nameTheEntity_when_theRefusalWasOnASession', async () => {
    // given
    await db.deadLetters.add(letter({ entityType: 'WORKOUT_SESSION', entityId: 's1' }))

    // when
    render(<DeadLetterNotice />)

    // then
    expect(await screen.findByText(/workout session/i)).toBeInTheDocument()
  })

  it('should_nameTheEntity_when_theRefusalWasOnAPlace', async () => {
    // given: PLACE's noun entry was forced into the map by the compiler a task before anything
    // could reach it — place writes reach the outbox in Task 10, and both dead-letter writers
    // take entityType from an outbox mutation's conflict
    await db.deadLetters.add(letter({ entityType: 'PLACE', entityId: 'p1' }))

    // when
    render(<DeadLetterNotice />)

    // then: the noun for this row, not the map's first entry
    expect(await screen.findByText(/^Place\b/)).toBeInTheDocument()
  })

  it('should_sayTheTypeWasNotRecognised_when_theEntityTypeIsUnknown', async () => {
    // given: a pulled change whose shape matched nothing has an honest type rather than a wrong
    // one, and it must not fall through a lookup and render as blank
    await db.deadLetters.add(
      letter({
        entityType: 'UNKNOWN',
        detail: 'A pulled change matched no known entity shape and was not mirrored.',
      }),
    )

    // when
    render(<DeadLetterNotice />)

    // then
    expect(await screen.findByText(/did not recognise/i)).toBeInTheDocument()
  })

  it('should_notClaimTheChangeIsOnlyOnThisDevice_when_theEntryIsAPulledChange', async () => {
    // given: an UNKNOWN entry is a change the server sent that this device could not read. The
    // production incident showed the user "they are only on this device… Reprise cannot re-create
    // them for you" over three seeded places sitting safely in Postgres — every clause inverted.
    await db.deadLetters.add(
      letter({ entityType: 'UNKNOWN', entityId: 'p1', detail: 'A pulled change was not mirrored.' }),
    )

    // when
    render(<DeadLetterNotice />)

    // then: it is described as an inbound failure, and the loss warning is absent
    expect(await screen.findByText(/could not be read on this device/i)).toBeInTheDocument()
    expect(screen.queryByText(/could not be saved to the server/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/only on this device/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/cannot re-create them for you/i)).not.toBeInTheDocument()
  })

  it('should_sayTheServerStillHasIt_when_theEntryIsAPulledChange', async () => {
    // given
    await db.deadLetters.add(letter({ entityType: 'UNKNOWN', entityId: 'p1' }))

    // when
    render(<DeadLetterNotice />)

    // then: the user needs to know discarding costs nothing, or they will hoard a useless row
    expect(await screen.findByText(/still on the server/i)).toBeInTheDocument()
  })

  it('should_keepTheTwoDirectionsApart_when_bothKindsArePresent', async () => {
    // given: one refused push and one unreadable pull. One heading cannot be true of both.
    await db.deadLetters.add(letter({ entityType: 'ROUTINE', entityId: 'r1' }))
    await db.deadLetters.add(letter({ entityType: 'UNKNOWN', entityId: 'p1' }))

    // when
    render(<DeadLetterNotice />)

    // then: each direction states its own count and its own consequence
    expect(await screen.findByText(/1 change could not be saved to the server/i)).toBeInTheDocument()
    expect(await screen.findByText(/1 change could not be read on this device/i)).toBeInTheDocument()
  })

  it('should_sayTheChangeCannotBeRecreated_when_entriesAreShown', async () => {
    // given: `DeadLetter` records what happened and the copy as text, not a payload the app can
    // rebuild a row from — so the honest thing is to say that before the user discards it
    await db.deadLetters.add(letter())

    // when
    render(<DeadLetterNotice />)

    // then
    expect(await screen.findByText(/cannot re-create/i)).toBeInTheDocument()
  })

  it('should_sayWhatDismissingDoes_when_offeringToDiscardAnEntry', async () => {
    // given: this entry is the only remaining record of a change the server refused for good. The
    // outbox row is long gone, so a button labelled "Dismiss" alone discards the user's work with
    // no warning and nothing to recover from.
    await db.deadLetters.add(letter())

    // when
    render(<DeadLetterNotice />)

    // then
    const discard = await screen.findByRole('button', { name: /discard/i })
    expect(discard).toHaveAccessibleName(/permanently|for good/i)
  })

  it('should_removeTheEntry_when_theUserDismissesIt', async () => {
    // given: a permanent banner nobody can clear is one the user learns to ignore
    await db.deadLetters.add(letter())
    render(<DeadLetterNotice />)
    const dismiss = await screen.findByRole('button', { name: /discard/i })

    // when
    await userEvent.click(dismiss)

    // then
    await waitFor(async () => expect(await db.deadLetters.count()).toBe(0))
  })

  it('should_keepTheEntryAndSaySo_when_theDismissalFails', async () => {
    // given
    await db.deadLetters.add(letter())
    vi.spyOn(db.deadLetters, 'delete').mockRejectedValueOnce(new Error('indexeddb unavailable'))
    render(<DeadLetterNotice />)
    const dismiss = await screen.findByRole('button', { name: /discard/i })

    // when
    await userEvent.click(dismiss)

    // then: silence here would look exactly like a successful dismissal, and the entry is the
    // only remaining record that the change was never saved
    expect(await screen.findByText(/could not dismiss/i)).toBeInTheDocument()
    expect(await db.deadLetters.count()).toBe(1)
  })
})
