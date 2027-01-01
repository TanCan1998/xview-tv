package io.github.tancan1998.xviewtv

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.tv.material3.Text
import io.github.tancan1998.xviewtv.core.domain.ResumePositions
import io.github.tancan1998.xviewtv.core.network.*
import io.github.tancan1998.xviewtv.feature.home.LibraryScreen
import kotlinx.coroutines.*
import androidx.compose.ui.platform.LocalLocale
import io.github.tancan1998.xviewtv.core.designsystem.*
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR

@Composable
internal fun AppContent(registerMenuHandler: ((() -> Boolean)?) -> Unit) {
    val ui = rememberStrings()
    AppShell(registerMenuHandler) { account, proxy, openSettings ->
        val mediaOverlay = LocalMediaOverlay.current
        val context = LocalContext.current.applicationContext
        // The account tree stays composed across ON_PAUSE/ON_RESUME: XWebClient, MediaImages,
        // FeedCache and scroll state survive a trip to another app. Player auto-pause is handled
        // by MediaViewer's own ON_PAUSE observer, independent of this tree.
        key(account.id) {
            var client by remember(account, proxy) { mutableStateOf<XWebClient?>(null) }
            val owned = remember(account, proxy) { java.util.concurrent.atomic.AtomicReference<XWebClient?>(null) }
            val images = remember(account, proxy) { MediaImages(context, proxy) }
            // Account-scoped in-memory resume table; cleared automatically when the account changes.
            val resume = remember(account.id) { ResumePositions() }
            var error by remember(account, proxy) { mutableStateOf(false) }
            var restoreAttempt by remember(account, proxy) { mutableIntStateOf(0) }
            LaunchedEffect(account, proxy, restoreAttempt) {
                error = false
                try {
                    val saved = withContext(Dispatchers.IO) { SessionVault(context).load() }
                    check(saved?.account?.id == account.id)
                    val created = XWebClient(proxy, saved!!.session, account.id, account.username,
                        snapshots = ProtocolSnapshotPrefs(context))
                    owned.set(created); client = created
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = true }
            }
            DisposableEffect(account, proxy) { onDispose { owned.getAndSet(null)?.close(); images.close() } }
            val locale = LocalLocale.current.platformLocale
            val lang = if (locale.language == "zh") {
                if (locale.country in setOf("TW","HK","MO") || locale.script == "Hant") "zh-Hant" else "zh"
            } else locale.language.ifBlank { "en" }
            client?.let { web ->
                LibraryScreen(web, web, web, lang, onMediaVisibility = { mediaOverlay?.value = it },
                    image = { url, modifier, maxPx -> RemoteImage(images, url, modifier, maxPx = maxPx) },
                    media = { post, queue, back, more, actions ->
                        MediaViewer(post, queue, proxy, back, more, actions, translator = web, language = lang, resume = resume,
                            avatar = { url, modifier -> RemoteImage(images, url, modifier, maxPx = 160) })
                    },
                    accountKey = account.id, engagement = web, onOpenSettings = openSettings)
            } ?: DetailPage(ui(UiR.string.app_title), ui(if (error) UiR.string.restore_failed else UiR.string.restoring)) {
                if (error) {
                    XButton(onClick = { restoreAttempt++ }) { Text(ui(UiR.string.vault_retry)) }
                } else {
                    // Cold-start vault read or account switch always shows an explicit loading state.
                    LoadingIndicator(label = ui(UiR.string.restoring)); MediaSkeleton()
                }
            }
        }
    }
}
