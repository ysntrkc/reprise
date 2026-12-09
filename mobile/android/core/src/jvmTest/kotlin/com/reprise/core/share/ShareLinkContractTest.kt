package com.reprise.core.share

import com.reprise.core.runCases
import com.reprise.core.text
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test

class ShareLinkContractTest {
    @Test
    fun should_validateTokensAndParsePastedLinks_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "share-link.json",
            mapOf(
                "isShareToken" to { c ->
                    JsonPrimitive(
                        isShareToken(
                            c
                                .getValue("value")
                                .takeUnless { it is JsonNull }
                                ?.jsonPrimitive
                                ?.content,
                        ),
                    )
                },
                "tokenFromPaste" to { c -> JsonPrimitive(tokenFromPaste(c.text("text"))) },
            ),
        )
    }
}
