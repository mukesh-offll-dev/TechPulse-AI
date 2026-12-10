package com.techpulse.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.techpulse.app.data.local.SettingsStore
import com.techpulse.app.data.local.ThemeMode
import com.techpulse.app.data.repo.AuthRepository
import com.techpulse.app.data.repo.SessionState
import com.techpulse.app.ui.AppRoot
import com.techpulse.app.ui.theme.TechPulseTheme
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Parses techpulse://notification/{id}. Pure function so it is unit-testable without Android. */
object DeepLinks {
    private val PATTERN = Regex("^techpulse://notification/(\\d{1,18})/?$")
    fun notificationId(uri: String?): Long? = uri?.let { PATTERN.find(it.trim())?.groupValues?.get(1)?.toLongOrNull() }
}

@HiltViewModel
class MainViewModel @Inject constructor(
    private val settings: SettingsStore,
    private val auth: AuthRepository,
) : ViewModel() {
    val theme: StateFlow<ThemeMode> = settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.DARK)
    /** null while loading, so the intro never flashes for returning users. */
    val onboardingDone: StateFlow<Boolean?> = settings.onboardingDone.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun finishOnboarding() = viewModelScope.launch { settings.setOnboardingDone() }
    val session: StateFlow<SessionState> = auth.session

    private val _deepLink = MutableStateFlow<Long?>(null)
    val deepLink: StateFlow<Long?> = _deepLink.asStateFlow()

    init {
        viewModelScope.launch { auth.restore() }
    }

    fun onIntent(intent: Intent?) {
        DeepLinks.notificationId(intent?.dataString)?.let { _deepLink.value = it }
    }

    fun consumeDeepLink() { _deepLink.value = null }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private lateinit var vm: MainViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm = androidx.lifecycle.ViewModelProvider(this)[MainViewModel::class.java]
        splash.setKeepOnScreenCondition { vm.session.value is SessionState.Loading || vm.onboardingDone.value == null }
        if (savedInstanceState == null) vm.onIntent(intent)

        setContent {
            val theme by vm.theme.collectAsStateWithLifecycle()
            val dark = when (theme) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            // System bar icons follow the app theme (not the system theme), so they stay legible.
            androidx.compose.runtime.DisposableEffect(dark) {
                val style = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            TechPulseTheme(dark = dark) {
                AppRoot(mainViewModel = vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vm.onIntent(intent)
    }
}
