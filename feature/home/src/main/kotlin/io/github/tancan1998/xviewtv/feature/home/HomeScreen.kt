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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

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
    image: @Composable (String?, Modifier) -> Unit,
    media: @Composable (Post, List<Post>, () -> Unit, () -> Unit, PlayerActions) -> Unit,
    actions: PlayerActions = PlayerActions(),
    likeStates: Map<String, Boolean> = emptyMap(), likePending: Set<String> = emptySet(),
    onToggleLike: (Post) -> Unit = {}, notice: String = "",
    cache: FeedCache<FeedSnapshot>? = null, cacheKey: String? = null) {
    val ui = rememberStrings()
    val tv = isTelevision()
    val compact = LocalConfiguration.current.screenWidthDp < 600
    // Page snapshots restore instantly; a snapshot inside the refresh interval skips the request.
    val restored = remember(repository, cacheKey) { cacheKey?.let { cache?.get(it) } }
    val restoredFresh = remember(restored) {
        restored != null && FeedCachePolicy.isFresh(restored.fetchedAt, java.time.Instant.now())
    }
    val window = remember(repository) {
        TimelineWindow().also { w -> restored?.value?.let { w.restore(it.posts, it.cursor, it.hasMore) } }
    }
    var posts by remember(repository) { mutableStateOf(restored?.value?.posts ?: emptyList()) }
    var hasMore by remember(repository) { mutableStateOf(restored?.value?.hasMore ?: true) }
    var loading by remember(repository) { mutableStateOf(restored == null) }
    var message by remember(repository) { mutableStateOf("") }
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
    var visibleIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var restoreId by remember { mutableStateOf<String?>(null) }
    var pageRequest by remember(repository) { mutableIntStateOf(if (restoredFresh) 0 else 1) }
    var reset by remember(repository) { mutableStateOf(false) }
    val refreshFocus = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    LaunchedEffect(repository, pageRequest) {
        if (pageRequest == 0) return@LaunchedEffect
        if (reset) { window.clear(); posts = emptyList(); hasMore = true; reset = false }
        if (!window.hasMore) return@LaunchedEffect
        loading = window.posts.isEmpty(); message = ""
        try {
            val anchor = posts.firstOrNull()?.id
            var pages = 0
            do {
                val page = repository.getTimeline(TimelineRequest(limit = 40, cursor = window.cursor))
                val videoPosts = FilterMedia()(page.items, filter)
                window.append(page.copy(items = videoPosts))
                posts = window.posts
                hasMore = window.hasMore
                pages++
            } while (window.hasMore && filterVideos(window.posts, criteria).size < 8 && pages < 4)
            if (anchor != null && posts.none { it.id == anchor }) grid.scrollToItem(0)
            if (cacheKey != null) cache?.put(cacheKey, FeedSnapshot(window.posts, window.cursor, window.hasMore))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: ContentFailure) { message = ui.failure(failure.userMessage) }
        catch (_: Exception) { message = ui(UiR.string.feed_error) }
        finally { loading = false }
    }
    LaunchedEffect(repository) { if (tv) (initialFocus ?: refreshFocus).requestFocus() }
    val visible = remember(posts, criteria) {
        filterVideos(
            FilterMedia()(posts, filter).map { post -> post.copy(media = post.media.filter { it is Video || it is AnimatedGif }) },
            criteria,
        )
    }
    // A narrowing filter can hide most of the loaded window: keep filling until the grid has content.
    LaunchedEffect(criteria, visible.size, loading, hasMore, selected) {
        if (!loading && hasMore && selected == null && message.isEmpty() && visible.size < 8) pageRequest++
    }
    LaunchedEffect(grid, visible) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet() }
            .distinctUntilChanged().collectLatest { visibleIds = it }
    }
    LaunchedEffect(visibleIds, loading, hasMore, selected) {
        val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (!loading && selected == null && hasMore && message.isEmpty() && visible.isNotEmpty() && last >= visible.size - 4) pageRequest++
    }
    DisposableEffect(Unit) { onDispose { onMediaVisibility(false) } }
    BackHandler(enabled = selected != null) { restoreId = selected?.id; selected = null; onMediaVisibility(false) }
    Box(Modifier.fillMaxSize().background(Canvas)) {
        if (selected == null) Column(Modifier.fillMaxSize().padding(horizontal = if (compact) 16.dp else 36.dp, vertical = if (compact) 12.dp else 16.dp)) {
            // Group 1 — brand and main navigation, tight 10dp inside the group.
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Phone/tablet: one compact title row; TV folds the brand into the navigation row below.
                if (!tv) Row(Modifier.fillMaxWidth().padding(end = 64.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(ui(UiR.string.app_title), style = XViewTypography.screenBrand, color = XViewColors.text)
                    Text(title ?: ui(UiR.string.following), style = XViewTypography.hint, color = Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                if (tv) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(ui(UiR.string.app_title), style = XViewTypography.screenBrand, color = XViewColors.text)
                        Text(title ?: ui(UiR.string.following), style = XViewTypography.hint, color = Muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(Modifier.weight(1f)) { header() }
                    XButton(onClick = { if (!loading) { reset = true; pageRequest++ } }, enabled = !loading,
                        modifier = Modifier.focusRequester(refreshFocus),
                        colors = ButtonDefaults.colors(containerColor = Panel, contentColor = Muted,
                            focusedContainerColor = Accent, focusedContentColor = Canvas)) {
                        Text(ui(UiR.string.refresh), style = XViewTypography.chip)
                    }
                } else header()
            }
            // Group 2 — search block and filter bar, 16dp away from navigation.
            Spacer(Modifier.height(16.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                secondaryHeader()
                FilterBar(criteria) { criteria = it }
            }
            // Group 3 — content feed, 20dp away from filters; title row hugs the grid at 10dp.
            Spacer(Modifier.height(20.dp))
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(ui(UiR.string.latest), style = XViewTypography.sectionTitle, color = XViewColors.text, modifier = Modifier.weight(1f))
                Text(ui(UiR.string.feed_count, visible.size, language), style = XViewTypography.meta, color = Muted)
            }
            if (notice.isNotEmpty()) Text(notice, style = XViewTypography.hint, color = XViewColors.warning)
            PullRefreshLayout(refreshing = loading && posts.isEmpty(),
                atTop = { grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0 },
                onRefresh = { if (!loading) { reset = true; pageRequest++ } }, modifier = Modifier.weight(1f)) {
            // Phone grid stays two columns: min width leaves room for two 16:9 cards plus spacing.
            LazyVerticalGrid(columns = GridCells.Adaptive(if (compact) 168.dp else 240.dp), state = grid, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp, start = 4.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 20.dp else 24.dp)) {
                if (loading && visible.isEmpty()) {
                    items(if (compact) 3 else 6, key = { "skeleton-$it" }, contentType = { "skeleton" }) { MediaSkeleton() }
                }
                items(visible, key = { it.id }, contentType = { "media-post" }) { post ->
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(restoreId, selected) {
                        if (restoreId == post.id && selected == null) { if (tv) focus.requestFocus(); restoreId = null }
                    }
                    MediaPostCard(post, translator, language, selected == null && post.id in visibleIds, image,
                        modifier = Modifier.focusRequester(focus), onClick = { selected = post; onMediaVisibility(true) },
                        likeState = LikePolicy.state(post, likeStates),
                        likePending = post.id in likePending, onToggleLike = { onToggleLike(post) })
                }
                item(key = "pagination", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        when {
                            loading -> LoadingIndicator(label = ui(UiR.string.loading))
                            message.isNotEmpty() -> XButton(onClick = { pageRequest++ }) {
                                Text(ui(UiR.string.retry, message), style = XViewTypography.chip, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            visible.isEmpty() -> {
                                Text(ui(UiR.string.filter_empty), style = XViewTypography.body, color = XViewColors.textSecondary)
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (hasMore) XButton(onClick = { pageRequest++ }) { Text(ui(UiR.string.load_more), style = XViewTypography.chip) }
                                    if (!criteria.isDefault) XButton(onClick = { criteria = VideoFilterCriteria() }) {
                                        Text(ui(UiR.string.filter_reset), style = XViewTypography.chip)
                                    }
                                }
                            }
                            hasMore -> XButton(onClick = { pageRequest++ }) { Text(ui(UiR.string.load_more), style = XViewTypography.chip) }
                            else -> Text(ui(UiR.string.feed_end), style = XViewTypography.body, color = Muted)
                        }
                    }
                }
            }
            }
            }
            if (tv) Text(ui(UiR.string.nav_hint), style = XViewTypography.hint, color = Muted, modifier = Modifier.padding(top = 8.dp))
        }
        selected?.let { post ->
            media(post, visible, { restoreId = post.id; selected = null; onMediaVisibility(false) },
                { if (!loading && hasMore) pageRequest++ }, actions)
        }
    }
}

/**
 * Horizontally scrollable D-pad chip bar: filter dimensions stay grouped together, and a hairline
 * divider separates them from the sort/reset group.
 */
@Composable
private fun FilterBar(criteria: VideoFilterCriteria, update: (VideoFilterCriteria) -> Unit) {
    val ui = rememberStrings()
    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        item(key = "duration") {
            FilterChip(durationLabel(ui, criteria.duration), criteria.duration != DurationFilter.ALL) { update(criteria.nextDuration()) }
        }
        item(key = "orientation") {
            FilterChip(orientationLabel(ui, criteria.orientation), criteria.orientation != OrientationFilter.ALL) { update(criteria.nextOrientation()) }
        }
        item(key = "gifs") {
            FilterChip(ui(UiR.string.filter_gifs), criteria.includeGifs) { update(criteria.copy(includeGifs = !criteria.includeGifs)) }
        }
        item(key = "originals") {
            FilterChip(ui(UiR.string.filter_original), criteria.excludeReposts) { update(criteria.copy(excludeReposts = !criteria.excludeReposts)) }
        }
        item(key = "divider") {
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(18.dp).background(XViewColors.outline))
        }
        item(key = "sort") {
            FilterChip(sortLabel(ui, criteria.sort), criteria.sort != VideoSortOrder.DEFAULT) { update(criteria.nextSort()) }
        }
        item(key = "reset") {
            FilterChip(ui(UiR.string.filter_reset), selected = false, enabled = !criteria.isDefault) { update(VideoFilterCriteria()) }
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val tv = isTelevision()
    XButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.heightIn(min = if (tv) 40.dp else 38.dp)
            .border(1.dp, if (selected) XViewColors.primary.copy(alpha = .6f) else XViewColors.outline, XViewShapes.pill),
        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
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
