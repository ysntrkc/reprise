package com.reprise.core.api

import com.reprise.core.contractCases
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class ProblemTest {
    @Test
    fun should_parseEveryBody_when_theSharedCasesRun() {
        contractCases("problem-parsing.json", "parseProblem").forEach { case ->
            // Given
            val name = case.getValue("name").jsonPrimitive.content
            val header = case["retryAfterHeader"]?.jsonPrimitive?.content

            // When: a JSON null body reaches the parser as no body at all
            val problem =
                parseProblem(
                    status =
                        case
                            .getValue("status")
                            .jsonPrimitive.content
                            .toInt(),
                    retryAfterHeader = header,
                    body = case.getValue("body").takeIf { it !is JsonNull },
                )

            // Then
            assertEquals(Json.decodeFromJsonElement<Problem>(case.getValue("expected")), problem, name)
        }
    }
}
