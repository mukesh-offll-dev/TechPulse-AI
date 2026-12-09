package com.techpulse.app.ui.preferences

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.techpulse.app.data.remote.MetaDto
import com.techpulse.app.data.remote.PreferencesDto
import com.techpulse.app.data.repo.PreferencesRepository
import com.techpulse.app.ui.components.EmptyState
import com.techpulse.app.ui.components.SkeletonList
import com.techpulse.app.ui.theme.MonoLabel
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
            _messages.tryEmit(if (e.code() == 400) "Some values are invalid. Check times (HH:mm) and timezone." else "Could not save (HTTP ${e.code()})")
        } catch (_: Exception) {
            _state.update { it.copy(saving = false) }
            _messages.tryEmit("You're offline. Preferences are saved on the server, so try again when connected.")
        }
    }
}

private fun <T> List<T>.toggle(v: T) = if (v in this) this - v else this + v

private fun pretty(slug: String) = slug.replace('_', ' ').replaceFirstChar { it.uppercase() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreferencesScreen(viewModel: PreferencesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { viewModel.messages.collect { snackbar.showSnackbar(it) } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Preferences") },
                actions = {
                    if (state.dirty) Button(onClick = viewModel::save, enabled = !state.saving, modifier = Modifier.padding(end = 12.dp)) {
                        Text(if (state.saving) "Saving…" else "Save")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val draft = state.draft
            when {
                draft != null -> PreferencesForm(draft, state.meta, viewModel::edit)
                state.offline -> EmptyState(Icons.Outlined.CloudOff, "Preferences unavailable", "Connect to the internet to load your preferences.", "Retry" to { viewModel.load(); Unit })
                else -> SkeletonList(rows = 4)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun PreferencesForm(p: PreferencesDto, meta: MetaDto?, edit: ((PreferencesDto) -> PreferencesDto) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Header("Categories")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (meta?.categories?.map { it.slug to it.name } ?: p.categories.map { it to pretty(it) }).forEach { (slug, name) ->
                FilterChip(selected = slug in p.categories, onClick = { edit { it.copy(categories = it.categories.toggle(slug)) } }, label = { Text(name) })
            }
        }

        Header("Companies")
        Text("Tap once to follow (boost), twice to mute, again to reset.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            meta?.companies?.forEach { c ->
                val followed = c.slug in p.followedCompanies
                val muted = c.slug in p.mutedCompanies
                FilterChip(
                    selected = followed || muted,
                    onClick = {
                        edit {
                            when {
                                followed -> it.copy(followedCompanies = it.followedCompanies - c.slug, mutedCompanies = it.mutedCompanies + c.slug)
                                muted -> it.copy(mutedCompanies = it.mutedCompanies - c.slug)
                                else -> it.copy(followedCompanies = it.followedCompanies + c.slug)
                            }
                        }
                    },
                    label = { Text(when { followed -> "★ ${c.name}"; muted -> "✕ ${c.name}"; else -> c.name }) },
                )
            }
        }

        Header("Interests")
        ListField("Skills and topics (comma separated)", p.interests) { v -> edit { it.copy(interests = v) } }

        Header("Notifications")
        LabeledSlider("Minimum relevance", p.minRelevance, 0..100) { v -> edit { it.copy(minRelevance = v) } }
        Text("Push for priority", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        val priorities = listOf("low", "normal", "high", "critical")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            priorities.forEachIndexed { i, pr ->
                SegmentedButton(
                    selected = p.pushMinPriority == pr,
                    onClick = { edit { it.copy(pushMinPriority = pr) } },
                    shape = SegmentedButtonDefaults.itemShape(i, priorities.size),
                ) { Text(pretty(pr) + if (pr != "critical") "+" else "") }
            }
        }
        Spacer(Modifier.height(12.dp))
        LabeledSlider("Daily push limit", p.dailyPushLimit, 0..100) { v -> edit { it.copy(dailyPushLimit = v) } }
        SwitchRow("Quiet hours", p.quietHours.enabled) { v -> edit { it.copy(quietHours = it.quietHours.copy(enabled = v)) } }
        if (p.quietHours.enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("From", p.quietHours.start, Modifier.weight(1f)) { v -> edit { it.copy(quietHours = it.quietHours.copy(start = v)) } }
                TimeField("To", p.quietHours.end, Modifier.weight(1f)) { v -> edit { it.copy(quietHours = it.quietHours.copy(end = v)) } }
            }
            Text("Critical alerts still come through.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(p.timezone, { v -> edit { it.copy(timezone = v.trim()) } }, label = { Text("Time zone (e.g. Asia/Kolkata)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

        Header("Job alerts")
        val j = p.jobs
        SwitchRow("Notify me about matching jobs", j.enabled) { v -> edit { it.copy(jobs = it.jobs.copy(enabled = v)) } }
        if (j.enabled) {
            SubHeader("Roles")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (meta?.jobRoles ?: j.roles).forEach { r ->
                    FilterChip(selected = r in j.roles, onClick = { edit { it.copy(jobs = it.jobs.copy(roles = it.jobs.roles.toggle(r))) } }, label = { Text(pretty(r)) })
                }
            }
            SubHeader("Levels")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("internship", "fresher", "graduate_program", "entry", "mid", "senior").forEach { l ->
                    FilterChip(selected = l in j.levels, onClick = { edit { it.copy(jobs = it.jobs.copy(levels = it.jobs.levels.toggle(l))) } }, label = { Text(pretty(l)) })
                }
            }
            SubHeader("Where")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("india" to "India (and remote)", "worldwide" to "Worldwide").forEach { (k, label) ->
                    FilterChip(selected = k in j.regions, onClick = { edit { it.copy(jobs = it.jobs.copy(regions = it.jobs.regions.toggle(k))) } }, label = { Text(label) })
                }
                listOf("remote", "hybrid", "onsite").forEach { m ->
                    FilterChip(selected = m in j.workModes, onClick = { edit { it.copy(jobs = it.jobs.copy(workModes = it.jobs.workModes.toggle(m))) } }, label = { Text(pretty(m)) })
                }
            }
            Spacer(Modifier.height(8.dp))
            SwitchRow("Limit required experience", j.maxExperienceYears != null) { v -> edit { it.copy(jobs = it.jobs.copy(maxExperienceYears = if (v) 1 else null)) } }
            j.maxExperienceYears?.let { years ->
                LabeledSlider("At most $years year(s) required", years, 0..10, showValue = false) { v -> edit { it.copy(jobs = it.jobs.copy(maxExperienceYears = v)) } }
            }
            SwitchRow("Include roles with unstated seniority", j.includeUnknownLevel) { v -> edit { it.copy(jobs = it.jobs.copy(includeUnknownLevel = v)) } }
            ListField("Must mention (comma separated)", j.includeKeywords) { v -> edit { it.copy(jobs = it.jobs.copy(includeKeywords = v)) } }
            Spacer(Modifier.height(8.dp))
            ListField("Exclude if mentions", j.excludeKeywords) { v -> edit { it.copy(jobs = it.jobs.copy(excludeKeywords = v)) } }
        }
        Spacer(Modifier.height(48.dp))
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

@Composable
private fun SubHeader(text: String) {
    Spacer(Modifier.height(10.dp))
    Text(text, style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun LabeledSlider(label: String, value: Int, range: IntRange, showValue: Boolean = true, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        if (showValue) Text(value.toString(), style = MonoLabel)
    }
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.toInt()) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
    )
}

/** Comma-separated list editor that keeps the raw text while typing. */
@Composable
private fun ListField(label: String, values: List<String>, onChange: (List<String>) -> Unit) {
    var text by remember(values.joinToString()) { mutableStateOf(values.joinToString(", ")) }
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t; onChange(t.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()) },
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun TimeField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    val valid = Regex("^([01]\\d|2[0-3]):[0-5]\\d$").matches(value)
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.take(5)) }, label = { Text(label) }, singleLine = true,
        isError = !valid, supportingText = { if (!valid) Text("HH:mm") }, modifier = modifier,
    )
}
