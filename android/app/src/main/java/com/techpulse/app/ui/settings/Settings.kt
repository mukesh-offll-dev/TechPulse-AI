package com.techpulse.app.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.SettingsSuggest
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.techpulse.app.BuildConfig
import com.techpulse.app.data.local.SettingsStore
import com.techpulse.app.data.local.ThemeMode
import com.techpulse.app.data.remote.TechPulseApi
import com.techpulse.app.data.repo.AuthRepository
import com.techpulse.app.data.repo.DeviceRepository
import com.techpulse.app.data.repo.NotificationRepository
import com.techpulse.app.push.NotificationHelper
import com.techpulse.app.sync.SyncScheduler
import com.techpulse.app.ui.auth.TAGLINE
import com.techpulse.app.ui.components.BrandMark
import com.techpulse.app.ui.components.SecondaryButton
import com.techpulse.app.ui.components.SectionCard
import com.techpulse.app.ui.components.relativeTime
import com.techpulse.app.ui.theme.MonoLabel
import com.techpulse.app.ui.theme.Spacing
import com.techpulse.app.ui.theme.TechPulseTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsStore,
    private val auth: AuthRepository,
    private val notifications: NotificationRepository,
    private val api: TechPulseApi,
    private val devices: DeviceRepository,
    @ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    val testPushStatus = MutableStateFlow<String?>(null)
    val syncing = MutableStateFlow(false)

    /** Asks the server to push a test message to this account's devices: verifies FCM end to end. */
    fun sendTestPush() = viewModelScope.launch {
        testPushStatus.value = "Sending. The server may take up to a minute to wake up."
        testPushStatus.value = runCatching {
            devices.registerCurrentToken()
            val r = api.testPush()
            when {
                r.devices == 0 -> "No device registered for push yet. Check that notifications are allowed, then try again."
                r.results.any { it == "Success" } -> "Sent. It should appear within a few seconds."
                else -> "Push failed: ${r.results.joinToString()}"
            }
        }.getOrElse { "Could not reach the server: ${it.message ?: it.javaClass.simpleName}" }
    }

    val theme: StateFlow<ThemeMode> = settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.DARK)
    val lastSync: StateFlow<Long?> = settings.lastSyncAt.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val lastError: StateFlow<String?> = settings.lastSyncError.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val pending: StateFlow<Int> = notifications.pendingCount.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val account = auth.signedInNow()

    fun setTheme(t: ThemeMode) = viewModelScope.launch { settings.setTheme(t) }
    fun syncNow() = viewModelScope.launch {
        syncing.value = true
        notifications.sync()
        syncing.value = false
    }
    fun signOut() = viewModelScope.launch {
        SyncScheduler.cancelAll(context)
        auth.signOut()
        SyncScheduler.schedulePeriodic(context)
    }
}

data class SettingsUiState(
    val email: String?,
    val emailVerified: Boolean?,
    val canNotify: Boolean,
    val testPushStatus: String?,
    val theme: ThemeMode,
    val lastSync: Long?,
    val lastError: String?,
    val pending: Int,
    val syncing: Boolean,
)

class SettingsActions(
    val onOpenNotificationSettings: () -> Unit,
    val onTestPush: () -> Unit,
    val onTheme: (ThemeMode) -> Unit,
    val onSync: () -> Unit,
    val onSignOut: () -> Unit,
)

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val lastSync by viewModel.lastSync.collectAsStateWithLifecycle()
    val lastError by viewModel.lastError.collectAsStateWithLifecycle()
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val testStatus by viewModel.testPushStatus.collectAsStateWithLifecycle()
    val syncing by viewModel.syncing.collectAsStateWithLifecycle()

    // Re-check notification permission whenever the user returns from system settings.
    var canNotify by remember { mutableStateOf(NotificationHelper.canPost(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) canNotify = NotificationHelper.canPost(context) }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    SettingsContent(
        state = SettingsUiState(
            email = viewModel.account?.email, emailVerified = viewModel.account?.emailVerified,
            canNotify = canNotify, testPushStatus = testStatus, theme = theme,
            lastSync = lastSync, lastError = lastError, pending = pending, syncing = syncing,
        ),
        actions = SettingsActions(
            onOpenNotificationSettings = {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                }
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            onTestPush = { viewModel.sendTestPush() },
            onTheme = { viewModel.setTheme(it) },
            onSync = { viewModel.syncNow() },
            onSignOut = { viewModel.signOut() },
        ),
    )
}

/** Stateless settings UI (also used by the screenshot tests). */
@Composable
fun SettingsContent(state: SettingsUiState, actions: SettingsActions) {
    val tokens = TechPulseTheme.tokens
    val haptics = LocalHapticFeedback.current
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(220.dp).background(tokens.heroWash))
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Column(Modifier.padding(start = Spacing.xs, top = Spacing.xl, bottom = Spacing.xs)) {
                Text("Settings", style = MaterialTheme.typography.headlineLarge)
                Text("Account, notifications and app", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // Account
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(tokens.brandGradient), contentAlignment = Alignment.Center) {
                        val initial = state.email?.firstOrNull()?.uppercaseChar()
                        if (initial != null) Text(initial.toString(), style = MaterialTheme.typography.titleLarge, color = Color.White)
                        else Icon(Icons.Outlined.Person, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(Spacing.md))
                    Column(Modifier.weight(1f)) {
                        Text(state.email ?: "Signed in", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val verified = state.emailVerified != false
                            Icon(Icons.Outlined.Verified, null, Modifier.size(14.dp), tint = if (verified) tokens.success else tokens.danger)
                            Spacer(Modifier.width(4.dp))
                            Text(if (verified) "Verified account" else "Email not verified", style = MaterialTheme.typography.bodySmall, color = if (verified) tokens.success else tokens.danger)
                        }
                    }
                }
            }

            // Notifications
            SectionCard(title = "Notifications", icon = if (state.canNotify) Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsOff, iconTint = if (state.canNotify) tokens.accent else tokens.warning) {
                StatusRow(
                    ok = state.canNotify,
                    text = if (state.canNotify) "Notifications are on" else "Notifications are off. Updates still arrive in your inbox.",
                )
                Spacer(Modifier.height(Spacing.md))
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    SecondaryButton(
                        text = if (state.canNotify) "Channels" else "Turn on",
                        icon = Icons.Outlined.SettingsSuggest,
                        onClick = actions.onOpenNotificationSettings,
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton(
                        text = "Send test",
                        icon = Icons.Outlined.Send,
                        onClick = { haptics.performHapticFeedback(HapticFeedbackType.Confirm); actions.onTestPush() },
                        modifier = Modifier.weight(1f),
                        content = tokens.accent,
                    )
                }
                AnimatedVisibility(state.testPushStatus != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Text(
                        state.testPushStatus.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.md),
                    )
                }
                Spacer(Modifier.height(Spacing.md))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Tune, null, Modifier.size(14.dp), tint = tokens.textFaint)
                    Spacer(Modifier.width(6.dp))
                    Text("Quiet hours, limits and topics live in Preferences.", style = MaterialTheme.typography.bodySmall, color = tokens.textFaint)
                }
            }

            // Appearance
            SectionCard(title = "Appearance", icon = Icons.Outlined.Palette, iconTint = tokens.accentViolet) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    listOf(
                        Triple(ThemeMode.DARK, "Dark", Icons.Outlined.DarkMode),
                        Triple(ThemeMode.LIGHT, "Light", Icons.Outlined.LightMode),
                        Triple(ThemeMode.SYSTEM, "System", Icons.Outlined.SettingsSuggest),
                    ).forEach { (mode, label, icon) ->
                        ThemeOption(label, icon, state.theme == mode, Modifier.weight(1f)) {
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); actions.onTheme(mode)
                        }
                    }
                }
            }

            // Sync
            SectionCard(title = "Sync", icon = Icons.Outlined.Sync, iconTint = tokens.success) {
                InfoRow("Last synced", state.lastSync?.let { relativeTime(it).let { t -> if (t == "now") "Just now" else "$t ago" } } ?: "Never")
                InfoRow("Waiting to upload", if (state.pending == 0) "Nothing pending" else "${state.pending} change${if (state.pending == 1) "" else "s"}")
                state.lastError?.let {
                    Spacer(Modifier.height(Spacing.sm))
                    StatusRow(ok = false, text = "Last sync failed: $it")
                }
                Spacer(Modifier.height(Spacing.md))
                SecondaryButton(
                    text = if (state.syncing) "Syncing" else "Sync now",
                    icon = Icons.Outlined.Sync,
                    onClick = actions.onSync,
                    enabled = !state.syncing,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // About
            SectionCard(title = "About", icon = Icons.Outlined.Info, iconTint = MaterialTheme.colorScheme.onSurfaceVariant) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandMark(size = 36.dp)
                    Spacer(Modifier.width(Spacing.md))
                    Column {
                        Text("TechPulse AI ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleSmall)
                        Text(TAGLINE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(Spacing.md))
                Text(BuildConfig.API_BASE_URL, style = MonoLabel, color = tokens.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            // Sign out
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(MaterialTheme.shapes.large)
                    .border(1.dp, tokens.danger.copy(alpha = 0.3f), MaterialTheme.shapes.large)
                    .clickable(role = Role.Button, onClick = actions.onSignOut)
                    .padding(horizontal = Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.AutoMirrored.Outlined.Logout, null, Modifier.size(18.dp), tint = tokens.danger)
                Spacer(Modifier.width(Spacing.sm))
                Text("Sign out", style = MaterialTheme.typography.labelLarge, color = tokens.danger)
            }
            Spacer(Modifier.height(Spacing.xxl))
        }
    }
}

@Composable
private fun StatusRow(ok: Boolean, text: String) {
    val tokens = TechPulseTheme.tokens
    val color = if (ok) tokens.success else tokens.warning
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(Spacing.sm))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
    }
}

@Composable
private fun ThemeOption(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tokens = TechPulseTheme.tokens
    val border by animateColorAsState(if (selected) tokens.accent.copy(alpha = 0.6f) else tokens.border, label = "themeBorder")
    val bg by animateColorAsState(if (selected) tokens.accent.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceContainer, label = "themeBg")
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(bg)
            .border(1.dp, border, MaterialTheme.shapes.medium)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (selected) tokens.accent else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) tokens.accent else MaterialTheme.colorScheme.onSurface)
    }
}

