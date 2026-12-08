package com.aras.client.util

import com.aras.client.AppConfig
import com.aras.client.handler.MmkvManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Resolves config hosts to an IP country and caches the ISO code per hostname. */
object GeoIPResolver {

    private const val BATCH_URL = "http://ip-api.com/batch?fields=status,countryCode,query"
    private const val CACHE_PREFIX = "geoip_host_"
    private const val BATCH_SIZE = 100
    private const val DNS_TIMEOUT_MS = 4000L
    /** Offline / blocked-DNS bursts used to log one warning per config; wait before retrying. */
    private const val FAILURE_COOLDOWN_MS = 10 * 60 * 1000L

    private val memCache = ConcurrentHashMap<String, String>()

    /** Do not retry a failed batch (no DNS, endpoint unreachable) before this instant. */
    @Volatile
    private var retryAfterMillis = 0L

    /**
     * Bumped whenever a lookup is written into the cache.
     *
     * The server card resolves its flag from this cache, but nothing about the card
     * changes when the cache fills: the lookup is finished after the card has already
     * composed, and reading [cached] is not an observable read. Without this the card
     * kept whatever the profile's *name* suggested until something else — a ping —
     * forced it to recompose, which is why the flag only became right after a test.
     */
    private val cacheVersion = MutableStateFlow(0)
    val version: StateFlow<Int> = cacheVersion.asStateFlow()

    private val refreshMutex = Mutex()
    private val validIsoCodes by lazy {
        Locale.getISOCountries().map { it.uppercase(Locale.ROOT) }.toSet()
    }
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private fun publish() {
        cacheVersion.value = cacheVersion.value + 1
    }

    fun cached(host: String): String {
        if (host.isBlank()) return ""
        memCache[host]?.let { return it }
        val persisted = normalizeIso(
            MmkvManager.decodeSettingsString(CACHE_PREFIX + host)
        ).orEmpty()
        if (persisted.isNotBlank()) memCache[host] = persisted
        return persisted
    }

    /** Concurrent callers share one refresh pass; the second sees the first pass's cache. */
    suspend fun refresh(hosts: List<String>) = refreshMutex.withLock {
        val startedAt = System.currentTimeMillis()
        if (startedAt < retryAfterMillis) return@withLock

        val missing = hosts
            .filter { it.isNotBlank() && cached(it).isBlank() }
            .distinct()
        if (missing.isEmpty()) return@withLock

        val resolved = coroutineScope {
            val semaphore = Semaphore(20)
            missing.map { host ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(DNS_TIMEOUT_MS) {
                        semaphore.withPermit {
                            try {
                                InetAddress.getByName(host).hostAddress
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }?.let { host to it }
                }
            }.awaitAll().filterNotNull().toMap()
        }
        if (resolved.isEmpty()) {
            retryAfterMillis = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
            LogUtil.w(
                AppConfig.TAG,
                "GeoIP refresh skipped: no host could be resolved (offline or DNS blocked), retrying later",
            )
            return@withLock
        }

        var firstFailure: String? = null
        var wroteAny = false
        resolved.values.distinct().chunked(BATCH_SIZE).forEach { batch ->
            try {
                val body = JsonUtil.toJson(batch).toRequestBody("application/json".toMediaType())
                val request = Request.Builder().url(BATCH_URL).post(body).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        if (firstFailure == null) firstFailure = "HTTP ${response.code}"
                        return@use
                    }
                    val json = response.body?.string() ?: return@use
                    val root = try {
                        com.google.gson.JsonParser.parseString(json)
                    } catch (e: Exception) {
                        if (firstFailure == null) firstFailure = "bad response: ${e.message}"
                        return@use
                    }
                    if (!root.isJsonArray) return@use

                    val codeByIp = mutableMapOf<String, String>()
                    root.asJsonArray.forEach { element ->
                        val obj = element.takeIf { it.isJsonObject }?.asJsonObject
                            ?: return@forEach
                        val ip = obj.get("query")?.takeIf { it.isJsonPrimitive }?.asString
                            ?: return@forEach
                        val code = normalizeIso(
                            obj.get("countryCode")?.takeIf { it.isJsonPrimitive }?.asString
                        ) ?: return@forEach
                        codeByIp[ip] = code
                    }
                    var wrote = false
                    resolved.forEach { (host, ip) ->
                        codeByIp[ip]?.let { code ->
                            memCache[host] = code
                            MmkvManager.encodeSettings(CACHE_PREFIX + host, code)
                            wrote = true
                        }
                    }
                    if (wrote) {
                        wroteAny = true
                        publish()
                    }
                }
            } catch (e: Exception) {
                if (firstFailure == null) firstFailure = e.message
            }
        }

        // One warning per pass, then a cooldown: the per-config calls all share this
        // mutex, so the next pass would otherwise retry the same dead endpoint.
        if (!wroteAny && firstFailure != null) {
            retryAfterMillis = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
            LogUtil.w(
                AppConfig.TAG,
                "GeoIP batch lookup failed: $firstFailure; retrying in ${FAILURE_COOLDOWN_MS / 60_000} min",
            )
        }
    }

    private fun normalizeIso(value: String?): String? = value
        ?.trim()
        ?.uppercase(Locale.ROOT)
        ?.takeIf { it.length == 2 && it in validIsoCodes }
}
