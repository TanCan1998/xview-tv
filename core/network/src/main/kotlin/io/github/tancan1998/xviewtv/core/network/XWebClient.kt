package io.github.tancan1998.xviewtv.core.network

import io.github.tancan1998.xviewtv.core.domain.*
import io.github.tancan1998.xviewtv.core.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Account/config scoped; no Activity, global job, cookie jar, response or raw JSON retained. */
class XWebClient internal constructor(private val http: OkHttpClient, private val session: WebSession,
    private val accountId: String?, private val onEvidence: ((String) -> Unit)?, private val accountHandle: String? = null,
    private val snapshots: ProtocolSnapshotStore? = null) : TimelineRepository, VideoLibrary, PostTranslator, PostEngagement, Closeable {
    constructor(config: ProxyConfig, session: WebSession, accountId: String? = null, accountHandle: String? = null,
        onEvidence: ((String) -> Unit)? = null, snapshots: ProtocolSnapshotStore? = null) : this(NetworkPolicy.client(config), session, accountId, onEvidence, accountHandle, snapshots)
    private val protocolLock = Mutex()
    private val protocols = java.util.concurrent.ConcurrentHashMap<String, Protocol>()
    @Volatile private var closed = false
    private val translationPermits = Semaphore(2)
    private val translationsInFlight = HashMap<String, CompletableDeferred<PostTranslation>>()
    private val translations = object : LinkedHashMap<String, PostTranslation>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PostTranslation>?) = size > 160
    }
    private var translationBlockedUntil = 0L
    private var snapshotsLoaded = false
    private data class Protocol(val query: String, val bearer: String, val features: JSONObject, val toggles: JSONObject,
        val relay: WebProtocolDiscovery.RelayOperation? = null)
    private fun base(url: String, authenticated: Boolean = true): Request.Builder {
        val builder = Request.Builder().url(url).header("User-Agent", WEB_UA)
        if (authenticated) {
            require(builder.build().url.host == "x.com")
            builder.header("Cookie", "auth_token=${session.authToken}; ct0=${session.csrf}")
                .header("x-csrf-token", session.csrf).header("x-twitter-auth-type", "OAuth2Session")
                .header("x-twitter-active-user", "yes").header("Referer", "https://x.com/home")
        }
        return builder
    }
    private suspend fun text(request: Request, maxBytes: Long = 4L * 1024 * 1024): String {
        check(!closed)
        val response = suspendCancellableCoroutine<Response> { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { NetworkPolicy.cancel(call) }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(WebSessionFailure("网络请求失败，请检查代理或稍后重试。"))
                }
                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response) { _, value, _ -> NetworkPolicy.dispose(value) }
                }
            })
        }
        try {
            return withContext(Dispatchers.IO) {
                response.use {
                if (request.url.host == "x.com" && request.url.encodedPath.startsWith("/i/api/graphql/")) {
                    onEvidence?.invoke("${request.method} ${request.url.encodedPath} HTTP=${it.code}")
                }
                if (it.code != 200) throw WebHttpFailure(it.code, retryDelay(it),
                    if (it.code in setOf(401,403)) "X 会话失效或受限，请在浏览器确认账号。" else "X 返回 HTTP ${it.code}，请稍后重试。",
                    if (request.url.host == "abs.twimg.com") "asset:" + request.url.encodedPath.substringAfterLast('/') else request.url.encodedPath.substringAfterLast('/'))
                val source = it.body?.source() ?: throw WebSessionFailure("X 响应为空。")
                source.request(maxBytes + 1)
                if (source.buffer.size > maxBytes) throw WebSessionFailure("X 响应超出安全大小限制。")
                source.readUtf8()
                }
            }
        } finally { NetworkPolicy.dispose(response) }
    }
    private var discoveryHtml: String? = null
    private var discoveredBearer: String? = null
    private data class RelayRoute(val name: String, val url: HttpUrl)

    /** Loads public protocol metadata saved by a previous cold start; never touches session fields. */
    private fun loadSnapshots() {
        if (snapshotsLoaded) return
        snapshotsLoaded = true
        val store = snapshots ?: return
        val saved = try { store.load() } catch (_: Exception) { emptyList() }
        for (snapshot in saved) {
            if (!snapshot.operation.matches(OPERATION_NAME) || !snapshot.query.matches(QUERY_ID)) continue
            if (!snapshot.bearer.matches(WEB_BEARER)) continue
            val features = try { JSONObject(snapshot.features) } catch (_: Exception) { JSONObject() }
            val toggles = try { JSONObject(snapshot.toggles) } catch (_: Exception) { JSONObject() }
            val relay = snapshot.relay?.takeIf { it.id.matches(QUERY_ID) && it.name.matches(OPERATION_NAME) }
                ?.let { WebProtocolDiscovery.RelayOperation(it.id, it.name, it.providers) }
            protocols[snapshot.operation] = Protocol(snapshot.query, snapshot.bearer, features, toggles, relay)
            if (discoveredBearer == null) discoveredBearer = snapshot.bearer
        }
    }
    /** Persists only public protocol metadata (no Cookie, csrf or account identifiers). */
    private fun persistSnapshots() {
        val store = snapshots ?: return
        val now = System.currentTimeMillis()
        val list = protocols.map { (operation, protocol) ->
            ProtocolSnapshot(
                operation = operation,
                query = protocol.query,
                bearer = protocol.bearer.ifBlank { discoveredBearer.orEmpty() },
                features = protocol.features.toString(),
                toggles = protocol.toggles.toString(),
                relay = protocol.relay?.let { RelaySnapshot(it.id, it.name, it.providers) },
                savedAtMs = now,
            )
        }
        try { store.save(list) } catch (_: Exception) { }
    }
    private suspend fun discover(operation: String, rejected: Protocol? = null, route: RelayRoute? = null): Protocol = protocolLock.withLock {
        loadSnapshots()
        val cached = protocols[operation]
        val bearerFromCache = discoveredBearer
        if (cached != null && bearerFromCache != null) {
            val current = cached.copy(bearer = bearerFromCache)
            if (rejected == null || current != rejected) return@withLock current
        }
        if (rejected != null) {
            // Expired query id or changed structure: drop both memory and snapshot entries before rediscovering.
            protocols.clear()
            discoveryHtml = null
            discoveredBearer = null
            try { snapshots?.clear() } catch (_: Exception) { }
        }
        val html = discoveryHtml ?: text(base("https://x.com/home").apply {
            if (rejected != null) cacheControl(CacheControl.FORCE_NETWORK)
        }.build()).also { discoveryHtml = it }
        onEvidence?.invoke("DISCOVERY home loaded operation=$operation")
        val entry = WebProtocolDiscovery.moduleEntry(html)
        if (entry != null) {
            val found = discoverRelay(html, entry, route, operation)
            if (found == null) {
                discoveryHtml = null
                throw WebSessionFailure("X 网页协议已变化，无法发现所需接口。")
            }
            return@withLock found.also { protocols[operation] = it; persistSnapshots() }
        }
        val urls = (Regex("https://abs\\.twimg\\.com/responsive-web/client-web(?:-legacy)?/[^\"'<>\\s]+\\.js")
            .findAll(html).map { it.value }.distinct().filter { it.contains("/main.") }.take(2).toList() +
            WebProtocolDiscovery.operationChunks(html, operation)).distinct()
        var bearer = discoveredBearer
        for (url in urls) {
            if (protocols.containsKey(operation) && bearer != null) break
            val js = try {
                text(base(url, false).build(), 8L * 1024 * 1024)
            } catch (failure: WebHttpFailure) {
                if (failure.status != 404 && failure.status != 410) throw failure
                continue
            }
            onEvidence?.invoke("DISCOVERY bundle loaded operation=$operation")
            if (bearer == null) bearer = WEB_BEARER.find(js)?.value
            for (match in Regex("queryId:\\s*\"([A-Za-z0-9_-]+)\",\\s*operationName:\\s*\"([A-Za-z]+)\"").findAll(js)) {
                val name = match.groupValues[2]
                if (name !in QUERY_OPERATIONS && name !in ENGAGEMENT_OPERATIONS) continue
                val part = js.substring(match.range.first, (match.range.first + 12000).coerceAtMost(js.length)).substringBefore("}}")
                fun names(key: String) = Regex("$key:\\s*\\[([^]]*)]").find(part)?.groupValues?.get(1)
                    ?.let { Regex("\"([^\"]+)\"").findAll(it).map { m -> m.groupValues[1] }.toList() } ?: emptyList()
                val features = JSONObject(); names("featureSwitches").forEach { features.put(it, it !in FALSE_FEATURES) }
                val toggles = JSONObject(); names("fieldToggles").forEach { toggles.put(it, false) }
                protocols[name] = Protocol(match.groupValues[1], "", features, toggles)
            }
        }
        discoveredBearer = bearer
        val found = protocols[operation]
        if (bearer == null || found == null) {
            discoveryHtml = null
            throw WebSessionFailure("X 网页协议已变化，无法发现所需接口。")
        }
        found.copy(bearer = bearer).also { protocols[operation] = it; persistSnapshots() }
    }
    private suspend fun discoverRelay(html: String, entry: String, route: RelayRoute?, operation: String): Protocol? = coroutineScope {
        val kind = if (operation in ENGAGEMENT_OPERATIONS) "mutation" else "query"
        val name = route?.name ?: if (kind == "mutation") operation else "HomeLatestTimelineQuery"
        suspend fun load(url: String): String = try {
            text(base(url, false).build(), 8L * 1024 * 1024)
        } catch (failure: WebHttpFailure) {
            if (failure.status != 404 && failure.status != 410) throw failure
            ""
        }
        val entrySource = if (discoveredBearer == null || route == null) load(entry) else ""
        var bearer = discoveredBearer ?: WEB_BEARER.find(entrySource)?.value
        if (bearer == null) {
            for (url in WebProtocolDiscovery.moduleImports(entrySource)) {
                bearer = WEB_BEARER.find(load(url))?.value
                if (bearer != null) break
            }
        }
        val token = bearer ?: return@coroutineScope null
        discoveredBearer = token
        if (route != null) {
            val page = text(base(route.url.toString()).build())
            return@coroutineScope WebProtocolDiscovery.preloadedOperation(page, name)
                ?.let { Protocol(it.id, token, JSONObject(), JSONObject(), it) }
        }
        var definition = WebProtocolDiscovery.relayOperation(entrySource, name, kind)
        for (batch in WebProtocolDiscovery.preloadedModules(html).chunked(6)) {
            if (definition != null) break
            definition = batch.map { url -> async { WebProtocolDiscovery.relayOperation(load(url), name, kind) } }
                .awaitAll().firstOrNull { it != null }
        }
        definition?.let { Protocol(it.id, token, JSONObject(), JSONObject(), it) }
    }
    private suspend fun readOperation(operation: String, route: RelayRoute? = null, request: (Protocol) -> Request): String {
        val protocol = discover(operation, route = route)
        try {
            return text(request(protocol))
        } catch (failure: WebHttpFailure) {
            if (failure.status !in setOf(404, 405, 410)) throw failure
            val refreshed = discover(operation, rejected = protocol, route = route)
            try {
                return text(request(refreshed))
            } catch (retryFailure: WebHttpFailure) {
                if (retryFailure.status !in setOf(404, 405, 410)) throw retryFailure
                throw WebSessionFailure("X 网页协议已变化，所需接口暂不可用。")
            }
        }
    }
    override suspend fun getTimeline(request: TimelineRequest): Page<Post> {
        val variables = JSONObject().put("count", request.limit).put("includePromotedContent", false)
            .put("latestControlAvailable", true).put("requestContext", if (request.cursor == null) "launch" else "scroll")
        request.cursor?.let { variables.put("cursor", it) }
        val response = readOperation("HomeLatestTimeline") { protocol ->
            val relay = JSONObject(variables.toString()).put("enableRanking", false)
            relay.remove("includePromotedContent")
            relay.remove("latestControlAvailable")
            operationRequest("HomeLatestTimeline", variables, protocol, relay)
        }
        return withContext(Dispatchers.Default) {
            val json = JSONObject(response)
            if (json.optJSONArray("errors")?.length()?.let { it > 0 } == true) throw WebSessionFailure("X 未返回可用时间线，请检查账号状态。")
            WebTimelineParser.page(json)
        }
    }
    private fun operationRequest(operation: String, variables: JSONObject, protocol: Protocol, relayVariables: JSONObject = variables): Request {
        val relay = protocol.relay
        val url = HttpUrl.Builder().scheme("https").host("x.com")
            .addPathSegments("i/api/graphql/${protocol.query}/${relay?.name ?: operation}")
        val usePost = relay == null && (operation == "HomeLatestTimeline" || operation == "SearchTimeline")
        if (relay != null) {
            val supplied = JSONObject(relayVariables.toString())
            relay.providers.forEach { (name, enabled) -> supplied.put(name, enabled) }
            url.addQueryParameter("variables", supplied.toString())
        } else if (!usePost) {
            url.addQueryParameter("variables", variables.toString())
                .addQueryParameter("features", protocol.features.toString())
                .addQueryParameter("fieldToggles", protocol.toggles.toString())
        }
        val request = base(url.build().toString()).header("Authorization", "Bearer ${protocol.bearer}")
            .header("x-twitter-client-language", "en")
        if (usePost) {
            val body = JSONObject().put("variables", variables).put("features", protocol.features)
                .put("fieldToggles", protocol.toggles).put("queryId", protocol.query)
            request.post(body.toString().toRequestBody("application/json".toMediaType()))
        }
        return request.build()
    }
    private suspend fun query(operation: String, variables: JSONObject, route: RelayRoute, relayVariables: JSONObject): JSONObject {
        val raw = readOperation(operation, route) { protocol -> operationRequest(operation, variables, protocol, relayVariables) }
        return withContext(Dispatchers.Default) {
            val json = JSONObject(raw)
            val errors = json.optJSONArray("errors")
            if (errors != null && errors.length() > 0) {
                val codes = errors.objects().map { it.optInt("code") }
                throw WebSessionFailure(when {
                    codes.any { it in setOf(88, 420, 429) } -> "X 请求限流，请稍后重试。"
                    codes.any { it in setOf(32, 89, 215) } -> "X 会话失效，请重新登录。"
                    else -> "X 接口受限或需要人工验证，请在浏览器确认账号。"
                })
            }
            json
        }
    }
    private fun relayVariables(request: TimelineRequest) = JSONObject().put("count", request.limit)
        .apply { request.cursor?.let { put("cursor", it) } }

    private fun ownId(): String = accountId?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: throw WebSessionFailure("无法确认当前账号身份，请重新登录。")

    private fun webRoute(name: String, vararg path: String, parameters: Map<String, String> = emptyMap()): RelayRoute {
        val url = HttpUrl.Builder().scheme("https").host("x.com")
        path.forEach { url.addPathSegment(it) }
        parameters.forEach { (key, value) -> url.addQueryParameter(key, value) }
        return RelayRoute(name, url.build())
    }

    private fun Page<Post>.videos() = copy(items = items.mapNotNull { post ->
        val media = post.media.filter { it is Video || it is AnimatedGif }
        if (media.isEmpty()) null else post.copy(media = media)
    })

    override suspend fun searchVideos(query: String, request: TimelineRequest, sort: SearchSort): Page<Post> {
        val keyword = query.trim()
        require(keyword.isNotEmpty() && keyword.length <= 500 && keyword.none { it.isISOControl() })
        val rawQuery = "($keyword) filter:videos"
        val route = webRoute("SearchByRawQuery", "search", parameters = mapOf("q" to rawQuery, "f" to "live"))
        val product = if (sort == SearchSort.TOP) "Top" else "Latest"
        val shared = relayVariables(request).put("rawQuery", rawQuery).put("querySource", "typed_query").put("product", product)
        val legacy = JSONObject(shared.toString()).put("includePromotedContent", false)
        return WebTimelineParser.page(query("SearchTimeline", legacy, route, shared.put("withMediaGridTweet", false))).videos()
    }

    override suspend fun likedVideos(request: TimelineRequest): Page<Post> {
        val relay = relayVariables(request).put("userId", ownId())
        val legacy = JSONObject(relay.toString()).put("includePromotedContent", false)
            .put("withClientEventToken", false).put("withBirdwatchNotes", false).put("withVoice", true)
        return WebTimelineParser.page(query("Likes", legacy, webRoute("likesQuery", "i", "history", "likes"), relay)).videos()
    }

    override suspend fun following(request: TimelineRequest): Page<Author> {
        val handle = accountHandle?.takeIf(HANDLE::matches)
        val route = webRoute("followingQuery", handle.orEmpty(), "following")
        val legacy = relayVariables(request).put("userId", ownId()).put("includePromotedContent", false)
            .put("withSuperFollowsUserFields", true)
        return WebTimelineParser.authors(query("Following", legacy, route, relayVariables(request).put("screenName", handle)))
    }

    override suspend fun authorVideos(author: Author, request: TimelineRequest): Page<Post> = authorTimeline(author, request).videos()

    suspend fun authorTimeline(author: Author, request: TimelineRequest): Page<Post> {
        require(author.id.matches(Regex("[0-9]{1,30}")) && HANDLE.matches(author.username))
        val relay = relayVariables(request).put("screenName", author.username)
        val legacy = relayVariables(request).put("userId", author.id).put("includePromotedContent", false)
            .put("withQuickPromoteEligibilityTweetFields", true).put("withVoice", true).put("withV2Timeline", true)
        return WebTimelineParser.page(query("UserTweets", legacy, webRoute("UserOriginalsTimeline", author.username), relay))
    }
    /**
     * Same-origin like mutation. Query ids come from the live web bundles; an expired id triggers
     * one protocol refresh through readOperation, while 401/403/429 stay explicit failures.
     */
    override suspend fun setLiked(postId: String, liked: Boolean): Boolean {
        require(postId.matches(Regex("[0-9]{1,30}")))
        val operation = if (liked) "FavoriteTweet" else "UnfavoriteTweet"
        val variables = JSONObject().put("tweet_id", postId)
        val raw = readOperation(operation) { protocol ->
            val url = HttpUrl.Builder().scheme("https").host("x.com")
                .addPathSegment("i").addPathSegment("api").addPathSegment("graphql")
                .addPathSegment(protocol.query).addPathSegment(operation).build()
            val body = JSONObject().put("variables", variables).put("queryId", protocol.query)
            base(url.toString()).header("Authorization", "Bearer ${protocol.bearer}")
                .header("x-twitter-client-language", "en")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        }
        return withContext(Dispatchers.Default) {
            val json = JSONObject(raw)
            val errors = json.optJSONArray("errors")
            if (errors != null && errors.length() > 0) {
                val codes = errors.objects().map { it.optInt("code") }
                throw WebSessionFailure(when {
                    codes.any { it in setOf(88, 420, 429) } -> "X 请求限流，请稍后重试。"
                    codes.any { it in setOf(32, 89, 215) } -> "X 会话失效，请重新登录。"
                    else -> "X 接口受限或需要人工验证，请在浏览器确认账号。"
                })
            }
            val key = if (liked) "favorite_tweet" else "unfavorite_tweet"
            json.optJSONObject("data")?.optString(key)?.equals("Done", true) == true
        }
    }
    /**
     * Bounded concurrent translation: two permits shared by all callers, with per post+language
     * request de-duplication. 401/403/429 still trip the global cooldown window.
     */
    override suspend fun translate(post: Post, language: String): PostTranslation {
        require(post.id.matches(Regex("[0-9]{1,30}")) && language.matches(Regex("[A-Za-z]{2,3}(?:-[A-Za-z]{2,4})?")))
        val key = "${post.id}|$language"
        synchronized(translations) { translations[key] }?.let { return it }
        val gate: CompletableDeferred<PostTranslation>
        val owner: Boolean
        synchronized(translationsInFlight) {
            val existing = translationsInFlight[key]
            if (existing != null) { gate = existing; owner = false }
            else { gate = CompletableDeferred(); translationsInFlight[key] = gate; owner = true }
        }
        if (!owner) return gate.await()
        try {
            val result = translationPermits.withPermit { fetchTranslation(post, language, key) }
            gate.complete(result)
            return result
        } catch (failure: Throwable) {
            gate.completeExceptionally(failure)
            throw failure
        } finally {
            synchronized(translationsInFlight) { translationsInFlight.remove(key) }
        }
    }
    private suspend fun fetchTranslation(post: Post, language: String, key: String): PostTranslation {
        synchronized(translations) { translations[key] }?.let { return it }
        if (System.currentTimeMillis() < translationBlockedUntil) throw WebSessionFailure("X 翻译暂不可用，保留原文，稍后可重试。")
        val p = discover("HomeLatestTimeline")
        fun authenticated(url: String) = base(url).header("Authorization", "Bearer ${p.bearer}")
            .header("x-twitter-client-language", language)
        return try {
            val payload = JSONObject().put("content_type", "POST").put("id", post.id).put("dst_lang", language)
            val raw = try {
                text(authenticated("https://x.com/i/api/2/grok/translation.json")
                    .post(payload.toString().toRequestBody("application/json".toMediaType())).build(), 128 * 1024)
            } catch (failure: WebHttpFailure) {
                if (failure.status !in setOf(404,405)) throw failure
                "{}"
            }
            val grok = WebTranslationParser.text(raw)
            val translated = if (!grok.isNullOrBlank()) PostTranslation(grok.take(30000), language, "X / Grok") else {
                val url = "https://x.com/i/api/1.1/strato/column/None/tweetId=${post.id},destinationLanguage=Some($language),translationSource=Some(X),feature=None,timeout=None,onlyCached=None/translation/service/translateTweet"
                val data = JSONObject(text(authenticated(url).build(), 128 * 1024))
                val result = data.optString("translation")
                if (result.isBlank()) throw WebSessionFailure("X 暂无此帖译文，保留原文。")
                PostTranslation(result.take(30000), language, "X / ${data.optString("translationSource", "X")}")
            }
            currentCoroutineContext().ensureActive()
            synchronized(translations) { if (!closed) translations[key] = translated }
            translated
        } catch (failure: WebHttpFailure) {
            if (failure.status in setOf(401,403,429)) translationBlockedUntil = System.currentTimeMillis() + failure.retryMs.coerceAtLeast(60_000)
            throw failure
        }
    }
    override fun close() {
        if (closed) return
        closed = true; NetworkPolicy.dispose(http)
        protocols.clear(); discoveryHtml = null; discoveredBearer = null; snapshotsLoaded = false
        synchronized(translations) { translations.clear() }
        synchronized(translationsInFlight) { translationsInFlight.clear() }
    }
    companion object {
        private val HANDLE = Regex("[A-Za-z0-9_]{1,30}")
        private val OPERATION_NAME = Regex("[A-Za-z]{1,40}")
        private val QUERY_ID = Regex("[A-Za-z0-9_-]{1,80}")
        private val QUERY_OPERATIONS = setOf("HomeLatestTimeline", "SearchTimeline", "Likes", "Following", "UserMedia", "UserTweets")
        private val ENGAGEMENT_OPERATIONS = setOf("FavoriteTweet", "UnfavoriteTweet")
        private val WEB_BEARER = Regex("AAAAA[A-Za-z0-9%_-]{60,200}")
        private const val WEB_UA = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/157.0.0.0 Mobile Safari/537.36"
        private val FALSE_FEATURES = setOf("responsive_web_graphql_exclude_directive_enabled", "responsive_web_enhance_cards_enabled",
            "responsive_web_grok_analyze_button_fetch_trends_enabled", "responsive_web_grok_analyze_post_followups_enabled",
            "responsive_web_jetfuel_frame", "responsive_web_grok_share_attachment_enabled", "responsive_web_grok_image_annotation_enabled")
        private fun retryDelay(response: Response): Long = response.header("Retry-After")?.toLongOrNull()?.times(1000)?.coerceIn(1000,300000) ?: 60000
    }
}
class WebHttpFailure(val status: Int, val retryMs: Long, val displayMessage: String, val stage: String = "web"): ContentFailure(displayMessage)
