package com.techpulse.app.ui.inbox

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.techpulse.app.data.local.NotificationEntity
import com.techpulse.app.data.local.SettingsStore
import com.techpulse.app.data.repo.InboxFilter
import com.techpulse.app.data.repo.NotificationRepository
import com.techpulse.app.push.NotificationHelper
import com.techpulse.app.ui.components.EmptyState
import com.techpulse.app.ui.components.NotificationCard
import com.techpulse.app.ui.components.OfflineBanner
import com.techpulse.app.ui.components.SkeletonList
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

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

    /** Paged list from Room; search text is debounced so typing does not thrash the query. */
    val items: Flow<PagingData<NotificationEntity>> = _filter
        .debounce { if (it.query.isNullOrEmpty()) 0L else 250L }
        .distinctUntilChanged()
        .flatMapLatest { repo.pager(it) }
        .cachedIn(viewModelScope)

    val unreadCount: StateFlow<Int> = repo.unreadCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val categories: StateFlow<List<String>> = repo.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val syncError: StateFlow<String?> = settings.lastSyncError.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val hasSynced: StateFlow<Boolean> = combine(settings.lastSyncAt, settings.lastSyncError) { at, err -> at != null || err != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init { refresh() }

    fun setBookmarksOnly(value: Boolean) = _filter.update { it.copy(bookmarkedOnly = value) }
    fun setCategory(category: String?) = _filter.update { it.copy(category = if (it.category == category) null else category) }
    fun toggleUnread() = _filter.update { it.copy(unreadOnly = !it.unreadOnly) }
    fun setQuery(q: String?) = _filter.update { it.copy(query = q) }

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        repo.sync()
        _refreshing.value = false
    }

    fun toggleBookmark(item: NotificationEntity) = viewModelScope.launch { repo.setBookmarked(item.id, item.bookmarkedAt == null) }
    fun markAllRead() = viewModelScope.launch { repo.markAllRead(_filter.value.category); repo.sync() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(viewModel: InboxViewModel, bookmarksOnly: Boolean, onOpen: (Long) -> Unit) {
    LaunchedEffect(bookmarksOnly) { viewModel.setBookmarksOnly(bookmarksOnly) }
    if (!bookmarksOnly) RequestNotificationPermissionOnce()

    val items = viewModel.items.collectAsLazyPagingItems()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val unread by viewModel.unreadCount.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val syncError by viewModel.syncError.collectAsStateWithLifecycle()
    val hasSynced by viewModel.hasSynced.collectAsStateWithLifecycle()
    var searching by rememberSaveable { mutableStateOf(false) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text(if (bookmarksOnly) "Saved" else "Inbox")
                        if (!bookmarksOnly) {
                            Text(
                                if (unread == 0) "All caught up" else "$unread unread",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { searching = !searching; if (!searching) viewModel.setQuery(null) }) {
                        Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, if (searching) "Close search" else "Search")
                    }
                    if (!bookmarksOnly && unread > 0) {
                        IconButton(onClick = viewModel::markAllRead) { Icon(Icons.Outlined.DoneAll, "Mark all as read") }
                    }
                },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            AnimatedVisibility(searching) {
                OutlinedTextField(
                    value = filter.query.orEmpty(),
                    onValueChange = { viewModel.setQuery(it) },
                    placeholder = { Text("Search titles, summaries, companies") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                if (!bookmarksOnly) {
                    item {
                        FilterChip(selected = filter.unreadOnly, onClick = viewModel::toggleUnread, label = { Text("Unread") }, modifier = Modifier.padding(end = 8.dp))
                    }
                }
                items(categories, key = { it }) { c ->
                    FilterChip(
                        selected = filter.category == c,
                        onClick = { viewModel.setCategory(c) },
                        label = { Text(NotificationHelper.categoryLabel(c)) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }
            if (syncError != null && !refreshing) OfflineBanner("Showing saved updates. Last sync failed: $syncError", viewModel::refresh)

            PullToRefreshBox(isRefreshing = refreshing, onRefresh = { viewModel.refresh() }, modifier = Modifier.fillMaxSize()) {
                val empty = items.itemCount == 0 && items.loadState.refresh !is LoadState.Loading
                when {
                    items.itemCount == 0 && (!hasSynced || (refreshing && !empty)) -> SkeletonList()
                    empty -> EmptyState(
                        icon = if (bookmarksOnly) Icons.Outlined.BookmarkBorder else Icons.Outlined.Inbox,
                        title = when {
                            bookmarksOnly -> "No saved updates"
                            filter.query != null || filter.category != null || filter.unreadOnly -> "Nothing matches"
                            else -> "Your inbox is empty"
                        },
                        message = when {
                            bookmarksOnly -> "Bookmark updates to keep them here, available offline."
                            filter.query != null || filter.category != null || filter.unreadOnly -> "Try clearing filters or search."
                            else -> "New updates appear here as soon as trusted sources publish something relevant to you."
                        },
                        action = if (!bookmarksOnly) "Refresh" to { viewModel.refresh(); Unit } else null,
                    )
                    else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
                        items(count = items.itemCount, key = items.itemKey { it.id }) { index ->
                            items[index]?.let { n ->
                                NotificationCard(
                                    item = n,
                                    onClick = { onOpen(n.id) },
                                    onToggleBookmark = { viewModel.toggleBookmark(n) },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            }
        }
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
