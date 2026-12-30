package com.vinext.tactile

import com.vinext.tactile.gate.*
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Real JVM loopback HTTP requests. Fixtures do NOT certify live third-party API availability. */
class IpFallbackHttpTest {
    private val good = """{"country_code":"US","proxy":false}"""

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
        LoopbackHttpFixture().use { server ->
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
            LoopbackHttpFixture().use { server ->
                server.reply("/negative", 200, negative); server.reply("/favorable", 200, good)
                val result = server.client("/negative", "/favorable").use { it.check() }
                assertEquals(listOf("/negative"), server.hits.toList())
                assertNotNull(result.evidence)
                assertFalse(GatePolicy.mayOpen(GateFacts(true, true, true, result.evidence), true))
            }
        }
    }
    @Test fun countryOnlyProviderRemainsUnknownAndDoesNotSearchForCleanProxy() {
        LoopbackHttpFixture().use { server ->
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
        LoopbackHttpFixture().use { server ->
            server.handle("/redirect") { exchange ->
                exchange.reply(302, headers = mapOf("Location" to server.endpoint("/trap").url))
            }
            server.reply("/trap", 200, good); server.reply("/next", 200, good)
            val result = server.client("/redirect", "/next").use { it.check() }
            assertEquals(listOf("/redirect", "/next"), server.hits.toList())
            assertEquals("fixture /next", result.evidence!!.source)
        }
    }
    @Test fun bothDeclaredAndChunkedOversizedBodiesAreRejected() {
        for (chunked in listOf(false, true)) LoopbackHttpFixture().use { server ->
            server.reply("/large", 200, "x".repeat(IpFallback.MAX_BODY_BYTES + 1), chunked)
            server.reply("/next", 200, good)
            val result = server.client("/large", "/next").use { it.check() }
            assertEquals(listOf("/large", "/next"), server.hits.toList())
            assertEquals("fixture /next", result.evidence!!.source)
        }
    }
    @Test fun allFailuresStayClosedAndDiagnosticsDoNotEchoBodiesOrSecretUrls() {
        LoopbackHttpFixture().use { server ->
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
        LoopbackHttpFixture().use { server ->
            server.reply("/good", 200, good)
            val client = server.client("/good")
            client.cancel()
            client.close()
            assertNull(client.check().evidence)
            assertTrue(server.hits.isEmpty())
        }
    }
    @Test fun inFlightCancellationNeverFallsThroughToAnotherProvider() {
        LoopbackHttpFixture().use { server ->
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val thread = Executors.newSingleThreadExecutor()
            server.handle("/slow") { exchange ->
                entered.countDown()
                release.await(3, TimeUnit.SECONDS)
                exchange.reply(200)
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
        LoopbackHttpFixture().use { server ->
            val release = CountDownLatch(1)
            server.handle("/slow") { exchange ->
                release.await(2, TimeUnit.SECONDS)
                exchange.reply(200, good.toByteArray(Charsets.UTF_8))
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
