# Icons

The icons are on a 24px grid with a 2px square-capped stroke, using straight lines and right angles that echo the scoreboard. They're exported in mid-grey `#7b7c81` (Night `text-subtle`) so they show on any tile.

In code, inline the SVG and set `stroke="currentColor"`. Tab icons take `text-muted` when inactive and `text` when active. Show icons at 20px in the tab bar.

- Tabs: `train`, `history`, `exercises`, `stats`, `settings`.
- In the session: `check` for a completed set, `plates` for the plate loader, `timer` for rest.
- Status: `offline`, always shown with the word next to it.

Don't use emoji, and don't fill icons with colour. A plate colour is never an icon colour.
