package com.vinext.tactile.gate

import java.net.URI

object SafeUrls {
    fun https(value: String, api: Boolean = false): String {
        val text = value.trim()
        require(text.length in 1..2048 && text.none { it.isWhitespace() || it.isISOControl() }) { "URL không hợp lệ" }
        val uri = runCatching { URI(text) }.getOrElse { throw IllegalArgumentException("URL không hợp lệ") }
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawFragment == null && (uri.port == -1 || uri.port in 1..65535)) {
            "Chỉ chấp nhận URL HTTPS đầy đủ, không tài khoản/fragment"
        }
        if (api) {
            val host = uri.host.lowercase(java.util.Locale.ROOT)
            require(host.contains('.') && host.any { it in 'a'..'z' } && !host.contains(':') &&
                host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".local") &&
                !host.endsWith(".internal")) { "API phải là hostname HTTPS công khai, không IP nội bộ" }
        }
        // Android intent-filter schemes are case-sensitive even though URI schemes are not.
        val ascii = uri.toASCIIString()
        return "https" + ascii.substring(ascii.indexOf(':'))
    }
}
