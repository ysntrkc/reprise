package com.reprise.core.place

import com.reprise.core.session.Session

/** A place as the rules read it. The wire name is `archived`, never `isArchived`. */
data class Place(
    val id: String,
    val name: String,
    val archived: Boolean,
)

/** When the session began; one never started has only its day, which sorts before any time on it. */
private fun startKey(session: Session) = session.startedAt ?: session.performedOn

/**
 * Where a new routine or an empty session most likely belongs: the newest session's place while it is
 * still active, otherwise the first active place. [places] in display order, [sessions] without
 * deleted rows. Port of `web/src/features/place/defaultPlace.ts`.
 */
fun defaultPlaceId(
    places: List<Place>,
    sessions: List<Session>,
): String? {
    val active = places.filter { !it.archived }
    val newest =
        sessions.fold(null as Session?) { best, s ->
            if (best == null ||
                startKey(s) > startKey(best)
            ) {
                s
            } else {
                best
            }
        }
    val lastUsed = newest?.placeId?.let { id -> active.firstOrNull { it.id == id } }
    return lastUsed?.id ?: active.firstOrNull()?.id
}
