# PlateChip

One weight plate, coloured by its mass on the competition scale (`plate-25` … `plate-1.25`). The label is `plate-label-light` or `plate-label-dark`, whichever reads better.

Use it in the plate loader tray, plate summaries and the "per side" breakdown. Plate colours mean mass and nothing else. Never give a plate colour to anything that isn't a barbell plate: dumbbells and weight stacks have no colour standard, so they show as `plate-1.25` chrome or as plain figures.

**The consumer provides:** `mass` (`25`, `20`, `15`, `10`, `5`, `2.5` or `1.25`), an optional `count` (shown as ×N) and `selected` (a `signal` ring). The Okabe theme remaps 25, 20, 15 and 10 to colourblind-safe values on its own; don't override it.

*Intentional addition: the repository draws plates inline in PlateCalculator. It's lifted out here because plates are the system's only colour language besides `signal`.*
