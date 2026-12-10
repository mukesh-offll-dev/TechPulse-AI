package com.techpulse.app.ui.detail

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stairs
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.techpulse.app.data.local.NotificationEntity
import com.techpulse.app.data.remote.JobDto
import com.techpulse.app.data.repo.NotificationRepository
import com.techpulse.app.data.repo.job
import com.techpulse.app.push.NotificationHelper
import com.techpulse.app.ui.DetailRoute
import com.techpulse.app.ui.components.BookmarkButton
import com.techpulse.app.ui.components.CategoryLabel
import com.techpulse.app.ui.components.CompanyLogo
import com.techpulse.app.ui.components.EmptyState
import com.techpulse.app.ui.components.Pill
import com.techpulse.app.ui.components.PrimaryButton
import com.techpulse.app.ui.components.SectionCard
import com.techpulse.app.ui.components.SkeletonList
import com.techpulse.app.ui.components.formatDeadline
import com.techpulse.app.ui.components.fullDate
import com.techpulse.app.ui.components.openInCustomTab
import com.techpulse.app.ui.components.priorityColor
import com.techpulse.app.ui.components.withoutEmoji
import com.techpulse.app.ui.theme.Overline
import com.techpulse.app.ui.theme.Spacing
import com.techpulse.app.ui.theme.TechPulseTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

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

@Composable
fun DetailScreen(onBack: () -> Unit, viewModel: DetailViewModel = hiltViewModel()) {
    val item by viewModel.item.collectAsStateWithLifecycle()
    val notFound by viewModel.notFound.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Opening an update clears its system notification.
    LaunchedEffect(viewModel.id) { NotificationHelper.cancel(context, viewModel.id) }

    val share: (NotificationEntity) -> Unit = { n ->
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, n.title.withoutEmoji())
            .putExtra(Intent.EXTRA_TEXT, "${n.title.withoutEmoji()}\n${n.sourceUrl}")
        context.startActivity(Intent.createChooser(send, "Share"))
    }
    DetailContent(
        item = item,
        notFound = notFound,
        onBack = onBack,
        onMarkUnread = { viewModel.markUnread(); onBack() },
        onToggleBookmark = { viewModel.toggleBookmark() },
        onShare = share,
        onOpenUrl = { openInCustomTab(context, it) },
    )
}

/** Stateless detail UI (also used by the screenshot tests). */
@Composable
fun DetailContent(
    item: NotificationEntity?,
    notFound: Boolean,
    onBack: () -> Unit,
    onMarkUnread: () -> Unit,
    onToggleBookmark: () -> Unit,
    onShare: (NotificationEntity) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val tokens = TechPulseTheme.tokens
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(260.dp).background(tokens.heroWash))
        Column(Modifier.fillMaxSize()) {
            DetailTopBar(item, onBack, onMarkUnread, onShare)
            Box(Modifier.weight(1f)) {
                when {
                    item != null -> DetailBody(item, onOpenUrl)
                    notFound -> EmptyState(
                        Icons.Outlined.ErrorOutline, "Update not available",
                        "This update could not be loaded. Check your connection and try again.",
                        "Go back" to onBack,
                    )
                    else -> SkeletonList(rows = 3)
                }
            }
            if (item != null) DetailActionBar(item, onToggleBookmark, { onShare(item) }, onOpenUrl)
        }
    }
}

@Composable
private fun DetailTopBar(item: NotificationEntity?, onBack: () -> Unit, onMarkUnread: () -> Unit, onShare: (NotificationEntity) -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
        Spacer(Modifier.weight(1f))
        if (item != null) {
            CircleIconButton(Icons.Outlined.MarkEmailUnread, "Mark as unread", onMarkUnread)
            Spacer(Modifier.width(Spacing.sm))
            CircleIconButton(Icons.Outlined.Share, "Share") { onShare(item) }
        }
    }
}

@Composable
private fun CircleIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    val tokens = TechPulseTheme.tokens
    IconButton(
        onClick = onClick,
        modifier = Modifier.padding(4.dp).size(44.dp).clip(CircleShape).background(tokens.card).border(1.dp, tokens.border, CircleShape),
    ) { Icon(icon, description, Modifier.size(20.dp)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailBody(n: NotificationEntity, openUrl: (String) -> Unit) {
    val tokens = TechPulseTheme.tokens
    val job = n.job()
    val company = n.company?.takeIf { it.isNotBlank() } ?: n.sourceName
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.gutter),
    ) {
        // Hero
        Spacer(Modifier.height(Spacing.sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CompanyLogo(company, n.sourceName, size = 48.dp, category = n.category)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Text(company, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                CategoryLabel(n.category, color = tokens.textFaint)
            }
        }
        Spacer(Modifier.height(Spacing.xl))
        Text(
            n.title.withoutEmoji(),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.md))
        Text(
            listOfNotNull(fullDate(n.publishedAt ?: n.createdAt).takeIf { it.isNotEmpty() }, n.sourceName).joinToString("   |   "),
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textFaint,
        )
        Spacer(Modifier.height(Spacing.md))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (n.priority == "critical" || n.priority == "high") {
                Pill(if (n.priority == "critical") "Critical" else "Important", priorityColor(n.priority), icon = Icons.Outlined.Flag)
            }
            Pill("Relevance ${n.relevance}", tokens.accent, icon = Icons.AutoMirrored.Outlined.TrendingUp)
            if (n.aiGenerated) Pill("AI summary", tokens.accentViolet, icon = Icons.Outlined.AutoAwesome)
            if (job != null) Pill(if (job.status == "open") "Open position" else "Closed", if (job.status == "open") tokens.success else tokens.danger)
        }

        Spacer(Modifier.height(Spacing.xxl))
        SummaryCard(n)

        if (n.highlights.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.md))
            SectionCard(title = "Key highlights", icon = Icons.Outlined.CheckCircle, iconTint = tokens.success) {
                n.highlights.forEachIndexed { i, h ->
                    Row(Modifier.padding(vertical = 5.dp)) {
                        Text(
                            "${i + 1}".padStart(2, '0'),
                            style = Overline,
                            color = tokens.accent,
                            modifier = Modifier.width(26.dp).padding(top = 3.dp),
                        )
                        Text(h.withoutEmoji(), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        n.whyItMatters?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(Spacing.md))
            SectionCard(title = "Why this matters to you", icon = Icons.Outlined.Lightbulb, iconTint = tokens.warning) {
                Text(it.withoutEmoji(), style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (job != null) {
            Spacer(Modifier.height(Spacing.md))
            JobDetails(job)
        }

        if (n.skills.isNotEmpty() || (job?.requiredSkills?.isNotEmpty() == true)) {
            Spacer(Modifier.height(Spacing.md))
            val skills = (n.skills + (job?.requiredSkills ?: emptyList())).map { it.withoutEmoji() }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
            SectionCard(title = if (job != null) "Required skills" else "Relevant skills", icon = Icons.Outlined.Psychology, iconTint = tokens.accentViolet) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    skills.forEach { SkillChip(it) }
                }
            }
        }

        n.recommendedAction?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(Spacing.md))
            SectionCard(title = "Recommended next step", icon = Icons.Outlined.Flag, iconTint = tokens.accent) {
                Text(it.withoutEmoji(), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(Spacing.lg))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(role = Role.Button) { openUrl(n.sourceUrl) }
                .padding(vertical = Spacing.md, horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(16.dp), tint = tokens.textFaint)
            Spacer(Modifier.width(Spacing.sm))
            Text(
                "Source: ${n.sourceUrl.removePrefix("https://").removePrefix("http://").substringBefore('?')}",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(Spacing.xxl))
    }
}

@Composable
private fun SummaryCard(n: NotificationEntity) {
    val tokens = TechPulseTheme.tokens
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(tokens.cardElevated)
            .border(1.dp, tokens.accentViolet.copy(alpha = 0.35f), MaterialTheme.shapes.large)
            .padding(Spacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(tokens.brandGradient),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp), tint = Color.White) }
            Spacer(Modifier.width(10.dp))
            Text(
                if (n.aiGenerated) "AI summary" else "Summary",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
        }
        Spacer(Modifier.height(Spacing.md))
        Text(n.summary.withoutEmoji(), style = MaterialTheme.typography.bodyLarge)
        if (!n.aiGenerated) {
            Spacer(Modifier.height(Spacing.sm))
            Text(
                "Extracted from the official source while AI was unavailable.",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textFaint,
            )
        }
    }
}

@Composable
private fun SkillChip(text: String) {
    val tokens = TechPulseTheme.tokens
    Text(
        text,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, tokens.border, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
private fun JobDetails(job: JobDto) {
    val tokens = TechPulseTheme.tokens
    var expanded by rememberSaveable { mutableStateOf(false) }
    val arrow by animateFloatAsState(if (expanded) 180f else 0f, label = "arrow")
    SectionCard(title = "Role overview", icon = Icons.Outlined.WorkOutline, iconTint = tokens.accentViolet) {
        Text(job.title.withoutEmoji(), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Spacing.md))
        FactGrid(
            listOf(
                Fact(Icons.Outlined.Place, "Location", job.location),
                Fact(Icons.Outlined.HomeWork, "Work mode", job.workMode?.replaceFirstChar { it.uppercase() }),
                Fact(Icons.AutoMirrored.Outlined.TrendingUp, "Experience", job.experience),
                Fact(Icons.Outlined.Stairs, "Level", job.level?.replaceFirstChar { it.uppercase() }),
            ),
        )
        job.eligibility?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(Spacing.sm))
            FactTile(Fact(Icons.Outlined.School, "Eligibility", it), Modifier.fillMaxWidth())
        }
        formatDeadline(job.deadline)?.let {
            Spacer(Modifier.height(Spacing.sm))
            FactTile(Fact(Icons.Outlined.Event, "Apply by", it), Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(Spacing.sm))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (expanded) "Fewer details" else "More details", style = MaterialTheme.typography.labelLarge, color = tokens.accent, modifier = Modifier.weight(1f))
            Icon(Icons.Outlined.ExpandMore, null, Modifier.rotate(arrow), tint = tokens.accent)
        }
        AnimatedVisibility(expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column {
                FactTile(Fact(Icons.Outlined.Badge, "Employment type", job.employmentType), Modifier.fillMaxWidth())
                Spacer(Modifier.height(Spacing.sm))
                FactTile(Fact(Icons.Outlined.WorkOutline, "Official job ID", job.officialJobId), Modifier.fillMaxWidth())
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    "Details not stated in the official posting are shown as Not specified. Nothing is guessed.",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textFaint,
                )
            }
        }
        if (job.status != "open") {
            Spacer(Modifier.height(Spacing.sm))
            Text("This opening is no longer listed by the company.", color = tokens.danger, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private data class Fact(val icon: ImageVector, val label: String, val value: String?)

@Composable
private fun FactGrid(facts: List<Fact>) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        facts.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                pair.forEach { FactTile(it, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FactTile(fact: Fact, modifier: Modifier = Modifier) {
    val tokens = TechPulseTheme.tokens
    Column(
        modifier
            .heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(fact.icon, null, Modifier.size(14.dp), tint = tokens.textFaint)
            Spacer(Modifier.width(6.dp))
            Text(fact.label, style = MaterialTheme.typography.labelMedium, color = tokens.textFaint)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            fact.value?.withoutEmoji()?.takeIf { it.isNotBlank() } ?: "Not specified",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (fact.value != null) FontWeight.Medium else FontWeight.Normal),
            color = if (fact.value != null) MaterialTheme.colorScheme.onSurface else tokens.textFaint,
        )
    }
}

@Composable
private fun DetailActionBar(n: NotificationEntity, onToggleBookmark: () -> Unit, onShare: () -> Unit, openUrl: (String) -> Unit) {
    val tokens = TechPulseTheme.tokens
    val haptics = LocalHapticFeedback.current
    val job = n.job()
    val applyUrl = job?.applyUrl?.takeIf { job.status == "open" }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(tokens.border))
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(52.dp).clip(MaterialTheme.shapes.medium).background(tokens.card).border(1.dp, tokens.borderStrong, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                BookmarkButton(n.bookmarkedAt != null, {
                    haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                    onToggleBookmark()
                })
            }
            Spacer(Modifier.width(Spacing.md))
            PrimaryButton(
                text = if (applyUrl != null) "Apply now" else "Read official source",
                icon = if (applyUrl != null) Icons.Outlined.WorkOutline else Icons.AutoMirrored.Outlined.OpenInNew,
                onClick = { openUrl(applyUrl ?: n.sourceUrl) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}
