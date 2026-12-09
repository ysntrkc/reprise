package com.reprise.app.place

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.core.equipment.NativeRackEntry
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.identityOf
import com.reprise.core.equipment.implementCountFor
import com.reprise.core.equipment.newEntryFor
import com.reprise.core.equipment.validateEntry
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Instant

/** The kinds a rack can describe that some exercise resolves to (`RACK_KINDS`); growing it means growing that first. */
val KNOWN_KINDS = listOf("BARBELL", "LOADABLE_DUMBBELL", "FIXED_DUMBBELL")

/** A kind stored twice in one unit: shown, never editable. */
data class Duplicate(
    val kind: String,
    val unit: WeightUnit,
)

/** A new entry choosing its unit before it exists. */
data class NewEntry(
    val kind: String,
    val unit: WeightUnit,
)

/**
 * One place's rack (frame 24). Port of the PWA's `RackEditorPage`: loaded from the mirror once, so a
 * pull never overwrites an edit in progress; removing a native entry the place held queues an explicit
 * removal, which adding it back cancels.
 */
class RackViewModel(
    private val id: String,
    reads: MirrorReads,
    private val describe: suspend (String, List<RackEntry>, Instant, Int, List<NativeRemoval>) -> Unit,
    private val clock: () -> Instant,
) : ViewModel() {
    var loaded by mutableStateOf(false)
        private set

    /** False once loaded when the place is not on this device. */
    var found by mutableStateOf(false)
        private set
    var name by mutableStateOf("")
        private set
    var entries by mutableStateOf(emptyList<RackEntry>())
        private set
    var duplicates by mutableStateOf(emptyList<Duplicate>())
        private set
    var adding by mutableStateOf<NewEntry?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var saving by mutableStateOf(false)
        private set

    private var unread = emptyList<String>()
    private var baseline = emptyList<String>()
    private var removals = emptyList<NativeRemoval>()
    private var version: Int? = null

    init {
        viewModelScope.launch {
            val place = reads.places(includeArchived = true).first().firstOrNull { it.id == id }
            if (place != null) {
                val counts = place.equipment.groupingBy(::identityOf).eachCount()
                val twice = { entry: RackEntry -> (counts[identityOf(entry)] ?: 0) > 1 }
                name = place.name
                entries = place.equipment.filterNot(twice)
                duplicates =
                    place.equipment
                        .filter(twice)
                        .map { Duplicate(it.kind, it.unit) }
                        .distinct()
                unread = place.unread
                baseline = entries.filter { it is NativeRackEntry }.map(::identityOf)
                version = place.version
                found = true
            }
            loaded = true
        }
    }

    /** Held in either unit, readable or not: Add never builds the pair, or a hidden second copy. */
    private val held get() = (entries.map { it.kind } + duplicates.map { it.kind } + unread).toSet()

    /** Kinds held in both units: weight suggestions for them are off until one goes. */
    val paired get() =
        held.filter { kind ->
            entries
                .filter { it.kind == kind }
                .map { it.unit }
                .toSet()
                .size > 1
        }

    val addable get() = KNOWN_KINDS.filter { it !in held && it != adding?.kind }

    fun update(
        identity: String,
        next: RackEntry,
    ) {
        entries = entries.map { if (identityOf(it) == identity) next else it }
    }

    fun remove(entry: RackEntry) {
        val identity = identityOf(entry)
        entries = entries.filter { identityOf(it) != identity }
        // A legacy entry goes by omission ([baseline] holds native entries only); a native one only by
        // removing what the place already held. Adding it back cancels the removal in [PlaceWrites].
        if (identity in baseline) removals = removals + NativeRemoval(entry.kind, entry.unit)
    }

    fun startAdding(kind: String) {
        adding = NewEntry(kind, WeightUnit.KG)
    }

    fun chooseUnit(unit: WeightUnit) {
        adding = adding?.copy(unit = unit)
    }

    fun add() {
        val (kind, unit) = adding ?: return
        entries = entries + newEntryFor(kind, unit)
        adding = null
    }

    fun save(onSaved: () -> Unit) {
        // A second tap can land before the disabled button is drawn; leaving twice pops Places too.
        if (saving) return
        val base = version
        if (base == null) {
            error = "This place is not on this device."
            return
        }
        if (entries.any { validateEntry(it).isNotEmpty() }) {
            error = "Fix the marked fields before saving."
            return
        }
        saving = true
        error = null
        val sized = entries.map { it.sized() }
        viewModelScope.launch {
            try {
                describe(id, sized, clock(), base, removals)
                saving = false
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                error = caught.message ?: "The rack could not be saved."
                saving = false
            }
        }
    }
}

/** A known kind's implement count wins over the stored one. */
internal fun RackEntry.sized(): RackEntry {
    val count = implementCountFor(kind) ?: implementCount
    return when (this) {
        is NativeRackEntry -> copy(implementCount = count)
        is com.reprise.core.equipment.LegacyRackEntry -> copy(implementCount = count)
    }
}
