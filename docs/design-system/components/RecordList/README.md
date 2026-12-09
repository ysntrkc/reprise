# RecordList

An exercise's personal records. Each row links to the session that set it.

Each row shows the label in `label` and the date and producing set in `caption`. The value is `figure-md` with a small unit. Rows are separated by hairlines, not cards. Use `dimmed` while stats are recomputing or there are unsynced sessions.

**The consumer provides:** `records` (`{ label, meta, value, unit, href }[]`), and optionally `title` (default "Records") and `dimmed`. It renders nothing when there are no records.
