package com.aras.client.core.aether

import com.aras.client.AppConfig
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.handler.MmkvManager
import java.util.Locale

/**
 * How a profile picks the name its MASQUE TLS handshakes put in the ClientHello.
 *
 * The name is the only thing this changes: the HTTP authority of the CONNECT and the
 * tunnel's destination stay the core's own. Aether reads it from --masque-sni for
 * both transports, HTTP/3 and HTTP/2.
 */
enum class AetherSniMode(val type: String) {
    /** Send the core's default name, chatgpt.com, as PattNG's profiles do. */
    DEFAULT("default"),

    /** Try the list over real tunnel traffic and keep the first name that works. */
    AUTO("auto"),

    /** One name the user picked from the list. */
    MANUAL("manual"),

    /** One domain the user typed. */
    CUSTOM("custom"),

    /** A comma-separated list the core chooses among, aether 2.5's --masque-sni list. */
    LIST("list");

    companion object {
        fun fromString(type: String?): AetherSniMode =
            entries.firstOrNull { it.type == type } ?: DEFAULT
    }
}

/**
 * The SNI pool and the per-profile selection rule.
 *
 * The pool is device-wide and editable; the selection is stored on the profile, so a
 * subscription profile and a profile written by hand can use different names.
 */
object MasqueSniManager {

    /** The name the core sends when a profile selects DEFAULT. */
    const val DEFAULT_SNI = "chatgpt.com"

    /**
     * The pool a fresh install starts with. Ordered as the names are tried in AUTO:
     * the names that are known to pass the MASQUE handshake on networks that disrupt
     * the default come first.
     */
    val DEFAULT_SNIS: List<String> = listOf(
        "chatgpt.com",
        "tgju.org",
        "grok.com",
        "hcaptcha.com",
        "github.com",
        "sciencedirect.com",
        "elsevier.com",
        "researchgate.net",
        "hyundai.com",
        "verizon.com",
        "scopus.com",
        "sourceforge.net",
        "speedtest.net",
        "npmjs.com",
        "tandfonline.com",
        "speedtest.org",
        "qaraati.ir",
        "iranva.ir",
        "yahoo.com",
        "openai.com",
        "chess.com",
        "www.cloudflare.com",
        "speed.cloudflare.com",
        "www.chatgpt.com",
        "chat.openai.com",
        "ws.chatgpt.com",
        "android.chat.openai.com",
        "tcr9i.chat.openai.com",
        "cloudflareinsights.com",
        "app.hubspot.com",
        "masterwow.ir",
        "ilovepdf.com",
        "www.speedtest.net",
    )

    /** The pool stored on this device, or [DEFAULT_SNIS] when none was stored yet. */
    fun loadList(): List<String> {
        val stored = MmkvManager.decodeSettingsString(AppConfig.PREF_MASQUE_SNI_LIST)
        return sanitize(stored?.lines().orEmpty()).ifEmpty { DEFAULT_SNIS }
    }

    /**
     * Stores [values] after validation and returns what was stored. An empty result
     * falls back to [DEFAULT_SNIS]: the selector must always have a name to offer.
     */
    fun saveList(values: Iterable<String>): List<String> {
        val clean = sanitize(values).ifEmpty { DEFAULT_SNIS }
        MmkvManager.encodeSettings(AppConfig.PREF_MASQUE_SNI_LIST, clean.joinToString("\n"))
        return clean
    }

    /** Drops blank and malformed entries, lowercases the rest and keeps the first of a duplicate. */
    fun sanitize(values: Iterable<String>): List<String> {
        val seen = LinkedHashSet<String>()
        values.forEach { value -> normalize(value)?.let(seen::add) }
        return seen.toList()
    }

    /**
     * The canonical form of [value], or null when the core would refuse it.
     *
     * This mirrors aether's own rule (aether dns.rs, valid_domain, and quic.rs,
     * masque_sni_of): a domain name of at most 253 bytes, labels of at most 63 bytes
     * of ASCII letters, digits, hyphen and underscore, one trailing dot removed, and
     * never an IP address, a scheme, a port or a path.
     */
    fun normalize(value: String?): String? {
        var name = value?.trim().orEmpty()
        if (name.isEmpty()) return null
        if (name.endsWith('.')) name = name.dropLast(1)
        if (name.isEmpty() || name.length > 253) return null
        if (name.any { it == ':' || it == '/' || it == '[' || it == ']' || it.isWhitespace() }) return null
        if (IPV4.matches(name)) return null
        val labels = name.split('.')
        if (labels.any { label ->
                label.isEmpty() || label.length > 63 ||
                    label.any { c ->
                        !(c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_')
                    }
            }
        ) {
            return null
        }
        return name.lowercase(Locale.US)
    }

    /** Whether [value] is a name the core accepts. */
    fun isValid(value: String?): Boolean = normalize(value) != null

    /**
     * The canonical form of a comma-separated name list (aether 2.5's --masque-sni
     * list), or null when the core would refuse it. An empty entry and the word
     * `auto` inside a list are refused, as aether refuses them.
     */
    fun normalizeList(value: String?): String? {
        val parts = value?.split(',') ?: return null
        if (parts.isEmpty()) return null
        val names = parts.map { part ->
            val trimmed = part.trim()
            if (trimmed.equals("auto", ignoreCase = true)) return null
            normalize(trimmed) ?: return null
        }
        return names.distinct().joinToString(",")
    }

    /** Whether [value] is a name list the core accepts. */
    fun isValidList(value: String?): Boolean = normalizeList(value) != null

    /**
     * How [profile] selects its SNI. A profile written before the mode existed keeps
     * its name as a manual selection; one with no name uses the core's default.
     */
    fun modeOf(profile: ProfileItem): AetherSniMode =
        profile.aetherMasqueSniMode?.let(AetherSniMode::fromString)
            ?: if (profile.aetherMasqueSni.isNullOrBlank()) AetherSniMode.DEFAULT else AetherSniMode.MANUAL

    /** The name or list this profile actually sends, or null when it sends none of its own. */
    fun activeSni(profile: ProfileItem): String? = when (modeOf(profile)) {
        AetherSniMode.DEFAULT -> DEFAULT_SNI
        AetherSniMode.LIST -> normalizeList(profile.aetherMasqueSni)
        else -> normalize(profile.aetherMasqueSni)
    }

    /**
     * The names AUTO tries, in order: the saved winner first, then the rest of the
     * pool. MANUAL and CUSTOM have exactly one candidate, LIST the names it holds,
     * and DEFAULT has none to test because it already sends [DEFAULT_SNI].
     */
    fun candidates(profile: ProfileItem, pool: List<String> = loadList()): List<String> {
        val saved = normalize(profile.aetherMasqueSni)
        return when (modeOf(profile)) {
            AetherSniMode.AUTO -> (listOfNotNull(saved) + pool).distinct()
            AetherSniMode.MANUAL, AetherSniMode.CUSTOM -> listOfNotNull(saved)
            AetherSniMode.LIST -> normalizeList(profile.aetherMasqueSni)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
            AetherSniMode.DEFAULT -> emptyList()
        }
    }

    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
}
