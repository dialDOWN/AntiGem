package ai.antigem.data.proxy

/** The two proxy protocols supported without root: a classic HTTP proxy and SOCKS5. */
enum class ProxyKind {
    HTTP,
    SOCKS5
}

/**
 * One proxy server. The password is stored in the app's private preferences and never logged or shown in a notification.
 */
data class ProxyConfig(
    val kind: ProxyKind = ProxyKind.SOCKS5,
    val host: String = "",
    val port: Int = 1080,
    val user: String = "",
    val password: String = "",
    /** SOCKS5 with remote DNS (`socks5h://`): the proxy resolves names, so the device's resolver does not see them. */
    val remoteDns: Boolean = false
) {
    val isUsable: Boolean get() = isValidHost(host) && port in MIN_PORT..MAX_PORT

    /** The URL form used by curl/git/npm and by the "paste link" box. */
    fun url(includeCredentials: Boolean = true): String {
        val authority = buildString {
            if (includeCredentials && user.isNotEmpty()) {
                append(encodeUserInfo(user))
                if (password.isNotEmpty()) append(':').append(encodeUserInfo(password))
                append('@')
            }
            val bare = host.removePrefix("[").removeSuffix("]")
            append(if (bare.contains(':')) "[$bare]" else bare)
            append(':').append(port)
        }
        return "${scheme}://$authority"
    }

    private val scheme: String get() = when {
        kind == ProxyKind.HTTP -> "http"
        remoteDns -> "socks5h"
        else -> "socks5"
    }

    /** No password in toString(): crash reports and logs must never pick it up by accident. */
    override fun toString(): String =
        "ProxyConfig(kind=$kind, host=$host, port=$port, user=${if (user.isEmpty()) "" else "<set>"}, password=${if (password.isEmpty()) "" else "<set>"}, remoteDns=$remoteDns)"

    companion object {
        const val MIN_PORT = 1
        const val MAX_PORT = 65535

        private val DNS_HOST = Regex("^[A-Za-z0-9._-]{1,253}$")
        private val IPV6_HOST = Regex("^\\[[0-9A-Fa-f:%.]{2,45}\\]$")
        private val IPV6_BARE = Regex("^[0-9A-Fa-f:%.]{2,45}$")

        /** Strict allowlist: the host is written into shell startup files, so it must never contain metacharacters. */
        fun isValidHost(value: String): Boolean =
            DNS_HOST.matches(value) || IPV6_HOST.matches(value) || IPV6_BARE.matches(value)

        /** Percent-encode the characters that would otherwise change the meaning of userinfo in a URL. */
        private fun encodeUserInfo(value: String): String = buildString {
            for (b in value.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xFF
                if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code ||
                    c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
                ) append(c.toChar()) else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}
