package com.techpulse.app.ui.inbox

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import androidx.paging.insertSeparators
import androidx.paging.map
import com.techpulse.app.data.local.NotificationEntity
import com.techpulse.app.data.local.SettingsStore
import com.techpulse.app.data.repo.InboxFilter
import com.techpulse.app.data.repo.NotificationRepository
import com.techpulse.app.push.NotificationHelper
import com.techpulse.app.ui.components.BrandMark
import com.techpulse.app.ui.components.DayBucket
import com.techpulse.app.ui.components.DayHeader
import com.techpulse.app.ui.components.EmptyState
import com.techpulse.app.ui.components.NotificationCard
import com.techpulse.app.ui.components.OfflineBanner
import com.techpulse.app.ui.components.SkeletonList
import com.techpulse.app.ui.components.Wordmark
import com.techpulse.app.ui.components.categoryIcon
import com.techpulse.app.ui.components.categoryShortLabel
import com.techpulse.app.ui.components.dayBucket
import com.techpulse.app.ui.theme.Spacing
import com.techpulse.app.ui.theme.TechPulseTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A row of the inbox list: a day section header or a notification. */
sealed interface InboxRow {
    data class Header(val bucket: DayBucket) : InboxRow
    data class Item(val n: NotificationEntity) : InboxRow
}

/** Inserts Today / Yesterday / Earlier headers into a list ordered newest first. */
fun PagingData<NotificationEntity>.withDayHeaders(now: () -> Long = System::currentTimeMillis): PagingData<InboxRow> =
    map<NotificationEntity, InboxRow> { InboxRow.Item(it) }.insertSeparators { before, after ->
        val next = (after as? InboxRow.Item)?.n ?: return@insertSeparators null
        val nextBucket = dayBucket(next.createdAt, now())
        val prevBucket = (before as? InboxRow.Item)?.n?.let { dayBucket(it.createdAt, now()) }
        if (prevBucket != nextBucket) InboxRow.Header(nextBucket) else null
    }

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class InboxViewModel @Inject constructor(
    private val repo: NotificationRepository,
    settings: SettingsStore,
) : ViewModel() {
    private val _filter = MutableStateFlow(InboxFilter())
    val filter: StateFlow<InboxFilter> = _filter.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Paged list from Room with day headers; search text is debounced so typing does not thrash the query. */
    val rows: Flow<PagingData<InboxRow>> = _filter
        .debounce { if (it.query.isNullOrEmpty()) 0L else 250L }
        .distinctUntilChanged()
        .flatMapLatest { f -> repo.pager(f).map { it.withDayHeaders() } }
        .cachedIn(viewModelScope)

    val unreadCount: StateFlow<Int> = repo.unreadCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val categories: StateFlow<List<String>> = repo.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val syncError: StateFlow<String?> = settings.lastSyncError.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val hasSynced: StateFlow<Boolean> = combine(settings.lastSyncAt, settings.lastSyncError) { at, err -> at != null || err != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init { refresh() }

    fun setBookmarksOnly(value: Boolean) = _filter.update { it.copy(bookmarkedOnly = value) }
    fun setCategory(category: String?) = _filter.update { it.copy(category = if (it.category == category) null else category) }
    fun clearCategory() = _filter.update { it.copy(category = null) }
    fun toggleUnread() = _filter.update { it.copy(unreadOnly = !it.unreadOnly) }
    fun setQuery(q: String?) = _filter.update { it.copy(query = q) }

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        repo.sync()
        _refreshing.value = false
    }

    fun toggleBookmark(item: NotificationEntity) = viewModelScope.launch { repo.setBookmarked(item.id, item.bookmarkedAt == null); repo.sync() }
    fun toggleRead(item: NotificationEntity) = viewModelScope.launch { repo.setRead(item.id, item.readAt == null); repo.sync() }
    fun markAllRead() = viewModelScope.launch { repo.markAllRead(_filter.value.category); repo.sync() }
}

@Composable
fun InboxScreen(viewModel: InboxViewModel, bookmarksOnly: Boolean, onOpen: (Long) -> Unit) {
    LaunchedEffect(bookmarksOnly) { viewModel.setBookmarksOnly(bookmarksOnly) }
    if (!bookmarksOnly) RequestNotificationPermissionOnce()

    val rows = viewModel.rows.collectAsLazyPagingItems()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val unread by viewModel.unreadCount.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val syncError by viewModel.syncError.collectAsStateWithLifecycle()
    val hasSynced by viewModel.hasSynced.collectAsStateWithLifecycle()

    InboxContent(
        rows = rows,
        bookmarksOnly = bookmarksOnly,
        filter = filter,
        refreshing = refreshing,
        unread = unread,
        categories = categories,
        syncError = syncError,
        hasSynced = hasSynced,
        actions = InboxActions(
            onOpen = onOpen,
            onRefresh = { viewModel.refresh() },
            onQuery = viewModel::setQuery,
            onCategory = { c -> if (c == null) viewModel.clearCategory() else viewModel.setCategory(c) },
            onToggleUnread = viewModel::toggleUnread,
            onMarkAllRead = { viewModel.markAllRead() },
            onToggleBookmark = { viewModel.toggleBookmark(it) },
            onToggleRead = { viewModel.toggleRead(it) },
        ),
    )
}

class InboxActions(
    val onOpen: (Long) -> Unit,
    val onRefresh: () -> Unit,
    val onQuery: (String?) -> Unit,
    val onCategory: (String?) -> Unit,
    val onToggleUnread: () -> Unit,
    val onMarkAllRead: () -> Unit,
    val onToggleBookmark: (NotificationEntity) -> Unit,
    val onToggleRead: (NotificationEntity) -> Unit,
)

/** Stateless inbox UI (also used by the screenshot tests). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxContent(
    rows: LazyPagingItems<InboxRow>,
    bookmarksOnly: Boolean,
    filter: InboxFilter,
    refreshing: Boolean,
    unread: Int,
    categories: List<String>,
    syncError: String?,
    hasSynced: Boolean,
    actions: InboxActions,
) {
    var searching by rememberSaveable { mutableStateOf(filter.query != null) }
    val listState = rememberLazyListState()
    val tokens = TechPulseTheme.tokens

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(Modifier.fillMaxWidth().background(tokens.heroWash).statusBarsPadding()) {
            Column {
                InboxHeader(
                    bookmarksOnly = bookmarksOnly,
                    unread = unread,
                    searching = searching,
                    onToggleSearch = {
                        searching = !searching
                        if (!searching) actions.onQuery(null)
                    },
                    onMarkAllRead = actions.onMarkAllRead,
                )
                AnimatedVisibility(searching, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    SearchField(filter.query.orEmpty(), actions.onQuery, onClose = { searching = false; actions.onQuery(null) })
                }
                FilterRow(
                    bookmarksOnly = bookmarksOnly,
                    categories = categories,
                    filter = filter,
                    onCategory = actions.onCategory,
                    onToggleUnread = actions.onToggleUnread,
                )
            }
        }
        AnimatedVisibility(syncError != null && !refreshing) {
            OfflineBanner("Showing saved updates. Last sync failed: ${syncError.orEmpty()}", actions.onRefresh)
        }

        PullToRefreshBox(isRefreshing = refreshing, onRefresh = actions.onRefresh, modifier = Modifier.fillMaxSize()) {
            val empty = rows.itemCount == 0 && rows.loadState.refresh !is LoadState.Loading
            val filtered = filter.query != null || filter.category != null || filter.unreadOnly
            when {
                rows.itemCount == 0 && (!hasSynced || (refreshing && !empty)) -> SkeletonList()
                empty -> EmptyState(
                    icon = when {
                        bookmarksOnly -> Icons.Outlined.BookmarkBorder
                        filtered -> Icons.Outlined.SearchOff
                        else -> Icons.Outlined.Inbox
                    },
                    title = when {
                        bookmarksOnly && !filtered -> "Nothing saved yet"
                        filtered -> "No matches"
                        else -> "You're all set"
                    },
                    message = when {
                        bookmarksOnly && !filtered -> "Swipe left on any update, or tap the bookmark, to keep it here. Saved items are available offline."
                        filtered -> "Try another category, clear the unread filter or change your search."
                        else -> "New updates appear here as soon as official sources publish something relevant to you."
                    },
                    action = when {
                        filtered -> "Clear filters" to {
                            actions.onCategory(null); actions.onQuery(null); searching = false
                            if (filter.unreadOnly) actions.onToggleUnread()
                        }
                        !bookmarksOnly -> "Check for updates" to actions.onRefresh
                        else -> null
                    },
                )
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = Spacing.xxl),
                ) {
                    items(
                        count = rows.itemCount,
                        key = rows.itemKey { r -> when (r) { is InboxRow.Header -> "h-${r.bucket}"; is InboxRow.Item -> r.n.id } },
                        contentType = rows.itemContentType { r -> if (r is InboxRow.Header) 0 else 1 },
                    ) { index ->
                        when (val r = rows[index]) {
                            is InboxRow.Header -> DayHeader(r.bucket, Modifier.animateItem())
                            is InboxRow.Item -> NotificationCard(
                                item = r.n,
                                onClick = { actions.onOpen(r.n.id) },
                                onToggleBookmark = { actions.onToggleBookmark(r.n) },
                                onToggleRead = { actions.onToggleRead(r.n) },
                                modifier = Modifier.animateItem(),
                            )
                            null -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxHeader(
    bookmarksOnly: Boolean,
    unread: Int,
    searching: Boolean,
    onToggleSearch: () -> Unit,
    onMarkAllRead: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().padding(start = Spacing.gutter, end = Spacing.sm, top = Spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(size = 30.dp)
            Spacer(Modifier.width(10.dp))
            Wordmark(Modifier.weight(1f))
            IconButton(onClick = onToggleSearch) {
                Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, if (searching) "Close search" else "Search")
            }
            AnimatedVisibility(!bookmarksOnly && unread > 0, enter = fadeIn(), exit = fadeOut()) {
                IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.Confirm); onMarkAllRead() }) {
                    Icon(Icons.Outlined.DoneAll, "Mark all as read")
                }
            }
        }
        Spacer(Modifier.size(Spacing.lg))
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(end = Spacing.md)) {
            Text(
                if (bookmarksOnly) "Saved" else "Inbox",
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(Spacing.md))
            if (!bookmarksOnly) UnreadCounter(unread, Modifier.padding(bottom = 6.dp))
        }
        Text(
            when {
                bookmarksOnly -> "Your reading list, available offline"
                unread == 0 -> "You're all caught up"
                else -> "Curated from official sources for you"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = Spacing.md),
        )
    }
}

@Composable
private fun UnreadCounter(unread: Int, modifier: Modifier = Modifier) {
    val tokens = TechPulseTheme.tokens
    AnimatedContent(
        targetState = unread,
        transitionSpec = {
            if (targetState > initialState) (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
            else (slideInVertically { -it } + fadeIn()) togetherWith (slideOutVertically { it } + fadeOut())
        },
        label = "unread",
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) { count ->
        if (count > 0) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(tokens.accent.copy(alpha = 0.14f))
                    .border(1.dp, tokens.accent.copy(alpha = 0.3f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(tokens.accent))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (count > 999) "999+ new" else "$count new",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.accent,
                )
            }
        } else Spacer(Modifier.size(1.dp))
    }
}

@Composable
private fun SearchField(value: String, onChange: (String?) -> Unit, onClose: () -> Unit) {
    val tokens = TechPulseTheme.tokens
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.md)
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(tokens.card)
            .border(1.dp, tokens.borderStrong, MaterialTheme.shapes.medium)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text("Search titles, summaries, companies", style = MaterialTheme.typography.bodyMedium, color = tokens.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = value,
                onValueChange = { onChange(it) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(tokens.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Search" },
            )
        }
        if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Outlined.Close, "Clear search", Modifier.size(18.dp)) }
        else IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close search", Modifier.size(18.dp)) }
    }
}

@Composable
private fun FilterRow(
    bookmarksOnly: Boolean,
    categories: List<String>,
    filter: InboxFilter,
    onCategory: (String?) -> Unit,
    onToggleUnread: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = Spacing.lg),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        modifier = Modifier.padding(bottom = Spacing.md),
    ) {
        item(key = "all") {
            FilterPill("All", null, selected = filter.category == null) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); onCategory(null) }
        }
        if (!bookmarksOnly) item(key = "unread") {
            FilterPill("Unread", Icons.Outlined.MarkEmailUnread, selected = filter.unreadOnly) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); onToggleUnread() }
        }
        items(categories, key = { it }) { c ->
            FilterPill(categoryShortLabel(c), categoryIcon(c), selected = filter.category == c) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); onCategory(c)
            }
        }
        if (categories.isEmpty()) item(key = "hint") {
            FilterPill("Categories appear after sync", Icons.Outlined.FilterList, selected = false, enabled = false) {}
        }
    }
}

@Composable
fun FilterPill(label: String, icon: ImageVector?, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val tokens = TechPulseTheme.tokens
    val bg by animateColorAsState(if (selected) tokens.accent.copy(alpha = 0.16f) else tokens.card, label = "pillBg")
    val border by animateColorAsState(if (selected) tokens.accent.copy(alpha = 0.55f) else tokens.border, label = "pillBorder")
    val content by animateColorAsState(
        when { !enabled -> tokens.textFaint; selected -> tokens.accent; else -> MaterialTheme.colorScheme.onSurface }, label = "pillContent",
    )
    Row(
        Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(50))
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(15.dp), tint = content)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
    }
}

/** Android 13+: ask for POST_NOTIFICATIONS once, from the inbox (the user just signed in and sees why). */
@Composable
private fun RequestNotificationPermissionOnce() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!asked && !NotificationHelper.canPost(context)) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
