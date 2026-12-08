package ai.antigem.data.proxy

import okhttp3.Interceptor
import okhttp3.Response
import java.net.InetSocketAddress

/**
 * Defense in depth: OkHttp does not strip Proxy-Authorization on a cross-host redirect. Without this, a request that
 * was authenticated to our HTTP proxy could carry those credentials to a local listener after a redirect.
 */
object ProxyAuthSanitizer : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header("Proxy-Authorization") == null) return chain.proceed(request)
        val config = ProxyFeature.activeConfig()?.takeIf { it.kind == ProxyKind.HTTP }
        val proxyHost = (chain.connection()?.route()?.proxy()?.address() as? InetSocketAddress)?.hostString
        val allowed = config != null && proxyHost == config.host.removePrefix("[").removeSuffix("]")
        return chain.proceed(
            if (allowed) request else request.newBuilder().removeHeader("Proxy-Authorization").build()
        )
    }
}
