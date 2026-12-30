package com.aras.client.core

import android.content.Context
import com.aras.client.AppConfig
import com.aras.client.util.LogUtil
import com.aras.client.util.Utils
import java.io.File

/**
 * Country codes carried by the geosite.dat / geoip.dat currently installed.
 *
 * Xray aborts the whole config when a rule names a code the file does not have,
 * and the available codes differ between geo sources (the Iran source has no
 * gfw, Loyalsoldier has no phishing), so routes are checked against disk.
 */
object GeoDataCodes {

    private data class CachedCodes(val stamp: String, val codes: Set<String>?)

    private val cache = HashMap<String, CachedCodes>()

    /**
     * Codes in [fileName], or null when the file is missing or unreadable —
     * unknown availability, in which case nothing is filtered.
     */
    @Synchronized
    fun available(context: Context, fileName: String): Set<String>? {
        val file = File(Utils.userAssetPath(context), fileName)
        if (!file.isFile) return null

        // One slot per file: a config build asks for geosite, geoip and the compact
        // ext file for every rule, so a single-entry cache reparsed all three files
        // on every rule instead of once per build.
        val path = file.absolutePath
        val stamp = "${file.length()}|${file.lastModified()}"
        cache[path]?.takeIf { it.stamp == stamp }?.let { return it.codes }

        val codes = try {
            parse(file.readBytes())
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to read geo codes from $fileName", e)
            null
        }
        cache[path] = CachedCodes(stamp, codes)
        return codes
    }

    /** Drops `geosite:` entries the installed geosite.dat does not carry. */
    fun keepAvailableGeosite(entries: List<String>?, available: Set<String>?): List<String>? =
        keepAvailable(entries, "geosite:", available)

    /** Drops `geoip:` entries the installed geoip.dat does not carry. */
    fun keepAvailableGeoip(entries: List<String>?, available: Set<String>?): List<String>? =
        keepAvailable(entries, "geoip:", available)

    /**
     * Rewrites `geoip:cn` / `geoip:private` to the compact ext file, but only for
     * codes the installed ext file carries. A missing or older file leaves the
     * plain `geoip:` entry alone: the core refuses to start rather than fall back.
     */
    fun rewriteGeoipToExt(entries: List<String>?, extCodes: Set<String>?): List<String>? {
        if (entries.isNullOrEmpty()) return entries
        return entries.map { entry ->
            val code = when (entry) {
                AppConfig.GEOIP_CN -> "cn"
                AppConfig.GEOIP_PRIVATE -> "private"
                else -> null
            }
            if (code != null && extCodes != null && code in extCodes) {
                "ext:${AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT}:$code"
            } else {
                entry
            }
        }
    }

    private fun keepAvailable(entries: List<String>?, prefix: String, available: Set<String>?): List<String>? {
        if (entries.isNullOrEmpty() || available == null) return entries
        return entries
            .filter { entry ->
                if (!entry.startsWith(prefix)) return@filter true
                // geosite:google@cn selects attributes of the google code.
                entry.removePrefix(prefix).substringBefore('@').trim().lowercase() in available
            }
            .ifEmpty { null }
    }

    /**
     * Read the codes from a geosite.dat / geoip.dat.
     *
     * Both are protobuf lists (field 1) of entries whose field 1 is the code;
     * the remaining fields (domains / CIDRs) are skipped without decoding.
     */
    fun parse(bytes: ByteArray): Set<String> {
        val codes = HashSet<String>()
        var index = 0

        while (index < bytes.size) {
            val key = readVarint(bytes, index) ?: break
            index = key.second
            when (key.first and 7) {
                2 -> {
                    val length = readVarint(bytes, index) ?: break
                    index = length.second
                    val end = index + length.first
                    if (end > bytes.size) break
                    if (key.first ushr 3 == 1) {
                        readCode(bytes, index, end)?.let { codes.add(it.lowercase()) }
                    }
                    index = end
                }
                0 -> index = readVarint(bytes, index)?.second ?: break
                1 -> index += 8
                5 -> index += 4
                else -> break
            }
        }

        return codes
    }

    private fun readCode(bytes: ByteArray, start: Int, end: Int): String? {
        var index = start
        while (index < end) {
            val key = readVarint(bytes, index) ?: return null
            index = key.second
            when (key.first and 7) {
                2 -> {
                    val length = readVarint(bytes, index) ?: return null
                    index = length.second
                    val valueEnd = index + length.first
                    if (valueEnd > end) return null
                    if (key.first ushr 3 == 1) {
                        return String(bytes, index, length.first, Charsets.UTF_8)
                    }
                    index = valueEnd
                }
                0 -> index = readVarint(bytes, index)?.second ?: return null
                1 -> index += 8
                5 -> index += 4
                else -> return null
            }
        }
        return null
    }

    private fun readVarint(bytes: ByteArray, start: Int): Pair<Int, Int>? {
        var result = 0
        var shift = 0
        var index = start
        while (index < bytes.size && shift < 32) {
            val byte = bytes[index].toInt() and 0xFF
            index++
            result = result or ((byte and 0x7F) shl shift)
            if (byte and 0x80 == 0) return result to index
            shift += 7
        }
        return null
    }
}
