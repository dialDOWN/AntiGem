package ai.antigem.data.proxy

import android.content.Context
import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.data.remote.core.LocalDirectProxySelector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI

/**
 * The app-wide HTTP/SOCKS5 proxy switch (Settings → Proxy). Telegram-style: it configures the software AntiGem runs
 * instead of capturing traffic at the OS level, so it works on an unrooted device and needs no VPN or tunnel.
 *
 * - process environment: [ProxyEnv] is applied by the shell/command launchers;
 * - app HTTP: [ProxyFeature.proxyFor] is consulted by [LocalDirectProxySelector] and by the default ProxySelector;
 * - shell startup files and ~/.netrc: a marked block, so shells started outside AntiGem also use the proxy.
 */
object ProxyFeature {
    private const val PREFS = "proxy_prefs"
    private const val KEY_ON = "feature_on"
    private const val KEY_KIND = "kind"
    private const val KEY_HOST = "host"
    private const val KEY_PORT = "port"
    private const val KEY_USER = "user"
    private const val KEY_PASSWORD = "password"
    private const val KEY_REMOTE_DNS = "remote_dns"

    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _config = MutableStateFlow(ProxyConfig())
    val config: StateFlow<ProxyConfig> = _config.asStateFlow()

    @Volatile private var app: Context? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Loads the saved switch once, before any client or process launcher asks for a proxy. */
    fun init(context: Context) {
        if (app != null) return
        val a = context.applicationContext
        app = a
        val p = prefs(a)
        _on.value = p.getBoolean(KEY_ON, false)
        _config.value = ProxyConfig(
            kind = runCatching { ProxyKind.valueOf(p.getString(KEY_KIND, ProxyKind.SOCKS5.name) ?: ProxyKind.SOCKS5.name) }
                .getOrDefault(ProxyKind.SOCKS5),
            host = p.getString(KEY_HOST, "") ?: "",
            port = p.getInt(KEY_PORT, 1080),
            user = p.getString(KEY_USER, "") ?: "",
            password = p.getString(KEY_PASSWORD, "") ?: "",
            remoteDns = p.getBoolean(KEY_REMOTE_DNS, false)
        )
        installJavaAuthenticator()
        installDefaultSelector()
        // apply the saved choice to shell startup files too, in case the last edit happened just before app exit
        if (_on.value) syncProfiles(a)
    }

    fun isOn(context: Context): Boolean {
        init(context)
        return _on.value
    }

    /** The current usable config, or null when the switch is off or the address is incomplete. */
    fun activeConfig(): ProxyConfig? {
        val c = _config.value
        return if (_on.value && c.isUsable) c else null
    }

    /** For the OkHttp selector: local addresses stay direct, everything else uses the chosen proxy. */
    fun proxyFor(uri: URI?): Proxy? {
        val c = activeConfig() ?: return null
        val host = uri?.host?.removePrefix("[")?.removeSuffix("]") ?: return null
        if (LocalDirectProxySelector.isLocalAddress(host)) return null
        val type = if (c.kind == ProxyKind.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS
        return Proxy(type, InetSocketAddress(c.host.removePrefix("[").removeSuffix("]"), c.port))
    }

    fun setOn(context: Context, value: Boolean) {
        init(context)
        if (value && !_config.value.isUsable) return // no half-on state with an incomplete server
        val a = context.applicationContext
        prefs(a).edit().putBoolean(KEY_ON, value).apply()
        _on.value = value
        syncProfiles(a)
    }

    fun save(context: Context, value: ProxyConfig) {
        init(context)
        val a = context.applicationContext
        val trimmed = value.copy(host = normalizeHost(value.host))
        prefs(a).edit()
            .putString(KEY_KIND, value.kind.name)
            .putString(KEY_HOST, trimmed.host)
            .putInt(KEY_PORT, value.port)
            .putString(KEY_USER, value.user)
            .putString(KEY_PASSWORD, value.password)
            .putBoolean(KEY_REMOTE_DNS, value.remoteDns)
            .apply()
        // keep the trimmed host in memory too: prefs and the running config must agree
        _config.value = trimmed
        // No shell-file writes on every keystroke: process env and OkHttp use the new value immediately, and the
        // fallback profile block is refreshed when the switch is toggled (or on the next app start).
    }

    private fun normalizeHost(host: String): String =
        host.trim().removePrefix("[").removeSuffix("]")

    /** Adds or removes the managed blocks in the shells' startup files and ~/.netrc. Safe to call on every change. */
    fun syncProfiles(context: Context) {
        val a = context.applicationContext
        val active = activeConfig()
        val files = mutableListOf<File>()
        runCatching {
            val home = LocalEnvironmentManager.getHomeDir(a)
            files.add(File(home, ".bashrc"))
            files.add(File(home, ".profile"))
            files.add(File(home, ".netrc"))
            val prefix = LocalEnvironmentManager.getPrefixDir(a)
            files.add(File(File(prefix, "etc"), "profile"))
        }
        files.forEach { file ->
            runCatching {
                // never create a stub .bashrc/profile: LocalEnvironmentManager writes the real ones only when missing,
                // during installation, and a stub here would suppress that setup forever. ~/.netrc is ours to create.
                if (!file.exists() && (file.name != ".netrc" || active == null)) return@runCatching
                val before = if (file.exists()) file.readText() else ""
                val after = if (file.name == ".netrc") ProxyEnv.updateNetrc(before, active, true)
                else ProxyEnv.updateProfile(before, active, true)
                if (after.isEmpty()) {
                    if (file.exists()) file.delete()
                } else {
                    file.writeText(after)
                    // credentials in ~/.netrc and any proxy URL must not be readable by other local processes
                    file.setReadable(false, false)
                    file.setWritable(false, false)
                    file.setExecutable(false, false)
                    file.setReadable(true, true)
                    file.setWritable(true, true)
                }
            }
        }
    }

    /**
     * SOCKS5 authenticates at the Java socket layer. Only answer challenges that name our proxy host/port: a global
     * Authenticator that answered every challenge would leak the proxy password to any origin server asking for Basic.
     */
    private fun installJavaAuthenticator() {
        if (javaAuthenticatorInstalled) return
        javaAuthenticatorInstalled = true
        runCatching {
            Authenticator.setDefault(object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication? {
                    val c = activeConfig()?.takeIf { it.user.isNotEmpty() } ?: return null
                    val target = c.host.removePrefix("[").removeSuffix("]").lowercase()
                    val asked = requestingHost?.lowercase().orEmpty()
                    if (requestingPort != c.port) return null
                    // SOCKS5 may report the destination host instead of the proxy; the protocol identifies it
                    val handshake = requestingProtocol?.equals("SOCKS5", true) == true
                    if (asked != target && asked != "[$target]" && !handshake) return null
                    return PasswordAuthentication(c.user, c.password.toCharArray())
                }
            })
        }
    }

    private var javaAuthenticatorInstalled = false

    /**
     * HttpURLConnection (and other java.net users) also need the choice. Keep the previous default for carrier proxies;
     * no recursion: LocalDirectProxySelector asks getDefault(), which is this selector, which delegates to [previous].
     */
    private fun installDefaultSelector() {
        val current = ProxySelector.getDefault()
        if (current is AntiGemProxySelector) return
        ProxySelector.setDefault(AntiGemProxySelector(current))
    }
}

private class AntiGemProxySelector(private val previous: ProxySelector?) : ProxySelector() {
    override fun select(uri: URI?): List<Proxy> {
        val host = uri?.host?.removePrefix("[")?.removeSuffix("]")
        if (host != null && LocalDirectProxySelector.isLocalAddress(host)) return listOf(Proxy.NO_PROXY)
        ProxyFeature.proxyFor(uri)?.let { return listOf(it) }
        return previous?.select(uri) ?: listOf(Proxy.NO_PROXY)
    }

    override fun connectFailed(uri: URI?, sa: java.net.SocketAddress?, ioe: java.io.IOException?) {
        runCatching { previous?.connectFailed(uri, sa, ioe) }
    }
}
