package com.flowget.app.core.network

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class ProxyConfig(
    val enabled: Boolean = false,
    val type: String = "HTTP", // HTTP / SOCKS
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = ""
)

object HttpClientFactory {
    const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 14; Flowget/1.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private var userAgent: String = DEFAULT_UA
    private var proxyConfig: ProxyConfig = ProxyConfig()

    fun configure(userAgent: String?, proxy: ProxyConfig?) {
        if (!userAgent.isNullOrBlank()) this.userAgent = userAgent
        if (proxy != null) this.proxyConfig = proxy
    }

    fun currentUserAgent(): String = userAgent

    fun create(
        connectTimeoutSec: Long = 15,
        readTimeoutSec: Long = 30,
        writeTimeoutSec: Long = 30,
        followRedirects: Boolean = true,
        proxy: ProxyConfig? = null,
        retryOnConnectionFailure: Boolean = true
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followRedirects)
            .retryOnConnectionFailure(retryOnConnectionFailure)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", chain.request().header("User-Agent") ?: userAgent)
                    .build()
                chain.proceed(req)
            }
        val cfg = proxy ?: proxyConfig
        if (cfg.enabled && cfg.host.isNotBlank() && cfg.port > 0) {
            val proxyType = if (cfg.type.equals("SOCKS", true)) Proxy.Type.SOCKS else Proxy.Type.HTTP
            builder.proxy(Proxy(proxyType, InetSocketAddress.createUnresolved(cfg.host, cfg.port)))
            if (cfg.username.isNotBlank()) {
                val credential = okhttp3.Credentials.basic(cfg.username, cfg.password)
                builder.proxyAuthenticator { _, response ->
                    response.request.newBuilder().header("Proxy-Authorization", credential).build()
                }
            }
        }
        return builder.build()
    }

    fun shared(): OkHttpClient = create()

    fun forDownload(): OkHttpClient = create(readTimeoutSec = 25, followRedirects = true, retryOnConnectionFailure = true)
}
