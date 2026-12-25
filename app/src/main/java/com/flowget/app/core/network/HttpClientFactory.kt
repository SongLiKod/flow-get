package com.flowget.app.core.network

import com.flowget.app.BuildConfig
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
    val DEFAULT_UA: String
        get() = "Mozilla/5.0 (Linux; Android 14; Flowget/${BuildConfig.VERSION_NAME}) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val lock = Any()
    @Volatile private var userAgent: String = "Mozilla/5.0 (Linux; Android 14; Flowget/${BuildConfig.VERSION_NAME}) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    @Volatile private var proxyConfig: ProxyConfig = ProxyConfig()
    @Volatile private var cachedDownloadClient: OkHttpClient? = null
    @Volatile private var cachedSharedClient: OkHttpClient? = null

    fun configure(userAgent: String?, proxy: ProxyConfig?) {
        synchronized(lock) {
            val nextUa = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_UA
            val nextProxy = proxy ?: proxyConfig
            if (nextUa != this.userAgent || nextProxy != proxyConfig) {
                this.userAgent = nextUa
                this.proxyConfig = nextProxy
                // 配置变化后旧连接池/代理客户端立即失效，保证设置即时生效
                cachedDownloadClient = null
                cachedSharedClient = null
            }
        }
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

    fun shared(): OkHttpClient = synchronized(lock) {
        cachedSharedClient ?: create().also { cachedSharedClient = it }
    }

    fun forDownload(): OkHttpClient = synchronized(lock) {
        cachedDownloadClient ?: create(readTimeoutSec = 25, followRedirects = true, retryOnConnectionFailure = true)
            .also { cachedDownloadClient = it }
    }
}
