package io.github.tancan1998.xviewtv.feature.home

import androidx.activity.compose.BackHandler
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import io.github.tancan1998.xviewtv.core.designsystem.*
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR
import io.github.tancan1998.xviewtv.core.domain.*
import io.github.tancan1998.xviewtv.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class LibraryPage { HOME, SEARCH, LIKES, FOLLOWING }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(home: TimelineRepository, library: VideoLibrary, translator: PostTranslator,
    language: String, onMediaVisibility: (Boolean) -> Unit,
    image: @Composable (String?, Modifier, Int) -> Unit,
    media: @Composable (Post, List<Post>, () -> Unit, () -> Unit, PlayerActions) -> Unit,
    accountKey: String = "", engagement: PostEngagement? = null,
    onOpenSettings: (() -> Unit)? = null) {
    val ui = rememberStrings()
    val compact = LocalConfiguration.current.screenWidthDp < 600
    val scope = rememberCoroutineScope()
    // Account-scoped optimistic like table; keyed by account so switching starts clean.
    val likeOverrides = remember(accountKey) { mutableStateMapOf<String, Boolean>() }
    val likePending = remember(accountKey) { mutableStateMapOf<String, Boolean>() }
    var likeNotice by remember(accountKey) { mutableStateOf("") }
    LaunchedEffect(likeNotice) { if (likeNotice.isNotEmpty()) { delay(2600); likeNotice = "" } }
    val toggleLike: (Post) -> Unit = { post ->
        if (engagement != null && !likePending.containsKey(post.id)) {
            val target = !LikePolicy.state(post, likeOverrides).liked
            val previous = likeOverrides[post.id]
            likeOverrides[post.id] = target
            likePending[post.id] = true
            scope.launch {
                val confirmed = try {
                    engagement.setLiked(post.id, target)
                } catch (cancelled: CancellationException) {
                    likePending.remove(post.id); throw cancelled
                } catch (_: Exception) { false }
                likePending.remove(post.id)
                if (!confirmed) {
                    if (previous == null) likeOverrides.remove(post.id) else likeOverrides[post.id] = previous
                    likeNotice = ui(UiR.string.like_failed)
                }
            }
        }
    }
    // Account-scoped page caches: switching pages inside the refresh interval does not refetch.
    val feedCache = remember(accountKey) { FeedCache<FeedSnapshot>() }
    val authorCache = remember(accountKey) { FeedCache<AuthorSnapshot>() }
    var openedAuthor by remember(accountKey) { mutableStateOf<Author?>(null) }
    val actions = PlayerActions(
        likeStates = likeOverrides,
        likePending = likePending.keys.toSet(),
        toggleLike = toggleLike,
        // Jumping to a creator page closes the player overlay state as well.
        openAuthor = { openedAuthor = it; onMediaVisibility(false) },
    )
    val playerMedia: @Composable (Post, List<Post>, () -> Unit, () -> Unit, PlayerActions) -> Unit = { post, queue, back, more, playerActions ->
        media(post, queue, back, more, playerActions)
    }
    var page by rememberSaveable { mutableStateOf(LibraryPage.HOME) }
    var draft by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    val appContext = LocalContext.current.applicationContext
    val searchHistoryPrefs = remember(appContext) {
        appContext.getSharedPreferences("search_history", Context.MODE_PRIVATE)
    }
    var searchSortName by rememberSaveable {
        val saved = searchHistoryPrefs.getString("sort", null)
        mutableStateOf(SearchSort.entries.firstOrNull { it.name == saved }?.name ?: SearchSort.LATEST.name)
    }
    val searchSort = runCatching { SearchSort.valueOf(searchSortName) }.getOrDefault(SearchSort.LATEST)
    LaunchedEffect(searchSortName) { searchHistoryPrefs.edit().putString("sort", searchSortName).apply() }
    var searchHistory by remember {
        mutableStateOf(SearchHistoryPolicy.decode(searchHistoryPrefs.getString("entries", null)))
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val tv = isTelevision()
    val navFocus = remember { LibraryPage.entries.associateWith { FocusRequester() } }
    var focusedNav by remember { mutableStateOf<LibraryPage?>(null) }
    val searchFieldFocus = remember { FocusRequester() }
    val searchActionFocus = remember { FocusRequester() }
    var searchSubmitSerial by remember { mutableIntStateOf(0) }
    val mediaOverlay = LocalMediaOverlay.current
    val stateHolder = rememberSaveableStateHolder()
    BackHandler(tv && mediaOverlay?.value != true && focusedNav != page) { navFocus.getValue(page).requestFocus() }
    BackHandler(page != LibraryPage.HOME && (!tv || focusedNav == page) && mediaOverlay?.value != true) { page = LibraryPage.HOME }
    LaunchedEffect(page) {
        if (tv) { withFrameNanos { }; navFocus.getValue(page).requestFocus() }
    }
    LaunchedEffect(searchSubmitSerial) { if (tv && searchSubmitSerial > 0) { withFrameNanos { }; searchActionFocus.requestFocus() } }
    val search: @Composable () -> Unit = {
        var fieldFocused by remember { mutableStateOf(false) }
        val shape = XViewShapes.card
        val submitQuery: (String) -> Unit = { raw ->
            val keyword = SearchHistoryPolicy.sanitize(raw)
            if (keyword.isNotEmpty()) {
                keyboard?.hide(); focusManager.clearFocus()
                val updated = SearchHistoryPolicy.record(searchHistory, keyword)
                searchHistory = updated
                searchHistoryPrefs.edit().putString("entries", SearchHistoryPolicy.encode(updated)).apply()
                draft = keyword
                submitted = keyword; searchSubmitSerial++
            }
        }
        val submit = { submitQuery(draft); Unit }
        Column {
            // Search field and sort toggle stay one tight group.
            val fieldHeight = if (compact) 40.dp else 46.dp
            Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
                    BasicTextField(value = draft, onValueChange = { if (it.length <= 500 && it.none(Char::isISOControl)) draft = it },
                        singleLine = true, textStyle = XViewTypography.input.copy(color = XViewColors.text), cursorBrush = SolidColor(Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }),
                        modifier = Modifier.weight(1f).height(fieldHeight).focusRequester(searchFieldFocus)
                            .onFocusChanged { fieldFocused = it.isFocused }.clip(shape).background(Panel)
                            .border(if (fieldFocused) 2.dp else 1.dp, if (fieldFocused) Accent else XViewColors.outline, shape)
                            .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = if (compact) 8.dp else 12.dp),
                        decorationBox = { inner -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                            if (draft.isEmpty()) Text(ui(UiR.string.search_hint), style = XViewTypography.body, color = Muted); inner()
                        } })
                    XButton(onClick = submit, enabled = draft.isNotBlank(),
                        modifier = Modifier.heightIn(min = fieldHeight).focusRequester(searchActionFocus),
                        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                        contentPadding = if (compact) PaddingValues(horizontal = 14.dp, vertical = 8.dp) else PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                        Text(ui(UiR.string.search), style = XViewTypography.chip)
                    }
                }
                Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SearchToggle(ui(UiR.string.search_sort_latest), searchSort == SearchSort.LATEST, compact) { searchSortName = SearchSort.LATEST.name }
                    SearchToggle(ui(UiR.string.search_sort_top), searchSort == SearchSort.TOP, compact) { searchSortName = SearchSort.TOP.name }
                }
            }
            if (searchHistory.isNotEmpty()) {
                // History sits 14dp below the search group as supporting content.
                Spacer(Modifier.height(if (compact) 10.dp else 14.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ui(UiR.string.search_history_title), style = XViewTypography.hint, color = Muted)
                    searchHistory.forEach { entry ->
                        XButton(onClick = { submitQuery(entry) },
                            shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                            contentPadding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 6.dp) else PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            colors = ButtonDefaults.colors(containerColor = Panel, contentColor = XViewColors.textSecondary,
                                focusedContainerColor = Accent, focusedContentColor = Canvas)) {
                            Text(entry, style = XViewTypography.chip, maxLines = 1, softWrap = false)
                        }
                    }
                    XButton(onClick = {
                        searchHistory = emptyList()
                        searchHistoryPrefs.edit().remove("entries").apply()
                    }, shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(ui(UiR.string.search_history_clear), style = XViewTypography.chip, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
    val navigation: @Composable () -> Unit = {
        val navButtons: @Composable () -> Unit = {
            // Horizontally scrollable so long labels never squeeze or wrap into a narrow pill.
            // Phone reserves the top-right corner for the settings gear button; TV pads 4dp so
            // the 1.03x focus scale never clips the outline.
            Row(Modifier.fillMaxWidth().padding(end = if (tv) 0.dp else 52.dp, top = if (tv) 4.dp else 0.dp, bottom = if (tv) 4.dp else 0.dp)
                .horizontalScroll(rememberScrollState()).focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                LibraryPage.entries.forEach { destination ->
                    val selected = page == destination
                    XButton(onClick = { page = destination },
                        modifier = Modifier.focusRequester(navFocus.getValue(destination))
                            .onFocusChanged { if (it.isFocused) focusedNav = destination else if (focusedNav == destination) focusedNav = null }
                            .heightIn(min = if (compact) 34.dp else 42.dp)
                            .border(1.dp, if (selected) Accent.copy(alpha = .55f) else XViewColors.outline, XViewShapes.pill),
                        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                        // Phone chips are tighter so all four tabs stay reachable beside the gear icon.
                        contentPadding = if (compact) PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        else PaddingValues(horizontal = if (tv && page == LibraryPage.SEARCH) 14.dp else if (tv) 20.dp else 14.dp, vertical = 10.dp),
                        colors = ButtonDefaults.colors(containerColor = if (selected) Accent.copy(alpha = .22f) else Panel,
                            contentColor = if (selected) XViewColors.text else XViewColors.textSecondary,
                            focusedContainerColor = Accent, focusedContentColor = Canvas)) {
                        Text(ui(when(destination) {
                            LibraryPage.HOME -> UiR.string.videos
                            LibraryPage.SEARCH -> UiR.string.search
                            LibraryPage.LIKES -> UiR.string.my_likes
                            LibraryPage.FOLLOWING -> UiR.string.following_list
                        }), style = XViewTypography.navLabel, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        if (tv && page == LibraryPage.SEARCH) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            navButtons()
            Box(Modifier.weight(1f)) { search() }
        } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            navButtons()
            if (page == LibraryPage.SEARCH) search()
        }
    }
    val title = ui(when(page) {
        LibraryPage.HOME -> UiR.string.following
        LibraryPage.SEARCH -> UiR.string.search_title
        LibraryPage.LIKES -> UiR.string.liked_videos
        LibraryPage.FOLLOWING -> UiR.string.following_list
    })
    val opened = openedAuthor
    if (opened != null) {
        val repository = remember(library, opened.id) { object : TimelineRepository {
            override suspend fun getTimeline(request: TimelineRequest) = library.authorVideos(opened, request)
        } }
        // Back from a creator page returns to the previous library page instead of exiting.
        BackHandler { openedAuthor = null }
        key(repository) {
            HomeScreen(repository, translator, language, onMediaVisibility,
                title = ui(UiR.string.author_videos, opened.displayName), header = {
                    XButton(onClick = { openedAuthor = null },
                        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                        contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 20.dp, vertical = if (compact) 6.dp else 10.dp)) {
                        Text(ui(UiR.string.back_following), style = XViewTypography.navLabel)
                    }
                }, image = image, media = playerMedia, actions = actions,
                likeStates = likeOverrides, likePending = likePending.keys.toSet(), onToggleLike = toggleLike,
                notice = likeNotice, cache = feedCache, cacheKey = "author:${opened.id}",
                onOpenSettings = onOpenSettings)
        }
        return
    }
    stateHolder.SaveableStateProvider(page.name) {
    when {
        page == LibraryPage.FOLLOWING -> FollowingScreen(library, translator, language, onMediaVisibility, navigation, image, playerMedia,
            cache = authorCache, feedCache = feedCache, cacheKey = "following",
            actions = actions, likeStates = likeOverrides, likePending = likePending.keys.toSet(),
            onToggleLike = toggleLike, notice = likeNotice, onOpenSettings = onOpenSettings)
        page == LibraryPage.SEARCH && submitted.isEmpty() -> LibraryFrame(title, navigation, onOpenSettings) { Text(ui(UiR.string.search_intro), color = Muted) }
        else -> {
            val repository = remember(home, library, page, submitted, searchSort) {
                val destination = page
                val keyword = submitted
                val sort = searchSort
                object : TimelineRepository {
                    override suspend fun getTimeline(request: TimelineRequest): Page<Post> = when(destination) {
                        LibraryPage.SEARCH -> library.searchVideos(keyword, request, sort)
                        LibraryPage.LIKES -> library.likedVideos(request)
                        else -> home.getTimeline(request)
                    }
                }
            }
            key(repository) {
                val pageCacheKey = when (page) {
                    LibraryPage.HOME -> "home"
                    LibraryPage.SEARCH -> "search:$submitted:$searchSortName"
                    LibraryPage.LIKES -> "likes"
                    else -> page.name
                }
                HomeScreen(repository, translator, language, onMediaVisibility,
                    title = title, header = navigation, initialFocus = if (page == LibraryPage.SEARCH && submitted.isNotEmpty()) searchActionFocus else navFocus.getValue(page),
                    image = image, media = playerMedia, actions = actions,
                    likeStates = likeOverrides, likePending = likePending.keys.toSet(), onToggleLike = toggleLike,
                    notice = likeNotice, cache = feedCache, cacheKey = pageCacheKey, onOpenSettings = onOpenSettings)
            }
        }
    }
    }
}

@Composable
private fun SearchToggle(label: String, selected: Boolean, compact: Boolean, onClick: () -> Unit) {
    val tv = isTelevision()
    XButton(onClick = onClick,
        modifier = Modifier.heightIn(min = if (compact) 34.dp else if (tv) 40.dp else 38.dp)
            .border(1.dp, if (selected) Accent.copy(alpha = .55f) else XViewColors.outline, XViewShapes.pill),
        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
        contentPadding = if (compact) PaddingValues(horizontal = 12.dp, vertical = 6.dp) else PaddingValues(horizontal = 16.dp, vertical = 9.dp),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) Accent.copy(alpha = .22f) else Panel,
            contentColor = if (selected) XViewColors.text else XViewColors.textSecondary,
            focusedContainerColor = Accent, focusedContentColor = Canvas)) {
        Text(label, style = XViewTypography.chip, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun LibraryFrame(title: String, navigation: @Composable () -> Unit, onOpenSettings: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit) {
    val ui = rememberStrings()
    val tv = isTelevision()
    val compact = LocalConfiguration.current.screenWidthDp < 600
    Column(Modifier.fillMaxSize().background(Canvas).padding(horizontal = if (compact) 12.dp else 36.dp, vertical = if (compact) 8.dp else 14.dp)) {
        // Brand and navigation form one group; page content sits below it.
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(ui(UiR.string.app_title), style = XViewTypography.screenBrand, color = XViewColors.text)
                Text(title, style = XViewTypography.hint, color = Muted, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!tv && onOpenSettings != null) SettingsIconButton(onOpenSettings)
            }
            navigation()
        }
        Spacer(Modifier.height(if (compact) 10.dp else 16.dp))
        Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) { content() }
    }
}

@Composable
private fun FollowingScreen(library: VideoLibrary, translator: PostTranslator, language: String,
    onMediaVisibility: (Boolean) -> Unit, navigation: @Composable () -> Unit,
    image: @Composable (String?, Modifier, Int) -> Unit, media: @Composable (Post, List<Post>, () -> Unit, () -> Unit, PlayerActions) -> Unit,
    cache: FeedCache<AuthorSnapshot>? = null, feedCache: FeedCache<FeedSnapshot>? = null, cacheKey: String? = null,
    actions: PlayerActions = PlayerActions(), likeStates: Map<String, Boolean> = emptyMap(),
    likePending: Set<String> = emptySet(), onToggleLike: (Post) -> Unit = {}, notice: String = "",
    onOpenSettings: (() -> Unit)? = null) {
    val ui = rememberStrings()
    val compact = LocalConfiguration.current.screenWidthDp < 600
    val restored = remember(library, cacheKey) { cacheKey?.let { cache?.get(it) } }
    val restoredFresh = remember(restored) {
        restored != null && FeedCachePolicy.isFresh(restored.fetchedAt, java.time.Instant.now())
    }
    var authors by remember(library) { mutableStateOf(restored?.value?.authors ?: emptyList()) }
    var cursor by remember(library) { mutableStateOf(restored?.value?.cursor) }
    var hasMore by remember(library) { mutableStateOf(restored?.value?.hasMore ?: true) }
    val cursors = remember(library) { LinkedHashSet<String>().also { set -> restored?.value?.cursor?.let { set.add(it) } } }
    var loading by remember(library) { mutableStateOf(restored == null) }
    var message by remember(library) { mutableStateOf("") }
    var request by remember(library) { mutableIntStateOf(if (restoredFresh) 0 else 1) }
    val tv = isTelevision()
    var selected by remember(library) { mutableStateOf<Author?>(null) }
    val list = rememberLazyGridState()
    LaunchedEffect(library, request) {
        if (request == 0) return@LaunchedEffect
        if (!hasMore) return@LaunchedEffect
        loading = authors.isEmpty(); message = ""
        try {
            val firstPage = cursor == null
            val page = library.following(TimelineRequest(limit = 50, cursor = cursor))
            authors = (authors + page.items).distinctBy { it.id }.takeLast(400)
            if (firstPage) list.scrollToItem(0)
            val next = page.nextCursor
            hasMore = page.hasMore && next != null && next != cursor && next !in cursors
            cursor?.let { cursors.add(it) }
            while (cursors.size > 32) cursors.remove(cursors.first())
            cursor = if (hasMore) next else null
            if (cacheKey != null) cache?.put(cacheKey, AuthorSnapshot(authors, cursor, hasMore))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: ContentFailure) { message = ui.failure(failure.userMessage) }
        catch (_: Exception) { message = ui(UiR.string.feed_error) }
        finally { loading = false }
    }
    val authorFocus = remember { mutableMapOf<String, FocusRequester>() }
    var selectedAuthorId by remember { mutableStateOf<String?>(null) }
    BackHandler(selected != null) { selectedAuthorId = selected?.id; selected = null }
    LaunchedEffect(selected) {
        if (tv && selected == null) { withFrameNanos { }; selectedAuthorId?.let { authorFocus[it]?.requestFocus() } }
    }
    val author = selected
    if (author != null) {
        val repository = remember(library, author.id) { object : TimelineRepository {
            override suspend fun getTimeline(request: TimelineRequest) = library.authorVideos(author, request)
        } }
        HomeScreen(repository, translator, language, onMediaVisibility,
            title = ui(UiR.string.author_videos, author.displayName), header = {
                XButton(onClick = { selectedAuthorId = selected?.id; selected = null },
                    shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                    contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 20.dp, vertical = if (compact) 6.dp else 10.dp)) {
                    Text(ui(UiR.string.back_following), style = XViewTypography.navLabel)
                }
            }, image = image, media = { p, q, back, more, playerActions -> media(p, q, back, more, playerActions) },
            actions = actions, likeStates = likeStates, likePending = likePending, onToggleLike = onToggleLike,
            notice = notice, cache = feedCache, cacheKey = "author:${author.id}", onOpenSettings = onOpenSettings)
    } else LibraryFrame(ui(UiR.string.following_list), navigation, onOpenSettings) {
        Text(ui(UiR.string.following_intro), style = XViewTypography.body, color = XViewColors.textSecondary)
        var authorFilter by rememberSaveable { mutableStateOf("") }
        val filtered = remember(authors, authorFilter) {
            if (authorFilter.isBlank()) authors else authors.filter { matchesAuthor(it, authorFilter) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
            BasicTextField(value = authorFilter,
                onValueChange = { if (it.length <= 80 && it.none(Char::isISOControl)) authorFilter = it },
                singleLine = true, textStyle = XViewTypography.input.copy(color = XViewColors.text), cursorBrush = SolidColor(Accent),
                modifier = Modifier.weight(1f).height(if (compact) 40.dp else 46.dp).clip(XViewShapes.card).background(Panel)
                    .border(1.dp, XViewColors.outline, XViewShapes.card)
                    .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = if (compact) 8.dp else 12.dp),
                decorationBox = { inner -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    if (authorFilter.isEmpty()) Text(ui(UiR.string.filter_authors_hint), style = XViewTypography.body, color = Muted); inner()
                } })
            if (authorFilter.isNotEmpty()) XButton(onClick = { authorFilter = "" },
                shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                contentPadding = if (compact) PaddingValues(horizontal = 12.dp, vertical = 7.dp) else PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                Text(ui(UiR.string.filter_clear), style = XViewTypography.chip)
            }
        }
        // Lightweight count row keeps the local creator filter transparent.
        Text(ui(UiR.string.following_count, filtered.size, authors.size),
            style = if (compact) XViewTypography.compactMeta else XViewTypography.meta, color = Muted)
        PullRefreshLayout(refreshing = loading && authors.isEmpty(),
            atTop = { !list.canScrollBackward },
            onRefresh = { if (!loading) { authors = emptyList(); cursor = null; cursors.clear(); hasMore = true; request++ } },
            modifier = Modifier.weight(1f)) {
        val gridColumns = if (compact) GridCells.Fixed(2) else GridCells.Adaptive(if (tv) 300.dp else 220.dp)
        LazyVerticalGrid(columns = gridColumns, state = list, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(if (compact) 2.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else if (tv) 20.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else if (tv) 20.dp else 16.dp)) {
            items(filtered, key = { it.id }) { item ->
                val creatorShape = XViewShapes.creator
                // Identity (avatar + name/handle) → bio 10dp → action hint 12dp.
                val creatorContent: @Composable () -> Unit = {
                    Column(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                            image(item.avatarUrl, Modifier.size(if (compact) 36.dp else 48.dp).clip(creatorShape), AVATAR_MAX_PX)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 2.dp)) {
                                Text(item.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = if (compact) XViewTypography.compactAuthor else XViewTypography.authorName, color = XViewColors.text)
                                Text(ui(UiR.string.user_handle, item.username),
                                    style = if (compact) XViewTypography.compactMeta else XViewTypography.meta, color = Muted,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        val description = item.description
                        if (!description.isNullOrBlank()) {
                            Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
                            Text(description, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = if (compact) XViewTypography.compactBody else XViewTypography.bio, color = XViewColors.textSecondary)
                        }
                        Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
                        Text(ui(UiR.string.videos), style = XViewTypography.chip, color = Accent)
                    }
                }
                val creatorFocus = remember(item.id) { FocusRequester() }
                DisposableEffect(item.id) { authorFocus[item.id] = creatorFocus; onDispose { authorFocus.remove(item.id) } }
                if (tv) XButton(onClick = { selectedAuthorId = item.id; selected = item }, modifier = Modifier.fillMaxWidth().focusRequester(creatorFocus),
                    shape = ButtonDefaults.shape(shape = creatorShape),
                    colors = ButtonDefaults.colors(containerColor = Panel, contentColor = XViewColors.text,
                        focusedContainerColor = XViewColors.focused, focusedContentColor = XViewColors.text),
                    contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 18.dp, vertical = if (compact) 10.dp else 16.dp)) { creatorContent() }
                else Box(Modifier.fillMaxWidth().clip(creatorShape).background(Panel)
                    .clickable { selected = item }.padding(horizontal = if (compact) 12.dp else 18.dp, vertical = if (compact) 10.dp else 16.dp)) { creatorContent() }
            }
            item(key = "following-pagination", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        loading -> LoadingIndicator(label = ui(UiR.string.loading))
                        message.isNotEmpty() -> XButton(onClick = { request++ }) {
                            Text(ui(UiR.string.retry, message), style = XViewTypography.chip)
                        }
                        hasMore -> XButton(onClick = { request++ }) { Text(ui(UiR.string.load_more), style = XViewTypography.chip) }
                        authors.isEmpty() -> Text(ui(UiR.string.no_following), style = XViewTypography.body, color = Muted)
                        filtered.isEmpty() -> Text(ui(UiR.string.no_filtered_authors), style = XViewTypography.body, color = Muted)
                        else -> Text(ui(UiR.string.feed_end), style = XViewTypography.body, color = Muted)
                    }
                    if (tv && !loading) XButton(onClick = { authors = emptyList(); cursor = null; cursors.clear(); hasMore = true; request++ }) {
                        Text(ui(UiR.string.refresh), style = XViewTypography.chip)
                    }
                }
            }
        }
        }
    }
}

/** Local, case-insensitive creator filter over the already loaded list; never triggers network work. */
private fun matchesAuthor(author: Author, query: String): Boolean {
    val needle = query.trim().trimStart('@')
    if (needle.isEmpty()) return true
    return author.displayName.contains(needle, ignoreCase = true) ||
        author.username.contains(needle, ignoreCase = true) ||
        author.description?.contains(needle, ignoreCase = true) == true
}
