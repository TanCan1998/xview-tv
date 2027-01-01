package io.github.tancan1998.xviewtv.feature.home

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import io.github.tancan1998.xviewtv.core.designsystem.*
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR
import io.github.tancan1998.xviewtv.core.domain.*
import io.github.tancan1998.xviewtv.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.Instant

private enum class RequestMode { INITIAL, REFRESH, MORE }

/** Survives rotation/process restore without adding a saveable model dependency to core:domain. */
private val CriteriaSaver = listSaver<VideoFilterCriteria, String>(
    save = {
        listOf(it.duration.name, it.orientation.name, it.includeGifs.toString(), it.excludeReposts.toString(), it.sort.name)
    },
    restore = { values ->
        runCatching {
            VideoFilterCriteria(
                duration = DurationFilter.valueOf(values[0]),
                orientation = OrientationFilter.valueOf(values[1]),
                includeGifs = values[2].toBooleanStrict(),
                excludeReposts = values[3].toBooleanStrict(),
                sort = VideoSortOrder.valueOf(values[4]),
            )
        }.getOrDefault(VideoFilterCriteria())
    },
)

@Composable
fun HomeScreen(repository: TimelineRepository, translator: PostTranslator, language: String, onMediaVisibility: (Boolean) -> Unit = {},
    title: String? = null, header: @Composable () -> Unit = {}, secondaryHeader: @Composable () -> Unit = {},
    initialFocus: FocusRequester? = null,
    image: @Composable (String?, Modifier, Int) -> Unit,
    media: @Composable (Post, List<Post>, () -> Unit, () -> Unit, PlayerActions) -> Unit,
    actions: PlayerActions = PlayerActions(),
    likeStates: Map<String, Boolean> = emptyMap(), likePending: Set<String> = emptySet(),
    onToggleLike: (Post) -> Unit = {}, notice: String = "",
    cache: FeedCache<FeedSnapshot>? = null, cacheKey: String? = null,
    onOpenSettings: (() -> Unit)? = null) {
    val ui = rememberStrings()
    val tv = isTelevision()
    val compact = LocalConfiguration.current.screenWidthDp < 600
    // Page snapshots restore instantly; a snapshot inside the refresh interval skips the request.
    val restored = remember(repository, cacheKey) { cacheKey?.let { cache?.get(it) } }
    val restoredFresh = remember(restored) {
        restored != null && FeedCachePolicy.isFresh(restored.fetchedAt, Instant.now())
    }
    val window = remember(repository) {
        TimelineWindow().also { w -> restored?.value?.let { w.restore(it.posts, it.cursor, it.hasMore) } }
    }
    var posts by remember(repository) { mutableStateOf(restored?.value?.posts ?: emptyList()) }
    var hasMore by remember(repository) { mutableStateOf(restored?.value?.hasMore ?: true) }
    // Three explicit loading states: first load, pull/manual refresh, and incremental paging.
    var initialLoading by remember(repository) { mutableStateOf(restored == null) }
    var refreshing by remember(repository) { mutableStateOf(false) }
    var loadingMore by remember(repository) { mutableStateOf(false) }
    // Silent background sync (stale cache refresh or progressive fill) shows a slim top strip.
    var syncing by remember(repository) { mutableStateOf(false) }
    var message by remember(repository) { mutableStateOf("") }
    var refreshError by remember(repository) { mutableStateOf("") }
    val filter = MediaFilter.VIDEOS
    val filterVideos = remember { FilterAndSortVideos() }
    val appContext = LocalContext.current.applicationContext
    val filterStore = remember(appContext) { appContext.getSharedPreferences("video_filter", Context.MODE_PRIVATE) }
    // Filter state is restored from local storage and saved automatically on every change.
    var criteria by rememberSaveable(stateSaver = CriteriaSaver) {
        mutableStateOf(VideoFilterCodec.decode(filterStore.getString("criteria", null)) ?: VideoFilterCriteria())
    }
    LaunchedEffect(criteria) { filterStore.edit().putString("criteria", VideoFilterCodec.encode(criteria)).apply() }
    var selected by remember { mutableStateOf<Post?>(null) }
    var restoreId by remember { mutableStateOf<String?>(null) }
    var requestMode by remember(repository) {
        mutableStateOf(if (restored != null && !restoredFresh) RequestMode.REFRESH else RequestMode.INITIAL)
    }
    var manualRefresh by remember(repository) { mutableStateOf(false) }
    var pageRequest by remember(repository) { mutableIntStateOf(if (restoredFresh) 0 else 1) }
    val refreshFocus = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    // Relative time baseline: one shared ticker per minute instead of Instant.now() per card.
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = Instant.now() } }
    val requestRefresh: () -> Unit = {
        if (!initialLoading && !refreshing && !loadingMore) {
            requestMode = RequestMode.REFRESH
            manualRefresh = true
            pageRequest++
        }
    }
    val requestMore: () -> Unit = {
        if (!initialLoading && !refreshing && !loadingMore && hasMore) {
            requestMode = RequestMode.MORE
            pageRequest++
        }
    }
    LaunchedEffect(repository, pageRequest) {
        if (pageRequest == 0) return@LaunchedEffect
        val mode = requestMode
        val hasContent = window.posts.isNotEmpty()
        when {
            mode == RequestMode.MORE -> loadingMore = true
            hasContent && manualRefresh -> refreshing = true
            hasContent -> syncing = true
            else -> initialLoading = true
        }
        if (mode == RequestMode.REFRESH) refreshError = ""
        message = ""
        try {
            if (mode == RequestMode.MORE) {
                if (!window.hasMore) return@LaunchedEffect
                val anchor = posts.firstOrNull()?.id
                var pages = 0
                do {
                    val page = repository.getTimeline(TimelineRequest(limit = 40, cursor = window.cursor))
                    window.append(page.copy(items = FilterMedia()(page.items, filter)))
                    posts = window.posts
                    hasMore = window.hasMore
                    pages++
                } while (window.hasMore && filterVideos(window.posts, criteria).size < 8 && pages < 4)
                if (cacheKey != null) cache?.put(cacheKey, FeedSnapshot(window.posts, window.cursor, window.hasMore))
                if (anchor != null && posts.none { it.id == anchor }) grid.scrollToItem(0)
            } else {
                // Progressive first screen: show page 1 the moment it arrives, then fill in later
                // pages in the background only when filters hide most of the window.
                val first = repository.getTimeline(TimelineRequest(limit = 40, cursor = null))
                val fresh = TimelineWindow()
                fresh.append(first.copy(items = FilterMedia()(first.items, filter)))
                window.restore(fresh.posts, fresh.cursor, fresh.hasMore)
                posts = window.posts
                hasMore = window.hasMore
                if (cacheKey != null) cache?.put(cacheKey, FeedSnapshot(window.posts, window.cursor, window.hasMore))
                initialLoading = false; refreshing = false; syncing = false; manualRefresh = false
                var pages = 1
                while (window.hasMore && filterVideos(window.posts, criteria).size < 8 && pages < 4) {
                    loadingMore = true
                    val next = repository.getTimeline(TimelineRequest(limit = 40, cursor = window.cursor))
                    window.append(next.copy(items = FilterMedia()(next.items, filter)))
                    posts = window.posts
                    hasMore = window.hasMore
                    if (cacheKey != null) cache?.put(cacheKey, FeedSnapshot(window.posts, window.cursor, window.hasMore))
                    pages++
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: ContentFailure) {
            if (window.posts.isNotEmpty()) refreshError = ui.failure(failure.userMessage)
            else message = ui.failure(failure.userMessage)
        }
        catch (_: Exception) {
            if (window.posts.isNotEmpty()) refreshError = ui(UiR.string.feed_error)
            else message = ui(UiR.string.feed_error)
        } finally {
            initialLoading = false; refreshing = false; syncing = false; loadingMore = false; manualRefresh = false
        }
    }
    LaunchedEffect(repository) { if (tv) (initialFocus ?: refreshFocus).requestFocus() }
    val visible = remember(posts, criteria) {
        filterVideos(
            FilterMedia()(posts, filter).map { post -> post.copy(media = post.media.filter { it is Video || it is AnimatedGif }) },
            criteria,
        )
    }
    // A narrowing filter can hide most of the loaded window: keep filling until the grid has content.
    LaunchedEffect(criteria, visible.size, initialLoading, refreshing, loadingMore, hasMore, selected) {
        if (!initialLoading && !refreshing && !loadingMore && hasMore && selected == null && message.isEmpty() && visible.size < 8) {
            requestMode = RequestMode.MORE
            pageRequest++
        }
    }
    val canLoadMore by rememberUpdatedState(
        !initialLoading && !refreshing && !loadingMore && hasMore && selected == null &&
            message.isEmpty() && refreshError.isEmpty() && visible.isNotEmpty()
    )
    // Boolean-only snapshot: scrolling no longer pushes a changing id set into composition.
    LaunchedEffect(grid) {
        snapshotFlow {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
        }.distinctUntilChanged().collect { nearEnd ->
            if (nearEnd && canLoadMore) {
                requestMode = RequestMode.MORE
                pageRequest++
            }
        }
    }
    DisposableEffect(Unit) { onDispose { onMediaVisibility(false) } }
    BackHandler(enabled = selected != null) { restoreId = selected?.id; selected = null; onMediaVisibility(false) }
    val horizontalPadding = if (compact) 12.dp else 36.dp
    val verticalPadding = if (compact) 8.dp else 16.dp
    val groupGapInner = if (compact) 8.dp else 10.dp
    val groupGap12 = if (compact) 10.dp else 16.dp
    val groupGap23 = if (compact) 12.dp else 20.dp
    val titleGap = if (compact) 6.dp else 10.dp
    Box(Modifier.fillMaxSize().background(Canvas)) {
        if (selected == null) Column(Modifier.fillMaxSize().padding(horizontal = horizontalPadding, vertical = verticalPadding)) {
            // Group 1 — brand and main navigation.
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(groupGapInner)) {
                // Phone/tablet: one compact title row; TV folds the brand into the navigation row below.
                if (!tv) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(ui(UiR.string.app_title), style = XViewTypography.screenBrand, color = XViewColors.text)
                    Text(title ?: ui(UiR.string.following), style = XViewTypography.hint, color = Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    // Gear lives in the title row so it shares the brand's vertical center.
                    if (onOpenSettings != null) SettingsIconButton(onOpenSettings)
                }
                if (tv) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(ui(UiR.string.app_title), style = XViewTypography.screenBrand, color = XViewColors.text)
                        Text(title ?: ui(UiR.string.following), style = XViewTypography.hint, color = Muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(Modifier.weight(1f)) { header() }
                    XButton(onClick = requestRefresh, enabled = !initialLoading && !refreshing && !loadingMore,
                        modifier = Modifier.focusRequester(refreshFocus),
                        colors = ButtonDefaults.colors(containerColor = Panel, contentColor = Muted,
                            focusedContainerColor = Accent, focusedContentColor = Canvas)) {
                        Text(ui(UiR.string.refresh), style = XViewTypography.chip)
                    }
                } else header()
            }
            // Group 2 — search block and filter bar.
            Spacer(Modifier.height(groupGap12))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                secondaryHeader()
                FilterBar(criteria, compact, tv) { criteria = it }
            }
            // Group 3 — content feed; the title row hugs the grid at a 6dp/10dp gap.
            Spacer(Modifier.height(groupGap23))
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(titleGap)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(ui(UiR.string.latest), style = XViewTypography.sectionTitle, color = XViewColors.text, modifier = Modifier.weight(1f))
                    Text(ui(UiR.string.feed_count, visible.size, language), style = XViewTypography.meta, color = Muted)
                }
                if (notice.isNotEmpty()) Text(notice, style = XViewTypography.hint, color = XViewColors.warning)
                if (refreshError.isNotEmpty()) Text(refreshError, style = XViewTypography.hint, color = XViewColors.warning)
                Box(Modifier.weight(1f)) {
                PullRefreshLayout(refreshing = refreshing,
                    atTop = { grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0 },
                    onRefresh = requestRefresh, modifier = Modifier.fillMaxSize()) {
                    val columns = if (compact) GridCells.Fixed(2) else GridCells.Adaptive(240.dp)
                    val contentPadding = when {
                        compact -> PaddingValues(top = 4.dp, bottom = 20.dp)
                        tv -> PaddingValues(12.dp)
                        else -> PaddingValues(top = 6.dp, bottom = 24.dp, start = 4.dp, end = 4.dp)
                    }
                    LazyVerticalGrid(columns = columns, state = grid, modifier = Modifier.fillMaxSize(),
                        contentPadding = contentPadding,
                        horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else if (tv) 24.dp else 20.dp),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else if (tv) 24.dp else 20.dp)) {
                        if (initialLoading && visible.isEmpty()) {
                            items(6, key = { "skeleton-$it" }, contentType = { "skeleton" }) { MediaSkeleton(compact = compact) }
                        }
                        items(visible, key = { it.id }, contentType = { "media-post" }) { post ->
                            val focus = remember { FocusRequester() }
                            LaunchedEffect(restoreId, selected) {
                                if (restoreId == post.id && selected == null) { if (tv) focus.requestFocus(); restoreId = null }
                            }
                            MediaPostCard(post, translator, language, now, image,
                                modifier = Modifier.focusRequester(focus), onClick = { selected = post; onMediaVisibility(true) },
                                likeState = LikePolicy.state(post, likeStates),
                                likePending = post.id in likePending, onToggleLike = { onToggleLike(post) },
                                compact = compact)
                        }
                        item(key = "pagination", span = { GridItemSpan(maxLineSpan) }) {
                            Column(Modifier.fillMaxWidth().padding(vertical = if (compact) 12.dp else 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)) {
                                when {
                                    initialLoading || loadingMore -> LoadingIndicator(label = ui(UiR.string.loading))
                                    message.isNotEmpty() -> XButton(onClick = {
                                        requestMode = if (window.posts.isEmpty()) RequestMode.INITIAL else RequestMode.MORE
                                        pageRequest++
                                    }) { Text(ui(UiR.string.retry, message), style = XViewTypography.chip, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                    visible.isEmpty() -> {
                                        Text(ui(UiR.string.filter_empty), style = XViewTypography.body, color = XViewColors.textSecondary)
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            if (hasMore) XButton(onClick = requestMore) { Text(ui(UiR.string.load_more), style = XViewTypography.chip) }
                                            if (!criteria.isDefault) XButton(onClick = { criteria = VideoFilterCriteria() }) {
                                                Text(ui(UiR.string.filter_reset), style = XViewTypography.chip)
                                            }
                                        }
                                    }
                                    hasMore -> XButton(onClick = requestMore) { Text(ui(UiR.string.load_more), style = XViewTypography.chip) }
                                    else -> Text(ui(UiR.string.feed_end), style = XViewTypography.body, color = Muted)
                                }
                            }
                        }
                    }
                }
                // Slim, non-blocking sync strip while a cached page silently revalidates.
                if (syncing && !initialLoading && !refreshing) {
                    Row(Modifier.align(Alignment.TopCenter).padding(top = 6.dp)
                        .background(Panel, XViewShapes.pill).padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        LoadingIndicator(label = ui(UiR.string.refreshing))
                    }
                }
                }
            }
            if (tv) Text(ui(UiR.string.nav_hint), style = XViewTypography.hint, color = Muted, modifier = Modifier.padding(top = 8.dp))
        }
        selected?.let { post ->
            media(post, visible, { restoreId = post.id; selected = null; onMediaVisibility(false) }, requestMore, actions)
        }
    }
}

/**
 * Horizontally scrollable D-pad chip bar: filter dimensions stay grouped together, and a hairline
 * divider separates them from the sort/reset group. Phone chips are tighter than TV chips.
 */
@Composable
private fun FilterBar(criteria: VideoFilterCriteria, compact: Boolean, tv: Boolean, update: (VideoFilterCriteria) -> Unit) {
    val ui = rememberStrings()
    LazyRow(Modifier.fillMaxWidth().padding(vertical = if (tv) 4.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        item(key = "duration") {
            FilterChip(durationLabel(ui, criteria.duration), criteria.duration != DurationFilter.ALL, compact, tv) { update(criteria.nextDuration()) }
        }
        item(key = "orientation") {
            FilterChip(orientationLabel(ui, criteria.orientation), criteria.orientation != OrientationFilter.ALL, compact, tv) { update(criteria.nextOrientation()) }
        }
        item(key = "gifs") {
            FilterChip(ui(UiR.string.filter_gifs), criteria.includeGifs, compact, tv) { update(criteria.copy(includeGifs = !criteria.includeGifs)) }
        }
        item(key = "originals") {
            FilterChip(ui(UiR.string.filter_original), criteria.excludeReposts, compact, tv) { update(criteria.copy(excludeReposts = !criteria.excludeReposts)) }
        }
        item(key = "divider") {
            Box(Modifier.padding(horizontal = if (compact) 2.dp else 4.dp).width(1.dp).height(18.dp).background(XViewColors.outline))
        }
        item(key = "sort") {
            FilterChip(sortLabel(ui, criteria.sort), criteria.sort != VideoSortOrder.DEFAULT, compact, tv) { update(criteria.nextSort()) }
        }
        item(key = "reset") {
            FilterChip(ui(UiR.string.filter_reset), selected = false, compact = compact, tv = tv, enabled = !criteria.isDefault) { update(VideoFilterCriteria()) }
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, compact: Boolean, tv: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    XButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.heightIn(min = if (compact) 34.dp else if (tv) 40.dp else 38.dp)
            .border(1.dp, if (selected) XViewColors.primary.copy(alpha = .6f) else XViewColors.outline, XViewShapes.pill),
        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
        contentPadding = if (compact) PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        else PaddingValues(horizontal = 16.dp, vertical = 9.dp),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) XViewColors.primary.copy(alpha = .2f) else Panel,
            contentColor = if (selected) XViewColors.text else XViewColors.textSecondary,
            focusedContainerColor = XViewColors.primary, focusedContentColor = XViewColors.background,
            disabledContainerColor = Panel, disabledContentColor = XViewColors.outline)) {
        Text(label, style = XViewTypography.chip, maxLines = 1, softWrap = false)
    }
}

private fun durationLabel(ui: UiStrings, value: DurationFilter): String = ui(when (value) {
    DurationFilter.ALL -> UiR.string.filter_duration_all
    DurationFilter.SHORT -> UiR.string.filter_duration_short
    DurationFilter.MEDIUM -> UiR.string.filter_duration_medium
    DurationFilter.LONG -> UiR.string.filter_duration_long
    DurationFilter.VERY_LONG -> UiR.string.filter_duration_very_long
})

private fun orientationLabel(ui: UiStrings, value: OrientationFilter): String = ui(when (value) {
    OrientationFilter.ALL -> UiR.string.filter_orientation_all
    OrientationFilter.LANDSCAPE -> UiR.string.filter_landscape
    OrientationFilter.PORTRAIT -> UiR.string.filter_portrait
})

private fun sortLabel(ui: UiStrings, value: VideoSortOrder): String = ui(when (value) {
    VideoSortOrder.DEFAULT -> UiR.string.filter_sort_default
    VideoSortOrder.DURATION_DESC -> UiR.string.filter_sort_duration_desc
    VideoSortOrder.DURATION_ASC -> UiR.string.filter_sort_duration_asc
    VideoSortOrder.LIKES_DESC -> UiR.string.filter_sort_likes
})
