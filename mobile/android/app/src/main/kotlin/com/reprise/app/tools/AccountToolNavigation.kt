package com.reprise.app.tools

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.navArgument
import com.reprise.app.AppContainer
import com.reprise.app.screen
import com.reprise.core.api.model.ApiTokenResponse
import com.reprise.core.api.model.CreatedApiTokenResponse
import com.reprise.core.api.model.GrantResponse
import com.reprise.core.api.model.InviteResponse
import com.reprise.core.api.model.InviteSummaryResponse

internal const val TOKENS = "settings/tokens"
internal const val ASSISTANTS = "settings/assistants"
internal const val INVITES = "settings/invites"
private const val GUIDE = "guide"
internal const val ASSISTANTS_ROUTE = "$ASSISTANTS?$GUIDE={$GUIDE}"

internal fun NavGraphBuilder.accountToolDestinations(
    container: AppContainer,
    nav: NavHostController,
    settings: String,
) {
    val back: () -> Unit = { nav.popBackStack(settings, inclusive = false) }

    fun openFromSettings(route: String) {
        back()
        nav.navigate(route)
    }
    val online = container.online
    val cache = container.statsCache
    val now = { container.clock().toString() }
    screen(TOKENS) {
        val api = container.tokenApi
        val model =
            viewModel {
                AccountToolsViewModel<ApiTokenResponse, CreatedApiTokenResponse>(
                    online,
                    cache,
                    TOKENS,
                    api::list,
                    api::revoke,
                )
            }
        TokensScreen(
            model,
            api::create,
            onBack = back,
            onAssistants = { openFromSettings("$ASSISTANTS?$GUIDE=claude-code") },
            now = now,
        )
    }
    screen(
        ASSISTANTS_ROUTE,
        arguments = listOf(navArgument(GUIDE) { defaultValue = "" }),
    ) { entry ->
        val api = container.grantApi
        val model =
            viewModel { AccountToolsViewModel<GrantResponse, Unit>(online, cache, ASSISTANTS, api::list, api::revoke) }
        AssistantsScreen(
            model,
            "${container.serverOrigin}/mcp",
            onBack = back,
            onTokens = { openFromSettings(TOKENS) },
            initialGuide =
                if (entry.arguments?.getString(GUIDE) == "claude-code") {
                    AssistantGuide.CLAUDE_CODE
                } else {
                    AssistantGuide.CLAUDE
                },
        )
    }
    screen(INVITES) {
        val admin by container.units.isAdmin.collectAsStateWithLifecycle()
        AdminInvites(admin, back) {
            val api = container.inviteApi
            val model =
                viewModel {
                    AccountToolsViewModel<InviteSummaryResponse, InviteResponse>(
                        online,
                        cache,
                        INVITES,
                        api::list,
                        api::revoke,
                    )
                }
            InvitesScreen(model, api::create, container.serverOrigin, now, back)
        }
    }
}
