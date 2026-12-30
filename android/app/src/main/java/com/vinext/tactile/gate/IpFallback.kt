package com.vinext.tactile.gate

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal data class IpEndpoint(val url: String, val format: IpResponses.Format, val label: String)

internal object IpEndpoints {
    fun chain(customApis: List<String>): List<IpEndpoint> {
        require(customApis.size <= 3)
        val custom = customApis.map { SafeUrls.https(it, api = true) }
        require(custom.distinct().size == custom.size)
        return listOf(
            IpEndpoint("https://api.ipapi.is", IpResponses.Format.IPAPI_IS, "ipapi.is"),
            IpEndpoint("http://ip-api.com/json/?fields=status,country,countryCode,proxy,hosting", IpResponses.Format.IP_API, "ip-api.com (HTTP)"),
            IpEndpoint("https://ipwho.is/", IpResponses.Format.IPWHO, "ipwho.is (chỉ quốc gia)"),
            IpEndpoint("https://cloudflare.com/cdn-cgi/trace", IpResponses.Format.TRACE, "Cloudflare (chỉ quốc gia)"),
        ) + custom.mapIndexed { i, url -> IpEndpoint(url, IpResponses.Format.CUSTOM, "API tùy chỉnh ${i + 1}") }
    }
}

/**
 * One-shot sequential HTTP engine. Production supplies ONLY Network.openConnection;
 * JVM integration tests use real loopback HTTP sockets, not a simulated connection.
 * The deadline disconnects HTTP; an OS DNS call may still finish on its own schedule.
 */
internal class IpFallback(
    private val endpoints: List<IpEndpoint>,
    private val openConnection: (URL) -> HttpURLConnection,
    private val budgetMs: Long = 20_000L,
    private val connectMs: Int = 2_500,
    private val readMs: Int = 3_000,
) : AutoCloseable {
    private val active = AtomicReference<HttpURLConnection?>()
    @Volatile private var cancelled = false

    fun check(): IpCheckResult {
        require(budgetMs in 1L..20_000L && connectMs in 1..2_500 && readMs in 1..3_000)
        val attempts = mutableListOf<String>()
        val started = System.nanoTime()
        fun remainingMs() = budgetMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        fun ended() = cancelled || Thread.currentThread().isInterrupted || remainingMs() <= 0L
        val timer = ScheduledThreadPoolExecutor(1) { action ->
            Thread(action, "vpn-gate-deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
        val deadline = timer.schedule({ close() }, budgetMs, TimeUnit.MILLISECONDS)
        try {
            for ((url, format, label) in endpoints) {
                if (ended()) break
                try {
                    val connection = openConnection(URL(url))
                    active.set(connection)
                    try {
                        if (ended()) break
                        connection.connectTimeout = minOf(connectMs, remainingMs().coerceAtLeast(1L).toInt())
                        connection.readTimeout = minOf(readMs, remainingMs().coerceAtLeast(1L).toInt())
                        connection.instanceFollowRedirects = false
                        connection.useCaches = false
                        connection.setRequestProperty("Accept", "application/json,text/plain")
                        connection.setRequestProperty("User-Agent", "ViNext-Gate/2.3")
                        val status = connection.responseCode
                        if (ended()) break
                        if (status != 200) { attempts += "$label: HTTP $status"; continue }
                        if (connection.contentLengthLong > MAX_BODY_BYTES) throw IOException("Response too large")
                        val output = ByteArrayOutputStream()
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(4096)
                            while (true) {
                                if (ended()) throw IOException("Cancelled/deadline")
                                val count = input.read(buffer)
                                if (ended()) throw IOException("Cancelled/deadline")
                                if (count < 0) break
                                if (output.size() + count > MAX_BODY_BYTES) throw IOException("Response too large")
                                output.write(buffer, 0, count)
                            }
                        }
                        val evidence = IpResponses.parse(output.toString("UTF-8"), format, label)
                        if (ended()) break
                        if (evidence != null) {
                            // A valid negative is authoritative: never search for a more favorable provider.
                            return IpCheckResult(evidence, attempts + "$label: đã đọc kết quả")
                        }
                        attempts += "$label: dữ liệu không hợp lệ"
                    } finally {
                        active.compareAndSet(connection, null)
                        connection.disconnect()
                    }
                } catch (_: Exception) {
                    // Never include a token-bearing URL, destination, or remote response body.
                    attempts += "$label: không kết nối/đọc được"
                }
            }
            return IpCheckResult(null, attempts + if (ended()) listOf("Đã hủy hoặc hết thời gian kiểm tra") else emptyList())
        } finally {
            deadline.cancel(false)
            timer.shutdownNow()
            close()
        }
    }

    fun cancel() { cancelled = true }

    override fun close() {
        cancel()
        runCatching { active.getAndSet(null)?.disconnect() }
    }

    companion object { const val MAX_BODY_BYTES = 65_536 }
}
