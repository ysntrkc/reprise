# WeightEntry

The weight readout and the weights already used at this place. Any typed number is accepted: "Type anything. A weight is never blocked for not being on file."

The readout is `readout` (76px) over a 2px `signal` rule. Chip states: `USED` is a solid `raised` chip, `CURRENT` uses `signal-tint` with a `signal` edge, `NEXT` (the suggested jump) is dashed, and `REACHABLE` is outlined. Tapping a chip sets the value.

**The consumer provides:** `value` (`number | null`), `onChange`, and optionally `label`, `unit` (default "kg"), `chips` (`{ kg, state }[]`, shown only once there's enough history), `caption` and `readOnly`. Empty means absent, never zero.
