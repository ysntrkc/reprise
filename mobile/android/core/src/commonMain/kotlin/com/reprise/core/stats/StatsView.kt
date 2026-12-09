package com.reprise.core.stats

import com.reprise.core.api.ProblemException
import kotlinx.serialization.SerializationException

private const val UNREACHABLE = "Couldn't reach Reprise."
private const val UNREADABLE = "Reprise sent stats this version can't read."

val STATS_MESSAGES =
    mapOf(
        "NEEDS_CONNECTION" to "Stats need a connection.",
        "UNREACHABLE" to UNREACHABLE,
        "NOT_FOUND" to "No stats for this exercise.",
        "NO_HISTORY" to "No sessions logged yet.",
        "EMPTY_RANGE" to "No sessions in this range.",
        "UNREADABLE" to UNREADABLE,
        "RETRY" to "Retry",
    )

enum class FetchStatus { FETCHING, PAUSED, IDLE }

data class QuerySnapshot<T : Any>(
    val data: T?,
    val isPlaceholderData: Boolean,
    val fetchStatus: FetchStatus,
    val isError: Boolean,
    val error: Throwable?,
    val dataUpdatedAt: Long,
)

sealed interface StatsView<out T : Any> {
    data object Loading : StatsView<Nothing>

    data object NeedsConnection : StatsView<Nothing>

    data object NotFound : StatsView<Nothing>

    data class Failed(
        val message: String,
    ) : StatsView<Nothing>

    data class Ready<T : Any>(
        val data: T,
        val refreshing: Boolean,
        val staleSince: Long?,
        val refreshFailed: Boolean,
    ) : StatsView<T>
}

private fun failureOf(error: Throwable?): StatsView<Nothing> {
    if (error is ProblemException) {
        return if (error.problem.status == 404) StatsView.NotFound else StatsView.Failed(error.problem.detail)
    }
    return StatsView.Failed(if (error is SerializationException) UNREADABLE else UNREACHABLE)
}

fun <T : Any> statsView(
    query: QuerySnapshot<T>,
    online: Boolean = true,
): StatsView<T> {
    val offline = !online || query.fetchStatus == FetchStatus.PAUSED
    // Offline, another query's placeholder would sit under the current query indefinitely.
    val strandedPlaceholder = query.isPlaceholderData && offline
    val data = query.data
    if (data != null && !strandedPlaceholder) {
        return StatsView.Ready(
            data = data,
            refreshing = query.fetchStatus == FetchStatus.FETCHING,
            staleSince = query.dataUpdatedAt.takeIf { offline || query.isError },
            refreshFailed = query.isError,
        )
    }

    if (offline) return StatsView.NeedsConnection
    if (query.isError) return failureOf(query.error)
    return StatsView.Loading
}
