package com.reprise.core.session

import kotlinx.serialization.Serializable
import kotlin.math.max

/*
 * Rest durations and the rest and hold timers' arithmetic. Port of
 * `web/src/features/session/{restTimer,holdTimer}.ts`; storing a timer is the app's job.
 */

/** The user's rest settings in seconds; null is Off. */
data class RestDefaults(
    val betweenSets: Int?,
    val betweenExercises: Int?,
)

/** A warm-up needs a short breather, not the working rest. */
private const val WARMUP_REST_SECONDS = 60

/**
 * The rest after [set]: a warm-up gets 60 s (none when rest is Off); otherwise the set's own rest,
 * the exercise's, then the default, and between units the between-exercises default first.
 */
fun restFor(
    kind: RestKind,
    set: ExerciseSet,
    exercise: SessionExercise,
    defaults: RestDefaults,
): Int? {
    if (set.setType == SetType.WARMUP) return defaults.betweenSets?.let { WARMUP_REST_SECONDS }
    val betweenSets = set.restSeconds ?: exercise.targetRestSeconds ?: defaults.betweenSets
    return if (kind == RestKind.UNITS) defaults.betweenExercises ?: betweenSets else betweenSets
}

/** A running rest ends at [endsAt]; a paused one holds [remainingMs]. Exactly one is set. */
@Serializable
data class RestTimer(
    val sessionId: String? = null,
    val endsAt: Long?,
    val remainingMs: Long?,
    val totalMs: Long,
)

fun remainingMs(
    timer: RestTimer,
    nowMs: Long,
): Long = timer.remainingMs ?: max(0, (timer.endsAt ?: nowMs) - nowMs)

fun pause(
    timer: RestTimer?,
    nowMs: Long,
): RestTimer? = timer?.copy(endsAt = null, remainingMs = remainingMs(timer, nowMs))

fun resume(
    timer: RestTimer?,
    nowMs: Long,
): RestTimer? =
    if (timer == null ||
        timer.endsAt != null
    ) {
        timer
    } else {
        timer.copy(endsAt = nowMs + (timer.remainingMs ?: 0), remainingMs = null)
    }

/** +30 s or −30 s; never below zero, and the total grows to fit so the progress ring stays true. */
fun adjust(
    timer: RestTimer?,
    seconds: Int,
    nowMs: Long,
): RestTimer? {
    if (timer == null) return null
    val left = max(0, remainingMs(timer, nowMs) + seconds * 1000L)
    val running = timer.endsAt != null
    return RestTimer(
        timer.sessionId,
        if (running) nowMs + left else null,
        if (running) null else left,
        max(timer.totalMs, left),
    )
}

@Serializable
data class HoldTimer(
    val setId: String,
    val startedAt: Long,
)

/** Whole seconds since the hold started, never negative. */
fun elapsedSeconds(
    timer: HoldTimer?,
    nowMs: Long,
): Long = if (timer == null) 0 else max(0, (nowMs - timer.startedAt) / 1000)
