package com.vinext.tactile.gate

import java.util.Locale
import java.util.TimeZone

enum class ProxyStatus { CLEAN, DETECTED, UNKNOWN }
data class IpEvidence(val country: String, val proxy: ProxyStatus, val source: String)
data class GateFacts(
    val vpn: Boolean,
    val timeZoneOk: Boolean,
    val locationOff: Boolean?,
    val evidence: IpEvidence?,
)

object GatePolicy {
    // Requested allowlist, not a claim about any vendor's current eligibility policy.
    val supportedCountries: Set<String> = setOf("US", "CA", "JP", "SG", "GB",
        "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE", "GR", "HU", "IE",
        "IT", "LV", "LT", "LU", "MT", "NL", "PL", "PT", "RO", "SK", "SI", "ES", "SE")

    fun supported(code: String): Boolean = code != "VN" && code in supportedCountries
    fun timeZoneAllowed(zone: TimeZone, nowMs: Long): Boolean =
        zone.id !in setOf("Asia/Saigon", "Asia/Ho_Chi_Minh") && zone.getOffset(nowMs) != 7 * 60 * 60 * 1000

    /** Override is deliberately narrow: known proxy=true is NEVER a clean IP. */
    fun mayOpen(facts: GateFacts, overrideWarnings: Boolean): Boolean {
        val ip = facts.evidence ?: return false
        return facts.vpn && facts.timeZoneOk && supported(ip.country) &&
            (ip.proxy == ProxyStatus.CLEAN || (ip.proxy == ProxyStatus.UNKNOWN && overrideWarnings)) &&
            (facts.locationOff == true || overrideWarnings)
    }

    fun countryCode(raw: Any?): String? {
        val code = (raw as? String)?.uppercase(Locale.ROOT) ?: return null
        return code.takeIf { it.matches(Regex("[A-Z]{2}")) && it !in setOf("XX", "ZZ") }
    }
}
