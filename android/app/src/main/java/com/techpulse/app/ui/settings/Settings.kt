package com.techpulse.app.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
import com.techpulse.app.ui.components.relativeTime
import com.techpulse.app.ui.theme.MonoLabel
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

    /** Asks the server to push a test message to this account's devices: verifies FCM end to end. */
    fun sendTestPush() = viewModelScope.launch {
        testPushStatus.value = "Sending… (the server may take up to a minute to wake up)"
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
    fun syncNow() = viewModelScope.launch { notifications.sync() }
    fun signOut() = viewModelScope.launch {
        SyncScheduler.cancelAll(context)
        auth.signOut()
        SyncScheduler.schedulePeriodic(context)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val lastSync by viewModel.lastSync.collectAsStateWithLifecycle()
    val lastError by viewModel.lastError.collectAsStateWithLifecycle()
    val pending by viewModel.pending.collectAsStateWithLifecycle()

    // Re-check notification permission whenever the user returns from system settings.
    var canNotify by remember { mutableStateOf(NotificationHelper.canPost(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) canNotify = NotificationHelper.canPost(context) }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { TopAppBar(title = { Text("Settings") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Header("Account")
            Text(viewModel.account?.email ?: "Signed in", style = MaterialTheme.typography.bodyLarge)
            if (viewModel.account?.emailVerified == false) Text("Email not verified", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

            Header("Notifications")
            Text(
                if (canNotify) "Notifications are enabled." else "Notifications are turned off. Updates still arrive in your inbox.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                }
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(if (canNotify) "Channels and sounds" else "Turn on notifications") }
            val testStatus by viewModel.testPushStatus.collectAsStateWithLifecycle()
            OutlinedButton(onClick = { viewModel.sendTestPush() }, modifier = Modifier.padding(top = 8.dp)) { Text("Send test notification") }
            testStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(
                "Quiet hours, daily limits and categories are in Preferences and apply on the server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            Header("Appearance")
            listOf(ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light", ThemeMode.SYSTEM to "Follow system").forEach { (mode, label) ->
                Row(
                    Modifier.fillMaxWidth().selectable(selected = theme == mode, onClick = { viewModel.setTheme(mode) }, role = Role.RadioButton).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = theme == mode, onClick = null)
                    Text(label, modifier = Modifier.padding(start = 12.dp))
                }
            }

            Header("Sync")
            Text("Last synced: ${lastSync?.let { relativeTime(it) + " ago" }?.replace("now ago", "just now") ?: "never"}", style = MaterialTheme.typography.bodyMedium)
            if (pending > 0) Text("$pending change(s) waiting to upload", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            lastError?.let { Text("Last error: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = viewModel::syncNow) { Text("Sync now") }

            Header("About")
            Text("TechPulse ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
            Text(BuildConfig.API_BASE_URL, style = MonoLabel, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(Modifier.height(24.dp))
            TextButton(onClick = viewModel::signOut) { Text("Sign out", color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun Header(text: String) {
    Spacer(Modifier.height(20.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(Modifier.height(14.dp))
    Text(text.uppercase(), style = MonoLabel, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(10.dp))
}
