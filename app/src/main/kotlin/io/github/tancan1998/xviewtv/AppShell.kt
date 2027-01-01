package io.github.tancan1998.xviewtv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import io.github.tancan1998.xviewtv.core.designsystem.*
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR
import io.github.tancan1998.xviewtv.core.domain.EndBehavior
import io.github.tancan1998.xviewtv.core.domain.PlaybackPolicy
import io.github.tancan1998.xviewtv.core.domain.QualityPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Destination { HOME, ACCOUNTS, LOGIN, PROXY, SETTINGS }

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun AppShell(
    registerMenuHandler: ((() -> Boolean)?) -> Unit,
    home: @Composable (WebAccount, io.github.tancan1998.xviewtv.core.network.ProxyConfig, (() -> Unit)?) -> Unit,
) {
    val mediaOverlay = remember { mutableStateOf(false) }
    val ui = rememberStrings()
    val tv = isTelevision()
    val context = LocalContext.current
    val preferences = remember { AppPreferences(context) }
    var account by remember { mutableStateOf<WebAccount?>(null) }
    var restoring by remember { mutableStateOf(true) }
    var restoreFailed by remember { mutableStateOf(false) }
    var restoreAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(restoreAttempt) {
        restoring = true
        restoreFailed = false
        try { account = withContext(Dispatchers.IO) { SessionVault(context).load()?.account } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { restoreFailed = true }
        finally { restoring = false }
    }
    var destination by rememberSaveable { mutableStateOf(Destination.HOME) }
    var settingsVisible by remember { mutableStateOf(false) }
    var seekBack by remember { mutableIntStateOf(preferences.seekBack()) }
    var seekForward by remember { mutableIntStateOf(preferences.seekForward()) }
    var endBehavior by remember { mutableStateOf(preferences.endBehavior()) }
    var playbackSpeed by remember { mutableFloatStateOf(preferences.playbackSpeed()) }
    var qualityPreference by remember { mutableStateOf(preferences.qualityPreference()) }
    var language by remember { mutableStateOf(preferences.language()) }
    var proxy by remember { mutableStateOf(preferences.readProxy()) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val pageState = rememberSaveableStateHolder()
    val homeFocus = remember { FocusRequester() }
    val homeRegistry = remember { TvHomeFocusRegistry() }
    var menuReturnFocus by remember { mutableStateOf<FocusRequester?>(null) }
    val settingsFocus = remember { FocusRequester() }
    val pageFocus = remember { FocusRequester() }
    val go: (Destination) -> Unit = { destination = it; settingsVisible = false; message = "" }
    val back: () -> Unit = {
        if (destination == Destination.LOGIN) go(Destination.ACCOUNTS)
        else if (destination == Destination.ACCOUNTS || destination == Destination.PROXY) go(Destination.SETTINGS)
        else { go(Destination.HOME); settingsVisible = false }
    }
    val dismissSettings: () -> Unit = { settingsVisible = false }
    val currentAccount = account
    val welcomeFocus = remember { FocusRequester() }
    val showTvWelcome = tv && currentAccount == null && !restoring && !restoreFailed
    val handleMenuPress by rememberUpdatedState<() -> Boolean> {
        if (destination != Destination.HOME || mediaOverlay.value) {
            false
        } else {
            if (settingsVisible) {
                dismissSettings()
            } else {
                menuReturnFocus = homeRegistry.last
                settingsVisible = true
            }
            true
        }
    }
    if (tv) {
        DisposableEffect(registerMenuHandler) {
            registerMenuHandler { handleMenuPress() }
            onDispose { registerMenuHandler(null) }
        }
    }
    LaunchedEffect(destination, settingsVisible, showTvWelcome) {
        when {
            destination != Destination.HOME -> runCatching { pageFocus.requestFocus() }
            settingsVisible -> runCatching { settingsFocus.requestFocus() }
            showTvWelcome -> {
                menuReturnFocus = null
                welcomeFocus.requestFocus()
            }
            else -> {
                val saved = menuReturnFocus
                menuReturnFocus = null
                val restored = saved?.let { runCatching { it.requestFocus() }.getOrDefault(false) } ?: homeRegistry.restore()
                if (!restored) runCatching { homeFocus.requestFocus() }
            }
        }
    }
    BackHandler(enabled = destination != Destination.HOME || settingsVisible) {
        if (destination == Destination.HOME && settingsVisible) dismissSettings() else back()
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().onPreviewKeyEvent { event ->
        if (tv && settingsVisible && !mediaOverlay.value && destination == Destination.HOME &&
            event.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)) {
            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) dismissSettings()
            true
        } else false
    }) {
        Box(Modifier.fillMaxSize()) {
            // The home/account tree stays composed while in-app pages (settings, accounts, login,
            // proxy) are open or while the app is backgrounded: XWebClient, MediaImages, FeedCache
            // and scroll positions survive, so returning is instant with no skeleton reload.
            CompositionLocalProvider(LocalMediaOverlay provides mediaOverlay,
                LocalTvHomeFocusRegistry provides homeRegistry) {
                    Box(Modifier.fillMaxSize().focusRequester(homeFocus).focusGroup()) {
                        if (restoring) DetailPage(ui(UiR.string.app_title), ui(UiR.string.restoring)) {
                            LoadingIndicator(label = ui(UiR.string.restoring)); MediaSkeleton()
                        } else if (restoreFailed) {
                            DetailPage(ui(UiR.string.app_title), ui(UiR.string.vault_unavailable)) {
                                XButton(onClick = { restoreAttempt++ }) { Text(ui(UiR.string.vault_retry)) }
                            }
                        } else if (currentAccount == null) {
                            DetailPage(ui(UiR.string.welcome), ui(UiR.string.welcome_subtitle)) {
                                Text(ui(if (tv) UiR.string.welcome_tv else UiR.string.welcome_phone))
                                if (tv) {
                                    XButton(
                                        onClick = { go(Destination.SETTINGS) },
                                        modifier = Modifier.focusRequester(welcomeFocus),
                                    ) { Text(ui(UiR.string.settings)) }
                                }
                            }
                        } else home(currentAccount, proxy, if (tv) null else { { go(Destination.SETTINGS) } })
                    }
            }
            if (destination != Destination.HOME) {
                // Opaque page above the still-composed home tree; the tap sink stops touches from
                // falling through to hidden home controls.
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .pointerInput(Unit) { detectTapGestures { } }) {
                    pageState.SaveableStateProvider(destination.name) {
                        when (destination) {
                        Destination.ACCOUNTS -> AccountsPage(account, pageFocus, onAccount = {
                            if (it?.id != account?.id) { homeRegistry.last = null; pageState.removeState(Destination.HOME.name) }
                            account = it
                            restoreFailed = false
                        }, add = { go(Destination.LOGIN) }, back = back)
                        Destination.LOGIN -> LoginPage(proxy, pageFocus, account, onAccount = {
                            if (it?.id != account?.id) { homeRegistry.last = null; pageState.removeState(Destination.HOME.name) }
                            account = it
                            restoreFailed = false
                        }, back = back)
                        Destination.PROXY -> ProxyPage(proxy, initialFocus = pageFocus, onSave = { candidate ->
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) { preferences.saveProxy(candidate) }
                                if (saved) { proxy = candidate; message = ui(UiR.string.proxy_applied) }
                                else message = ui(UiR.string.save_failed)
                            }
                        }, saveMessage = message)
                        Destination.SETTINGS -> DetailPage(ui(UiR.string.settings), ui(UiR.string.settings_subtitle)) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                                // Quick entries stay 10dp apart and 20dp from the first settings card below.
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    XButton(onClick = { go(Destination.ACCOUNTS) },
                                        modifier = Modifier.focusRequester(pageFocus).heightIn(min = 46.dp),
                                        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                                        Text(ui(UiR.string.account_link, account?.let { "@${it.username}" } ?: ui(UiR.string.not_signed)),
                                            style = XViewTypography.navLabel)
                                    }
                                    XButton(onClick = { go(Destination.PROXY) },
                                        modifier = Modifier.heightIn(min = 46.dp),
                                        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
                                        Text(ui(UiR.string.network_link, ui(when (proxy.mode) { io.github.tancan1998.xviewtv.core.network.ProxyMode.DIRECT -> UiR.string.direct; io.github.tancan1998.xviewtv.core.network.ProxyMode.HTTP -> UiR.string.http_proxy; io.github.tancan1998.xviewtv.core.network.ProxyMode.SOCKS5 -> UiR.string.socks_proxy })),
                                            style = XViewTypography.navLabel)
                                    }
                                }
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                                    SettingsSection(ui(UiR.string.language)) {
                                        val languages = context.resources.getStringArray(UiR.array.supported_language_tags).toList()
                                        val labels = context.resources.getStringArray(UiR.array.supported_language_labels)
                                        ChoiceRow(languages, language, label = { labels[languages.indexOf(it)] }) { value -> scope.launch {
                                            if (withContext(Dispatchers.IO) { preferences.saveLanguage(value) }) language = value
                                            else message = ui(UiR.string.save_failed)
                                        } }
                                    }
                                    SettingsSection(ui(UiR.string.playback)) {
                                        SettingGroup(ui(UiR.string.seek_back)) {
                                            ChoiceRow(PlaybackPolicy.seekChoices, seekBack,
                                                label = { ui(UiR.string.seconds, it) }) { value -> scope.launch {
                                                if (withContext(Dispatchers.IO) { preferences.saveSeek(value, seekForward) }) seekBack = value
                                                else message = ui(UiR.string.save_failed)
                                            } }
                                        }
                                        SettingGroup(ui(UiR.string.seek_forward)) {
                                            ChoiceRow(PlaybackPolicy.seekChoices, seekForward,
                                                label = { ui(UiR.string.seconds, it) }) { value -> scope.launch {
                                                if (withContext(Dispatchers.IO) { preferences.saveSeek(seekBack, value) }) seekForward = value
                                                else message = ui(UiR.string.save_failed)
                                            } }
                                        }
                                        SettingGroup(ui(UiR.string.end_behavior)) {
                                            ChoiceRow(EndBehavior.entries.toList(), endBehavior, label = { value -> ui(when (value) {
                                                EndBehavior.AUTO_NEXT -> UiR.string.end_behavior_auto
                                                EndBehavior.LOOP_ONE -> UiR.string.end_behavior_loop
                                                EndBehavior.STOP -> UiR.string.end_behavior_stop
                                            }) }) { value -> scope.launch {
                                                if (withContext(Dispatchers.IO) { preferences.saveEndBehavior(value) }) endBehavior = value
                                                else message = ui(UiR.string.save_failed)
                                            } }
                                        }
                                        SettingGroup(ui(UiR.string.default_speed)) {
                                            ChoiceRow(PlaybackPolicy.speeds, playbackSpeed, label = { speedText(it) }) { value -> scope.launch {
                                                if (withContext(Dispatchers.IO) { preferences.savePlaybackSpeed(value) }) playbackSpeed = value
                                                else message = ui(UiR.string.save_failed)
                                            } }
                                        }
                                        SettingGroup(ui(UiR.string.default_quality)) {
                                            ChoiceRow(QualityPreference.entries.toList(), qualityPreference, label = { value -> ui(when (value) {
                                                QualityPreference.AUTO -> UiR.string.quality_auto
                                                QualityPreference.HIGHEST -> UiR.string.quality_highest
                                                QualityPreference.DATA_SAVER -> UiR.string.quality_data_saver
                                            }) }) { value -> scope.launch {
                                                if (withContext(Dispatchers.IO) { preferences.saveQualityPreference(value) }) qualityPreference = value
                                                else message = ui(UiR.string.save_failed)
                                            } }
                                        }
                                        SettingGroup(ui(UiR.string.hardware)) {
                                            Text(ui(UiR.string.hold_hint), style = XViewTypography.hint, color = XViewColors.muted)
                                        }
                                    }
                                }
                                Text(ui(UiR.string.about), style = XViewTypography.hint, color = XViewColors.muted)
                                if (message.isNotEmpty()) Text(message, style = XViewTypography.body, color = MaterialTheme.colorScheme.primary)
                                XButton(onClick = back,
                                    shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
                                    Text(ui(UiR.string.back_home), style = XViewTypography.navLabel)
                                }
                            }
                        }
                            else -> Unit
                        }
                    }
                }
            }
        }
        // TV keeps the MENU-driven floating settings button; phones render the gear inside the
        // title row so it stays vertically aligned with the XView brand (onOpenSettings callback).
        if (tv && destination == Destination.HOME && !mediaOverlay.value && settingsVisible) {
            val settingsLabel = ui(UiR.string.settings)
            XButton(onClick = { go(Destination.SETTINGS) },
                modifier = Modifier.align(Alignment.TopEnd).padding(24.dp).focusRequester(settingsFocus)
                    .semantics { contentDescription = settingsLabel },
                shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Text("\u2699", style = XViewTypography.screenBrand)
            }
        }
    }
}

@Composable
internal fun DetailPage(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    val tv = isTelevision()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 600.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding()
            .padding(horizontal = if (compact) 20.dp else 48.dp, vertical = if (tv) 36.dp else 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 840.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(title, style = XViewTypography.pageTitle, color = XViewColors.text)
                Text(subtitle, style = XViewTypography.body, color = XViewColors.textSecondary)
                content()
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(XViewShapes.section).background(MaterialTheme.colorScheme.surface).padding(24.dp)) {
        Text(title, style = XViewTypography.sectionTitle, color = XViewColors.text)
        Spacer(Modifier.height(12.dp))
        // Adjacent setting groups inside one card stay 20dp apart.
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) { content() }
    }
}

/** One setting: its label hugs the option row below at 8dp. */
@Composable
private fun SettingGroup(label: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = XViewTypography.authorName, color = XViewColors.textSecondary)
        content()
    }
}

/** Compact speed labels for the settings rows and TV controls, e.g. 0.75x / 1.0x. */
internal fun speedText(value: Float): String =
    if (value == value.toInt().toFloat()) "${value.toInt()}.0x" else "${value}x"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(items: List<T>, selected: T, label: (T) -> String, choose: (T) -> Unit) {
    val ui = rememberStrings()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEach { item ->
            val active = item == selected
            XButton(onClick = { choose(item) },
                modifier = Modifier.heightIn(min = 38.dp)
                    .border(1.dp, if (active) XViewColors.primary.copy(alpha = .55f) else XViewColors.outline, XViewShapes.pill),
                shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                colors = ButtonDefaults.colors(
                    containerColor = if (active) MaterialTheme.colorScheme.primary.copy(alpha = .2f) else MaterialTheme.colorScheme.background,
                    contentColor = if (active) MaterialTheme.colorScheme.primary else XViewColors.textSecondary,
                    focusedContainerColor = MaterialTheme.colorScheme.primary, focusedContentColor = MaterialTheme.colorScheme.background)) {
                Text(if (active) ui(UiR.string.selected_option, label(item)) else label(item), style = XViewTypography.chip)
            }
        }
    }
}
