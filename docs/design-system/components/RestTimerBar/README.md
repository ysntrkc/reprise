# RestTimerBar

The rest countdown, pinned to the bottom edge. While it shows, the tab bar is hidden, and the bar pays the safe-area inset.

A 2px `signal` progress fill runs across the top. The clock is `figure-lg` and always padded (`1:05`, never `1:5`), followed by "of 3:00" and the next set. Actions: −30 s and +30 s (secondary) and the primary, which starts the next set early.

**The consumer provides:** `remaining` and `total` in seconds, plus optional `next`, `onAdjust(deltaSeconds)`, `onStop` and `stopLabel` (default "Skip"). Return nothing when `running` is false. For a full-screen rest view, set the countdown in `clock` (120px).
