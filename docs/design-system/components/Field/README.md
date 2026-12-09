# Field

Wraps a control in its label, an optional hint and an optional error, and connects them with `id` and `aria-describedby`.

The label is a `display` eyebrow: 13px, uppercase, `text-muted`. A hint is `caption` in `text-muted`. An error is `caption` at 600 weight in `warn`, carries `role="alert"`, and says what to do ("Max is 10"), not just "Invalid".

**The consumer provides:** `label`, plus `children` as a render prop `({ id, describedBy }) => <control/>`. Spread both values onto the control. Optional: `hint` and `error`. Write acronyms in capitals (`RIR`, `RPE`) and units in lowercase (`kg`, `reps`).
