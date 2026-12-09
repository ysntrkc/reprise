package com.reprise.core.stats

import com.reprise.core.api.ProblemException
import com.reprise.core.api.parseProblem
import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import kotlin.test.Test

class StatsViewContractTest {
    @Test
    fun should_matchStatsViewAndMessages_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "stats-view.json",
            mapOf(
                "statsView" to { c ->
                    val snapshot = c.getValue("snapshot").jsonObject
                    statsView(
                        QuerySnapshot(
                            data = snapshot.textOrNull("data"),
                            isPlaceholderData = snapshot.text("isPlaceholderData").toBooleanStrict(),
                            fetchStatus = FetchStatus.valueOf(snapshot.text("fetchStatus").uppercase()),
                            isError = snapshot.text("isError").toBooleanStrict(),
                            error = snapshot["error"]?.jsonObject?.asError(),
                            dataUpdatedAt = snapshot.text("dataUpdatedAt").toLong(),
                        ),
                        online = snapshot.text("online").toBooleanStrict(),
                    ).asJson()
                },
                "STATS_MESSAGES" to { encoded(STATS_MESSAGES) },
            ),
        )
    }

    private fun JsonObject.asError(): Throwable =
        when (text("tag")) {
            "problem-404" -> ProblemException(parseProblem(404, null, null))
            "problem" -> ProblemException(parseProblem(text("status").toInt(), null, this))
            "schema" -> SerializationException("Missing progression value")
            "network" -> IOException("Failed to fetch")
            "other" -> IllegalStateException("boom")
            else -> error("Unknown error tag: ${text("tag")}")
        }

    private fun StatsView<String>.asJson() =
        when (this) {
            StatsView.Loading -> {
                encoded(mapOf("kind" to "loading"))
            }

            StatsView.NeedsConnection -> {
                encoded(mapOf("kind" to "needs-connection"))
            }

            StatsView.NotFound -> {
                encoded(mapOf("kind" to "not-found"))
            }

            is StatsView.Failed -> {
                encoded(mapOf("kind" to "failed", "message" to message))
            }

            is StatsView.Ready -> {
                buildJsonObject {
                    put("kind", "ready")
                    put("data", data)
                    put("refreshing", refreshing)
                    put("staleSince", JsonPrimitive(staleSince))
                    put("refreshFailed", refreshFailed)
                }
            }
        }
}
