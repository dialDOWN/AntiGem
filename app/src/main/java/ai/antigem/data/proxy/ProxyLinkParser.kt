package ai.antigem.data.proxy

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Parses the links people paste into the Proxy page: `socks5://user:pass@host:port` and `http://…`. */
object ProxyLinkParser {

    /** Null means the text is not a supported proxy link; the UI shows one generic localized error for all of them. */
    fun parse(input: String): ProxyConfig? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val scheme = (uri.scheme ?: return null).lowercase(Locale.ROOT)
        val kind = when (scheme) {
            // no TLS-to-proxy support: silently downgrading an https:// proxy link to plain HTTP would be misleading
            "http" -> ProxyKind.HTTP
            "socks", "socks5", "socks5h" -> ProxyKind.SOCKS5
            else -> return null
        }
        val host = uri.host?.removePrefix("[")?.removeSuffix("]") ?: return null
        if (!ProxyConfig.isValidHost(host)) return null
        val port = if (uri.port in ProxyConfig.MIN_PORT..ProxyConfig.MAX_PORT) {
            uri.port
        } else if (uri.port == -1) {
            if (kind == ProxyKind.HTTP) 80 else 1080
        } else {
            return null
        }
        var user = ""
        var password = ""
        uri.userInfo?.let { info ->
            val at = info.indexOf(':')
            if (at < 0) {
                user = decode(info)
            } else {
                user = decode(info.substring(0, at))
                password = decode(info.substring(at + 1))
            }
        }
        return ProxyConfig(
            kind = kind, host = host, port = port, user = user, password = password,
            remoteDns = scheme == "socks5h"
        )
    }

    /** In URL userinfo a literal '+' is a plus, not a space (unlike form decoding). */
    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name()) }.getOrDefault(value)
}
