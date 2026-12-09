package com.reprise.app.place

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.MirroredPlace
import com.reprise.core.equipment.KindSummary
import com.reprise.core.equipment.describeRack
import com.reprise.core.equipment.summariseByKind
import com.reprise.core.jsString
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.toDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Instant

/** The server's `@Size(max = 60)`: a longer name typed offline would dead-letter. */
const val MAX_PLACE_NAME = 60

/** The kinds a learned place reports (the PWA's `LEARNED_KINDS`). */
private val LEARNED_KINDS = listOf("barbell", "dumbbell")

/** One place on frame 23. */
data class PlaceCard(
    val id: String,
    val name: String,
    val version: Int,
    val described: Boolean,
    /** Described: one line per rack entry. Learned: one per kind, then "Learned from n sessions". */
    val lines: List<String>,
)

data class PlacesState(
    val active: List<PlaceCard>,
    val archived: List<PlaceCard>,
)

/** A learned kind's line: "Dumbbells 4–24 kg in 2 kg jumps" (frame 23), "No barbell seen" (the PWA). */
fun kindLine(
    summary: KindSummary,
    unit: WeightUnit,
): String {
    val kind = summary.kind.replaceFirstChar { it.uppercase() }
    val range = summary.rangeKg ?: return "No ${summary.kind} seen"
    // Only a single weight seen has no jump.
    val jump = summary.smallestJumpKg ?: return "${formatWeight(range.first, unit)} ${kind}s"
    val span = "${jsString(toDisplay(range.first, unit))}–${formatWeight(range.second, unit)}"
    return "${kind}s $span in ${formatWeight(jump, unit)} jumps"
}

/**
 * Places and equipment (frame 23). Port of the PWA's `PlacesPage`: Archive acts at once and Bring back
 * reverses it; renaming stays off this screen.
 */
class PlacesViewModel(
    reads: MirrorReads,
    unit: Flow<WeightUnit>,
    private val create: suspend (String, Instant) -> String,
    private val archive: suspend (String, Instant, Int) -> Unit,
    private val bringBack: suspend (String, Instant, Int) -> Unit,
    private val clock: () -> Instant,
) : ViewModel() {
    var error by mutableStateOf<String?>(null)
        private set

    private var all: List<MirroredPlace> = emptyList()

    val state: StateFlow<PlacesState?> =
        combine(reads.places(includeArchived = true), reads.startMirrors(unit), reads.exercises()) { places, m, e ->
            all = places
            val equipment = e.items.associate { it.id to it.equipment }
            val sessions = m.sessions.map { it.data }
            val card = { p: MirroredPlace ->
                val lines =
                    if (p.described) {
                        p.equipment.map { entry ->
                            describeRack(entry, m.unit).let { "${it.kind} · ${it.detail} · ${it.weights}" }
                        }
                    } else {
                        val learned = summariseByKind(sessions, p.id, { equipment[it] }, LEARNED_KINDS)
                        val count = learned.sessions
                        learned.kinds.map { kindLine(it, m.unit) } +
                            "Learned from $count session${if (count == 1) "" else "s"}"
                    }
                PlaceCard(p.id, p.name, p.version, p.described, lines)
            }
            PlacesState(places.filter { !it.archived }.map(card), places.filter { it.archived }.map(card))
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** A warning, never a block: two gyms may share a name, and a unique index would dead-letter. */
    fun isDuplicate(name: String): Boolean {
        val trimmed = name.trim()
        return trimmed.isNotEmpty() && all.any { it.name.equals(trimmed, ignoreCase = true) }
    }

    fun add(
        name: String,
        onAdded: () -> Unit,
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        run("Could not add the place. Try again.") {
            create(trimmed, clock())
            onAdded()
        }
    }

    fun archive(place: PlaceCard) =
        run("Could not archive ${place.name}. Try again.") { archive(place.id, clock(), place.version) }

    fun bringBack(place: PlaceCard) =
        run("Could not unarchive ${place.name}. Try again.") { bringBack(place.id, clock(), place.version) }

    private fun run(
        failure: String,
        write: suspend () -> Unit,
    ) {
        error = null
        viewModelScope.launch {
            try {
                write()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = failure
            }
        }
    }
}
