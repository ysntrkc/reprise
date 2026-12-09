# SetRow

One line of the set ledger, laid out on a four-column grid: index, weight, reps, check.

- `done` rows are small (`figure-sm`, `text-muted`) with a plain check mark.
- The `live` row is the scoreboard: `figure-lg` in `text` on a `signal-tint` fill with a 4px `signal` left edge. An empty reps cell shows a `signal` caret, and the check is a `signal` button.
- `pending` rows look like done rows, but with an outlined check button.

**The consumer provides:** `index`, `weightKg` and `reps` (either can be `null`, meaning absent), `state`, `onComplete` and `readOnly`. Only one row on a screen can be `live`. Weights and reps are tabular figures, so columns line up. Write units in lowercase (`kg`, `reps`), and put the `RIR`/`RPE` columns only where effort tracking is on.

*Redesigned from web/src/components/session/SetRow.tsx. The app's inputs, WeightEntry and plate drawer still wire into it; this is the read and log view of the row.*
