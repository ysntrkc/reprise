# NavBar

The five bottom tabs: Train, History, Exercises, Stats and Settings. They sit at the bottom because that's the edge a thumb can reach while holding a phone one-handed in a gym.

Each tab is 56px tall with a 20px icon over an 11px label. Inactive tabs are `text-muted`. The active tab is `text` with a 2px `signal` rule on top. The bar is `surface` with a `line` hairline and pays `env(safe-area-inset-bottom)`.

**The consumer provides:** `active` (a tab id), and `onSelect(id)` or an `href` per item. `items` overrides the default tabs (`{ id, label, icon?, href? }`). Hide the bar on the live session screen and the consent page.
