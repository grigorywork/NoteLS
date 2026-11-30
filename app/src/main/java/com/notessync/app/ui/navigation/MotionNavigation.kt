package com.notessync.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NamedNavArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import com.notessync.app.ui.motion.PublicScreenEntry

private val LocalCurrentDestination = staticCompositionLocalOf<NavBackStackEntry?> { null }

/** No exit transition: editor/credentials/private content must disappear on navigation immediately. */
@Composable
internal fun AppNavigationHost(controller: NavHostController, start: String, builder: NavGraphBuilder.() -> Unit) {
    val current = controller.currentBackStackEntryAsState().value
    CompositionLocalProvider(LocalCurrentDestination provides current) {
        NavHost(controller, startDestination = start,
            enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }, builder = builder)
    }
}

internal fun NavGraphBuilder.appScreen(route: String, arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit) {
    composable(route, arguments = arguments) { entry ->
        val current = LocalCurrentDestination.current
        // NavHost can retain visibleEntries until its frame/transition cleanup even with None.
        // Dispose the actual outgoing UI independently of that internal cleanup.
        if (current == null || current == entry ||
            (route == Routes.NOTES && current.destination.route == Routes.BOARD_EDITOR)) content(entry)
    }
}

internal fun NavGraphBuilder.publicScreen(route: String, content: @Composable (NavBackStackEntry) -> Unit) {
    appScreen(route) { entry -> PublicScreenEntry(route) { content(entry) } }
}
