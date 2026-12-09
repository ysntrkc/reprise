# ExerciseCard

One exercise in a session: an eyebrow, the name (`heading`), the target (`4 × 8`), the set ledger, a note, and an "Add set" affordance.

When `live` is set, the first set that isn't done becomes the live SetRow. Only the current exercise is live; the others render with every row done or pending.

**The consumer provides:** `name`, `sets` (`{ weightKg, reps, done }[]`), plus optional `eyebrow` ("Push A · exercise 1 of 4"), `target`, `note` (last time's result), `live`, `onComplete(index)` and `onAddSet`.

*Redesigned from web/src/components/session/ExerciseCard.tsx. The "Inferred, not entered" card and "Describe this rack" link belong beneath it and use Panel and a dashed button.*
