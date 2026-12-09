package ai.antigem.data.proxy

import android.util.Base64
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.net.InetSocketAddress

/** Sends proxy credentials for an HTTP proxy (a java.net.Authenticator handles the SOCKS5 handshake). */
object ProxyOkHttpAuthenticator : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        // This hook is only for a proxy's 407. Never attach the header to a 401 from an origin server.
        if (response.code != 407) return null
        val config = ProxyFeature.activeConfig()?.takeIf { it.kind == ProxyKind.HTTP && it.user.isNotEmpty() }
            ?: return null
        if (response.request.header("Proxy-Authorization") != null) return null // never loop on a rejected password
        // The route must really go through our proxy: a redirect must not carry these credentials to any other host.
        val proxyHost = (route?.proxy()?.address() as? InetSocketAddress)?.hostString ?: return null
        if (proxyHost != config.host.removePrefix("[").removeSuffix("]")) return null
        val basic = Base64.encodeToString("${config.user}:${config.password}".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return response.request.newBuilder().header("Proxy-Authorization", "Basic $basic").build()
    }
}
