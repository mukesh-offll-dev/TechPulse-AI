package com.techpulse.app.ui.auth

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuthException
import com.techpulse.app.data.repo.AuthRepository
import com.techpulse.app.data.repo.SessionState
import com.techpulse.app.ui.components.BrandMark
import com.techpulse.app.ui.components.PrimaryButton
import com.techpulse.app.ui.components.SecondaryButton
import com.techpulse.app.ui.theme.Spacing
import com.techpulse.app.ui.theme.TechPulseTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

const val TAGLINE = "Stay informed. Stay skilled. Stay ahead."

data class AuthUiState(val busy: Boolean = false, val error: String? = null, val info: String? = null)

@HiltViewModel
class AuthViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()
    val firebaseConfigured get() = auth.firebaseConfigured
    val googleConfigured get() = auth.googleSignInConfigured

    private fun run(block: suspend () -> Unit) = viewModelScope.launch {
        _state.value = AuthUiState(busy = true)
        _state.value = try {
            block(); AuthUiState()
        } catch (_: GetCredentialCancellationException) {
            AuthUiState()
        } catch (e: FirebaseAuthException) {
            AuthUiState(error = friendly(e.errorCode, e.message))
        } catch (e: Exception) {
            AuthUiState(error = e.message ?: "Something went wrong")
        }
    }

    fun signIn(email: String, password: String) = run { auth.signInWithEmail(email, password) }
    fun register(email: String, password: String) = run { auth.register(email, password) }
    fun google(context: Context) = run { auth.signInWithGoogle(context) }
    fun reset(email: String) = viewModelScope.launch {
        runCatching { auth.sendPasswordReset(email) }
            .onSuccess { _state.value = AuthUiState(info = "Password reset email sent. Check your inbox.") }
            .onFailure { _state.value = AuthUiState(error = it.message) }
    }

    private fun friendly(code: String, fallback: String?) = when (code) {
        "ERROR_INVALID_EMAIL" -> "That email address looks invalid."
        "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_USER_NOT_FOUND" -> "Email or password is incorrect."
        "ERROR_EMAIL_ALREADY_IN_USE" -> "An account already exists for this email."
        "ERROR_WEAK_PASSWORD" -> "Use at least 8 characters."
        "ERROR_TOO_MANY_REQUESTS" -> "Too many attempts. Try again later."
        "ERROR_NETWORK_REQUEST_FAILED" -> "No internet connection."
        else -> fallback ?: "Sign-in failed"
    }
}

// ---------------------------------------------------------------- onboarding

private data class IntroPage(val icon: ImageVector, val kicker: String, val title: String, val body: String, val points: List<Pair<ImageVector, String>>)

private val INTRO = listOf(
    IntroPage(
        Icons.Outlined.NotificationsActive, "Stay informed", "Only what matters,\nfrom official sources",
        "Releases, research and security advisories from OpenAI, Google, AWS, Microsoft, NVIDIA, GitHub and more.",
        listOf(Icons.Outlined.Shield to "Verified, official sources only", Icons.Outlined.NotificationsActive to "Smart alerts with quiet hours"),
    ),
    IntroPage(
        Icons.Outlined.Psychology, "Stay skilled", "Understand every update\nin seconds",
        "Concise AI summaries with key highlights, why it matters to you and the skills worth learning next.",
        listOf(Icons.Outlined.AutoAwesome to "AI summaries, grounded in the source", Icons.Outlined.Psychology to "Skills and next steps for you"),
    ),
    IntroPage(
        Icons.Outlined.WorkOutline, "Stay ahead", "Opportunities that\nfit your profile",
        "Jobs and internships matched to your role, level and location, straight from official company boards.",
        listOf(Icons.Outlined.WorkOutline to "Fresher and entry-level matching", Icons.Outlined.Info to "No guessed details, ever"),
    ),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OnboardingScreen(onFinish: () -> Unit) {
    val pager = rememberPagerState { INTRO.size }
    val scope = rememberCoroutineScope()
    val tokens = TechPulseTheme.tokens
    val last = pager.currentPage == INTRO.lastIndex
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(420.dp).background(tokens.heroWash))
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = Spacing.gutter, end = Spacing.sm, top = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                BrandMark(size = 28.dp)
                Spacer(Modifier.width(10.dp))
                Text("TechPulse AI", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (!last) TextButton(onClick = onFinish) { Text("Skip", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page -> IntroPageView(INTRO[page]) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.gutter, vertical = Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    repeat(INTRO.size) { i ->
                        val active = i == pager.currentPage
                        val w by animateDpAsState(if (active) 22.dp else 7.dp, label = "dot")
                        val c by animateColorAsState(if (active) tokens.accent else tokens.borderStrong, label = "dotColor")
                        Box(Modifier.height(7.dp).width(w).clip(RoundedCornerShape(50)).background(c))
                    }
                }
                PrimaryButton(
                    text = if (last) "Get started" else "Continue",
                    onClick = { if (last) onFinish() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                    modifier = Modifier.widthIn(min = 150.dp),
                )
            }
        }
    }
}

@Composable
private fun IntroPageView(page: IntroPage) {
    val tokens = TechPulseTheme.tokens
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 560.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.gutter),
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(if (compact) 88.dp else 120.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background(tokens.accent.copy(alpha = 0.06f)))
                Box(Modifier.fillMaxSize(0.72f).clip(CircleShape).background(tokens.accent.copy(alpha = 0.10f)))
                Box(
                    Modifier.fillMaxSize(0.46f).clip(RoundedCornerShape(16.dp)).background(tokens.brandGradient),
                    contentAlignment = Alignment.Center,
                ) { Icon(page.icon, null, Modifier.size(if (compact) 22.dp else 28.dp), tint = Color.White) }
            }
            Spacer(Modifier.height(if (compact) Spacing.xl else Spacing.xxxl))
            Text(page.kicker.uppercase(), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp), color = tokens.accent)
            Spacer(Modifier.height(Spacing.sm))
            Text(page.title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Spacing.md))
            Text(page.body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.xxl))
            page.points.forEach { (icon, text) ->
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(tokens.card).border(1.dp, tokens.border, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(16.dp), tint = tokens.accent)
                    }
                    Spacer(Modifier.width(Spacing.md))
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- authentication

@Composable
fun AuthScreen(viewModel: AuthViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    AuthContent(
        state = state,
        firebaseConfigured = viewModel.firebaseConfigured,
        googleConfigured = viewModel.googleConfigured,
        onSignIn = viewModel::signIn,
        onRegister = viewModel::register,
        onReset = viewModel::reset,
        onGoogle = { viewModel.google(context) },
    )
}

/** Stateless sign-in UI (also used by the screenshot tests). */
@Composable
fun AuthContent(
    state: AuthUiState,
    firebaseConfigured: Boolean,
    googleConfigured: Boolean,
    onSignIn: (String, String) -> Unit,
    onRegister: (String, String) -> Unit,
    onReset: (String) -> Unit,
    onGoogle: () -> Unit,
) {
    val tokens = TechPulseTheme.tokens
    val focus = LocalFocusManager.current
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var registering by rememberSaveable { mutableStateOf(false) }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val canSubmit = !state.busy && email.isNotBlank() && password.length >= 6
    val submit = { focus.clearFocus(); if (registering) onRegister(email.trim(), password) else onSignIn(email.trim(), password) }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(360.dp).background(tokens.heroWash))
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.xxl),
        ) {
            Spacer(Modifier.height(56.dp))
            BrandMark(size = 52.dp)
            Spacer(Modifier.height(Spacing.xxl))
            Text("TechPulse AI", style = MaterialTheme.typography.displaySmall, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Spacing.sm))
            Text(
                TAGLINE,
                style = MaterialTheme.typography.titleMedium.merge(TextStyle(brush = tokens.brandGradient)),
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                "Personal technology intelligence: official updates, AI summaries and matching jobs.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(36.dp))

            if (!firebaseConfigured) {
                Notice(Icons.Outlined.Info, "Firebase is not configured in this build. Add app/google-services.json and rebuild (see docs/FIREBASE.md).", tokens.warning)
                return@Column
            }

            ModeSwitch(registering) { registering = it }
            Spacer(Modifier.height(Spacing.xl))
            AuthField(
                value = email, onChange = { email = it }, label = "Email", icon = Icons.Outlined.AlternateEmail,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            Spacer(Modifier.height(Spacing.md))
            AuthField(
                value = password, onChange = { password = it }, label = "Password", icon = Icons.Outlined.Lock,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                actions = KeyboardActions(onDone = { if (canSubmit) submit() }),
                visual = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (showPassword) "Hide password" else "Show password")
                    }
                },
                supporting = if (registering) "At least 8 characters. You will verify your email before signing in." else null,
            )
            AnimatedVisibility(state.error != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Notice(Icons.Outlined.ErrorOutline, state.error.orEmpty(), tokens.danger, Modifier.padding(top = Spacing.md))
            }
            AnimatedVisibility(state.info != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Notice(Icons.Outlined.MarkEmailRead, state.info.orEmpty(), tokens.success, Modifier.padding(top = Spacing.md))
            }
            Spacer(Modifier.height(Spacing.xl))
            PrimaryButton(
                text = if (registering) "Create account" else "Sign in",
                onClick = submit,
                enabled = canSubmit,
                loading = state.busy,
                modifier = Modifier.fillMaxWidth(),
            )
            AnimatedVisibility(!registering) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    TextButton(onClick = { onReset(email.trim()) }, enabled = email.isNotBlank() && !state.busy) { Text("Forgot password?") }
                }
            }
            if (googleConfigured) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = Spacing.lg)) {
                    Box(Modifier.weight(1f).height(1.dp).background(tokens.border))
                    Text("  or  ", style = MaterialTheme.typography.labelMedium, color = tokens.textFaint)
                    Box(Modifier.weight(1f).height(1.dp).background(tokens.border))
                }
                GoogleButton(enabled = !state.busy, onClick = onGoogle)
            }
            Spacer(Modifier.height(Spacing.xxl))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Shield, null, Modifier.size(14.dp), tint = tokens.textFaint)
                Spacer(Modifier.width(6.dp))
                Text("Private by design. Access is limited to approved accounts.", style = MaterialTheme.typography.labelSmall, color = tokens.textFaint, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(Spacing.xxl))
        }
    }
}

@Composable
private fun ModeSwitch(registering: Boolean, onChange: (Boolean) -> Unit) {
    val tokens = TechPulseTheme.tokens
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, tokens.border, MaterialTheme.shapes.medium)
            .padding(4.dp),
    ) {
        listOf(false to "Sign in", true to "Create account").forEach { (value, label) ->
            val selected = registering == value
            val bg by animateColorAsState(if (selected) tokens.cardElevated else Color.Transparent, label = "seg")
            val fg by animateColorAsState(if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, label = "segText")
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .then(if (selected) Modifier.border(1.dp, tokens.borderStrong, RoundedCornerShape(12.dp)) else Modifier)
                    .clickable(role = Role.Tab) { onChange(value) }
                    .semantics { this.selected = selected },
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.labelLarge, color = fg) }
        }
    }
}

@Composable
private fun AuthField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    icon: ImageVector,
    keyboard: KeyboardOptions,
    actions: KeyboardActions = KeyboardActions.Default,
    visual: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    supporting: String? = null,
) {
    val tokens = TechPulseTheme.tokens
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        leadingIcon = { Icon(icon, null, Modifier.size(20.dp)) },
        trailingIcon = trailing,
        visualTransformation = visual,
        keyboardOptions = keyboard,
        keyboardActions = actions,
        supportingText = supporting?.let { { Text(it) } },
        shape = MaterialTheme.shapes.medium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = tokens.accent,
            unfocusedBorderColor = tokens.borderStrong,
            focusedContainerColor = tokens.card,
            unfocusedContainerColor = tokens.card,
            focusedLeadingIconColor = tokens.accent,
            cursorColor = tokens.accent,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Notice(icon: ImageVector, text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.28f), MaterialTheme.shapes.medium)
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = color)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Neutral Google button: a lettermark instead of reproducing Google's logo artwork. */
@Composable
private fun GoogleButton(enabled: Boolean, onClick: () -> Unit) {
    val tokens = TechPulseTheme.tokens
    Box(Modifier.fillMaxWidth()) {
        SecondaryButton(text = "Continue with Google", onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp))
        Box(
            Modifier.align(Alignment.CenterStart).padding(start = Spacing.lg).size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).border(1.dp, tokens.border, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("G", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = tokens.accent) }
    }
}

// ---------------------------------------------------------------- rejected (unverified email / not allowed)

@HiltViewModel
class RejectedViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    fun recheck() = viewModelScope.launch { auth.reloadUser() }
    fun signOut() = viewModelScope.launch { auth.signOut() }
}

/** Shown when Firebase sign-in worked but the backend refused the account (unverified email / allowlist). */
@Composable
fun RejectedScreen(state: SessionState.Rejected, viewModel: RejectedViewModel = hiltViewModel()) {
    val tokens = TechPulseTheme.tokens
    val unverified = !state.user.emailVerified
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(360.dp).background(tokens.heroWash))
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(Spacing.xxl),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background((if (unverified) tokens.accent else tokens.warning).copy(alpha = 0.08f)))
                Box(
                    Modifier.size(64.dp).clip(CircleShape).background((if (unverified) tokens.accent else tokens.warning).copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(if (unverified) Icons.Outlined.MarkEmailRead else Icons.Outlined.Shield, null, Modifier.size(30.dp), tint = if (unverified) tokens.accent else tokens.warning) }
            }
            Spacer(Modifier.height(Spacing.xl))
            AnimatedContent(unverified, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "rejectedTitle") { u ->
                Text(if (u) "Verify your email" else "Access not enabled", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(state.user.email ?: "Your account", style = MaterialTheme.typography.titleSmall, color = tokens.accent)
            Spacer(Modifier.height(Spacing.md))
            Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 360.dp))
            Spacer(Modifier.height(Spacing.xxl))
            if (unverified) PrimaryButton("I've verified my email", viewModel::recheck, Modifier.fillMaxWidth())
            Spacer(Modifier.height(Spacing.sm))
            TextButton(onClick = viewModel::signOut) { Text("Use a different account") }
        }
    }
}
