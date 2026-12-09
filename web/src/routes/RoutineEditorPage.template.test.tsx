import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { db } from '../db/schema'
import RoutineEditorPage from './RoutineEditorPage'

async function seed(version = 3) {
  await db.exercises.bulkPut(['Bench', 'Row'].map((name, index) => ({ id: `x${index}`, version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name } })))
  await db.routines.put({ id: 'r1', version, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Push', exercises: ['Bench', 'Row'].map((_name, index) => ({ id: `e${index}`, exerciseId: `x${index}`, orderIndex: index, kind: 'STRENGTH', targetSets: 3, targetReps: '6-8', targetRestSeconds: 90, supersetGroup: null })) } })
}
function open(path = '/routines/r1') {
  return render(<MemoryRouter initialEntries={[path]}><Routes>
    <Route path="/routines/:id" element={<RoutineEditorPage />} />
    <Route path="/routines" element={<p>Today</p>} />
  </Routes></MemoryRouter>)
}
beforeEach(async () => {
  localStorage.clear()
  await db.routines.clear()
  await db.exercises.clear()
  await db.outbox.clear()
})

describe('Template', () => {
  it.each(['Hold', 'Cardio'])('clears the starting weight when changing to %s', async kind => {
    await seed()
    const user = userEvent.setup()
    open()
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))
    await user.type(screen.getByLabelText('Set 1 starting weight'), '20')
    await user.click(within(screen.getByRole('group', { name: 'Logged as' })).getByRole('button', { name: kind }))
    expect(screen.queryByLabelText('Set 1 starting weight')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Save' }))
    await screen.findByText('Today')
    const payload = (await db.outbox.get(['ROUTINE', 'r1']))?.payload as { exercises: { targetWeightKg?: number | null }[] }
    expect(payload.exercises[0]?.targetWeightKg == null).toBe(true)
  })

  it('folds to one editor and spells out the rule from the current targets', async () => {
    await seed()
    const user = userEvent.setup()
    open()
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))
    expect(screen.getAllByLabelText('Set 1 reps')).toHaveLength(1)
    expect(screen.getByText(/reach 8 reps/i)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /Edit Row/ }))
    expect(screen.getAllByLabelText('Set 1 reps')).toHaveLength(1)
    expect(screen.getByRole('button', { name: /Edit Bench/ })).toHaveAttribute('aria-expanded', 'false')
    await user.clear(screen.getByLabelText('Set 1 reps'))
    await user.type(screen.getByLabelText('Set 1 reps'), '5{Enter}')
    expect(screen.getByText(/each set has its own reps/i)).toBeInTheDocument()
  })
  it('keeps editing or discards through the back guard and clears the device draft', async () => {
    const user = userEvent.setup()
    open('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Unsaved')
    expect(localStorage.getItem('reprise.routineDraft.new')).toContain('Unsaved')
    await user.click(screen.getByRole('button', { name: 'Back to Today' }))
    await user.click(screen.getByRole('button', { name: 'Keep editing' }))
    expect(screen.getByLabelText('Name')).toHaveValue('Unsaved')
    await user.click(screen.getByRole('button', { name: 'Back to Today' }))
    await user.click(screen.getByRole('button', { name: 'Discard' }))
    expect(await screen.findByText('Today')).toBeInTheDocument()
    expect(localStorage.getItem('reprise.routineDraft.new')).toBeNull()
  })
  it('offers a departed draft and sends its old based-on version after a pull', async () => {
    await seed()
    const user = userEvent.setup()
    const first = open()
    await screen.findByDisplayValue('Push')
    await user.clear(screen.getByLabelText('Name'))
    await user.type(screen.getByLabelText('Name'), 'Offline edit')
    first.unmount()
    await seed(4)
    open()
    const dialog = await screen.findByRole('dialog', { name: 'Restore unsaved changes?' })
    expect(within(dialog).getByText(/routine changed since/i)).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: 'Restore' }))
    expect(screen.getByLabelText('Name')).toHaveValue('Offline edit')
    await user.click(screen.getByRole('button', { name: 'Save' }))
    await screen.findByText('Today')
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.baseVersion).toBe(3)
    expect(localStorage.getItem('reprise.routineDraft.r1')).toBeNull()
  })
  it('discards an offered new draft without saving it', async () => {
    const user = userEvent.setup()
    const first = open('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Unsaved')
    first.unmount()
    open('/routines/new')
    await user.click(await screen.findByRole('button', { name: 'Discard' }))
    expect(screen.getByLabelText('Name')).toHaveValue('')
    expect(localStorage.getItem('reprise.routineDraft.new')).toBeNull()
    expect(await db.outbox.count()).toBe(0)
  })
  it('keeps the device draft when the restore prompt is cancelled with Escape', async () => {
    const user = userEvent.setup()
    const first = open('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Unsaved')
    first.unmount()
    open('/routines/new')
    await screen.findByRole('dialog', { name: 'Restore unsaved changes?' })
    await user.keyboard('{Escape}')
    expect(localStorage.getItem('reprise.routineDraft.new')).toContain('Unsaved')
    expect(await screen.findByText('Today')).toBeInTheDocument()
  })
  it('survives blocked storage and malformed drafts', async () => {
    localStorage.setItem('reprise.routineDraft.new', '{broken')
    const user = userEvent.setup()
    const view = open('/routines/new')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    view.unmount()
    const get = vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('blocked') })
    const set = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('blocked') })
    const remove = vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => { throw new Error('blocked') })
    open('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Works')
    await user.click(screen.getByRole('button', { name: 'Save' }))
    expect(await screen.findByText('Today')).toBeInTheDocument()
    get.mockRestore(); set.mockRestore(); remove.mockRestore()
  })
  it('requires inline delete confirmation and clears the draft after deleting', async () => {
    await seed()
    const user = userEvent.setup()
    open()
    await screen.findByDisplayValue('Push')
    await user.type(screen.getByLabelText('Name'), ' edited')
    await user.click(screen.getByRole('button', { name: 'More' }))
    await user.click(screen.getByRole('button', { name: 'Delete…' }))
    expect(await db.routines.get('r1')).toBeDefined()
    await user.click(screen.getByRole('button', { name: 'Cancel delete' }))
    expect(localStorage.getItem('reprise.routineDraft.r1')).not.toBeNull()
    await user.click(screen.getByRole('button', { name: 'Delete…' }))
    await user.click(screen.getByRole('button', { name: 'Delete routine' }))
    await screen.findByText('Today')
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.operation).toBe('DELETE')
    expect(localStorage.getItem('reprise.routineDraft.r1')).toBeNull()
  })
  it('duplicates the stored routine offline and leaves a departed edit recoverable', async () => {
    await seed()
    const user = userEvent.setup()
    open()
    await screen.findByDisplayValue('Push')
    await user.type(screen.getByLabelText('Name'), ' unsaved')
    await user.click(screen.getByRole('button', { name: 'More' }))
    await user.click(screen.getByRole('button', { name: 'Duplicate' }))
    expect(await screen.findByDisplayValue('Push (copy)')).toBeInTheDocument()
    expect(localStorage.getItem('reprise.routineDraft.r1')).toContain('Push unsaved')
    expect(await db.routines.count()).toBe(2)
    const queued = (await db.outbox.toArray())[0]!
    expect(queued.baseVersion).toBeNull()
    expect((queued.payload as { exercises: { id: string }[] }).exercises[0]?.id).not.toBe('e0')
  })

  it('keeps an untouched routine clean when a row opens and hides More for a new routine', async () => {
    await seed()
    const user = userEvent.setup()
    const view = open()
    await user.click(await screen.findByRole('button', { name: /Edit Bench/ }))
    expect(localStorage.getItem('reprise.routineDraft.r1')).toBeNull()
    await user.click(screen.getByRole('button', { name: 'Back to Today' }))
    expect(await screen.findByText('Today')).toBeInTheDocument()
    view.unmount()
    open('/routines/new')
    expect(screen.queryByRole('button', { name: 'More' })).not.toBeInTheDocument()
    await user.type(screen.getByLabelText('Name'), 'New')
    await user.click(screen.getByRole('button', { name: 'Save' }))
    await screen.findByText('Today')
    expect((await db.outbox.toArray())[0]?.payload).not.toHaveProperty('archived')
  })

  it('uses pointer reorder and preserves typed values', async () => {
    await seed()
    const user = userEvent.setup()
    open()
    await user.click(await screen.findByRole('button', { name: /Edit Row/ }))
    await user.clear(screen.getByLabelText('Set 1 reps'))
    await user.type(screen.getByLabelText('Set 1 reps'), '10')
    await user.tab()
    class DragPointerEvent extends MouseEvent {
      pointerId: number
      constructor(type: string, init: PointerEventInit) { super(type, init); this.pointerId = init.pointerId ?? 0 }
    }
    vi.stubGlobal('PointerEvent', DragPointerEvent)
    const handle = screen.getByRole('button', { name: 'Drag Row' })
    screen.getAllByRole('button', { name: /Edit (Bench|Row)/ }).forEach((button, index) => vi.spyOn(button.closest('li')!, 'getBoundingClientRect').mockReturnValue({ top: index * 100, height: 100 } as DOMRect))
    fireEvent.pointerDown(handle, { button: 0, pointerId: 1 })
    fireEvent.pointerMove(handle, { pointerId: 1, clientY: 0 })
    fireEvent.pointerUp(handle, { pointerId: 1 })
    await user.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(async () => {
      const payload = (await db.outbox.get(['ROUTINE', 'r1']))?.payload as { exercises: { exerciseId: string; targetSetReps: string[]; orderIndex: number }[] }
      expect(payload.exercises[0]).toMatchObject({ exerciseId: 'x1', targetSetReps: ['10', '6-8', '6-8'], orderIndex: 0 })
    })
  })
})
