import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { db } from '../db/schema'
import RackEditorPage from './RackEditorPage'
import { setWeightUnit } from '../theme/preferences'

const { describePlace } = vi.hoisted(() => ({ describePlace: vi.fn<typeof import('../features/place/writes').describePlace>() }))

vi.mock('../features/place/writes', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../features/place/writes')>()),
  describePlace,
}))

const NOW = '2026-09-09T10:00:00Z'

const barbell = {
  kind: 'BARBELL',
  mode: 'PLENTIFUL',
  baseKg: 20,
  implementCount: 1,
  stepKg: 2.5,
  minKg: null,
  maxKg: null,
  plates: [],
  additions: [],
  exclusions: [],
}

const loadableDumbbell = {
  kind: 'LOADABLE_DUMBBELL',
  mode: 'COUNT',
  baseKg: 2,
  implementCount: 2,
  stepKg: null,
  minKg: null,
  maxKg: null,
  plates: [{ sizeKg: 2, count: 4 }],
  additions: [],
  exclusions: [],
}

beforeEach(async () => {
  vi.clearAllMocks()
  describePlace.mockResolvedValue(undefined)
  await db.places.clear()
  await db.places.put({
    id: 'iron-vault',
    version: 3,
    updatedAt: NOW,
    deletedAt: null,
    clientUpdatedAt: NOW,
    data: { name: 'Iron Vault', archived: false, mode: 'DESCRIBED', equipment: [barbell] },
  })
})

afterEach(() => { vi.restoreAllMocks() })

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/settings/places" element={<p>places settings</p>} />
        <Route path="/settings/places/:placeId/equipment" element={<RackEditorPage />} />
      </Routes>
    </MemoryRouter>,
  )
}

describe('RackEditorPage', () => {
  it('should_showLoading_when_thePlaceHasNotArrivedYet', () => {
    // given: no places table populated at all is indistinguishable from "hasn't arrived yet" —
    // this exercises the pending branch, not the not-found branch (see the next test).
    renderAt('/settings/places/never-pulled/equipment')
    expect(screen.getByRole('status')).toHaveAccessibleName(/loading/i)
  })

  it('should_sayNotOnThisDevice_when_thePlaceIdIsUnknown', async () => {
    renderAt('/settings/places/absent/equipment')
    expect(await screen.findByText(/not on this device/i)).toBeInTheDocument()
  })

  it('should_renderARackEditorForEveryDescribedEntry_when_thePlaceHasEquipment', async () => {
    renderAt('/settings/places/iron-vault/equipment')
    expect(await screen.findByRole('heading', { name: 'Barbell', level: 2 })).toBeInTheDocument()
    expect(screen.getByRole('region', { name: /can reach/i })).toBeInTheDocument()
  })

  it('should_addANewEquipmentEntry_when_aKindIsChosenAndAdded', async () => {
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })

    await user.click(screen.getByRole('button', { name: '+ Add loadable dumbbells' }))
    await user.click(screen.getByRole('button', { name: 'Continue in kg' }))
    expect(screen.queryByRole('button', { name: '+ Add loadable dumbbells' })).not.toBeInTheDocument()

    expect(await screen.findByRole('heading', { name: 'Loadable dumbbells', level: 2 })).toBeInTheDocument()
  })

  // MINOR 3 — `kinds.ts`'s `RACK_KINDS` maps only `barbell`/`e-z curl bar` to `BARBELL` and
  // `dumbbell` to `LOADABLE_DUMBBELL`/`FIXED_DUMBBELL`; it deliberately names no kind for cable,
  // machine or bodyweight work. Offering KETTLEBELL/MACHINE/CABLE/OTHER here would describe a rack
  // `selectEntry` can never return for any exercise — no chips, no tray bounding, ever.
  it('should_offerOnlyKindsAnExerciseCanActuallyMatch_when_addingEquipment', async () => {
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })

    const options = screen.getAllByRole('button', { name: /^\+ Add / }).map((button) => button.textContent)
    expect(options).toEqual(['+ Add loadable dumbbells', '+ Add fixed dumbbells'])
    expect(screen.queryByRole('combobox')).not.toBeInTheDocument()
  })

  it('should_removeAnEntry_when_itsRemoveControlIsClicked', async () => {
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })

    await user.click(screen.getByRole('button', { name: /remove barbell/i }))

    expect(screen.queryByRole('heading', { name: 'Barbell', level: 2 })).not.toBeInTheDocument()
  })

  it('should_callDescribePlaceWithDescribedModeAndTheCurrentEntries_when_saveIsClicked', async () => {
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })

    await user.click(screen.getByRole('button', { name: 'Save equipment' }))

    expect(describePlace).toHaveBeenCalledWith(
      expect.anything(),
      'iron-vault',
      'DESCRIBED',
      [expect.objectContaining({ kind: 'BARBELL' })],
      expect.any(String),
      3,
      [],
    )
  })

  it('should_showAnErrorAndStayOnThePage_when_theSaveFails', async () => {
    describePlace.mockRejectedValueOnce(new Error('offline'))
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })

    await user.click(screen.getByRole('button', { name: 'Save equipment' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('offline')
    expect(screen.getByRole('heading', { name: 'Barbell', level: 2 })).toBeInTheDocument()
  })

  it('should_returnToPlaces_when_theSaveSucceeds', async () => {
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })

    await user.click(screen.getByRole('button', { name: 'Save equipment' }))

    expect(await screen.findByText('places settings')).toBeInTheDocument()
  })

  // MINOR 4 — removing every entry used to still save `DESCRIBED` with an empty array, so the
  // Places screen showed only "Equipment described · Edit" forever with no control to get back to
  // "Reprise just assumes a full rack" once the user had described nothing left.
  it('should_saveAsInferred_when_theLastEntryIsRemoved', async () => {
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })

    await user.click(screen.getByRole('button', { name: /remove barbell/i }))
    await user.click(screen.getByRole('button', { name: 'Save equipment' }))

    expect(describePlace).toHaveBeenCalledWith(
      expect.anything(),
      'iron-vault',
      'INFERRED',
      [],
      expect.any(String),
      3,
      [],
    )
  })

  it('should_keepAnInProgressDraftInAnotherEntry_when_anEarlierEntryIsRemoved', async () => {
    // Fix round 1, item 3: entries used to be keyed on array index. Removing BARBELL (index 0)
    // shifted LOADABLE_DUMBBELL from index 1 to index 0, so the RackEditor instance that used to be
    // keyed "1" unmounted and a fresh one keyed "0" took its place — discarding whatever the user
    // had half-typed into its "New plate size (kg)" field. `entry.kind` is unique by construction
    // (the add buttons filter out kinds already present), so keying on it instead means the SAME
    // RackEditor instance for LOADABLE_DUMBBELL survives BARBELL's removal.
    await db.places.put({
      id: 'iron-vault',
      version: 3,
      updatedAt: NOW,
      deletedAt: null,
      clientUpdatedAt: NOW,
      data: { name: 'Iron Vault', archived: false, mode: 'DESCRIBED', equipment: [barbell, loadableDumbbell] },
    })
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })
    await screen.findByRole('heading', { name: 'Loadable dumbbells', level: 2 })

    // when: a draft plate size is half-typed into the SECOND entry, then the FIRST is removed
    await user.type(screen.getByLabelText('New plate size (kg)'), '5')
    await user.click(screen.getByRole('button', { name: /remove barbell/i }))

    // then: the draft is still there — the LOADABLE_DUMBBELL editor was never remounted
    expect(screen.queryByRole('heading', { name: 'Barbell', level: 2 })).not.toBeInTheDocument()
    expect(screen.getByLabelText('New plate size (kg)')).toHaveValue('5')
  })
  it('should_cancelWithoutWriting_when_cancelIsClicked', async () => {
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    expect(await screen.findByRole('heading', { name: 'Iron Vault', level: 1 })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '+ Add loadable dumbbells' }))
    await user.click(screen.getByRole('button', { name: 'Continue in kg' }))
    await user.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(await screen.findByText('places settings')).toBeInTheDocument()
    expect(describePlace).not.toHaveBeenCalled()
  })

  it('should_normaliseKnownKindsAndPreserveUnknownCounts_when_saving', async () => {
    await db.places.update('iron-vault', { data: {
      name: 'Iron Vault', mode: 'DESCRIBED', equipment: [
        { ...barbell, implementCount: 2 }, { ...loadableDumbbell, implementCount: 1 },
        { ...barbell, kind: 'FIXED_DUMBBELL', implementCount: 1 },
        { ...barbell, kind: 'EZ_CURL_BAR', implementCount: 2 },
      ],
    } })
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })
    await user.click(screen.getByRole('button', { name: 'Save equipment' }))
    expect(describePlace.mock.calls[0]![3].map((entry: { implementCount: number }) => entry.implementCount))
      .toEqual([1, 2, 2, 2])
  })

  it('should_assignAPair_when_addingDumbbells', async () => {
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })
    await user.click(screen.getByRole('button', { name: '+ Add loadable dumbbells' }))
    await user.click(screen.getByRole('button', { name: 'Continue in kg' }))
    await user.click(screen.getByRole('button', { name: 'Save equipment' }))
    expect(describePlace.mock.calls[0]![3][1]).toEqual(expect.objectContaining({
      kind: 'LOADABLE_DUMBBELL', implementCount: 2,
    }))
  })

  it('should_disableSaveAndShowSaving_when_theWriteIsPending', async () => {
    describePlace.mockReturnValueOnce(new Promise(() => {}))
    const user = userEvent.setup()
    renderAt('/settings/places/iron-vault/equipment')
    await screen.findByRole('heading', { name: 'Barbell', level: 2 })
    await user.click(screen.getByRole('button', { name: 'Save equipment' }))
    expect(screen.getByRole('button', { name: 'Saving…' })).toBeDisabled()
  })


  describe('pound racks (sub-project 46b task 11)', () => {
    const lbBarbell = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
      plates: [{ size: 45, count: 4 }] }
    const lbFixed = { kind: 'FIXED_DUMBBELL', mode: 'RANGE', unit: 'lb', base: 0, implementCount: 2, step: 5, min: 5, max: 50 }
    const seed = (equipment: unknown[]) =>
      db.places.update('iron-vault', { data: { name: 'Iron Vault', archived: false, mode: 'DESCRIBED', equipment } })
    const openEditor = async () => {
      renderAt('/settings/places/iron-vault/equipment')
      await screen.findByRole('heading', { name: 'Iron Vault', level: 1 })
    }

    it('should_preselectKilograms_and_makePoundsOneTap_whenAddingEquipment', async () => {
      setWeightUnit('lb')
      const user = userEvent.setup()
      await openEditor()
      await user.click(screen.getByRole('button', { name: '+ Add fixed dumbbells' }))
      const group = screen.getByRole('group', { name: 'Unit for fixed dumbbells' })
      expect(within(group).getByRole('button', { name: 'kg' })).toHaveAttribute('aria-pressed', 'true')
      expect(within(group).getByRole('button', { name: 'lb' })).toHaveAttribute('aria-pressed', 'false')
      await user.click(within(group).getByRole('button', { name: 'lb' }))
      await user.click(screen.getByRole('button', { name: 'Continue in lb' }))
      const card = screen.getByRole('region', { name: 'Fixed dumbbells, pounds' })
      expect(within(card).getByText('LB')).toBeInTheDocument()
      expect(within(card).getByLabelText('Step (lb)')).toHaveValue(5)
      setWeightUnit('kg')
    })

    it('should_saveANewPoundBarbellNatively_withPresetPlatesAtZero_andNoRemovals', async () => {
      const user = userEvent.setup()
      await seed([])
      await openEditor()
      await user.click(screen.getByRole('button', { name: '+ Add barbell' }))
      await user.click(screen.getByRole('button', { name: 'lb' }))
      await user.click(screen.getByRole('button', { name: 'Continue in lb' }))
      await user.click(screen.getByRole('button', { name: 'Save equipment' }))
      const saved = describePlace.mock.calls[0]![3][0] as unknown as { unit: string; base: number; plates: { size: number; count: number }[] }
      expect(saved).toMatchObject({ unit: 'lb', base: 45 })
      expect(saved.plates).toEqual([45, 35, 25, 10, 5, 2.5].map((size) => ({ size, count: 0 })))
      expect(describePlace.mock.calls[0]![6]).toEqual([])
    })

    it('should_keepANewKilogramEntryInTheLegacyWireForm', async () => {
      const user = userEvent.setup()
      await openEditor()
      await user.click(screen.getByRole('button', { name: '+ Add fixed dumbbells' }))
      await user.click(screen.getByRole('button', { name: 'Continue in kg' }))
      await user.click(screen.getByRole('button', { name: 'Save equipment' }))
      expect(describePlace.mock.calls[0]![3][1]).not.toHaveProperty('unit')
    })

    it('should_lockTheUnitOfASavedEntry_showingOnlyATag', async () => {
      await seed([lbBarbell])
      await openEditor()
      const card = await screen.findByRole('region', { name: 'Barbell, pounds' })
      expect(within(card).getByText('LB')).toBeInTheDocument()
      expect(within(card).queryByRole('group', { name: /unit/i })).not.toBeInTheDocument()
      expect(screen.queryByRole('button', { name: '+ Add barbell' })).not.toBeInTheDocument()
    })

    it('should_passTheBaselineNativeRemoval_when_aSavedPoundEntryIsRemoved', async () => {
      const user = userEvent.setup()
      await seed([lbBarbell])
      await openEditor()
      await user.click(await screen.findByRole('button', { name: 'Remove Barbell (lb)' }))
      await user.click(screen.getByRole('button', { name: 'Save equipment' }))
      expect(describePlace).toHaveBeenCalledWith(expect.anything(), 'iron-vault', 'INFERRED', [], expect.any(String), 3,
        [{ kind: 'BARBELL', unit: 'lb' }])
    })

    it('should_passNoRemoval_when_anEntryAddedThisSessionIsRemoved', async () => {
      const user = userEvent.setup()
      await seed([lbBarbell])
      await openEditor()
      await user.click(await screen.findByRole('button', { name: '+ Add fixed dumbbells' }))
      await user.click(screen.getByRole('button', { name: 'lb' }))
      await user.click(screen.getByRole('button', { name: 'Continue in lb' }))
      await user.click(screen.getByRole('button', { name: 'Remove Fixed dumbbells (lb)' }))
      await user.click(screen.getByRole('button', { name: 'Save equipment' }))
      expect(describePlace.mock.calls[0]![6]).toEqual([])
    })

    it('should_cancelTheRemoval_when_theSameEntryIsAddedAgain', async () => {
      const user = userEvent.setup()
      await seed([lbBarbell])
      await openEditor()
      await user.click(await screen.findByRole('button', { name: 'Remove Barbell (lb)' }))
      await user.click(screen.getByRole('button', { name: '+ Add barbell' }))
      await user.click(screen.getByRole('button', { name: 'lb' }))
      await user.click(screen.getByRole('button', { name: 'Continue in lb' }))
      await user.click(screen.getByRole('button', { name: 'Save equipment' }))
      expect(describePlace.mock.calls[0]![6]).toEqual([])
      expect(describePlace.mock.calls[0]![3]).toHaveLength(1)
    })

    it('should_queueNothing_when_aRemovalIsCancelledByLeaving', async () => {
      const user = userEvent.setup()
      await seed([lbBarbell])
      await openEditor()
      await user.click(await screen.findByRole('button', { name: 'Remove Barbell (lb)' }))
      await user.click(screen.getByRole('button', { name: 'Cancel' }))
      expect(describePlace).not.toHaveBeenCalled()
    })

    it('should_refuseToSave_when_anEntryHasAnError_leavingEverythingUntouched', async () => {
      const user = userEvent.setup()
      await seed([lbFixed])
      await openEditor()
      const step = await screen.findByLabelText('Step (lb)')
      await user.clear(step)
      await user.type(step, '1.23')
      await user.click(screen.getByRole('button', { name: 'Save equipment' }))
      expect(describePlace).not.toHaveBeenCalled()
      expect(screen.getAllByText('Pound loads go in 0.1 lb steps.').length).toBeGreaterThan(0)
      expect(screen.getByText('Fix the marked fields before saving.')).toBeInTheDocument()
      expect(screen.queryByText('places settings')).not.toBeInTheDocument()
    })

    it('should_showTwoUnitLabelledCards_and_theNotice_when_aKindIsHeldInBothUnits', async () => {
      const user = userEvent.setup()
      await seed([barbell, lbBarbell])
      await openEditor()
      expect(await screen.findByRole('region', { name: 'Barbell, kilograms' })).toBeInTheDocument()
      expect(screen.getByRole('region', { name: 'Barbell, pounds' })).toBeInTheDocument()
      // the approved design's copy (pound-racks.html, screen 2)
      const notice = "Weight suggestions for barbell lifts are off until one is removed. Remove the one you don't use."
      expect(screen.getByText('Two barbells here')).toBeInTheDocument()
      expect(screen.getByText(notice)).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: '+ Add barbell' })).not.toBeInTheDocument()
      // removing one never moves fields to the other, and the notice goes with the pair
      await user.click(screen.getByRole('button', { name: 'Remove Barbell (kg)' }))
      expect(screen.queryByText(notice)).not.toBeInTheDocument()
      await user.click(screen.getByRole('button', { name: 'Save equipment' }))
      expect(describePlace.mock.calls[0]![3]).toEqual([expect.objectContaining({ unit: 'lb', base: 45 })])
      expect(describePlace.mock.calls[0]![6]).toEqual([])
    })

    it('should_notOfferAKind_when_aMalformedNoUnitEntryOfThatKindIsStored', async () => {
      await seed([lbBarbell, { kind: 'BARBELL', mode: 'COUNT', baseKg: -1, implementCount: 1 }, lbFixed])
      await openEditor()
      await screen.findByRole('region', { name: 'Barbell, pounds' })
      expect(screen.queryByRole('button', { name: '+ Add barbell' })).not.toBeInTheDocument()
    })

    it('should_blockEditing_ofAnIdentityStoredTwice_whileOthersStayEditable', async () => {
      const user = userEvent.setup()
      await seed([lbBarbell, { ...lbBarbell, base: 55 }, lbFixed])
      await openEditor()
      const blocked = await screen.findByRole('region', { name: 'Barbell, pounds' })
      expect(within(blocked).getByText(/listed more than once, so it cannot be edited here/i)).toBeInTheDocument()
      expect(within(blocked).queryByLabelText(/bar weight/i)).not.toBeInTheDocument()
      expect(within(blocked).queryByRole('button', { name: /remove/i })).not.toBeInTheDocument()
      expect(screen.getByLabelText('Step (lb)')).toBeEnabled()
      await user.click(screen.getByRole('button', { name: 'Save equipment' }))
      expect(describePlace.mock.calls[0]![3]).toEqual([expect.objectContaining({ kind: 'FIXED_DUMBBELL' })])
    })

    describe('end to end through the real writer', () => {
      beforeEach(async () => {
        const actual = await vi.importActual<typeof import('../features/place/writes')>('../features/place/writes')
        describePlace.mockImplementation(actual.describePlace)
      })
      const mode = async () => (await db.places.get('iron-vault'))!.data

      it('should_returnToInferred_when_theLastNativeEntryIsRemoved', async () => {
        const user = userEvent.setup()
        await seed([lbBarbell])
        await openEditor()
        await user.click(await screen.findByRole('button', { name: 'Remove Barbell (lb)' }))
        await user.click(screen.getByRole('button', { name: 'Save equipment' }))
        await screen.findByText('places settings')
        expect(await mode()).toMatchObject({ mode: 'INFERRED', equipment: [] })
      })

      it('should_keepTheRawEntryAndDescribedMode_when_onlyAnUnreadableOneRemains', async () => {
        const user = userEvent.setup()
        const malformed = { kind: 'BARBELL', mode: 'COUNT', baseKg: -1, implementCount: 1, future: 'x' }
        await seed([lbBarbell, malformed])
        await openEditor()
        await user.click(await screen.findByRole('button', { name: 'Remove Barbell (lb)' }))
        await user.click(screen.getByRole('button', { name: 'Save equipment' }))
        await screen.findByText('places settings')
        expect(await mode()).toMatchObject({ mode: 'DESCRIBED', equipment: [malformed] })
      })
    })
  })
})
