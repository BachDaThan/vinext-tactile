package com.vinext.tactile.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import kotlin.math.min

/** User-triggered Tactile release IO only; no poller or Gate dependency.
 * The detached reader owns only URL/bytes, never the UI waiter's continuation.
 * Cancellation drops that waiter immediately; reads observe cancellation between
 * bounded socket operations. Uninterruptible OS DNS retains the one global slot
 * until disconnect, rather than retaining an Activity or spawning replacements. */
internal object ReleaseHttpClient {
    private val busy = AtomicBoolean(false)
    private val workers = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val BUDGET_NS = 20_000_000_000L

    fun allowed(url: URL): Boolean {
        val host = url.host.lowercase(Locale.ROOT)
        return url.protocol == "https" && url.userInfo == null && url.ref == null &&
            (url.port == -1 || url.port == 443) &&
            (host == "github.com" || host == "api.github.com" || host.endsWith(".githubusercontent.com"))
    }

    suspend fun bytes(address: String, maxBytes: Int): ByteArray {
        require(maxBytes in 1..262_144)
        val url = URL(address)
        require(allowed(url)) { "Untrusted release URL" }
        check(busy.compareAndSet(false, true)) { "Previous release IO is still finishing" }
        val request = Request(url, maxBytes)
        val response = CompletableDeferred<ByteArray>()
        workers.launch {
            val outcome = runCatching { request.read() }
            // Release only after every connection has disconnected, before a
            // sequential capsule/key request can resume from response.await().
            busy.set(false)
            outcome.fold({ response.complete(it) }, { response.completeExceptionally(it) })
        }
        return try { withTimeout(20_000L) { response.await() } }
        finally { request.cancelled.set(true); response.cancel() }
    }

    private class Request(private var url: URL, private val maxBytes: Int) {
        val cancelled = AtomicBoolean(false)
        private val deadline = System.nanoTime() + BUDGET_NS

        private fun timeout(limit: Int): Int {
            if (cancelled.get()) throw IOException("Release request cancelled")
            val left = (deadline - System.nanoTime()) / 1_000_000L
            if (left <= 0L) throw IOException("Release request deadline exceeded")
            return min(left, limit.toLong()).toInt().coerceAtLeast(1)
        }

        fun read(): ByteArray {
            for (redirect in 0..4) {
                timeout(3_000)
                require(allowed(url)) { "Untrusted release URL" }
                val connection = url.openConnection() as HttpsURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.useCaches = false
                    connection.connectTimeout = timeout(2_500)
                    connection.readTimeout = timeout(3_000)
                    connection.requestMethod = "GET"
                    connection.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
                    connection.setRequestProperty("User-Agent", "ViNext-Tactile")
                    val code = connection.responseCode
                    timeout(3_000)
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        require(redirect < 4) { "Too many release redirects" }
                        url = URL(url, connection.getHeaderField("Location") ?: error("Missing release redirect"))
                        continue
                    }
                    if (code != HttpURLConnection.HTTP_OK) throw IOException("Release HTTP $code")
                    require(connection.contentLengthLong <= maxBytes) { "Release body is too large" }
                    return connection.inputStream.use { input ->
                        val output = ByteArrayOutputStream(min(maxBytes, 8_192))
                        val buffer = ByteArray(4_096)
                        while (true) {
                            connection.readTimeout = timeout(3_000)
                            val read = input.read(buffer)
                            if (read == -1) break
                            require(output.size() + read <= maxBytes) { "Release body is too large" }
                            output.write(buffer, 0, read)
                        }
                        timeout(3_000)
                        output.toByteArray()
                    }
                } finally { connection.disconnect() }
            }
            error("Release redirect limit exceeded")
        }
    }
}
