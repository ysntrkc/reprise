Reprise is a strength-training log used mid-set, on a phone, under gym lights, with chalky hands. The visual system is **Signal**: a near-black scoreboard, one hot sodium-orange signal colour, and big condensed numerals that can be read from the bench. Everything here exists so the next number you need is the loudest thing on the screen.

## Principles

1. **One signal per screen.** `signal` marks the thing happening now (the live set, the primary action, rest-timer progress, focus) and nothing else. If two things are orange, one of them is wrong.
2. **Figures are the hero.** Weights, reps and time are set in `display` (Saira Condensed) at scoreboard sizes, always with `font-variant-numeric: tabular-nums`. Prose stays small and quiet.
3. **Colour that means mass belongs to plates.** The plate scale (`plate-25` … `plate-1.25`) is the competition standard and is never used for a button, banner, chart series or state.
4. **Square and flat.** Corners are `radius-0` for surfaces and `radius-control` (2px) for things you press. Separation comes from a `line` hairline or a value step (`bg` → `surface` → `raised`). There are no shadows anywhere.
5. **Thumbs first.** Every interactive element is at least `touch-min` (44px) in both directions. The primary footer action is `touch-primary` (56px).

## Voice and content

- Use short, direct sentence case with the verb first: "Log set 3", "Start Push A", "Use 82.5 kg". Don't use exclamation marks or emoji.
- Write units in lowercase and leave a space before them: `82.5 kg`, `8 reps`, `3 × 8`. Acronyms stay in capitals (`RIR`, `RPE`), and explain `RIR` the first time it appears ("reps in reserve — 0 means failure").
- Use `×` (multiplication sign) for sets × reps, `·` to join facts ("Iron Vault · 18:42 elapsed"), and `–` for ranges ("16–24 kg").
- Never block an input over missing data: "Type anything. A weight is never blocked for not being on file."
- Write empty and error states as next steps: "No routines yet" plus a "New routine" button, or "Max is 10" rather than "Invalid value".

## Colour

Use these colour roles. Every theme defines all of them, and only the values change.

- **Grounds:** `bg` for the page, `surface` for rows, strips, the tab bar and the pinned timer, and `raised` for the one lifted element (an open sheet or a pressed control).
- **Lines:** `line` is the hairline between rows and around panels. `line-strong` is the border of anything you can press or type into (≥3:1).
- **Text:** `text` for primary text and completed sets (≥7:1). `text-muted` for secondary text, labels and logged figures (≥4.5:1). `text-subtle` only for non-text marks and text 24px or larger (≥3:1).
- **Signal:** `signal` for fills and the focus ring, with `signal-ink` for text on it. `signal-text` is for orange text or strokes on `bg` or `surface`. `signal-tint` is the background of the live row or a selected chip, always with a `signal` edge and `text` on top.
- **Warn:** `warn` is for offline, conflict and validation text only. Always pair it with a word.

Themes: **Night** is the default. **Day** is for bright gyms and outdoors. **Contrast** is pure black with brighter ink and heavier lines. **Late** is dimmed for dark-adapted eyes (early mornings, late nights), with lower brightness and a softer orange; plates stay exact. **Okabe** uses Night's chrome with colourblind-safe plates, and binds `signal` to `text` so the orange 25 kg plate stays unambiguous. Switch themes with `data-theme` on `<html>` and update `<meta name="theme-color">` to the theme's `bg`. Apply the stored theme before first paint so the screen never flashes.

### Plates

| Plate | Token | Label |
|---|---|---|
| 25 kg red | `plate-25` | `plate-label-light` |
| 20 kg blue | `plate-20` | `plate-label-light` |
| 15 kg yellow | `plate-15` | `plate-label-dark` |
| 10 kg green | `plate-10` | `plate-label-light` (`plate-label-dark` in Okabe) |
| 5 kg white | `plate-5` | `plate-label-dark` |
| 2.5 kg red | `plate-2.5` | `plate-label-light` |
| 1.25 kg chrome | `plate-1.25` | `plate-label-dark` |

Plate colour is for barbells only. Dumbbells and weight stacks have no colour standard, so show them as `plate-1.25` chrome or as plain figures.

## Type

There's one superfamily in two widths, self-hosted (`fonts/`), never loaded from a CDN, because the gym is offline.

- `sans` (Saira) is the interface: `caption` 13/18, `body` 16/24, `label` 16/20 at 600 for buttons and row titles, `title` 20/24 at 600 for screen titles, and `heading` 25/28 at 600 for the exercise name.
- `display` (Saira Condensed) is the scoreboard: `eyebrow` 13/16 at 600, uppercase with 0.08em tracking, in `text-muted`; `figure-sm` 20 for logged sets; `figure-md` 31 for stats; `figure-lg` 49 for the live set; `readout` 76 for weight entry; and `clock` 120 for the rest countdown.
- Every run of digits is `tabular-nums`, and columns of figures are grid tracks so they align by construction.

## Layout and spacing

- Spacing is on a 4px base (`space-1` … `space-8`). The screen gutter is `space-5`, panel padding is `space-3`, and sections are `space-4` apart. Space groups with `gap`, never with margin chains.
- Rows are separated by a `border-hairline` of `line`, not by gaps.
- The live set row is a `Panel` with `live` set: `signal-tint` fill and a `border-signal` (4px) left edge in `signal`, with figures in `figure-lg` / `text`. Completed rows drop to `figure-sm` / `text-muted`.
- Progress tracks (rest timer, session) are `border-rule` (2px) of `line`, filled with `signal`.
- Every edge pinned to the bottom (tab bar, footer actions, rest bar) pays `env(safe-area-inset-bottom)`. The tab bar is hidden during a live session, when the rest timer owns that edge.
- Optional or empty affordances ("Add exercise", "Other") are a 1px dashed `text-subtle` border with `text-muted` text.

## Motion

Motion only ever answers something the user did: a press, a swipe between exercises, the timer filling. Loading never animates (`Skeleton` uses static bars). Respect `prefers-reduced-motion` everywhere.

## Logo and iconography

- The mark is a barbell seen side-on, with near-black plates on a `signal` square (`assets/Logos/reprise-mark.svg`). Next to it, set "Reprise" in `display` 700. There's no drawn wordmark. The PWA icons are `app-icon-192.png`, `app-icon-512.png` and `app-icon-maskable-512.png`. The PWA serves copies of them from `web/public/icons/`, and the Android launcher icon draws the same mark as an adaptive icon. Their background is `signal`; the manifest's `theme_color` and `background_color` stay Night's `bg`, `#0b0b0c`.
- Icons (`assets/Icons/`) are line icons on a 24px grid with a 2px square-capped stroke. In code, inline them with `stroke="currentColor"` (the bundle's `Icon` does this). Tabs use them at 20px, `text-muted` when inactive and `text` when active.
- Tab icons: `train`, `history`, `exercises`, `stats`, `settings`. Session icons: `check`, `plates`, `timer`. Status: `offline`, always shown with its word.
- Don't use emoji, and never colour an icon with a plate colour.
- The landing page at `reprise.fyi` ([ysntrkc/reprise-landing](https://github.com/ysntrkc/reprise-landing)) carries copies of `fonts/`, the mark, `app-icon-192.png` and the screenshots in `docs/screenshots/`, and its own copy of the Night and Day colour values. When any of these change here, update that repository too.

## Components

The components here are the **preview kit**: a small React 18 bundle (`components/bundle.js`,
`bundle.css`, `index.d.ts`) whose `preview.html` files expect the host page to supply React,
ReactDOM and the bundle. Everything in it lives in `window.Reprise`. The PWA does not import the kit:
it implements the same pieces in React 19 under `web/src/components/`, and the Android app draws
them in Compose. Read each component's README before using or porting it.

- **Primitives:** `Button`, `Panel`, `Field`, `NumericField`, `EmptyState`, `Skeleton`, `PlateChip`, `Icon`.
- **Session:** `ExerciseCard` (built from `SetRow`), `RestTimerBar`, `WeightEntry`, `PlateCalculator`.
- **Stats:** `RecordList`. **Status:** `OfflineIndicator`. **Navigation:** `NavBar`.

A live session screen stacks `OfflineIndicator`, the current `ExerciseCard` (live), the other exercises' `ExerciseCard`s, and then `RestTimerBar` pinned at the bottom, with no `NavBar`. Other screens end with `NavBar`. Don't add a third-party component kit: build new pieces from these tokens and primitives.
