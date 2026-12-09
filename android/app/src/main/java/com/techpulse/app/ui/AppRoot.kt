package com.techpulse.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.techpulse.app.MainViewModel
import com.techpulse.app.data.repo.SessionState
import com.techpulse.app.ui.auth.AuthScreen
import com.techpulse.app.ui.auth.RejectedScreen
import com.techpulse.app.ui.detail.DetailScreen
import com.techpulse.app.ui.inbox.InboxScreen
import com.techpulse.app.ui.inbox.InboxViewModel
import com.techpulse.app.ui.preferences.PreferencesScreen
import com.techpulse.app.ui.settings.SettingsScreen
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

@Serializable object InboxRoute
@Serializable object BookmarksRoute
@Serializable object PreferencesRoute
@Serializable object SettingsRoute
@Serializable data class DetailRoute(val id: Long)

private data class Tab(val route: Any, val routeClass: KClass<*>, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(InboxRoute, InboxRoute::class, "Inbox", Icons.Outlined.Inbox),
    Tab(BookmarksRoute, BookmarksRoute::class, "Saved", Icons.Outlined.BookmarkBorder),
    Tab(PreferencesRoute, PreferencesRoute::class, "Preferences", Icons.Outlined.Tune),
    Tab(SettingsRoute, SettingsRoute::class, "Settings", Icons.Outlined.Settings),
)

@Composable
fun AppRoot(mainViewModel: MainViewModel) {
    val session by mainViewModel.session.collectAsStateWithLifecycle()
    AnimatedContent(
        targetState = session::class,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "session",
    ) { kind ->
        when (kind) {
            SessionState.Loading::class -> Box(Modifier.fillMaxSize())
            SessionState.SignedOut::class -> AuthScreen()
            SessionState.Rejected::class -> (session as? SessionState.Rejected)?.let { RejectedScreen(it) }
            else -> SignedInApp(mainViewModel)
        }
    }
}

@Composable
private fun SignedInApp(mainViewModel: MainViewModel) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val deepLink by mainViewModel.deepLink.collectAsStateWithLifecycle()
    val inboxVm: InboxViewModel = hiltViewModel()
    val unread by inboxVm.unreadCount.collectAsStateWithLifecycle()

    LaunchedEffect(deepLink) {
        deepLink?.let {
            nav.navigate(DetailRoute(it)) { launchSingleTop = true }
            mainViewModel.consumeDeepLink()
        }
    }

    val showBottomBar = TABS.any { tab -> destination?.hasRoute(tab.routeClass) == true }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    TABS.forEach { tab ->
                        val selected = destination?.hasRoute(tab.routeClass) == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                if (tab.route == InboxRoute && unread > 0) {
                                    BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else unread.toString()) } }) { Icon(tab.icon, null) }
                                } else Icon(tab.icon, null)
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = InboxRoute,
            modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
        ) {
            composable<InboxRoute> {
                InboxScreen(viewModel = inboxVm, bookmarksOnly = false, onOpen = { nav.navigate(DetailRoute(it)) })
            }
            composable<BookmarksRoute> {
                InboxScreen(viewModel = hiltViewModel(key = "bookmarks"), bookmarksOnly = true, onOpen = { nav.navigate(DetailRoute(it)) })
            }
            composable<PreferencesRoute> { PreferencesScreen() }
            composable<SettingsRoute> { SettingsScreen() }
            composable<DetailRoute>(
                enterTransition = { slideInHorizontally { it / 4 } + fadeIn() },
                popExitTransition = { slideOutHorizontally { it / 4 } + fadeOut() },
            ) {
                DetailScreen(onBack = { if (!nav.popBackStack()) nav.navigate(InboxRoute) })
            }
        }
    }
}
