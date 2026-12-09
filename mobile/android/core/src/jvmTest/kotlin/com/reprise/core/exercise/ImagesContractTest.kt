package com.reprise.core.exercise

import com.reprise.core.runCases
import com.reprise.core.text
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test

class ImagesContractTest {
    @Test
    fun should_buildOrRefusePicturePaths_when_theSharedCasesRun() {
        // Given / When / Then
        runCases("exercise-images.json", mapOf("imageUrl" to { c -> JsonPrimitive(imageUrl(c.text("path"))) }))
    }
}
