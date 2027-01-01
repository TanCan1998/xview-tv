package io.github.tancan1998.xviewtv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.tancan1998.xviewtv.core.designsystem.SkeletonBlock
import io.github.tancan1998.xviewtv.core.designsystem.XViewColors
import io.github.tancan1998.xviewtv.core.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * App-context only. Sampled decode with a byte-budget LRU of ready-to-draw ImageBitmaps, in-flight
 * request de-duplication, separate network/decode permits and a bounded 32 MiB disk cache.
 */
internal class MediaImages(context: Context, config: ProxyConfig) : Closeable {
    private val appContext = context.applicationContext
    private val client: OkHttpClient = run {
        val base = NetworkPolicy.client(config)
        val cacheDir = File(appContext.cacheDir, "media_images")
        runCatching {
            base.newBuilder().cache(Cache(cacheDir, DISK_CACHE_BYTES)).build()
        }.getOrDefault(base)
    }
    private val networkPermits = Semaphore(4)
    private val decodePermits = Semaphore(2)
    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 2
    }
    private val inFlight = HashMap<String, CompletableDeferred<ImageBitmap?>>()
    @Volatile private var closed = false

    /** Synchronous memory hit used on first composition so scrolling back never flashes a skeleton. */
    fun peek(url: String?, maxPx: Int = 1280): ImageBitmap? {
        val safe = url?.takeIf { WebTimelineParser.safeUrl(it) != null } ?: return null
        return cache.get(key(safe, maxPx))
    }

    private fun key(url: String, maxPx: Int) = "$url|$maxPx"

    suspend fun load(url: String, maxPx: Int = 1280): ImageBitmap? {
        check(!closed)
        WebTimelineParser.safeUrl(url) ?: return null
        val cacheKey = key(url, maxPx)
        cache.get(cacheKey)?.let { return it }
        val gate: CompletableDeferred<ImageBitmap?>
        val owner: Boolean
        synchronized(inFlight) {
            val existing = inFlight[cacheKey]
            if (existing != null) { gate = existing; owner = false }
            else { gate = CompletableDeferred(); inFlight[cacheKey] = gate; owner = true }
        }
        if (!owner) return gate.await()
        try {
            val loaded = fetch(url, maxPx)
            if (loaded != null && !closed) cache.put(cacheKey, loaded)
            gate.complete(loaded)
            return loaded
        } catch (failure: Throwable) {
            gate.complete(null)
            if (failure is CancellationException) throw failure
            return null
        } finally {
            synchronized(inFlight) { inFlight.remove(cacheKey) }
        }
    }

    private suspend fun fetch(url: String, maxPx: Int): ImageBitmap? {
        val bytes = networkPermits.withPermit { download(url) } ?: return null
        return decodePermits.withPermit { decode(bytes, maxPx) }
    }

    private suspend fun download(url: String): ByteArray? {
        val response = suspendCancellableCoroutine<Response> { continuation ->
            val call = client.newCall(Request.Builder().url(url).build())
            continuation.invokeOnCancellation { NetworkPolicy.cancel(call) }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response) { _, r, _ -> NetworkPolicy.dispose(r) }
                }
            })
        }
        try {
            return withContext(Dispatchers.IO) {
                if (!response.isSuccessful) return@withContext null
                val source = response.body?.source() ?: return@withContext null
                source.request(6L * 1024 * 1024 + 1)
                if (source.buffer.size > 6L * 1024 * 1024) return@withContext null
                source.readByteArray()
            }
        } finally { NetworkPolicy.dispose(response) }
    }

    private suspend fun decode(bytes: ByteArray, maxPx: Int): ImageBitmap? = withContext(Dispatchers.Default) {
        if (closed) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..30000 || bounds.outHeight !in 1..30000) return@withContext null
        var sample = 1
        val limit = maxPx.coerceIn(64, 1280)
        while (bounds.outWidth / sample > limit || bounds.outHeight / sample > limit) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
        ensureActive()
        bitmap?.asImageBitmap()
    }

    override fun close() {
        if (closed) return
        closed = true
        cache.evictAll()
        synchronized(inFlight) { inFlight.clear() }
        runCatching { client.cache?.close() }
        NetworkPolicy.dispose(client)
    }

    private companion object {
        const val DISK_CACHE_BYTES = 32L * 1024 * 1024
    }
}

/**
 * Memory-first image slot: a synchronous cache hit renders immediately; misses load asynchronously.
 * Failures leave a clean placeholder color; no "media unavailable" text is drawn inside avatars.
 */
@Composable
internal fun RemoteImage(images: MediaImages, url: String?, modifier: Modifier, full: Boolean = false, maxPx: Int = 1280) {
    val cached = remember(images, url, maxPx) { images.peek(url, maxPx) }
    var image by remember(images, url, maxPx) { mutableStateOf(cached) }
    var loading by remember(images, url, maxPx) { mutableStateOf(url != null && cached == null) }
    LaunchedEffect(images, url, maxPx) {
        if (url == null) { loading = false; return@LaunchedEffect }
        if (image != null) { loading = false; return@LaunchedEffect }
        loading = true
        try {
            val loaded = images.load(url, maxPx)
            if (loaded != null) image = loaded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        } finally {
            loading = false
        }
    }
    Box(modifier.background(XViewColors.placeholder)) {
        image?.let { bitmap ->
            Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = if (full) ContentScale.Fit else ContentScale.Crop)
        } ?: if (loading) SkeletonBlock(Modifier.fillMaxSize()) else Unit
    }
}
