package com.reprise.app.recovery

import com.reprise.app.session.data.MirrorReads
import com.reprise.core.recovery.computeRecovery
import com.reprise.core.recovery.strengthAfterBreak
import com.reprise.core.todayIn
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
    private val reads: MirrorReads,
    private val clock: () -> Instant,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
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

    /** F-23 for one exercise; the minute tick moves it across local midnight. */
    fun strengthAfterBreak(exerciseId: String) =
        combine(reads.rows("WORKOUT_SESSION"), minuteTicks()) { sessions, _ ->
            withContext(Dispatchers.Default) {
                strengthAfterBreak(sessions.items, exerciseId, todayIn(clock().toJavaInstant(), zone()))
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
