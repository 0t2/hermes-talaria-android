package me.zerot2.talaria.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost

private val backFade = fadeOut(tween(180, easing = LinearEasing))

@Composable
internal fun TalariaNavHost(
    navController: NavHostController,
    startDestination: Any,
    builder: NavGraphBuilder.() -> Unit,
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        // The previous page is visible underneath as the outgoing page fades.
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { backFade },
        predictivePopEnterTransition = { EnterTransition.None },
        predictivePopExitTransition = { backFade },
        builder = builder,
    )
}
