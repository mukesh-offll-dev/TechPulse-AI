package com.techpulse.app.ui.detail

import android.content.Intent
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.toRoute
import com.techpulse.app.data.local.NotificationEntity
import com.techpulse.app.data.remote.JobDto
import com.techpulse.app.data.repo.NotificationRepository
import com.techpulse.app.data.repo.job
import com.techpulse.app.push.NotificationHelper
import com.techpulse.app.ui.DetailRoute
import com.techpulse.app.ui.components.SkeletonList
import com.techpulse.app.ui.components.Tag
import com.techpulse.app.ui.components.openInCustomTab
import com.techpulse.app.ui.components.priorityColor
import com.techpulse.app.ui.components.relativeTime
import com.techpulse.app.ui.theme.MonoLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface DetailState {
    data object Loading : DetailState
    data object NotFound : DetailState
    data class Ready(val item: NotificationEntity) : DetailState
}

@HiltViewModel
class DetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: NotificationRepository,
) : ViewModel() {
    val id: Long = savedState.toRoute<DetailRoute>().id
    private val missing = MutableStateFlow(false)
    val notFound: StateFlow<Boolean> = missing.asStateFlow()
    val item: StateFlow<NotificationEntity?> = repo.observe(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            // A push can open the app before the next sync: fetch this one notification if it is not cached yet.
            val local = repo.observe(id).first() ?: repo.fetchOne(id)
            if (local == null) missing.value = true
            else if (local.readAt == null) { repo.setRead(id, true); repo.sync() }
        }
    }

    fun toggleBookmark() = viewModelScope.launch { item.value?.let { repo.setBookmarked(id, it.bookmarkedAt == null); repo.sync() } }
    fun markUnread() = viewModelScope.launch { repo.setRead(id, false); repo.sync() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(onBack: () -> Unit, viewModel: DetailViewModel = hiltViewModel()) {
    val item by viewModel.item.collectAsStateWithLifecycle()
    val notFound by viewModel.notFound.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Opening an update clears its system notification.
    androidx.compose.runtime.LaunchedEffect(viewModel.id) { NotificationHelper.cancel(context, viewModel.id) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    item?.let { n ->
                        IconButton(onClick = viewModel::markUnread) { Icon(Icons.Outlined.MarkEmailUnread, "Mark as unread") }
                        IconButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, n.title)
                                .putExtra(Intent.EXTRA_TEXT, "${n.title}\n${n.sourceUrl}")
                            context.startActivity(Intent.createChooser(send, "Share"))
                        }) { Icon(Icons.Outlined.Share, "Share") }
                        IconButton(onClick = viewModel::toggleBookmark) {
                            Icon(
                                if (n.bookmarkedAt != null) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                if (n.bookmarkedAt != null) "Remove bookmark" else "Bookmark",
                                tint = if (n.bookmarkedAt != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val n = item
            when {
                n != null -> DetailContent(n) { openInCustomTab(context, it) }
                notFound -> com.techpulse.app.ui.components.EmptyState(
                    Icons.Outlined.ErrorOutline, "Not available", "This update could not be loaded. Check your connection and try again.",
                )
                else -> SkeletonList(rows = 3)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailContent(n: NotificationEntity, openUrl: (String) -> Unit) {
    val job = n.job()
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Text(
            listOfNotNull(n.company?.uppercase(), NotificationHelper.categoryLabel(n.category).uppercase(), relativeTime(n.publishedAt ?: n.createdAt))
                .joinToString("  ·  "),
            style = MonoLabel,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Text(n.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Tag(n.priority.uppercase(), priorityColor(n.priority))
            Tag("RELEVANCE ${n.relevance}", MaterialTheme.colorScheme.primary)
            if (job != null) Tag(job.status.uppercase(), if (job.status == "open") MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(20.dp))
        Section(if (n.aiGenerated) "AI summary" else "Summary") {
            Text(n.summary, style = MaterialTheme.typography.bodyLarge)
            if (!n.aiGenerated) {
                Spacer(Modifier.height(6.dp))
                Text("Extracted from the source (AI was unavailable).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (n.highlights.isNotEmpty()) Section("Key highlights") {
            n.highlights.forEach { h ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text("•", color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(16.dp))
                    Text(h, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        n.whyItMatters?.let { Section("Why it matters") { Text(it, style = MaterialTheme.typography.bodyMedium) } }

        if (job != null) JobSection(job, openUrl)

        if (n.skills.isNotEmpty()) Section("Relevant skills") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                n.skills.forEach { AssistChip(onClick = {}, label = { Text(it) }) }
            }
        }
        n.recommendedAction?.let { Section("Recommended action") { Text(it, style = MaterialTheme.typography.bodyMedium) } }

        Spacer(Modifier.height(20.dp))
        OutlinedButton(onClick = { openUrl(n.sourceUrl) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null)
            Spacer(Modifier.width(8.dp))
            Text("Open official source · ${n.sourceName}")
        }
        Spacer(Modifier.height(32.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JobSection(job: JobDto, openUrl: (String) -> Unit) {
    Section("Job details") {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Fact("Role", job.title)
                Fact("Company", job.company)
                Fact("Official job ID", job.officialJobId)
                Fact("Location", job.location)
                Fact("Work mode", job.workMode?.replaceFirstChar { it.uppercase() })
                Fact("Employment", job.employmentType)
                Fact("Level", job.level?.replaceFirstChar { it.uppercase() })
                Fact("Experience", job.experience)
                Fact("Eligibility", job.eligibility)
                Fact("Deadline", job.deadline)
                if (job.requiredSkills.isNotEmpty()) Fact("Required skills", job.requiredSkills.joinToString(", "))
                Text(
                    "Fields not stated in the official posting are shown as “Not specified”.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        if (job.applyUrl != null && job.status == "open") {
            Spacer(Modifier.height(12.dp))
            Button(onClick = { openUrl(job.applyUrl) }, modifier = Modifier.fillMaxWidth()) { Text("Apply on official site") }
        } else if (job.status != "open") {
            Spacer(Modifier.height(8.dp))
            Text("This opening is no longer listed by the company.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Fact(label: String, value: String?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(120.dp))
        Text(value ?: "Not specified", style = MaterialTheme.typography.bodyMedium, color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Spacer(Modifier.height(8.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(Modifier.height(14.dp))
    Text(title.uppercase(), style = MonoLabel, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(8.dp))
    content()
    Spacer(Modifier.height(8.dp))
}
