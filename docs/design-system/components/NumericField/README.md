# NumericField

A `Field` for weights and reps. Figures are set in `display` at 25px with tabular numerals, so a column of loads holds a single vertical track.

**An empty box is absent, never zero.** Clearing the box reports `null`. `0` is a real value: `RIR 0` means the set was taken to failure. `parseValue` is exported if you need the same rule elsewhere.

**The consumer provides:** `label`, `value` (`number | null`) and `onValueChange`. Optional: `unit` (for example `"kg"`, shown inside the box), `hint`, `error`, `min`, `max`, `step`, and `ariaLabel` for repeated fields that share a visible label. The input uses `inputMode="decimal"` because loads are 82.5 about as often as they are 80.
