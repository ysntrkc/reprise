# Button

The one tappable action shape. Use **one `primary` per screen**, for the thing the screen is for ("Log set 3", "Start Push A").

- `primary` — `signal` fill, `signal-ink` label. In a footer, use `size="lg"` (56px, `touch-primary`) and let it take the remaining width (`flex: 1`).
- `secondary` — transparent with a `line-strong` border. Use it for the action beside a primary ("Skip", "Finish", "−30 s").
- `ghost` — `text-muted` label only. Use it for dismissals ("Cancel").
- Disabled buttons sit on a `raised` fill with a `text-subtle` label. Their wording should say why ("Saving…").

**The consumer provides:** `children` (a verb first, sentence case), `onClick`, and optionally `variant`, `size` and `type`. `type` defaults to `"button"`, so a button never submits a form by accident; pass `type="submit"` when it should.

Every button is at least 44 × 44 (`touch-min`). The focus ring is 2px of `signal`, offset 2px. Don't put two signal-filled buttons on the same screen.
