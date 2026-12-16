package com.reprise.app.recovery

import com.reprise.app.session.data.MirrorReads
import com.reprise.core.recovery.computeRecovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** Recovery is derived from the local mirror, including pending offline edits. */
internal class RecoveryRepository(
    reads: MirrorReads,
    clock: () -> Instant,
    zone: () -> ZoneId = ZoneId::systemDefault,
) {
    val recovery =
        combine(
            reads.rows("WORKOUT_SESSION"),
            // Retired exercises still describe which muscles historical sets trained.
            reads.rows("EXERCISE", includeDeleted = true),
            minuteTicks(),
        ) { sessions, exercises, _ ->
            withContext(Dispatchers.Default) {
                computeRecovery(sessions.items, exercises.items.associateBy { it.id }, clock().toJavaInstant(), zone())
            }
        }.distinctUntilChanged()
}

/** Age the snapshot while it is being observed, even without a write to the mirror. */
private fun minuteTicks() =
    flow {
        while (true) {
            emit(Unit)
            delay(1.minutes)
        }
    }
