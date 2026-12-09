import type { RackEntry } from '../equipment/model'

/**
 * A place as this client sees it. Wire name is `archived`, not `isArchived` — `PlaceResponse`
 * declares `boolean archived` (`api/src/main/java/com/reprise/place/dto/response/PlaceResponse.java`).
 * This is the exact field whose wire name caused Task 6's silent archive-through-sync no-op, so it
 * was checked against the accessor rather than assumed from the column name `is_archived`.
 */
export type Place = {
  id: string
  name: string
  archived: boolean
  version: number
  /** `INFERRED` until someone describes the equipment. Absent on a row written before V17. */
  mode: 'INFERRED' | 'DESCRIBED'
  /** Parsed by `features/equipment/model.ts`. Absent — not null — when never described. */
  equipment: RackEntry[]
}
