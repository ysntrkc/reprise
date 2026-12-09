package com.reprise.core.tools

/*
 * The Create token form's scope grid and the consent labels, ported from the web's
 * `features/apitoken/scopes.ts`.
 */

/** A null cell is a dash the user cannot tick; the symptom diary calls its write column "Log". */
data class TokenScopeRow(
    val label: String,
    val read: String?,
    val write: String?,
    val writeName: String,
)

private fun resourceRow(label: String) =
    TokenScopeRow(label, "${label.lowercase()}:read", "${label.lowercase()}:write", "Write")

val TOKEN_SCOPE_ROWS: List<TokenScopeRow> =
    listOf("Exercises", "Sessions", "Routines", "Measurements").map(::resourceRow) +
        listOf(
            TokenScopeRow("Analytics", "analytics:read", null, "Write"),
            TokenScopeRow("Places", "places:read", null, "Write"),
            TokenScopeRow("Symptom diary", "symptoms:read", "symptoms:write", "Log"),
        )

const val SYMPTOM_SCOPE_WARNING = "These send your health records to whatever assistant this token is given to."

/** The warning shows while either symptom scope is ticked, and not otherwise. */
fun symptomScopeWarning(scopes: List<String>): String? =
    if ("symptoms:read" in scopes || "symptoms:write" in scopes) SYMPTOM_SCOPE_WARNING else null

fun scopeLabel(scope: String): String {
    val parts = scope.split(':')
    val name = parts[0].take(1).uppercase() + parts[0].drop(1)
    return parts.getOrNull(1)?.let { "$name: $it" } ?: name
}

fun isWriteScope(scope: String): Boolean = scope.endsWith(":write")
