package com.reprise.core.tools

import com.reprise.core.api.model.ImportColumnPreview
import com.reprise.core.runCases
import com.reprise.core.texts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlin.test.Test

class ImportColumnMapContractTest {
    @Test
    fun should_matchTheWebMappingRules_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "import-column-map.json",
            mapOf(
                "targets" to { JsonArray(COLUMN_TARGETS.keys.map(::JsonPrimitive)) },
                "missingRequirements" to { JsonArray(missingRequirements(it.texts("choices")).map(::JsonPrimitive)) },
                "duplicateIndexes" to { JsonArray(duplicateIndexes(it.texts("choices")).map(::JsonPrimitive)) },
                "initialChoices" to { JsonArray(initialChoices(it.columns()).map(::JsonPrimitive)) },
                "toColumnMap" to { Json.encodeToJsonElement(toColumnMap(it.columns(), it.texts("choices"))) },
            ),
        )
    }

    private fun JsonObject.columns(): List<ImportColumnPreview> = Json.decodeFromJsonElement(getValue("columns"))
}
