package io.github.tancan1998.xviewtv.feature.home

import androidx.activity.compose.BackHandler
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
    image: @Composable (String?, Modifier) -> Unit,
    media: @Composable (Post, List<Post>, () -> Unit, () -> Unit, PlayerActions) -> Unit,
    accountKey: String = "", engagement: PostEngagement? = null) {
    val ui = rememberStrings()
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
    var openedAuthor by remember(accountKey) { mutableStateOf<Author?>(null) }
    val actions = PlayerActions(
        likeStates = likeOverrides,
        likePending = likePending.keys.toSet(),
        toggleLike = toggleLike,
        openAuthor = { openedAuthor = it },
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
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicTextField(value = draft, onValueChange = { if (it.length <= 500 && it.none(Char::isISOControl)) draft = it },
                    singleLine = true, textStyle = TextStyle(color = XViewColors.text), cursorBrush = SolidColor(Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.weight(1f).height(40.dp).focusRequester(searchFieldFocus)
                        .onFocusChanged { fieldFocused = it.isFocused }.clip(shape).background(Panel)
                        .border(if (fieldFocused) 2.dp else 1.dp, if (fieldFocused) Accent else Muted, shape)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    decorationBox = { inner -> Box { if (draft.isEmpty()) Text(ui(UiR.string.search_hint), color = Muted); inner() } })
                XButton(onClick = submit, enabled = draft.isNotBlank(), modifier = Modifier.focusRequester(searchActionFocus),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) { Text(ui(UiR.string.search)) }
            }
            Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchToggle(ui(UiR.string.search_sort_latest), searchSort == SearchSort.LATEST) { searchSortName = SearchSort.LATEST.name }
                SearchToggle(ui(UiR.string.search_sort_top), searchSort == SearchSort.TOP) { searchSortName = SearchSort.TOP.name }
            }
            if (searchHistory.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ui(UiR.string.search_history_title), style = MaterialTheme.typography.labelSmall, color = Muted)
                    searchHistory.forEach { entry ->
                        XButton(onClick = { submitQuery(entry) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            colors = ButtonDefaults.colors(containerColor = Panel, contentColor = Muted,
                                focusedContainerColor = Accent, focusedContentColor = Canvas)) {
                            Text(entry, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                    XButton(onClick = {
                        searchHistory = emptyList()
                        searchHistoryPrefs.edit().remove("entries").apply()
                    }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(ui(UiR.string.search_history_clear), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
    val navigation: @Composable () -> Unit = {
        val navButtons: @Composable () -> Unit = {
            Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryPage.entries.forEach { destination ->
                    XButton(onClick = { page = destination }, modifier = Modifier.focusRequester(navFocus.getValue(destination))
                        .onFocusChanged { if (it.isFocused) focusedNav = destination else if (focusedNav == destination) focusedNav = null },
                        contentPadding = PaddingValues(horizontal = if (tv && page == LibraryPage.SEARCH) 10.dp else 16.dp, vertical = 10.dp),
                        colors = ButtonDefaults.colors(containerColor = if (page == destination) Accent.copy(alpha = .18f) else Panel,
                            contentColor = if (page == destination) Accent else Muted,
                            focusedContainerColor = Accent, focusedContentColor = Canvas)) {
                        Text(ui(when(destination) {
                            LibraryPage.HOME -> UiR.string.videos
                            LibraryPage.SEARCH -> UiR.string.search
                            LibraryPage.LIKES -> UiR.string.my_likes
                            LibraryPage.FOLLOWING -> UiR.string.following_list
                        }))
                    }
                }
            }
        }
        if (tv && page == LibraryPage.SEARCH) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            navButtons()
            Box(Modifier.weight(1f)) { search() }
        } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        key(repository) {
            HomeScreen(repository, translator, language, onMediaVisibility,
                title = ui(UiR.string.author_videos, opened.displayName), header = {
                    XButton(onClick = { openedAuthor = null }) { Text(ui(UiR.string.back_following)) }
                }, image = image, media = playerMedia, actions = actions,
                likeStates = likeOverrides, likePending = likePending.keys.toSet(), onToggleLike = toggleLike,
                notice = likeNotice)
        }
        return
    }
    stateHolder.SaveableStateProvider(page.name) {
    when {
        page == LibraryPage.FOLLOWING -> FollowingScreen(library, translator, language, onMediaVisibility, navigation, image, playerMedia)
        page == LibraryPage.SEARCH && submitted.isEmpty() -> LibraryFrame(title, navigation) { Text(ui(UiR.string.search_intro), color = Muted) }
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
                HomeScreen(repository, translator, language, onMediaVisibility,
                    title = title, header = navigation, initialFocus = if (page == LibraryPage.SEARCH && submitted.isNotEmpty()) searchActionFocus else navFocus.getValue(page),
                    image = image, media = playerMedia, actions = actions,
                    likeStates = likeOverrides, likePending = likePending.keys.toSet(), onToggleLike = toggleLike,
                    notice = likeNotice)
            }
        }
    }
    }
}

@Composable
private fun SearchToggle(label: String, selected: Boolean, onClick: () -> Unit) {
    XButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) Accent.copy(alpha = .22f) else Panel,
            contentColor = if (selected) Accent else Muted,
            focusedContainerColor = Accent, focusedContentColor = Canvas)) {
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun LibraryFrame(title: String, navigation: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val ui = rememberStrings()
    Column(Modifier.fillMaxSize().background(Canvas).padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(end = 96.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(ui(UiR.string.app_title), style = MaterialTheme.typography.titleLarge, color = XViewColors.text)
            Text(title, style = MaterialTheme.typography.labelSmall, color = Muted, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        navigation()
        content()
    }
}

@Composable
private fun FollowingScreen(library: VideoLibrary, translator: PostTranslator, language: String,
    onMediaVisibility: (Boolean) -> Unit, navigation: @Composable () -> Unit,
    image: @Composable (String?, Modifier) -> Unit, media: @Composable (Post, List<Post>, () -> Unit, () -> Unit, PlayerActions) -> Unit) {
    val ui = rememberStrings()
    var authors by remember(library) { mutableStateOf<List<Author>>(emptyList()) }
    var cursor by remember(library) { mutableStateOf<String?>(null) }
    var hasMore by remember(library) { mutableStateOf(true) }
    val cursors = remember(library) { LinkedHashSet<String>() }
    var loading by remember(library) { mutableStateOf(true) }
    var message by remember(library) { mutableStateOf("") }
    var request by remember(library) { mutableIntStateOf(0) }
    val tv = isTelevision()
    var selected by remember(library) { mutableStateOf<Author?>(null) }
    val list = rememberLazyGridState()
    LaunchedEffect(library, request) {
        if (!hasMore) return@LaunchedEffect
        loading = true; message = ""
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
                XButton(onClick = { selectedAuthorId = selected?.id; selected = null }) { Text(ui(UiR.string.back_following)) }
            }, image = image, media = { p, q, back, more, playerActions -> media(p, q, back, more, playerActions) },
            actions = PlayerActions(), likeStates = emptyMap(), likePending = emptySet(), onToggleLike = {})
    } else LibraryFrame(ui(UiR.string.following_list), navigation) {
        Text(ui(UiR.string.following_intro), color = Muted)
        var authorFilter by rememberSaveable { mutableStateOf("") }
        val filtered = remember(authors, authorFilter) {
            if (authorFilter.isBlank()) authors else authors.filter { matchesAuthor(it, authorFilter) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BasicTextField(value = authorFilter,
                onValueChange = { if (it.length <= 80 && it.none(Char::isISOControl)) authorFilter = it },
                singleLine = true, textStyle = TextStyle(color = XViewColors.text), cursorBrush = SolidColor(Accent),
                modifier = Modifier.weight(1f).height(38.dp).clip(XViewShapes.card).background(Panel)
                    .border(1.dp, Muted, XViewShapes.card).padding(horizontal = 12.dp, vertical = 9.dp),
                decorationBox = { inner -> Box { if (authorFilter.isEmpty()) Text(ui(UiR.string.filter_authors_hint), color = Muted); inner() } })
            if (authorFilter.isNotEmpty()) XButton(onClick = { authorFilter = "" }) { Text(ui(UiR.string.filter_clear)) }
        }
        PullRefreshLayout(refreshing = loading && authors.isEmpty(),
            atTop = { !list.canScrollBackward },
            onRefresh = { if (!loading) { authors = emptyList(); cursor = null; cursors.clear(); hasMore = true; request++ } },
            modifier = Modifier.weight(1f)) {
        LazyVerticalGrid(columns = GridCells.Adaptive(if (tv) 300.dp else 220.dp), state = list, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(filtered, key = { it.id }) { item ->
                val creatorShape = XViewShapes.creator
                val creatorContent: @Composable () -> Unit = {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            image(item.avatarUrl, Modifier.size(44.dp).clip(creatorShape))
                            Column(Modifier.weight(1f)) {
                                Text(item.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ui(UiR.string.user_handle, item.username), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        val description = item.description
                        if (!description.isNullOrBlank()) {
                            Text(description, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = Muted)
                        }
                        Text(ui(UiR.string.videos), style = MaterialTheme.typography.labelSmall, color = Accent)
                    }
                }
                val creatorFocus = remember(item.id) { FocusRequester() }
                DisposableEffect(item.id) { authorFocus[item.id] = creatorFocus; onDispose { authorFocus.remove(item.id) } }
                if (tv) XButton(onClick = { selectedAuthorId = item.id; selected = item }, modifier = Modifier.fillMaxWidth().focusRequester(creatorFocus),
                    shape = ButtonDefaults.shape(shape = creatorShape),
                    colors = ButtonDefaults.colors(containerColor = Panel, contentColor = XViewColors.text,
                        focusedContainerColor = XViewColors.focused, focusedContentColor = XViewColors.text),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) { creatorContent() }
                else Box(Modifier.fillMaxWidth().clip(creatorShape).background(Panel)
                    .clickable { selected = item }.padding(horizontal = 14.dp, vertical = 12.dp)) { creatorContent() }
            }
            item(key = "following-pagination", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        loading -> LoadingIndicator(label = ui(UiR.string.loading))
                        message.isNotEmpty() -> XButton(onClick = { request++ }) { Text(ui(UiR.string.retry, message)) }
                        hasMore -> XButton(onClick = { request++ }) { Text(ui(UiR.string.load_more)) }
                        authors.isEmpty() -> Text(ui(UiR.string.no_following), color = Muted)
                        filtered.isEmpty() -> Text(ui(UiR.string.no_filtered_authors), color = Muted)
                        else -> Text(ui(UiR.string.feed_end), color = Muted)
                    }
                    if (tv && !loading) XButton(onClick = { authors = emptyList(); cursor = null; cursors.clear(); hasMore = true; request++ }) { Text(ui(UiR.string.refresh)) }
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
