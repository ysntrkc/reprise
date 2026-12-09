package com.reprise.app.auth

import androidx.compose.runtime.Composable
import androidx.navigation.compose.rememberNavController
import com.reprise.app.ScreenNavHost
import com.reprise.app.screen

private const val SIGN_IN = "sign-in"
private const val REGISTER = "register"
private const val FORGOT = "forgot"
private const val RESET_SENT = "reset-sent"

/**
 * The signed-out flow. One [AuthViewModel] serves every screen, which is how the email reaches
 * forgot password: in memory, never as a route argument or a link.
 */
@Composable
fun AuthNavHost(
    viewModel: AuthViewModel,
    onSignedIn: () -> Unit,
) {
    val nav = rememberNavController()
    val backToSignIn: () -> Unit = { nav.popBackStack(SIGN_IN, inclusive = false) }
    ScreenNavHost(nav, startDestination = SIGN_IN) {
        screen(SIGN_IN) {
            SignInScreen(
                viewModel = viewModel,
                onSignedIn = onSignedIn,
                onForgotPassword = { nav.navigate(FORGOT) },
                onCreateAccount = { nav.navigate(REGISTER) },
            )
        }
        screen(REGISTER) { RegisterScreen(viewModel, onSignedIn, onBack = backToSignIn) }
        screen(FORGOT) {
            ForgotPasswordScreen(
                viewModel = viewModel,
                // Back from frame 05 goes to sign in, not to a form whose request already went.
                onSent = { nav.navigate(RESET_SENT) { popUpTo(FORGOT) { inclusive = true } } },
                onBack = backToSignIn,
            )
        }
        screen(RESET_SENT) { ResetLinkSentScreen(viewModel, onBack = backToSignIn) }
    }
}
