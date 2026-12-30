package com.aras.client.ui.main

import com.aras.client.dto.entities.ProfileItem
import com.aras.client.dto.entities.ServersCache
import com.aras.client.extension.matchesPattern
import java.util.regex.PatternSyntaxException

/**
 * One search predicate for both the visible list and batch actions, so a Real
 * Delay started while a search is active measures exactly what the list shows.
 * Kept free of Compose and ViewModel state so the scope can be unit tested.
 */
internal fun filterServersBySearch(
    servers: List<ServersCache>,
    keyword: String,
): List<ServersCache> {
    val trimmed = keyword.trim()
    if (trimmed.isEmpty()) return servers
    val regex = try {
        Regex(trimmed, RegexOption.IGNORE_CASE)
    } catch (_: PatternSyntaxException) {
        // Preserve the list filter's existing fallback: an unfinished regex
        // (for example "[" while typing) is treated as no filter.
        return servers
    }
    return servers.filter { cache ->
        val profile = cache.profile
        profile.remarks.matchesPattern(regex, trimmed) ||
            profile.description.orEmpty().matchesPattern(regex, trimmed) ||
            profile.server.orEmpty().matchesPattern(regex, trimmed) ||
            profile.configType.name.matchesPattern(regex, trimmed)
    }
}

internal sealed interface RealDelayScope {
    data class Ready(val groupId: String, val servers: List<ServersCache>) : RealDelayScope
    data object NoSubscription : RealDelayScope
    data object NoServers : RealDelayScope
    data object NoSearchMatches : RealDelayScope
}

/**
 * Independent resolver for the Real Delay batch scope. It deliberately reads
 * the full group list and the current search text instead of the visible list:
 * the Compose list lags the query by a debounce and is not authoritative.
 */
internal fun resolveRealDelayScope(
    selectedGroupId: String,
    allGroupServers: List<ServersCache>,
    keyword: String,
    requireSelectedSubscription: Boolean,
): RealDelayScope {
    if (requireSelectedSubscription && selectedGroupId.isBlank()) {
        return RealDelayScope.NoSubscription
    }
    if (allGroupServers.isEmpty()) return RealDelayScope.NoServers
    val scoped = filterServersBySearch(allGroupServers, keyword)
    if (scoped.isEmpty()) {
        return if (keyword.isBlank()) RealDelayScope.NoServers else RealDelayScope.NoSearchMatches
    }
    return RealDelayScope.Ready(selectedGroupId, scoped)
}

/** Profile-level check used by search-scope tests without building UI entities. */
internal fun matchesConfigSearch(profile: ProfileItem, keyword: String): Boolean =
    filterServersBySearch(listOf(ServersCache(guid = "scope-probe", profile = profile)), keyword).isNotEmpty()
