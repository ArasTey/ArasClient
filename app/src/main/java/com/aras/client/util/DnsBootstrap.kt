package com.aras.client.util

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Resolves proxy server hostnames before the tunnel exists.
 *
 * On a filtered network the Android system resolver may return poisoned answers for
 * plain UDP DNS. This resolver therefore races authenticated DNS-over-HTTPS (POST over
 * TLS with HTTP/2 negotiated first via ALPN, strict certificate verification) against
 * fixed bare-IP provider addresses alongside the system resolver:
 *
 *  - A validated DoH answer always wins, even if the system resolver answered first.
 *  - The system answer is only used when DoH finishes without a validation-passing
 *    answer, or does not finish within [Timing.systemGraceMs] of the system answer,
 *    or within the system budget when the system resolver itself failed or hung.
 *  - [Result.source] records which path supplied the addresses so callers can log it.
 *
 * Successful answers are cached in memory only for their DNS TTL (clamped to
 * [MIN_CACHE_SECONDS]..[MAX_CACHE_SECONDS]; [SYSTEM_CACHE_SECONDS] for the system
 * resolver) so one config build does not repeat the race for every profile sharing a
 * hostname. [clearCache] is called by the core service on start and when the
 * underlying network changes, so a cache entry never survives a network switch.
 */
object DnsBootstrap {
    enum class Source { DOH, SYSTEM, NONE, LITERAL }

    data class Result(
        val ips: List<String>,
        val source: Source,
        val provider: String? = null,
        val detail: String = "",
        val ttlSeconds: Long = 0,
    )

    internal data class DohProvider(val host: String, val path: String, val addresses: List<String>)

    internal data class Timing(
        val systemGraceMs: Long = SYSTEM_PREFERENCE_GRACE_MS,
        val systemBudgetMs: Long = SYSTEM_BUDGET_MS,
    )

    internal data class DohOutcome(
        val ips: List<String>,
        val provider: String,
        val ttlSeconds: Long = 0,
        val detail: String = "",
    )

    internal data class ProviderAnswer(
        val ips: List<String>,
        val ttlSeconds: Long,
        val detail: String = "",
    )

    private data class FamilyOutcome(
        val addresses: List<String> = emptyList(),
        val ttlSeconds: Long = 0,
        val error: String? = null,
    )

    internal interface DohTransport {
        /** Posts one DNS wire query and returns the raw wire response of a valid 2xx reply. */
        fun post(provider: DohProvider, body: ByteArray): ByteArray
    }

    private const val DNS_MESSAGE_TYPE = "application/dns-message"

    private const val FAMILY_TIMEOUT_MS = 1200L
    private const val PROVIDER_WAIT_MS = 1400L
    private const val DOH_BUDGET_MS = 1800L
    private const val SYSTEM_PREFERENCE_GRACE_MS = 700L
    private const val SYSTEM_BUDGET_MS = 3000L

    private const val MIN_CACHE_SECONDS = 5L
    private const val MAX_CACHE_SECONDS = 120L
    private const val SYSTEM_CACHE_SECONDS = 30L
    private const val MAX_CACHE_ENTRIES = 256

    private data class CacheKey(val host: String, val preferIpv6: Boolean)

    private data class CacheEntry(
        val ips: List<String>,
        val source: Source,
        val provider: String?,
        val expiresAtNanos: Long,
    )

    private val cache = java.util.concurrent.ConcurrentHashMap<CacheKey, CacheEntry>()

    /**
     * Well-known DoH endpoints reached only by their fixed anycast addresses. TLS SNI,
     * HTTP Host, certificate hostname verification and DNS wire names all still use
     * [DohProvider.host]; only the TCP destination comes from [DohProvider.addresses].
     */
    internal val DEFAULT_PROVIDERS = listOf(
        DohProvider(
            host = "cloudflare-dns.com",
            path = "/dns-query",
            addresses = listOf(
                "1.1.1.1", "1.0.0.1",
                "2606:4700:4700::1111", "2606:4700:4700::1001",
            ),
        ),
        DohProvider(
            host = "dns.google",
            path = "/dns-query",
            addresses = listOf(
                "8.8.8.8", "8.8.4.4",
                "2001:4860:4860::8888", "2001:4860:4860::8844",
            ),
        ),
        DohProvider(
            host = "dns.quad9.net",
            path = "/dns-query",
            addresses = listOf(
                "9.9.9.9", "149.112.112.112",
                "2620:fe::fe", "2620:fe::fe:9",
            ),
        ),
    )

    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "aras-dns-bootstrap").apply { isDaemon = true }
    }

    private val defaultTransport: DohTransport by lazy {
        OkHttpDohTransport(createDohClient(DEFAULT_PROVIDERS, FAMILY_TIMEOUT_MS))
    }

    /**
     * Resolves [host] to unicast IP address strings ordered by [preferIpv6].
     * Returns an empty [Result.ips] when [host] is an IP literal or cannot be resolved.
     */
    fun resolveHost(host: String, preferIpv6: Boolean = false): Result {
        return resolveHostWithTransport(
            host = host,
            preferIpv6 = preferIpv6,
            transport = defaultTransport,
            systemResolver = null,
            timing = Timing(),
        )
    }

    internal fun resolveHostWithTransport(
        host: String,
        preferIpv6: Boolean,
        transport: DohTransport?,
        systemResolver: ((String) -> List<String>)? = null,
        timing: Timing = Timing(),
    ): Result {
        val trimmed = host.trim().removeSurrounding("[", "]")
        if (isIpLiteral(trimmed)) {
            return Result(emptyList(), Source.LITERAL, detail = trimmed)
        }
        val normalized = normalizeHostnameOrNull(trimmed)
            ?: return Result(emptyList(), Source.NONE, detail = "invalid hostname")
        val key = CacheKey(normalized, preferIpv6)
        val now = System.nanoTime()
        val cached = cache[key]
        if (cached != null) {
            if (now < cached.expiresAtNanos) {
                return Result(cached.ips, cached.source, cached.provider)
            }
            cache.remove(key, cached)
        }
        val result = resolveHostWith(
            host = normalized,
            preferIpv6 = preferIpv6,
            systemResolver = systemResolver ?: { h -> lookupSystem(h) },
            dohResolver = transport?.let { t -> { h -> resolveViaDoh(h, t) } },
            timing = timing,
        )
        if (result.ips.isNotEmpty()) {
            val ttlSeconds = when (result.source) {
                Source.DOH -> result.ttlSeconds
                Source.SYSTEM -> SYSTEM_CACHE_SECONDS
                else -> 0L
            }
            if (ttlSeconds > 0) {
                if (cache.size >= MAX_CACHE_ENTRIES) cache.clear()
                val clamped = ttlSeconds.coerceIn(MIN_CACHE_SECONDS, MAX_CACHE_SECONDS)
                cache[key] = CacheEntry(
                    ips = result.ips,
                    source = result.source,
                    provider = result.provider,
                    expiresAtNanos = now + clamped * 1_000_000_000L,
                )
            }
        }
        return result
    }

    /** Drops every cached bootstrap answer; called on service start and network change. */
    fun clearCache() {
        cache.clear()
    }

    /** Synchronous Android/Java system resolver path, converted to usable address strings. */
    private fun lookupSystem(host: String): List<String> {
        return InetAddress.getAllByName(host).mapNotNull { address ->
            if (!DnsWire.isUsableUnicast(address)) return@mapNotNull null
            address.hostAddress?.substringBefore('%')
        }
    }

    internal fun resolveHostWith(
        host: String,
        preferIpv6: Boolean,
        systemResolver: (String) -> List<String>,
        dohResolver: ((String) -> DohOutcome?)?,
        timing: Timing = Timing(),
    ): Result {
        val queue = LinkedBlockingQueue<Event>()
        val startNanos = System.nanoTime()
        val systemFuture: Future<*> = executor.submit {
            var failure = ""
            val ips = try {
                systemResolver(host)
            } catch (t: Throwable) {
                failure = "${t.javaClass.simpleName}: ${t.message ?: "failed"}"
                emptyList()
            }
            val ordered = orderAddresses(ips, preferIpv6)
            val detail = when {
                failure.isNotEmpty() -> failure
                ordered.isEmpty() -> "no usable addresses"
                else -> ""
            }
            queue.offer(Event(KIND_SYSTEM, ordered, detail = detail))
        }
        val dohFuture: Future<*>? = dohResolver?.let { resolver ->
            executor.submit {
                val outcome = try {
                    resolver(host)
                } catch (t: Throwable) {
                    DohOutcome(
                        emptyList(),
                        "",
                        detail = "${t.javaClass.simpleName}: ${t.message ?: "failed"}",
                    )
                }
                val ordered = orderAddresses(outcome?.ips ?: emptyList(), preferIpv6)
                val detail = outcome?.detail.orEmpty().ifEmpty {
                    if (outcome == null) "no answer" else "no usable addresses"
                }
                queue.offer(
                    Event(
                        KIND_DOH,
                        ordered,
                        outcome?.provider,
                        outcome?.ttlSeconds ?: 0,
                        detail,
                    )
                )
            }
        }
        try {
            val endNanos = startNanos + timing.systemBudgetMs * 1_000_000
            var systemDone = false
            var systemIps: List<String> = emptyList()
            var systemDetail = ""
            var systemAtNanos = 0L
            var dohDone = dohResolver == null
            var dohDetail = if (dohResolver == null) "not attempted" else ""

            fun noResultDetail(): String =
                "DoH: ${dohDetail.ifEmpty { "no usable addresses" }}; " +
                    "system: ${systemDetail.ifEmpty { "no usable addresses" }}"

            while (true) {
                val now = System.nanoTime()
                if (now >= endNanos) break

                if (dohDone && systemDone) {
                    return if (systemIps.isNotEmpty()) {
                        Result(systemIps, Source.SYSTEM, detail = dohDetail)
                    } else {
                        Result(emptyList(), Source.NONE, detail = noResultDetail())
                    }
                }
                if (!dohDone && systemDone && systemIps.isNotEmpty()) {
                    val graceEnd = systemAtNanos + timing.systemGraceMs * 1_000_000
                    if (now >= graceEnd) {
                        return Result(
                            systemIps,
                            Source.SYSTEM,
                            detail = "DoH did not answer within ${timing.systemGraceMs} ms",
                        )
                    }
                }

                var waitUntil = endNanos
                if (!dohDone && systemDone && systemIps.isNotEmpty()) {
                    val graceEnd = systemAtNanos + timing.systemGraceMs * 1_000_000
                    if (graceEnd < waitUntil) waitUntil = graceEnd
                }
                val waitNanos = waitUntil - now
                if (waitNanos <= 0) continue

                val event = queue.poll(waitNanos, TimeUnit.NANOSECONDS) ?: continue
                if (event.kind == KIND_DOH) {
                    dohDone = true
                    dohDetail = event.detail.ifEmpty { "no usable addresses" }
                    if (event.ips.isNotEmpty()) {
                        return Result(
                            event.ips,
                            Source.DOH,
                            provider = event.provider,
                            ttlSeconds = event.ttlSeconds,
                        )
                    }
                    if (systemDone) {
                        return if (systemIps.isNotEmpty()) {
                            Result(systemIps, Source.SYSTEM, detail = dohDetail)
                        } else {
                            Result(emptyList(), Source.NONE, detail = noResultDetail())
                        }
                    }
                } else {
                    systemDone = true
                    systemIps = event.ips
                    systemDetail = event.detail.ifEmpty {
                        if (event.ips.isEmpty()) "no usable addresses" else ""
                    }
                    systemAtNanos = System.nanoTime()
                    if (dohDone) {
                        return if (systemIps.isNotEmpty()) {
                            Result(systemIps, Source.SYSTEM, detail = dohDetail)
                        } else {
                            Result(emptyList(), Source.NONE, detail = noResultDetail())
                        }
                    }
                }
            }

            return if (systemDone && systemIps.isNotEmpty()) {
                Result(
                    systemIps,
                    Source.SYSTEM,
                    detail = "DoH did not answer within ${timing.systemBudgetMs} ms",
                )
            } else {
                val systemPart = if (systemDone) {
                    systemDetail.ifEmpty { "no usable addresses" }
                } else {
                    "no answer within ${timing.systemBudgetMs} ms"
                }
                val dohPart = if (dohDone) {
                    dohDetail.ifEmpty { "no usable addresses" }
                } else {
                    "no answer within budget"
                }
                Result(emptyList(), Source.NONE, detail = "DoH: $dohPart; system: $systemPart")
            }
        } finally {
            systemFuture.cancel(true)
            dohFuture?.cancel(true)
        }
    }

    internal fun resolveViaDoh(host: String, transport: DohTransport): DohOutcome {
        val queue = LinkedBlockingQueue<ProviderEvent>()
        val providers = DEFAULT_PROVIDERS
        providers.forEach { provider ->
            executor.execute {
                val answer = try {
                    queryProvider(provider, host, transport)
                } catch (t: Throwable) {
                    ProviderAnswer(
                        emptyList(),
                        0,
                        "${t.javaClass.simpleName}: ${t.message ?: "failed"}",
                    )
                }
                queue.offer(ProviderEvent(provider.host, answer))
            }
        }
        val deadline = System.nanoTime() + DOH_BUDGET_MS * 1_000_000
        val failures = ArrayList<String>()
        var finished = 0
        while (finished < providers.size) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) break
            val event = queue.poll(remaining, TimeUnit.NANOSECONDS) ?: break
            finished++
            if (event.answer.ips.isNotEmpty()) {
                return DohOutcome(event.answer.ips, event.provider, event.answer.ttlSeconds)
            }
            failures.add(
                "${event.provider}: ${event.answer.detail.ifEmpty { "no usable addresses" }}"
            )
        }
        if (finished < providers.size) {
            failures.add(
                "${providers.size - finished} provider(s) did not finish within $DOH_BUDGET_MS ms"
            )
        }
        return DohOutcome(emptyList(), "", 0, failures.joinToString("; "))
    }

    /** Queries A and AAAA over one provider concurrently and returns every validated address. */
    internal fun queryProvider(provider: DohProvider, host: String, transport: DohTransport): ProviderAnswer {
        val aFuture = executor.submit(Callable { queryFamily(provider, host, DnsWire.TYPE_A, transport) })
        val aaaaFuture = executor.submit(Callable { queryFamily(provider, host, DnsWire.TYPE_AAAA, transport) })
        val result = ArrayList<String>()
        val errors = ArrayList<String>()
        var minTtl: Long? = null
        for ((label, future) in listOf("A" to aFuture, "AAAA" to aaaaFuture)) {
            try {
                val answer = future.get(PROVIDER_WAIT_MS, TimeUnit.MILLISECONDS)
                val error = answer.error
                if (error != null) {
                    errors.add("$label $error")
                } else {
                    result.addAll(answer.addresses)
                    if (answer.addresses.isNotEmpty()) {
                        minTtl = minTtl?.let { minOf(it, answer.ttlSeconds) } ?: answer.ttlSeconds
                    }
                }
            } catch (t: Throwable) {
                future.cancel(true)
                val reason = if (t is TimeoutException) {
                    "timed out after $PROVIDER_WAIT_MS ms"
                } else {
                    "${t.javaClass.simpleName}: ${t.message ?: "failed"}"
                }
                errors.add("$label $reason")
            }
        }
        val detail = if (result.isEmpty()) {
            errors.joinToString("; ").ifEmpty { "no usable addresses" }
        } else {
            ""
        }
        return ProviderAnswer(result, minTtl ?: 0, detail)
    }

    private fun queryFamily(
        provider: DohProvider,
        host: String,
        type: Int,
        transport: DohTransport,
    ): FamilyOutcome {
        return try {
            val query = DnsWire.buildQuery(host, type)
            val response = transport.post(provider, query)
            val answer = DnsWire.parseAddressResponse(response, host, type)
            FamilyOutcome(answer.addresses, answer.ttlSeconds)
        } catch (t: Throwable) {
            FamilyOutcome(
                error = "${t.javaClass.simpleName}: ${t.message ?: "failed"}",
            )
        }
    }

    /** Deduplicates and stably orders addresses with the preferred family first. */
    internal fun orderAddresses(addresses: List<String>, preferIpv6: Boolean): List<String> {
        val seen = LinkedHashSet<String>()
        for (raw in addresses) {
            val address = raw.trim()
            if (address.isNotEmpty()) seen.add(address)
        }
        return seen.sortedBy { address ->
            val isV6 = address.contains(':')
            if (preferIpv6) {
                if (isV6) 0 else 1
            } else {
                if (isV6) 1 else 0
            }
        }
    }

    private fun normalizeHostnameOrNull(host: String): String? {
        if (host.isEmpty() || host.contains(':')) return null
        val normalized = try {
            DnsWire.toAsciiHost(host)
        } catch (_: Exception) {
            return null
        }
        if (normalized.isEmpty() || normalized.length > 253) return null
        for (label in normalized.split('.')) {
            if (label.isEmpty() || label.length > 63) return null
            if (label.any { it.code <= 0x20 || it == '/' || it == '@' || it == '[' || it == ']' || it == ':' }) return null
        }
        return normalized
    }

    internal fun isIpLiteral(host: String): Boolean {
        if (host.isEmpty()) return false
        if (!host.contains(':')) {
            val parts = host.split('.')
            if (parts.size != 4) return false
            if (parts.any { part -> part.isEmpty() || part.length > 3 || part.any { !it.isDigit() } }) return false
            return try {
                val parsed = InetAddress.getByName(host)
                parsed.address.size == 4
            } catch (_: Exception) {
                false
            }
        }
        return try {
            val parsed = InetAddress.getByName(host)
            parsed.address.size == 16 && host.any { it == ':' }
        } catch (_: Exception) {
            false
        }
    }

    internal fun createDohClient(
        providers: List<DohProvider>,
        timeoutMs: Long,
    ): OkHttpClient {
        val fixed = HashMap<String, List<InetAddress>>()
        for (provider in providers) {
            fixed[provider.host.lowercase(Locale.US)] = provider.addresses.map { InetAddress.getByName(it) }
        }
        val fixedDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                return fixed[hostname.lowercase(Locale.US)] ?: throw UnknownHostException(hostname)
            }
        }
        return OkHttpClient.Builder()
            .dns(fixedDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
    }

    internal class OkHttpDohTransport(private val client: OkHttpClient) : DohTransport {
        override fun post(provider: DohProvider, body: ByteArray): ByteArray {
            val url = "https://${provider.host}${provider.path}".toHttpUrl()
            val request = Request.Builder()
                .url(url)
                .header("Accept", DNS_MESSAGE_TYPE)
                .post(body.toRequestBody(DNS_MESSAGE_TYPE.toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                val bytes = if (response.isSuccessful) readBoundedBody(response.body) else null
                return validateHttpResponse(
                    code = response.code,
                    contentType = response.header("Content-Type"),
                    body = bytes,
                )
            }
        }

        /** Reads at most one byte past the wire limit, so a huge reply is refused before it is buffered. */
        private fun readBoundedBody(body: ResponseBody): ByteArray {
            val declared = body.contentLength()
            if (declared > DnsWire.MAX_MESSAGE_BYTES) throw IOException("DOH body too large: $declared")
            val source = body.source()
            val limit = DnsWire.MAX_MESSAGE_BYTES + 1L
            source.request(limit)
            val buffered = source.buffer
            val size = minOf(buffered.size, limit).toInt()
            if (size > DnsWire.MAX_MESSAGE_BYTES) throw IOException("DOH body too large")
            return buffered.readByteArray(size.toLong())
        }
    }

    /** Enforces RFC 8484 HTTP semantics: only a 2xx `application/dns-message` body is data. */
    internal fun validateHttpResponse(code: Int, contentType: String?, body: ByteArray?): ByteArray {
        if (code !in 200..299) throw IOException("DOH HTTP status $code")
        val mediaType = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.US)
        if (mediaType != DNS_MESSAGE_TYPE) {
            throw IOException("DOH unexpected Content-Type: ${contentType ?: "<missing>"}")
        }
        if (body == null || body.isEmpty()) throw IOException("DOH empty body")
        if (body.size > DnsWire.MAX_MESSAGE_BYTES) throw IOException("DOH body too large: ${body.size}")
        return body
    }

    private const val KIND_SYSTEM = 0
    private const val KIND_DOH = 1

    private class Event(
        val kind: Int,
        val ips: List<String>,
        val provider: String? = null,
        val ttlSeconds: Long = 0,
        val detail: String = "",
    )

    private class ProviderEvent(
        val provider: String,
        val answer: ProviderAnswer,
    )
}
