package com.reprise.core.exercise

import com.reprise.core.decoded
import com.reprise.core.runCases
import kotlin.test.Test

class ExerciseBodiesContractTest {
    @Test
    fun should_dropBlanksOnCreateAndClearFieldsOnEdit_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "exercise-writes.json",
            mapOf(
                "createBody" to { c -> createBody(c.getValue("draft").decoded<ExerciseDraft>()) },
                "updateBody" to { c -> updateBody(c.getValue("draft").decoded<ExerciseDraft>()) },
            ),
        )
    }
}
