package com.techpulse.net

import com.techpulse.config.HttpConfig
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class BlockedAddressException(msg: String) : IOException(msg)
class HttpStatusException(val status: Int, val retryAfterSeconds: Long?, msg: String) : IOException(msg)
class BodyTooLargeException(msg: String) : IOException(msg)

/** Server-side request forgery protection: only public unicast addresses may be contacted. */
object NetworkPolicy {
    private val ALLOWED_PORTS = setOf(80, 443, 8080, 8443)

    fun isBlocked(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return true
        val b = a.address
        return when (a) {
            is Inet4Address -> {
                val o0 = b[0].toInt() and 0xff
                val o1 = b[1].toInt() and 0xff
                o0 == 0 || o0 >= 224 ||                          // "this" network, multicast, reserved, broadcast
                    (o0 == 100 && o1 in 64..127) ||              // carrier-grade NAT
                    (o0 == 192 && o1 == 0 && (b[2].toInt() and 0xff) == 0) ||
                    (o0 == 198 && (o1 == 18 || o1 == 19))        // benchmarking
            }
            is Inet6Address -> {
                val first = b[0].toInt() and 0xff
                (first and 0xfe) == 0xfc ||                       // fc00::/7 unique local
                    isIpv4Mapped(b) && isBlocked(InetAddress.getByAddress(b.copyOfRange(12, 16)))
            }
            else -> true
        }
    }

    private fun isIpv4Mapped(b: ByteArray) =
        b.size == 16 && (0 until 10).all { b[it] == 0.toByte() } && b[10] == 0xff.toByte() && b[11] == 0xff.toByte()

    /** Validates a URL supplied by configuration or an administrator. Returns an error message or null. */
    fun validateUrl(raw: String, allowPrivate: Boolean = false): String? {
        val url = raw.toHttpUrlOrNull() ?: return "not a valid http(s) URL"
        if (url.scheme !in setOf("http", "https")) return "only http and https are allowed"
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return "credentials in URLs are not allowed"
        if (!allowPrivate) {
            if (url.port !in ALLOWED_PORTS) return "port ${url.port} is not allowed"
            val host = url.host
            if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".internal") || host.endsWith(".local")) {
                return "internal host names are not allowed"
            }
            if (looksLikeIp(host) && runCatching { isBlocked(InetAddress.getByName(host)) }.getOrDefault(true)) {
                return "private or reserved IP addresses are not allowed"
            }
        }
        return null
    }

    private fun looksLikeIp(host: String) = host.contains(':') || host.all { it.isDigit() || it == '.' }
}

private class GuardedDns(private val allowPrivate: Boolean) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        if (!allowPrivate) {
            addresses.firstOrNull { NetworkPolicy.isBlocked(it) }?.let {
                throw UnknownHostException("$hostname resolves to a blocked address")
            }
        }
        return addresses
    }
}

/** Re-checks the actual connected address on every hop (covers IP literals and redirects). */
private class ConnectionGuard(private val allowPrivate: Boolean) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!allowPrivate) {
            val address = chain.connection()?.route()?.socketAddress?.address
            if (address != null && NetworkPolicy.isBlocked(address)) throw BlockedAddressException("blocked address $address")
            NetworkPolicy.validateUrl(chain.request().url.toString())?.let { throw BlockedAddressException(it) }
        }
        return chain.proceed(chain.request())
    }
}

data class FetchRequest(
    val url: String,
    val etag: String? = null,
    val lastModified: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val accept: String = "*/*",
    /** Per-request override of the response size cap (uncompressed bytes). */
    val maxBytes: Long? = null,
)

sealed interface FetchResult {
    val status: Int
    data class NotModified(override val status: Int = 304) : FetchResult
    data class Ok(
        override val status: Int,
        val body: ByteArray,
        val contentType: String?,
        val etag: String?,
        val lastModified: String?,
        val finalUrl: String,
    ) : FetchResult {
        fun text(): String = String(body, Charsets.UTF_8)
    }
}

/**
 * Shared HTTP client for all collectors: timeouts, SSRF protection, body size cap, polite per-host
 * spacing, conditional requests and bounded retries with exponential backoff and jitter.
 */
class HttpFetcher(
    private val cfg: HttpConfig,
    private val maxRetries: Int = 2,
    private val baseBackoffMs: Long = 500,
    private val minHostIntervalMs: Long = 1000,
) {
    private val log = LoggerFactory.getLogger(HttpFetcher::class.java)
    private val lastHit = ConcurrentHashMap<String, Long>()

    val client: OkHttpClient = OkHttpClient.Builder()
        .dns(GuardedDns(cfg.allowPrivateNetworks))
        .addNetworkInterceptor(ConnectionGuard(cfg.allowPrivateNetworks))
        .connectTimeout(Duration.ofSeconds(10))
        .readTimeout(Duration.ofSeconds(cfg.timeoutSeconds.toLong()))
        .callTimeout(Duration.ofSeconds(cfg.timeoutSeconds.toLong() * 2))
        .followRedirects(true)
        .followSslRedirects(false) // never downgrade https -> http
        .build()

    fun fetch(req: FetchRequest): FetchResult {
        NetworkPolicy.validateUrl(req.url, cfg.allowPrivateNetworks)?.let { throw BlockedAddressException("${req.url}: $it") }
        var attempt = 0
        while (true) {
            try {
                return doFetch(req)
            } catch (e: IOException) {
                val retryable = when (e) {
                    is BlockedAddressException, is BodyTooLargeException -> false
                    is HttpStatusException -> e.status == 429 || e.status >= 500
                    is UnknownHostException -> false
                    else -> true
                }
                if (!retryable || attempt >= maxRetries) throw e
                val retryAfter = (e as? HttpStatusException)?.retryAfterSeconds?.coerceAtMost(10)?.times(1000)
                val backoff = retryAfter ?: (baseBackoffMs * (1L shl attempt) + Random.nextLong(0, baseBackoffMs))
                log.debug("retrying {} after {}ms: {}", req.url, backoff, e.message)
                Thread.sleep(backoff)
                attempt++
            }
        }
    }

    private fun doFetch(req: FetchRequest): FetchResult {
        val url = req.url.toHttpUrlOrNull()!!
        throttle(url)
        val builder = Request.Builder().url(url)
            .header("User-Agent", cfg.userAgent)
            .header("Accept", req.accept)
        req.etag?.let { builder.header("If-None-Match", it) }
        req.lastModified?.let { builder.header("If-Modified-Since", it) }
        req.headers.forEach { (k, v) -> builder.header(k, v) }

        client.newCall(builder.build()).execute().use { resp ->
            if (resp.code == 304) return FetchResult.NotModified()
            if (!resp.isSuccessful) {
                throw HttpStatusException(resp.code, resp.header("Retry-After")?.toLongOrNull(), "HTTP ${resp.code} for ${req.url}")
            }
            val body = resp.body
            val limit = req.maxBytes ?: cfg.maxBodyBytes
            val declared = body.contentLength()
            if (declared > limit) throw BodyTooLargeException("body of $declared bytes exceeds limit")
            val source = body.source()
            if (source.request(limit + 1)) throw BodyTooLargeException("body exceeds $limit bytes")
            val bytes = source.buffer.readByteArray()
            return FetchResult.Ok(
                status = resp.code,
                body = bytes,
                contentType = resp.header("Content-Type"),
                etag = resp.header("ETag"),
                lastModified = resp.header("Last-Modified"),
                finalUrl = resp.request.url.toString(),
            )
        }
    }

    private fun throttle(url: HttpUrl) {
        if (minHostIntervalMs <= 0) return
        val host = url.host
        synchronized(host.intern()) {
            val now = System.currentTimeMillis()
            val wait = (lastHit[host] ?: 0L) + minHostIntervalMs - now
            if (wait > 0) TimeUnit.MILLISECONDS.sleep(wait)
            lastHit[host] = System.currentTimeMillis()
        }
    }
}
