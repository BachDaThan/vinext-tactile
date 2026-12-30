package com.vinext.tactile.gate

import org.json.JSONObject

object IpResponses {
    enum class Format { IPAPI_IS, IP_API, IPWHO, TRACE, CUSTOM }
    fun parse(body: String, format: Format, source: String): IpEvidence? = runCatching {
        if (format == Format.TRACE) {
            val codes = body.lineSequence().filter { it.startsWith("loc=") }.map { it.substring(4).trim() }.toList()
            require(codes.size == 1)
            return@runCatching IpEvidence(requireNotNull(GatePolicy.countryCode(codes[0])), ProxyStatus.UNKNOWN, source)
        }
        val json = JSONObject(body)
        require(json.opt("success") != false && json.opt("status") != "fail" && json.opt("error") != true)
        val country = when (format) {
            Format.IPAPI_IS -> json.optJSONObject("location")?.opt("country_code")
            Format.IP_API -> { require(json.opt("status") == "success"); json.opt("countryCode") }
            Format.IPWHO -> { require(json.opt("success") == true); json.opt("country_code") }
            Format.CUSTOM -> json.opt("country_code")
            else -> null
        }
        val proxyValue = when (format) {
            Format.IPAPI_IS -> json.opt("is_proxy")
            Format.IP_API, Format.CUSTOM -> json.opt("proxy")
            else -> null // Country-only services cannot assert IP cleanliness.
        }
        val proxy = when (proxyValue) { false -> ProxyStatus.CLEAN; true -> ProxyStatus.DETECTED; else -> ProxyStatus.UNKNOWN }
        IpEvidence(requireNotNull(GatePolicy.countryCode(country)), proxy, source)
    }.getOrNull()
}

data class IpCheckResult(val evidence: IpEvidence?, val attempts: List<String>)
