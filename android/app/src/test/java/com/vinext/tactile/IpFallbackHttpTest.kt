package com.vinext.tactile

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.vinext.tactile.gate.*
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Real JVM loopback HTTP requests. Fixtures do NOT certify live third-party API availability. */
class IpFallbackHttpTest {
    private val good = """{"country_code":"US","proxy":false}"""

    private class Fixture : AutoCloseable {
        val hits = ConcurrentLinkedQueue<String>()
        private val handlers = ConcurrentHashMap<String, (HttpExchange) -> Unit>()
        private val threads = Executors.newFixedThreadPool(3) { Thread(it, "ip-http-fixture").apply { isDaemon = true } }
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = threads
            createContext("/") { exchange ->
                hits.add(exchange.requestURI.path)
                try { handlers[exchange.requestURI.path]?.invoke(exchange) ?: exchange.sendResponseHeaders(404, -1L) }
                catch (_: java.io.IOException) { /* A cancelled client is expected to close its socket. */ }
                finally { exchange.close() }
            }
            start()
        }
        fun endpoint(path: String, format: IpResponses.Format = IpResponses.Format.CUSTOM) =
            IpEndpoint("http://127.0.0.1:${server.address.port}$path", format, "fixture $path")
        fun handle(path: String, handler: (HttpExchange) -> Unit) { handlers[path] = handler }
        fun reply(path: String, status: Int, body: String, chunked: Boolean = false) = handle(path) { exchange ->
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(status, if (chunked) 0L else bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        fun client(vararg paths: String) = IpFallback(paths.map { endpoint(it) }, { it.openConnection() as HttpURLConnection })
        override fun close() { server.stop(0); threads.shutdownNow() }
    }

    @Test fun defaultProviderOrderAndCustomAppendAreFixedAndBounded() {
        val chain = IpEndpoints.chain(listOf("https://example.com/a", "https://example.com/b"))
        assertEquals(listOf("https://api.ipapi.is", "http://ip-api.com/json/?fields=status,country,countryCode,proxy,hosting",
            "https://ipwho.is/", "https://cloudflare.com/cdn-cgi/trace", "https://example.com/a", "https://example.com/b"), chain.map { it.url })
        assertEquals(listOf(IpResponses.Format.IPAPI_IS, IpResponses.Format.IP_API, IpResponses.Format.IPWHO,
            IpResponses.Format.TRACE, IpResponses.Format.CUSTOM, IpResponses.Format.CUSTOM), chain.map { it.format })
        assertThrows(IllegalArgumentException::class.java) { IpEndpoints.chain(List(4) { "https://example.com/$it" }) }
        assertThrows(IllegalArgumentException::class.java) { IpEndpoints.chain(listOf("http://example.com")) }
    }
    @Test fun rateLimitThenMalformedBodyFallBackSequentially() {
        Fixture().use { server ->
            server.reply("/rate", 429, "too many requests")
            server.reply("/bad", 200, "<html>not JSON</html>")
            server.reply("/good", 200, good)
            val result = server.client("/rate", "/bad", "/good").use { it.check() }
            assertEquals(listOf("/rate", "/bad", "/good"), server.hits.toList())
            assertEquals("US", result.evidence!!.country)
            assertEquals(ProxyStatus.CLEAN, result.evidence!!.proxy)
            assertEquals(3, result.attempts.size)
        }
    }
    @Test fun validVietnamOrKnownProxyTrueStopsInsteadOfSearchingForPass() {
        for (negative in listOf("""{"country_code":"VN","proxy":false}""", """{"country_code":"US","proxy":true}""")) {
            Fixture().use { server ->
                server.reply("/negative", 200, negative); server.reply("/favorable", 200, good)
                val result = server.client("/negative", "/favorable").use { it.check() }
                assertEquals(listOf("/negative"), server.hits.toList())
                assertNotNull(result.evidence)
                assertFalse(GatePolicy.mayOpen(GateFacts(true, true, true, result.evidence), true))
            }
        }
    }
    @Test fun countryOnlyProviderRemainsUnknownAndDoesNotSearchForCleanProxy() {
        Fixture().use { server ->
            server.reply("/who", 200, """{"success":true,"country_code":"SG","proxy":false}""")
            server.reply("/clean", 200, good)
            val client = IpFallback(listOf(server.endpoint("/who", IpResponses.Format.IPWHO), server.endpoint("/clean")),
                { it.openConnection() as HttpURLConnection })
            val result = client.use { it.check() }
            assertEquals(listOf("/who"), server.hits.toList())
            assertEquals(ProxyStatus.UNKNOWN, result.evidence!!.proxy)
            assertFalse(GatePolicy.mayOpen(GateFacts(true, true, true, result.evidence), false))
        }
    }
    @Test fun redirectsAreNotFollowedAndCannotEscapeTheConfiguredChain() {
        Fixture().use { server ->
            server.handle("/redirect") { exchange ->
                exchange.responseHeaders.set("Location", server.endpoint("/trap").url)
                exchange.sendResponseHeaders(302, -1L)
            }
            server.reply("/trap", 200, good); server.reply("/next", 200, good)
            val result = server.client("/redirect", "/next").use { it.check() }
            assertEquals(listOf("/redirect", "/next"), server.hits.toList())
            assertEquals("fixture /next", result.evidence!!.source)
        }
    }
    @Test fun bothDeclaredAndChunkedOversizedBodiesAreRejected() {
        for (chunked in listOf(false, true)) Fixture().use { server ->
            server.reply("/large", 200, "x".repeat(IpFallback.MAX_BODY_BYTES + 1), chunked)
            server.reply("/next", 200, good)
            val result = server.client("/large", "/next").use { it.check() }
            assertEquals(listOf("/large", "/next"), server.hits.toList())
            assertEquals("fixture /next", result.evidence!!.source)
        }
    }
    @Test fun allFailuresStayClosedAndDiagnosticsDoNotEchoBodiesOrSecretUrls() {
        Fixture().use { server ->
            val secret = "do-not-echo-this-token"
            server.reply("/failure", 500, secret)
            val endpoint = server.endpoint("/failure").copy(url = server.endpoint("/failure").url + "?key=$secret", label = "API tùy chỉnh 1")
            val result = IpFallback(listOf(endpoint), { it.openConnection() as HttpURLConnection }).use { it.check() }
            assertNull(result.evidence)
            assertEquals(1, server.hits.size)
            assertTrue(result.attempts.isNotEmpty())
            assertFalse(result.attempts.joinToString().contains(secret))
            assertFalse(result.attempts.joinToString().contains("127.0.0.1"))
        }
    }
    @Test fun cancelledBeforeStartSendsNoHttpRequests() {
        Fixture().use { server ->
            server.reply("/good", 200, good)
            val client = server.client("/good")
            client.cancel()
            client.close()
            assertNull(client.check().evidence)
            assertTrue(server.hits.isEmpty())
        }
    }
    @Test fun inFlightCancellationNeverFallsThroughToAnotherProvider() {
        Fixture().use { server ->
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val thread = Executors.newSingleThreadExecutor()
            server.handle("/slow") { exchange ->
                entered.countDown()
                release.await(3, TimeUnit.SECONDS)
                exchange.sendResponseHeaders(200, -1L)
            }
            server.reply("/next", 200, good)
            val client = IpFallback(listOf(server.endpoint("/slow"), server.endpoint("/next")),
                { it.openConnection() as HttpURLConnection }, readMs = 200)
            try {
                val pending = thread.submit<IpCheckResult> { client.check() }
                assertTrue("HTTP handler did not receive request", entered.await(3, TimeUnit.SECONDS))
                client.cancel()
                client.close()
                assertNull(pending.get(3, TimeUnit.SECONDS).evidence)
                assertEquals(listOf("/slow"), server.hits.toList())
            } finally { release.countDown(); client.close(); thread.shutdownNow() }
        }
    }
    @Test fun totalDeadlineRejectsLateResponsesAndNeverReturnsAnApproval() {
        Fixture().use { server ->
            val release = CountDownLatch(1)
            server.handle("/slow") { exchange ->
                release.await(2, TimeUnit.SECONDS)
                val bytes = good.toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            val started = System.nanoTime()
            try {
                val client = IpFallback(listOf(server.endpoint("/slow")), { it.openConnection() as HttpURLConnection }, budgetMs = 200L)
                assertNull(client.use { it.check() }.evidence)
                assertTrue("Deadline did not bound loopback HTTP work", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 1_800L)
            } finally { release.countDown() }
        }
    }
}
