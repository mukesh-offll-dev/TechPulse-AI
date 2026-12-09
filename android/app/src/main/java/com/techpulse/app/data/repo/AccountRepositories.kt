package com.techpulse.app.data.repo

import android.content.Context
import android.os.Build
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.techpulse.app.BuildConfig
import com.techpulse.app.data.FirebaseGate
import com.techpulse.app.data.local.AppDatabase
import com.techpulse.app.data.local.SettingsStore
import com.techpulse.app.data.remote.DeviceRegistration
import com.techpulse.app.data.remote.MetaDto
import com.techpulse.app.data.remote.PreferencesDto
import com.techpulse.app.data.remote.TechPulseApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

data class AccountUser(val uid: String, val email: String?, val name: String?, val emailVerified: Boolean)

private fun FirebaseUser.toAccount() = AccountUser(uid, email, displayName, isEmailVerified)

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class Active(val user: AccountUser) : SessionState
    /** Signed in with Firebase but refused by the backend (allowlist / unverified email). */
    data class Rejected(val user: AccountUser, val message: String) : SessionState
}

@Singleton
class AuthRepository @Inject constructor(
    private val firebase: FirebaseGate,
    private val api: TechPulseApi,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val devices: DeviceRepository,
) {
    val firebaseConfigured: Boolean get() = firebase.available
    val googleSignInConfigured: Boolean get() = BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()

    private val _session = MutableStateFlow<SessionState>(SessionState.Loading)
    val session: StateFlow<SessionState> = _session.asStateFlow()

    /** Called at app start: a signed-in user gets offline access immediately; the server check runs after. */
    suspend fun restore() {
        val user = signedInNow() ?: run { _session.value = SessionState.SignedOut; return }
        if (_session.value !is SessionState.Rejected) _session.value = SessionState.Active(user)
        openServerSession(user)
    }

    private suspend fun openServerSession(user: AccountUser) {
        try {
            api.session()
            _session.value = SessionState.Active(user)
            runCatching { devices.registerCurrentToken() }
        } catch (e: HttpException) {
            if (e.code() == 403) {
                val msg = if (!user.emailVerified) "Verify your email address, then tap \"I've verified\"."
                else "This account is not allowed to use this TechPulse server."
                _session.value = SessionState.Rejected(user, msg)
            }
        } catch (_: Exception) {
            // Offline or server unavailable: keep offline access; sync will retry.
        }
    }

    fun signedInNow(): AccountUser? = firebase.auth?.currentUser?.toAccount()

    suspend fun signInWithEmail(email: String, password: String) {
        val auth = firebase.auth ?: error("Firebase is not configured")
        auth.signInWithEmailAndPassword(email.trim(), password).await()
        afterSignIn()
    }

    suspend fun register(email: String, password: String) {
        val auth = firebase.auth ?: error("Firebase is not configured")
        val result = auth.createUserWithEmailAndPassword(email.trim(), password).await()
        result.user?.sendEmailVerification()?.await()
        afterSignIn()
    }

    suspend fun sendPasswordReset(email: String) {
        firebase.auth?.sendPasswordResetEmail(email.trim())?.await()
    }

    /** Google sign-in through Credential Manager; [activityContext] must be an Activity. */
    suspend fun signInWithGoogle(activityContext: Context) {
        val auth = firebase.auth ?: error("Firebase is not configured")
        check(googleSignInConfigured) { "Google sign-in is not configured (techpulse.googleWebClientId)" }
        val option = GetSignInWithGoogleOption.Builder(serverClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = CredentialManager.create(activityContext).getCredential(activityContext, request).credential
        if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            error("Unexpected credential type")
        }
        val google = GoogleIdTokenCredential.createFrom(credential.data)
        auth.signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await()
        afterSignIn()
    }

    /** After verifying an email address: refresh the token (it carries email_verified) and retry. */
    suspend fun reloadUser() {
        firebase.auth?.currentUser?.reload()?.await()
        firebase.auth?.currentUser?.getIdToken(true)?.await()
        signedInNow()?.let { openServerSession(it) }
    }

    /** Creates the server session; wipes local data if a different account signs in on this device. */
    private suspend fun afterSignIn() {
        val uid = firebase.auth?.currentUser?.uid ?: return
        if (settings.accountUid() != uid) {
            db.clearAll()
            settings.clearAccountData()
            settings.setAccountUid(uid)
        }
        signedInNow()?.let { openServerSession(it) }
        runCatching { devices.registerCurrentToken(force = true) }
    }

    suspend fun signOut() {
        runCatching { devices.unregisterCurrentToken() }
        firebase.auth?.signOut()
        db.clearAll()
        settings.clearAccountData()
        _session.value = SessionState.SignedOut
    }
}

@Singleton
class DeviceRepository @Inject constructor(
    private val firebase: FirebaseGate,
    private val api: TechPulseApi,
    private val settings: SettingsStore,
) {
    /** Registers the FCM token with the backend when it changed or when [force]d. */
    suspend fun registerCurrentToken(force: Boolean = false) {
        if (firebase.auth?.currentUser == null) return
        val token = settings.fcmToken() ?: firebase.messaging?.token?.await()?.also { settings.setFcmToken(it) } ?: return
        if (!force && settings.registeredToken() == token) return
        api.registerDevice(DeviceRegistration(token, BuildConfig.VERSION_NAME, "${Build.MANUFACTURER} ${Build.MODEL}".take(80)))
        settings.setRegisteredToken(token)
    }

    suspend fun onNewToken(token: String) {
        settings.setFcmToken(token)
        settings.setRegisteredToken(null)
    }

    suspend fun unregisterCurrentToken() {
        val token = settings.registeredToken() ?: return
        api.unregisterDevice(DeviceRegistration(token))
        settings.setRegisteredToken(null)
    }

    suspend fun currentToken(): String? = settings.fcmToken()
}

@Singleton
class PreferencesRepository @Inject constructor(
    private val api: TechPulseApi,
    private val settings: SettingsStore,
) {
    /** Last known server preferences, available offline. */
    val cached: Flow<PreferencesDto?> = settings.preferencesCache.map { json ->
        json?.let { runCatching { AppJson.decodeFromString<PreferencesDto>(it) }.getOrNull() }
    }

    suspend fun refresh(): PreferencesDto = api.preferences().also { settings.setPreferencesCache(AppJson.encodeToString(it)) }

    suspend fun save(prefs: PreferencesDto): PreferencesDto =
        api.savePreferences(prefs).also { settings.setPreferencesCache(AppJson.encodeToString(it)) }

    suspend fun meta(): MetaDto = api.meta()
}
