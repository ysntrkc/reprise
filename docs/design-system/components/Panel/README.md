# Panel

The surface block: a `surface` fill, a `line` hairline and square corners (`radius-0`). Never a shadow.

Use `live` for the one thing happening now, such as the current set or the exercise in progress. It switches to a `signal-tint` fill with a 4px `signal` left edge. Only one panel per screen can be live.

**The consumer provides:** `children` and an optional `as` (`div`, `section` or `li`). In lists, stack panels with no gap, or use rows separated by hairlines. Don't nest one panel inside another.
