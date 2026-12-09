package com.reprise.core.session

import com.reprise.core.assertJsonEquals
import com.reprise.core.contractDocument
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertNull

class SessionParseTest {
    @Test
    fun should_readEveryRowAsTheWebDoes_when_theSharedMirrorCasesRun() {
        contractDocument("session-validation.json").getValue("mirror").jsonArray.map { it.jsonObject }.forEach { case ->
            // Given
            val name = case.getValue("name").jsonPrimitive.content
            val expected = case.getValue("expected")

            // When
            val parsed = parseMirroredSession(case.getValue("row").jsonObject)

            // Then: the same draft, null fields spelled out, or unreadable
            if (expected is JsonNull) {
                assertNull(parsed, name)
            } else {
                assertJsonEquals(expected, encodeSession(parsed!!), name)
            }
        }
    }
}
