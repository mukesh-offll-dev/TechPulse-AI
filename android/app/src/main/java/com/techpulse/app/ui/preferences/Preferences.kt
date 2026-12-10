package com.techpulse.app.ui.preferences

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Interests
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Topic
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.techpulse.app.data.remote.MetaDto
import com.techpulse.app.data.remote.PreferencesDto
import com.techpulse.app.data.repo.PreferencesRepository
import com.techpulse.app.push.NotificationHelper
import com.techpulse.app.ui.components.CompanyLogo
import com.techpulse.app.ui.components.EmptyState
import com.techpulse.app.ui.components.PrimaryButton
import com.techpulse.app.ui.components.SectionCard
import com.techpulse.app.ui.components.SkeletonList
import com.techpulse.app.ui.components.categoryIcon
import com.techpulse.app.ui.inbox.FilterPill
import com.techpulse.app.ui.theme.Spacing
import com.techpulse.app.ui.theme.TechPulseTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import javax.inject.Inject

data class PrefsUiState(
    val draft: PreferencesDto? = null,
    val meta: MetaDto? = null,
    val dirty: Boolean = false,
    val saving: Boolean = false,
    val offline: Boolean = false,
)

@HiltViewModel
class PreferencesViewModel @Inject constructor(private val repo: PreferencesRepository) : ViewModel() {
    private val _state = MutableStateFlow(PrefsUiState())
    val state: StateFlow<PrefsUiState> = _state.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val messages: SharedFlow<String> = _messages

    init { load() }

    fun load() = viewModelScope.launch {
        val cached = repo.cached.first()
        if (cached != null) _state.update { it.copy(draft = cached) }
        try {
            val fresh = repo.refresh()
            val meta = repo.meta()
            _state.update { if (it.dirty) it.copy(meta = meta, offline = false) else it.copy(draft = fresh, meta = meta, offline = false) }
        } catch (_: Exception) {
            _state.update { it.copy(offline = true) }
        }
    }

    fun edit(transform: (PreferencesDto) -> PreferencesDto) = _state.update { s ->
        s.draft?.let { s.copy(draft = transform(it), dirty = true) } ?: s
    }

    fun save() = viewModelScope.launch {
        val draft = _state.value.draft ?: return@launch
        _state.update { it.copy(saving = true) }
        try {
            val saved = repo.save(draft)
            _state.update { it.copy(draft = saved, dirty = false, saving = false) }
            _messages.tryEmit("Preferences saved")
        } catch (e: HttpException) {
            _state.update { it.copy(saving = false) }
            _messages.tryEmit(if (e.code() == 400) "Some values are invalid. Check quiet hours and time zone." else "Could not save (HTTP ${e.code()})")
        } catch (_: Exception) {
            _state.update { it.copy(saving = false) }
            _messages.tryEmit("You're offline. Preferences are stored on the server, so try again when connected.")
        }
    }
}

private fun <T> List<T>.toggle(v: T) = if (v in this) this - v else this + v

private fun pretty(slug: String) = slug.replace('_', ' ').replaceFirstChar { it.uppercase() }

@Composable
fun PreferencesScreen(viewModel: PreferencesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { viewModel.messages.collect { snackbar.showSnackbar(it) } }
    PreferencesContent(state, snackbar, viewModel::edit, { viewModel.save() }, { viewModel.load() })
}

/** Stateless preferences UI (also used by the screenshot tests). */
@Composable
fun PreferencesContent(
    state: PrefsUiState,
    snackbar: SnackbarHostState,
    edit: ((PreferencesDto) -> PreferencesDto) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
) {
    val tokens = TechPulseTheme.tokens
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(220.dp).background(tokens.heroWash))
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().padding(start = Spacing.gutter, end = Spacing.gutter, top = Spacing.xl, bottom = Spacing.md)) {
                Text("Preferences", style = MaterialTheme.typography.headlineLarge)
                Text("Tune what reaches you and when", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.weight(1f)) {
                val draft = state.draft
                when {
                    draft != null -> PreferencesForm(draft, state.meta, edit)
                    state.offline -> EmptyState(Icons.Outlined.CloudOff, "Preferences unavailable", "Connect to the internet to load your preferences.", "Retry" to onRetry)
                    else -> SkeletonList(rows = 4)
                }
            }
        }
        // Sticky save bar
        AnimatedVisibility(
            state.dirty,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(tokens.border))
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Unsaved changes", style = MaterialTheme.typography.titleSmall)
                        Text("Applies to future notifications", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    PrimaryButton(if (state.saving) "Saving" else "Save changes", onSave, loading = state.saving, modifier = Modifier.width(160.dp))
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (state.dirty) 84.dp else 12.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreferencesForm(p: PreferencesDto, meta: MetaDto?, edit: ((PreferencesDto) -> PreferencesDto) -> Unit) {
    val tokens = TechPulseTheme.tokens
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        // Topics
        SectionCard(title = "Topics", icon = Icons.Outlined.Topic) {
            Text("Choose what you want to hear about.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.md))
            val cats = meta?.categories?.map { it.slug to it.name } ?: p.categories.map { it to NotificationHelper.categoryLabel(it) }
            cats.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(bottom = Spacing.sm)) {
                    pair.forEach { (slug, name) ->
                        TopicCard(name, categoryIcon(slug), slug in p.categories, Modifier.weight(1f)) {
                            edit { it.copy(categories = it.categories.toggle(slug)) }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        // Companies
        if (!meta?.companies.isNullOrEmpty()) SectionCard(title = "Companies", icon = Icons.Outlined.Business) {
            Text("Tap to follow (boosts relevance), tap again to mute, once more to reset.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.md))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm), maxItemsInEachRow = 3) {
                meta?.companies?.forEach { c ->
                    val followed = c.slug in p.followedCompanies
                    val muted = c.slug in p.mutedCompanies
                    CompanyTile(c.name, followed, muted, Modifier.weight(1f)) {
                        edit {
                            when {
                                followed -> it.copy(followedCompanies = it.followedCompanies - c.slug, mutedCompanies = it.mutedCompanies + c.slug)
                                muted -> it.copy(mutedCompanies = it.mutedCompanies - c.slug)
                                else -> it.copy(followedCompanies = it.followedCompanies + c.slug)
                            }
                        }
                    }
                }
            }
        }

        // Interests
        SectionCard(title = "Interests", icon = Icons.Outlined.Interests, iconTint = tokens.accentViolet) {
            Text("Skills and topics that make an update more relevant to you.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.md))
            ChipListEditor(p.interests, "Add an interest, e.g. Kotlin") { v -> edit { it.copy(interests = v) } }
        }

        // Notifications
        SectionCard(title = "Notifications", icon = Icons.Outlined.NotificationsActive) {
            SettingLabel("Daily limit", "${p.dailyPushLimit} per day")
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(vertical = Spacing.sm)) {
                listOf(5 to "Light", 15 to "Balanced", 40 to "Everything").forEach { (v, label) ->
                    FilterPill(label, null, selected = p.dailyPushLimit == v) { edit { it.copy(dailyPushLimit = v) } }
                }
            }
            BrandSlider(p.dailyPushLimit, 0..100) { v -> edit { it.copy(dailyPushLimit = v) } }
            Text("Critical security alerts are never limited.", style = MaterialTheme.typography.bodySmall, color = tokens.textFaint)

            Divider()
            SettingLabel("Push from priority", null)
            Spacer(Modifier.height(Spacing.sm))
            Segmented(
                options = listOf("low" to "All", "normal" to "Normal+", "high" to "High+", "critical" to "Critical"),
                selected = p.pushMinPriority,
            ) { v -> edit { it.copy(pushMinPriority = v) } }
            Spacer(Modifier.height(Spacing.xs))
            Text("Lower-priority updates still arrive in your inbox, silently.", style = MaterialTheme.typography.bodySmall, color = tokens.textFaint)

            Divider()
            SettingLabel("Minimum relevance", "${p.minRelevance}")
            BrandSlider(p.minRelevance, 0..100) { v -> edit { it.copy(minRelevance = v) } }
            Text(
                when {
                    p.minRelevance >= 75 -> "Only highly relevant updates."
                    p.minRelevance >= 50 -> "A balanced feed."
                    else -> "Broad coverage, more updates."
                },
                style = MaterialTheme.typography.bodySmall, color = tokens.textFaint,
            )
        }

        // Quiet hours
        SectionCard(
            title = "Quiet hours", icon = Icons.Outlined.Bedtime, iconTint = tokens.accentViolet,
            trailing = { BrandSwitch(p.quietHours.enabled) { v -> edit { it.copy(quietHours = it.quietHours.copy(enabled = v)) } } },
        ) {
            Text("Non-critical notifications wait until quiet hours end.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AnimatedVisibility(p.quietHours.enabled, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(top = Spacing.md)) {
                    TimeTile("From", p.quietHours.start, Modifier.weight(1f)) { v -> edit { it.copy(quietHours = it.quietHours.copy(start = v)) } }
                    TimeTile("Until", p.quietHours.end, Modifier.weight(1f)) { v -> edit { it.copy(quietHours = it.quietHours.copy(end = v)) } }
                }
            }
            Spacer(Modifier.height(Spacing.md))
            BrandTextField(p.timezone, "Time zone", supporting = "For example Asia/Kolkata") { v -> edit { it.copy(timezone = v.trim()) } }
        }

        // Jobs
        val j = p.jobs
        SectionCard(
            title = "Job alerts", icon = Icons.Outlined.WorkOutline, iconTint = tokens.accentViolet,
            trailing = { BrandSwitch(j.enabled) { v -> edit { it.copy(jobs = it.jobs.copy(enabled = v)) } } },
        ) {
            Text("Openings from official company boards that match your profile.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AnimatedVisibility(j.enabled, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column {
                    SubLabel("Roles")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        (meta?.jobRoles ?: j.roles).forEach { r ->
                            FilterPill(pretty(r), null, selected = r in j.roles) { edit { it.copy(jobs = it.jobs.copy(roles = it.jobs.roles.toggle(r))) } }
                        }
                    }
                    SubLabel("Experience level")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        listOf("internship", "fresher", "graduate_program", "entry", "mid", "senior").forEach { l ->
                            FilterPill(pretty(l), null, selected = l in j.levels) { edit { it.copy(jobs = it.jobs.copy(levels = it.jobs.levels.toggle(l))) } }
                        }
                    }
                    SubLabel("Location")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        listOf("india" to "India and remote", "worldwide" to "Worldwide").forEach { (k, label) ->
                            FilterPill(label, null, selected = k in j.regions) { edit { it.copy(jobs = it.jobs.copy(regions = it.jobs.regions.toggle(k))) } }
                        }
                    }
                    SubLabel("Work mode")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        listOf("remote", "hybrid", "onsite").forEach { m ->
                            FilterPill(pretty(m), null, selected = m in j.workModes) { edit { it.copy(jobs = it.jobs.copy(workModes = it.jobs.workModes.toggle(m))) } }
                        }
                    }
                    Divider()
                    ToggleRow("Limit required experience", j.maxExperienceYears != null) { v -> edit { it.copy(jobs = it.jobs.copy(maxExperienceYears = if (v) 1 else null)) } }
                    j.maxExperienceYears?.let { years ->
                        SettingLabel("Up to", if (years == 0) "No experience" else "$years year${if (years == 1) "" else "s"}")
                        BrandSlider(years, 0..10) { v -> edit { it.copy(jobs = it.jobs.copy(maxExperienceYears = v)) } }
                    }
                    ToggleRow("Include roles with unstated level", j.includeUnknownLevel) { v -> edit { it.copy(jobs = it.jobs.copy(includeUnknownLevel = v)) } }
                    SubLabel("Must mention")
                    ChipListEditor(j.includeKeywords, "Add keyword") { v -> edit { it.copy(jobs = it.jobs.copy(includeKeywords = v)) } }
                    SubLabel("Exclude if it mentions")
                    ChipListEditor(j.excludeKeywords, "Add keyword") { v -> edit { it.copy(jobs = it.jobs.copy(excludeKeywords = v)) } }
                }
            }
        }
        Spacer(Modifier.height(120.dp))
    }
}

// ---------------------------------------------------------------- building blocks

@Composable
private fun TopicCard(name: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tokens = TechPulseTheme.tokens
    val haptics = LocalHapticFeedback.current
    val border by animateColorAsState(if (selected) tokens.accent.copy(alpha = 0.6f) else tokens.border, label = "topicBorder")
    val bg by animateColorAsState(if (selected) tokens.accent.copy(alpha = 0.09f) else MaterialTheme.colorScheme.surfaceContainer, label = "topicBg")
    Row(
        modifier
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(bg)
            .border(1.dp, border, MaterialTheme.shapes.medium)
            .clickable(role = Role.Checkbox) { haptics.performHapticFeedback(HapticFeedbackType.ToggleOn); onClick() }
            .semantics { this.selected = selected }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (selected) tokens.accent else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(
            Modifier.size(18.dp).clip(CircleShape)
                .background(if (selected) tokens.accent else Color.Transparent)
                .border(1.5.dp, if (selected) tokens.accent else tokens.borderStrong, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(12.dp), tint = Color.White) }
    }
}

@Composable
private fun CompanyTile(name: String, followed: Boolean, muted: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tokens = TechPulseTheme.tokens
    val haptics = LocalHapticFeedback.current
    val border by animateColorAsState(
        when { followed -> tokens.accent.copy(alpha = 0.6f); muted -> tokens.danger.copy(alpha = 0.35f); else -> tokens.border }, label = "coBorder",
    )
    val status = when { followed -> "Following"; muted -> "Muted"; else -> "Default" }
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(if (followed) tokens.accent.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, border, MaterialTheme.shapes.medium)
            .clickable(role = Role.Button) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); onClick() }
            .semantics { contentDescription = name; stateDescription = status }
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            CompanyLogo(name, size = 36.dp, modifier = if (muted) Modifier.clip(RoundedCornerShape(10.dp)) else Modifier)
            if (followed || muted) Box(
                Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape)
                    .background(if (followed) tokens.accent else tokens.danger)
                    .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(if (followed) Icons.Outlined.Star else Icons.Outlined.Block, null, Modifier.size(10.dp), tint = Color.White) }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (muted) tokens.textFaint else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Removable chips plus an inline "add" field. Emits the full, de-duplicated list. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipListEditor(values: List<String>, placeholder: String, onChange: (List<String>) -> Unit) {
    val tokens = TechPulseTheme.tokens
    var text by remember { mutableStateOf("") }
    val add = {
        val parts = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isNotEmpty()) onChange((values + parts).distinctBy { it.lowercase() })
        text = ""
    }
    if (values.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(bottom = Spacing.sm)) {
            values.forEach { v ->
                Row(
                    Modifier.heightIn(min = 34.dp).clip(RoundedCornerShape(50)).background(tokens.accentViolet.copy(alpha = 0.12f))
                        .border(1.dp, tokens.accentViolet.copy(alpha = 0.3f), RoundedCornerShape(50)).padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(v, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                    IconButton(onClick = { onChange(values - v) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Outlined.Close, "Remove $v", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text(placeholder, color = tokens.textFaint) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        trailingIcon = { IconButton(onClick = add, enabled = text.isNotBlank()) { Icon(Icons.Outlined.Add, "Add") } },
        shape = MaterialTheme.shapes.medium,
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun fieldColors() = TechPulseTheme.tokens.let { t ->
    OutlinedTextFieldDefaults.colors(
        focusedBorderColor = t.accent, unfocusedBorderColor = t.borderStrong,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        cursorColor = t.accent,
    )
}

@Composable
private fun BrandTextField(value: String, label: String, supporting: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        supportingText = supporting?.let { { Text(it) } }, shape = MaterialTheme.shapes.medium, colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SettingLabel(label: String, value: String?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = MaterialTheme.typography.labelLarge, color = TechPulseTheme.tokens.accent)
    }
}

@Composable
private fun SubLabel(text: String) {
    Spacer(Modifier.height(Spacing.lg))
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(Spacing.sm))
}

@Composable
private fun Divider() {
    Box(Modifier.padding(vertical = Spacing.lg).fillMaxWidth().height(1.dp).background(TechPulseTheme.tokens.border))
}

@Composable
private fun BrandSlider(value: Int, range: IntRange, onChange: (Int) -> Unit) {
    val tokens = TechPulseTheme.tokens
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.toInt()) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        colors = SliderDefaults.colors(thumbColor = tokens.accent, activeTrackColor = tokens.accent, inactiveTrackColor = tokens.borderStrong),
    )
}

@Composable
private fun BrandSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val tokens = TechPulseTheme.tokens
    val haptics = LocalHapticFeedback.current
    Switch(
        checked = checked,
        onCheckedChange = { haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff); onChange(it) },
        colors = SwitchDefaults.colors(checkedTrackColor = tokens.accent, checkedThumbColor = Color.White, uncheckedBorderColor = tokens.borderStrong),
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(Spacing.md))
        BrandSwitch(checked, onChange)
    }
}

@Composable
private fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val tokens = TechPulseTheme.tokens
    Row(
        Modifier.fillMaxWidth().height(42.dp).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainer).border(1.dp, tokens.border, MaterialTheme.shapes.small).padding(3.dp),
    ) {
        options.forEach { (value, label) ->
            val isSel = value == selected
            val bg by animateColorAsState(if (isSel) tokens.accent.copy(alpha = 0.16f) else Color.Transparent, label = "segBg")
            Box(
                Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(9.dp)).background(bg)
                    .clickable(role = Role.RadioButton) { onSelect(value) }.semantics { this.selected = isSel },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium),
                    color = if (isSel) tokens.accent else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeTile(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    val tokens = TechPulseTheme.tokens
    var open by remember { mutableStateOf(false) }
    val (h, m) = value.split(":").let { (it.getOrNull(0)?.toIntOrNull() ?: 22) to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, tokens.border, MaterialTheme.shapes.medium)
            .clickable(role = Role.Button) { open = true }
            .semantics { contentDescription = "$label $value. Change time" }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Schedule, null, Modifier.size(14.dp), tint = tokens.textFaint)
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = tokens.textFaint)
        }
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.headlineSmall)
    }
    if (open) {
        val picker = rememberTimePickerState(initialHour = h, initialMinute = m, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = { onChange("%02d:%02d".format(picker.hour, picker.minute)); open = false }) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
            title = { Text("Quiet hours ${label.lowercase()}") },
            text = {
                TimePicker(
                    state = picker,
                    colors = TimePickerDefaults.colors(selectorColor = tokens.accent, timeSelectorSelectedContainerColor = tokens.accent.copy(alpha = 0.18f)),
                )
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}
