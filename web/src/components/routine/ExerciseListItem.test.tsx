import { render, screen } from '@testing-library/react'
import { useForm } from 'react-hook-form'
import { expect, it, vi } from 'vitest'
import type { RoutineDraft, RoutineExerciseDraft } from '../../features/routine/writes'
import ExerciseListItem from './ExerciseListItem'

function Row({ targets }: { targets: string[] }) {
  const { register } = useForm<RoutineDraft>()
  const exercise: RoutineExerciseDraft = { id: 'entry', exerciseId: 'bench', orderIndex: 0,
    kind: 'STRENGTH', supersetGroup: null, targetSets: targets.length, targetSetReps: targets }
  return <ul><ExerciseListItem field={{ ...exercise, fieldKey: 'field' }} index={0} count={1}
    name="Bench" register={register} kind="STRENGTH" exercise={exercise} open={true} onOpen={vi.fn()}
    rowRef={null} dragging={false} insertion={false} dragHandle={{ onPointerDown: vi.fn(), onPointerMove: vi.fn(),
      onPointerUp: vi.fn(), onPointerCancel: vi.fn(), onLostPointerCapture: vi.fn() }} onKindChange={vi.fn()}
    onMove={vi.fn()} onRemove={vi.fn()} kinds={[]} onBodyweightChange={vi.fn()} onSetsChange={vi.fn()} /></ul>
}

it('should_explainPyramidProgression_when_everyPerSetTargetIsNumeric', () => {
  render(<Row targets={['12', '10', '8']} />)
  expect(screen.getByRole('button', { name: 'Edit Bench' })).toHaveTextContent('each set up')
  expect(screen.getByText("Pyramid: once every set reaches its own reps, each set's weight goes up one step.")).toBeInTheDocument()
})

it('should_keepTheNoRuleExplanation_when_aPerSetTargetIsALabel', () => {
  render(<Row targets={['12', '10', 'AMRAP']} />)
  expect(screen.getByRole('button', { name: 'Edit Bench' })).toHaveTextContent('no rule')
  expect(screen.getByText('No rule: each set has its own reps, so weights follow your last session, set by set.')).toBeInTheDocument()
})
