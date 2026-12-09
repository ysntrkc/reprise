package com.reprise.core.tools

import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import com.reprise.core.texts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test

class AccountToolsContractTest {
    @Test
    fun should_matchTheWebAccountTools_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "account-tools.json",
            mapOf(
                "inviteStatus" to { c ->
                    val invite = c.getValue("invite").jsonObject
                    JsonPrimitive(
                        inviteStatus(
                            invite.textOrNull("expiresAt"),
                            invite.textOrNull("acceptedAt"),
                            c.text("now"),
                        ).name,
                    )
                },
                "inviteLink" to { c -> JsonPrimitive(inviteLink(c.text("origin"), c.text("code"))) },
                "tokenScopeRows" to { _ ->
                    JsonArray(
                        TOKEN_SCOPE_ROWS.map { r ->
                            JsonObject(
                                mapOf(
                                    "label" to JsonPrimitive(r.label),
                                    "read" to (r.read?.let(::JsonPrimitive) ?: JsonNull),
                                    "write" to (r.write?.let(::JsonPrimitive) ?: JsonNull),
                                    "writeName" to JsonPrimitive(r.writeName),
                                ),
                            )
                        },
                    )
                },
                "symptomScopeWarning" to { c ->
                    symptomScopeWarning(c.texts("scopes"))?.let(::JsonPrimitive) ?: JsonNull
                },
                "scopeLabel" to { c -> JsonPrimitive(scopeLabel(c.text("scope"))) },
                "isWriteScope" to { c -> JsonPrimitive(isWriteScope(c.text("scope"))) },
                "buildExportPath" to { c ->
                    val o = c.getValue("options").jsonObject
                    JsonPrimitive(
                        buildExportPath(
                            ExportOptions(
                                o.text("resource"),
                                o.text("format"),
                                o.text("profile"),
                                o.text("from"),
                                o.text("to"),
                            ),
                        ),
                    )
                },
                "availableExportFormats" to { c ->
                    JsonArray(availableExportFormats(c.text("resource")).map(::JsonPrimitive))
                },
                "fallbackFilename" to { c -> JsonPrimitive(fallbackFilename(c.text("resource"), c.text("format"))) },
            ),
        )
    }
}
