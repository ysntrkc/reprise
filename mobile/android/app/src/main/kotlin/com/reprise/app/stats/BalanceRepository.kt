package com.reprise.app.stats

import com.reprise.app.data.db.MetaDao
import com.reprise.app.data.sync.SYNC_META_KEY
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.NAME_ORDER
import com.reprise.app.settings.Preferences
import com.reprise.core.balance.Balance
import com.reprise.core.balance.BalanceWindow
import com.reprise.core.balance.computeBalance
import com.reprise.core.todayIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import java.time.Duration
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant

sealed interface BalanceState {
    data object Loading : BalanceState

    data class Ready(
        val window: BalanceWindow,
        val balance: Balance,
        val lastPulledAt: String?,
    ) : BalanceState
}

class BalanceRepository(
    reads: MirrorReads,
    private val prefs: Preferences,
    meta: MetaDao,
    clock: () -> Instant = { Clock.System.now() },
    zone: () -> ZoneId = ZoneId::systemDefault,
) {
    val state: Flow<BalanceState> =
        combine(
            reads.rows("WORKOUT_SESSION", includeDeleted = true),
            // Deleted custom exercises still describe the muscles trained in old sessions.
            reads.rows("EXERCISE", includeDeleted = true),
            prefs.balanceWindow,
            meta.observe(SYNC_META_KEY),
            localDays(clock, zone),
        ) { sessions, exercises, window, syncMeta, today ->
            val exercisesById = exercises.items.associateBy { it.id }
            val balance = computeBalance(sessions.items, exercisesById, today, window, NAME_ORDER)
            BalanceState.Ready(window, balance, syncMeta?.lastPulledAt)
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .onStart<BalanceState> { emit(BalanceState.Loading) }

    suspend fun setWindow(window: BalanceWindow) = prefs.setBalanceWindow(window)
}

private fun localDays(
    clock: () -> Instant,
    zone: () -> ZoneId,
) = flow {
    while (true) {
        val now = clock().toJavaInstant()
        val localZone = zone()
        val midnight =
            now
                .atZone(localZone)
                .toLocalDate()
                .plusDays(1)
                .atStartOfDay(localZone)
                .toInstant()
        emit(todayIn(now, localZone))
        delay(Duration.between(now, midnight).toMillis().coerceAtLeast(1))
    }
}
