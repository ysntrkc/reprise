# OfflineIndicator

A thin strip under the header saying whether work is safe: "Offline · 3 changes saved on this device".

The count is the honest signal, because "offline" alone doesn't tell the user their sets are kept. Offline shows the word "Offline" and the icon in `warn`. Syncing is plain `text`. The strip is hidden when you're online and nothing is pending, and also while the count is still unknown.

**The consumer provides:** `online` and `pending` (`undefined` until the count is read). The same strip style serves ConflictBanner and DeadLetterNotice: a `raised` strip, the key word in `warn`, and an action button on the right.
