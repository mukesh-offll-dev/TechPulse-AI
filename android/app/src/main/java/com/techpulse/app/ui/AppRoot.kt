package com.techpulse.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import com.techpulse.app.ui.auth.OnboardingScreen
import com.techpulse.app.ui.auth.RejectedScreen
import com.techpulse.app.ui.detail.DetailScreen
import com.techpulse.app.ui.inbox.InboxScreen
import com.techpulse.app.ui.inbox.InboxViewModel
import com.techpulse.app.ui.preferences.PreferencesScreen
import com.techpulse.app.ui.settings.SettingsScreen
import com.techpulse.app.ui.theme.TechPulseTheme
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

@Serializable object InboxRoute
@Serializable object BookmarksRoute
@Serializable object PreferencesRoute
@Serializable object SettingsRoute
@Serializable data class DetailRoute(val id: Long)

private data class Tab(val route: Any, val routeClass: KClass<*>, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val TABS = listOf(
    Tab(InboxRoute, InboxRoute::class, "Inbox", Icons.Outlined.Inbox, Icons.Filled.Inbox),
    Tab(BookmarksRoute, BookmarksRoute::class, "Saved", Icons.Outlined.BookmarkBorder, Icons.Filled.Bookmark),
    Tab(PreferencesRoute, PreferencesRoute::class, "Preferences", Icons.Outlined.Tune, Icons.Filled.Tune),
    Tab(SettingsRoute, SettingsRoute::class, "Settings", Icons.Outlined.Settings, Icons.Filled.Settings),
)

private enum class RootScreen { LOADING, ONBOARDING, AUTH, REJECTED, APP }

@Composable
fun AppRoot(mainViewModel: MainViewModel) {
    val session by mainViewModel.session.collectAsStateWithLifecycle()
    val onboardingDone by mainViewModel.onboardingDone.collectAsStateWithLifecycle()
    val screen = when (session) {
        SessionState.Loading -> RootScreen.LOADING
        SessionState.SignedOut -> when (onboardingDone) {
            null -> RootScreen.LOADING
            false -> RootScreen.ONBOARDING
            true -> RootScreen.AUTH
        }
        is SessionState.Rejected -> RootScreen.REJECTED
        else -> RootScreen.APP
    }
    AnimatedContent(
        targetState = screen,
        transitionSpec = { (fadeIn(tween(350)) + scaleIn(initialScale = 0.98f, animationSpec = tween(350))) togetherWith fadeOut(tween(200)) },
        label = "root",
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
    ) { s ->
        when (s) {
            RootScreen.LOADING -> Box(Modifier.fillMaxSize())
            RootScreen.ONBOARDING -> OnboardingScreen(onFinish = mainViewModel::finishOnboarding)
            RootScreen.AUTH -> AuthScreen()
            RootScreen.REJECTED -> (session as? SessionState.Rejected)?.let { RejectedScreen(it) }
            RootScreen.APP -> SignedInApp(mainViewModel)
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
    val haptics = LocalHapticFeedback.current
    val tokens = TechPulseTheme.tokens

    LaunchedEffect(deepLink) {
        deepLink?.let {
            nav.navigate(DetailRoute(it)) { launchSingleTop = true }
            mainViewModel.consumeDeepLink()
        }
    }

    val showBottomBar = TABS.any { tab -> destination?.hasRoute(tab.routeClass) == true }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(showBottomBar, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                Column {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(tokens.border))
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.background,
                        tonalElevation = 0.dp,
                    ) {
                        TABS.forEach { tab ->
                            val selected = destination?.hasRoute(tab.routeClass) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (!selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    nav.navigate(tab.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    val icon = if (selected) tab.selectedIcon else tab.icon
                                    if (tab.route == InboxRoute && unread > 0) {
                                        BadgedBox(badge = {
                                            Badge(containerColor = tokens.accent, contentColor = Color.White) {
                                                Text(if (unread > 99) "99+" else unread.toString())
                                            }
                                        }) { Icon(icon, null) }
                                    } else Icon(icon, null)
                                },
                                label = { Text(tab.label, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium) },
                                modifier = Modifier.semantics {
                                    contentDescription = if (tab.route == InboxRoute && unread > 0) "${tab.label}, $unread unread" else tab.label
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = tokens.accent,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = tokens.accent.copy(alpha = 0.14f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = InboxRoute,
            modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
            enterTransition = { fadeIn(tween(220)) },
            exitTransition = { fadeOut(tween(160)) },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = { fadeOut(tween(160)) },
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
                enterTransition = { slideInHorizontally(tween(320)) { it / 3 } + fadeIn(tween(260)) },
                exitTransition = { fadeOut(tween(160)) },
                popEnterTransition = { fadeIn(tween(220)) },
                popExitTransition = { slideOutHorizontally(tween(280)) { it / 3 } + fadeOut(tween(220)) },
            ) {
                DetailScreen(onBack = { if (!nav.popBackStack()) nav.navigate(InboxRoute) })
            }
        }
    }
}
