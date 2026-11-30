package dev.videotranscript.engine.bilibili

import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Prefers IPv4 addresses ahead of IPv6 to prevent 12s+ hangs on broken IPv6 mobile/proxy routes
 * while still preserving IPv6 fallback on IPv6-only networks.
 */
internal object BilibiliPreferIpv4Dns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val all = Dns.SYSTEM.lookup(hostname)
        val ipv4 = all.filterIsInstance<Inet4Address>()
        return if (ipv4.isNotEmpty()) ipv4 + all.filterNot { it is Inet4Address } else all
    }
}

internal object BilibiliHttpFactory {
    fun defaultClient(connectSec: Long = 15, readSec: Long = 30): OkHttpClient =
        OkHttpClient.Builder()
            .dns(BilibiliPreferIpv4Dns)
            .connectTimeout(connectSec, TimeUnit.SECONDS)
            .readTimeout(readSec, TimeUnit.SECONDS)
            .build()

    fun directFallbackClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .dns(BilibiliPreferIpv4Dns)
            .build()

    fun isLocalTestHost(host: String): Boolean =
        host.equals("localhost", ignoreCase = true) || host == "127.0.0.1"
}
