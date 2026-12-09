package com.reprise.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable

/** How a forward navigation moves; every pop (button or predictive gesture) has its own motion. */
internal enum class NavMotion { FADE_THROUGH, SLIDE }

/** A tab root is reached from the navigation bar, so it fades through; anything else is pushed. */
internal fun navMotion(
    fromRoute: String?,
    toRoute: String?,
): NavMotion {
    val toTab = toRoute != fromRoute && Tab.entries.any { it.route == toRoute }
    return if (toTab) NavMotion.FADE_THROUGH else NavMotion.SLIDE
}

private const val MOTION_MS = 300
private const val FADE_OUT_MS = 90
private val leavingCorner = 28.dp

private typealias Transitions<T> = AnimatedContentTransitionScope<NavBackStackEntry>.() -> T

private val AnimatedContentTransitionScope<NavBackStackEntry>.motion
    get() = navMotion(initialState.destination.route, targetState.destination.route)

/**
 * A NavHost whose screens never show through each other. A pop shrinks the leaving screen toward
 * the right edge over a dark backdrop, through which the screen beneath brightens; a cancelled
 * predictive gesture seeks the same transition back.
 */
@Composable
internal fun ScreenNavHost(
    nav: NavHostController,
    startDestination: String,
    modifier: Modifier = Modifier,
    builder: NavGraphBuilder.() -> Unit,
) {
    // Written by the transition lambdas and read only in draw, so the backdrop changes without recomposing.
    var popping by remember { mutableStateOf(false) }
    val background = MaterialTheme.colorScheme.background
    val enter: Transitions<EnterTransition> = {
        popping = false
        when (motion) {
            NavMotion.FADE_THROUGH -> {
                val delayed = tween<Float>(MOTION_MS - FADE_OUT_MS, delayMillis = FADE_OUT_MS)
                fadeIn(delayed) + scaleIn(delayed, initialScale = 0.92f)
            }

            NavMotion.SLIDE -> {
                slideInHorizontally(tween(MOTION_MS)) { it / 8 } + fadeIn(tween(MOTION_MS))
            }
        }
    }
    val exit: Transitions<ExitTransition> = {
        fadeOut(tween(if (motion == NavMotion.FADE_THROUGH) FADE_OUT_MS else MOTION_MS))
    }
    val popEnter: Transitions<EnterTransition> = {
        popping = true
        fadeIn(tween(MOTION_MS), initialAlpha = 0.6f)
    }
    val popExit: Transitions<ExitTransition> = {
        scaleOut(tween(MOTION_MS), targetScale = 0.9f, transformOrigin = TransformOrigin(1f, 0.5f))
    }
    NavHost(
        nav,
        startDestination,
        modifier.drawBehind { drawRect(if (popping) Color.Black else background) },
        enterTransition = enter,
        exitTransition = exit,
        popEnterTransition = popEnter,
        popExitTransition = popExit,
        builder = builder,
    )
}

/** A destination of a [ScreenNavHost]: opaque, with corners that round as it leaves. */
internal fun NavGraphBuilder.screen(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    // Seen only on a pop: any other exit fades over a backdrop the screen's own colour.
    val corner = transition.animateDp(label = "corner") { if (it == EnterExitState.PostExit) leavingCorner else 0.dp }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                shape = RoundedCornerShape(corner.value)
                clip = corner.value > 0.dp
            }.background(MaterialTheme.colorScheme.background),
        propagateMinConstraints = true,
    ) { content(entry) }
}
