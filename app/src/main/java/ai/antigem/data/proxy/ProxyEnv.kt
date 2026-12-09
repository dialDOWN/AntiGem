package ai.antigem.data.proxy

/**
 * The environment every AntiGem-launched process sees while the proxy is on. No Android classes here so the exact
 * behaviour (including turning it off again) can be tested on the JVM.
 *
 * Credentials are deliberately NOT put in the environment: any shell running as AntiGem's UID can print them. They go
 * into a mode-0600 ~/.netrc instead (curl and git read it automatically); the SOCKS5 handshake is handled by
 * ProxyFeature's java.net.Authenticator.
 */
object ProxyEnv {
    const val NO_PROXY_VALUE =
        "localhost,127.0.0.1,::1,*.localhost,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,100.64.0.0/10,fc00::/7"

    private val PROXY_KEYS = listOf(
        "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy", "NO_PROXY", "no_proxy"
    )

    /** Adds the proxy variables, or removes every one we set when off. Existing values are never kept: OFF is direct. */
    fun apply(config: ProxyConfig?, enabled: Boolean, target: MutableMap<String, String>) {
        PROXY_KEYS.forEach(target::remove)
        val active = config?.takeIf { enabled && it.isUsable } ?: return
        val url = active.url(includeCredentials = false)
        target["HTTP_PROXY"] = url
        target["HTTPS_PROXY"] = url
        target["ALL_PROXY"] = url
        target["http_proxy"] = url
        target["https_proxy"] = url
        target["all_proxy"] = url
        target["NO_PROXY"] = NO_PROXY_VALUE
        target["no_proxy"] = NO_PROXY_VALUE
    }

    const val BLOCK_BEGIN = "# >>> AntiGem proxy >>>"
    const val BLOCK_END = "# <<< AntiGem proxy <<<"

    fun isManaged(content: String): Boolean = content.lines().any { it.trim() == BLOCK_BEGIN }

    /**
     * The idempotent marked block for a shell startup file: replaces our previous block (if any) and leaves every other
     * line untouched. Off removes the block completely. Used as a fallback for shells started outside AntiGem, which
     * do not go through our own process launcher.
     */
    fun updateProfile(content: String, config: ProxyConfig?, enabled: Boolean): String {
        val kept = stripBlock(content)
        val active = config?.takeIf { enabled && it.isUsable }
        if (active != null) {
            val url = active.url(includeCredentials = false)
            kept.add(BLOCK_BEGIN)
            kept.add("export HTTP_PROXY=${shellQuote(url)}")
            kept.add("export HTTPS_PROXY=${shellQuote(url)}")
            kept.add("export ALL_PROXY=${shellQuote(url)}")
            kept.add("export http_proxy=${shellQuote(url)}")
            kept.add("export https_proxy=${shellQuote(url)}")
            kept.add("export all_proxy=${shellQuote(url)}")
            kept.add("export NO_PROXY=${shellQuote(NO_PROXY_VALUE)}")
            kept.add("export no_proxy=${shellQuote(NO_PROXY_VALUE)}")
            kept.add(BLOCK_END)
        }
        return join(kept)
    }

    /** The credentials curl/git read for the proxy host. No credentials when the switch is off. */
    fun updateNetrc(content: String, config: ProxyConfig?, enabled: Boolean): String {
        val kept = stripBlock(content)
        val active = config?.takeIf { enabled && it.isUsable && it.user.isNotEmpty() }
        if (active != null) {
            kept.add(BLOCK_BEGIN)
            kept.add("machine ${active.host.removePrefix("[").removeSuffix("]")}")
            kept.add("  login ${netrcValue(active.user)}")
            kept.add("  password ${netrcValue(active.password)}")
            kept.add(BLOCK_END)
        }
        return join(kept)
    }

    private fun stripBlock(content: String): MutableList<String> {
        val lines = content.lines()
        val kept = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            if (lines[i].trim() == BLOCK_BEGIN) {
                i++
                while (i < lines.size && lines[i].trim() != BLOCK_END) i++
                if (i < lines.size) i++
                continue
            }
            kept.add(lines[i])
            i++
        }
        while (kept.lastOrNull()?.isBlank() == true) kept.removeAt(kept.lastIndex)
        return kept
    }

    private fun join(lines: List<String>): String =
        if (lines.isEmpty()) "" else lines.joinToString("\n") + "\n"

    /** Even with a strict host allowlist, quote every value that reaches a shell file. */
    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** .netrc has no quotes: escape backslashes and whitespace so credentials survive intact. */
    private fun netrcValue(value: String): String =
        value.replace("\\", "\\\\").replace(" ", "\\ ").replace("\t", "\\\t")
}
