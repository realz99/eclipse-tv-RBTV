package com.nuvio.tv.core.network

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hosts-file ad blocking (StevenBlack/hosts): ad, tracker and pop-up domains are refused before
 * a connection is made. The list is fetched at start-up and refreshed daily; a request to a
 * blocked host (or any of its parent domains) fails as if the host did not exist.
 */
object AdBlock {
    const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val REFRESH_MS = 24 * 60 * 60_000L
    private const val FILE_NAME = "adblock_hosts.txt"

    /** Ad networks the RBtv++ app bundles (AdMaven, Mintegral/MBridge): always refused, list or not. */
    private val EXTRA = setOf("ad-maven.com", "admaven.com", "mbridge.com", "mintegral.com", "mintegral.net")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    @Volatile private var domains: Set<String> = emptySet()
    @Volatile private var loadedAt = 0L
    @Volatile private var appContext: Context? = null

    val size: Int get() = domains.size
    val ready: Boolean get() = domains.isNotEmpty()

    /** Refuses blocked hosts before OkHttp opens a connection. */
    val interceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (isBlocked(request.url.host)) throw IOException("blocked by ad blocker: ${request.url.host}")
        chain.proceed(request)
    }

    fun start(context: Context) {
        appContext = context.applicationContext
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            runCatching { loadCached() }
            while (true) {
                runCatching { refreshIfNeeded() }
                delay(60 * 60_000L)
            }
        }
    }

    private fun cacheFile(): File? = appContext?.let { File(it.cacheDir, FILE_NAME) }

    private fun loadCached() {
        val f = cacheFile() ?: return
        if (!f.exists()) return
        if (System.currentTimeMillis() - f.lastModified() > REFRESH_MS) return
        val parsed = parse(f.readText())
        if (parsed.isNotEmpty()) {
            domains = parsed
            loadedAt = f.lastModified()
        }
    }

    suspend fun refreshIfNeeded(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && domains.isNotEmpty() && now - loadedAt < REFRESH_MS) return
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder().url(LIST_URL).header("User-Agent", "Eclipse-AdBlock").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return
            val text = r.body?.string() ?: return
            val parsed = parse(text)
            if (parsed.isNotEmpty()) {
                domains = parsed
                loadedAt = System.currentTimeMillis()
                runCatching { cacheFile()?.writeText(text) }
            }
        }
    }

    fun isBlocked(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h.isEmpty()) return false
        if (matches(EXTRA, h)) return true
        if (domains.isEmpty()) return false
        return matches(domains, h)
    }

    private fun matches(set: Set<String>, h: String): Boolean {
        if (h in set) return true
        var i = h.indexOf('.')
        while (i >= 0) {
            if (h.substring(i + 1) in set) return true
            i = h.indexOf('.', i + 1)
        }
        return false
    }

    fun isBlockedUrl(url: String): Boolean = hostOf(url)?.let(::isBlocked) == true

    private fun hostOf(url: String): String? {
        val rest = url.substringAfter("://", "")
        if (rest.isEmpty()) return null
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
        return host.lowercase().takeIf { it.isNotEmpty() }
    }

    fun parse(text: String): Set<String> {
        val out = HashSet<String>(8192)
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
            if (parts.size < 2) continue
            val ip = parts[0]
            if (ip != "0.0.0.0" && ip != "127.0.0.1" && ip != "::" && ip != "::1") continue
            for (i in 1 until parts.size) {
                val host = parts[i].lowercase().trimEnd('.')
                if (host.isEmpty() || '.' !in host) continue
                if (host == "localhost.localdomain" || host == "local" || host == "broadcasthost" ||
                    host == "ip6-localhost" || host == "ip6-loopback" || host == "localhost") continue
                out += host
            }
        }
        return out
    }
}
