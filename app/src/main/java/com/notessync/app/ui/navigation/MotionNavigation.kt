package com.notessync.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.notessync.app.ui.motion.PublicScreenEntry

/** No exit transition: editor/credentials/private content must disappear on navigation immediately. */
@Composable
internal fun AppNavigationHost(controller: NavHostController, start: String, builder: NavGraphBuilder.() -> Unit) {
    NavHost(controller, startDestination = start,
        enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }, builder = builder)
}

internal fun NavGraphBuilder.publicScreen(route: String, content: @Composable (NavBackStackEntry) -> Unit) {
    composable(route) { entry -> PublicScreenEntry(route) { content(entry) } }
}
