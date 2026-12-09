# PlateCalculator

Shows how to load a barbell: the total, the per-side sum, the bar drawn side-on with one side's plates, and a tray of plates to add.

Plates sit heaviest-first from the collar outward. Their height and thickness follow mass, and they're coloured by the plate scale with vertical labels. If no combination reaches the target, the shortfall shows in `warn` ("2.5 kg short — no plate makes it up").

**The consumer provides:** `targetKg`, `barKg` (default 20) and `perSide` (the masses on one side, heaviest first). Optional: `tray` (the masses available here) and `remainderKg`. Use it only for barbells, because plate colour means a barbell plate.
