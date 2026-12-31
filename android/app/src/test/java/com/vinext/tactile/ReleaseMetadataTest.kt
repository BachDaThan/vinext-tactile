package com.vinext.tactile

import com.vinext.tactile.core.OtaUpdateChecker
import com.vinext.tactile.core.ReleaseHttpClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.URL

/** Real metadata/URL validation. These tests do not certify GitHub availability or TLS IO. */
class ReleaseMetadataTest {
    private val page = "https://github.com/BachDaThan/vinext-tactile/releases/tag/v2.3.1"
    private val assetUrl = "https://github.com/BachDaThan/vinext-tactile/releases/download/v2.3.1/Core.vnvc"

    private fun release(address: String = assetUrl, duplicate: Boolean = false): String {
        val asset = """{"name":"${OtaUpdateChecker.CORE_CERT_ASSET}","browser_download_url":"$address"}"""
        return """{"tag_name":"v2.3.1","html_url":"$page","assets":[$asset${if (duplicate) ",$asset" else ""}]}"""
    }

    @Test fun releaseMetadataRejectsUntrustedUrlsDuplicatesAndFalseVerifiedClaims() {
        val valid = OtaUpdateChecker.parseRelease(release())
        assertTrue(valid.pqVerifiedNote.contains("chưa xác minh"))
        assertEquals("v2.3.1", valid.tagName)
        assertEquals(assetUrl, valid.coreCertUrl)
        for (payload in listOf(release("http://github.com/x"), release("https://github.com.attacker.example/x"),
                release("https://u:p@github.com/x"), release(duplicate = true))) {
            assertThrows(IllegalArgumentException::class.java) { OtaUpdateChecker.parseRelease(payload) }
        }
    }

    @Test fun releaseTransportUsesExactHttpsHostAndAuthorityRules() {
        for (address in listOf("https://github.com/x", "https://GITHUB.COM:443/x", "https://api.github.com/x",
                "https://release-assets.githubusercontent.com/x")) {
            assertTrue(address, ReleaseHttpClient.allowed(URL(address)))
        }
        for (address in listOf("http://github.com/x", "https://github.com:444/x", "https://u@github.com/x",
                "https://github.com/x#fragment", "https://github.com.attacker.example/x",
                "https://evilgithubusercontent.com/x", "https://127.0.0.1/x", "file:///github.com")) {
            assertFalse(address, ReleaseHttpClient.allowed(URL(address)))
        }
    }

    @Test fun missingMetadataFailsAndCertificatePresenceIsNotVerification() {
        for (body in listOf("{}", "[]", "not JSON", release().replace("\"html_url\"", "\"other\""))) {
            assertThrows(Exception::class.java) { OtaUpdateChecker.parseRelease(body) }
        }
        val noCertificate = OtaUpdateChecker.parseRelease("""{"tag_name":"v2.3.1","html_url":"$page","assets":[]}""")
        assertNull(noCertificate.coreCertUrl)
        assertTrue(noCertificate.pqVerifiedNote.contains("chưa đính kèm"))
    }

    @Test fun invalidBoundsAndUntrustedRequestsRejectBeforeOpeningAnyConnection() {
        for (bound in listOf(-1, 0, 262_145, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { ReleaseHttpClient.bytes("https://github.com", bound) }
            }
        }
        for (address in listOf("http://github.com/x", "https://127.0.0.1/x", "https://github.com:444/x")) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { ReleaseHttpClient.bytes(address, 256) }
            }
        }
    }
}
