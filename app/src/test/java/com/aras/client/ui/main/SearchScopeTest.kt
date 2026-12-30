package com.aras.client.ui.main

import com.aras.client.dto.entities.ProfileItem
import com.aras.client.dto.entities.ServersCache
import com.aras.client.enums.EConfigType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchScopeTest {
    private fun server(
        guid: String,
        remarks: String,
        server: String = "host.example",
        description: String? = null,
        type: EConfigType = EConfigType.VLESS,
    ) = ServersCache(
        guid = guid,
        profile = ProfileItem(
            configType = type,
            remarks = remarks,
            server = server,
            description = description,
        ),
    )

    private val servers = listOf(
        server("nl", "Netherlands Amsterdam", server = "ams.example.net", description = "fast"),
        server("de", "Germany Berlin", server = "ber.example.net", description = "vless-desc"),
        server("us", "United States", server = "nyc.example.net", type = EConfigType.TROJAN),
    )

    @Test
    fun filterMatchesRemarksDescriptionServerAndProtocolIgnoringCase() {
        assertEquals(listOf("nl"), filterServersBySearch(servers, "amsterdam").map { it.guid })
        assertEquals(listOf("de"), filterServersBySearch(servers, "VLESS-DESC").map { it.guid })
        assertEquals(listOf("us"), filterServersBySearch(servers, "NYC").map { it.guid })
        assertEquals(listOf("us"), filterServersBySearch(servers, "trojan").map { it.guid })
        assertEquals(listOf("nl", "de"), filterServersBySearch(servers, "example.net").take(2).map { it.guid })
    }

    @Test
    fun blankSearchReturnsTheWholeGroupInOrder() {
        assertEquals(servers.map { it.guid }, filterServersBySearch(servers, "").map { it.guid })
        assertEquals(servers.map { it.guid }, filterServersBySearch(servers, "   ").map { it.guid })
    }

    @Test
    fun invalidRegexKeepsTheExistingShowAllFallback() {
        assertEquals(servers.map { it.guid }, filterServersBySearch(servers, "[").map { it.guid })
    }

    @Test
    fun regexSearchMatchesTheSamePredicateAsTheVisibleList() {
        assertEquals(listOf("nl", "de"), filterServersBySearch(servers, "^(Netherlands|Germany)").map { it.guid })
        assertTrue(matchesConfigSearch(servers.first().profile, "amsterdam"))
        assertTrue(!matchesConfigSearch(servers.first().profile, "berlin"))
    }

    @Test
    fun realDelayScopeUsesSelectedGroupAndSearchResults() {
        val scope = resolveRealDelayScope(
            selectedGroupId = "sub-1",
            allGroupServers = servers,
            keyword = "berlin",
            requireSelectedSubscription = true,
        )
        assertEquals(
            RealDelayScope.Ready("sub-1", listOf(servers[1])),
            scope,
        )
    }

    @Test
    fun realDelayScopeKeepsAllGroupForAllTabAndBlankSearch() {
        val scope = resolveRealDelayScope(
            selectedGroupId = "",
            allGroupServers = servers,
            keyword = "",
            requireSelectedSubscription = false,
        )
        assertEquals(RealDelayScope.Ready("", servers), scope)
    }

    @Test
    fun realDelayScopeDoesNotRunWhenSearchHasNoMatches() {
        assertEquals(
            RealDelayScope.NoSearchMatches,
            resolveRealDelayScope("sub-1", servers, "nothing-matches", requireSelectedSubscription = true),
        )
        assertEquals(
            RealDelayScope.NoSearchMatches,
            resolveRealDelayScope("", servers, "nothing-matches", requireSelectedSubscription = false),
        )
    }

    @Test
    fun realDelayScopeReportsMissingSubscriptionAndEmptyGroup() {
        assertEquals(
            RealDelayScope.NoSubscription,
            resolveRealDelayScope("", servers, "amsterdam", requireSelectedSubscription = true),
        )
        assertEquals(
            RealDelayScope.NoServers,
            resolveRealDelayScope("sub-1", emptyList(), "", requireSelectedSubscription = true),
        )
    }

    @Test
    fun clearingSearchRestoresTheFullGroupScope() {
        val filtered = resolveRealDelayScope("sub-1", servers, "berlin", true)
        assertEquals(listOf("de"), (filtered as RealDelayScope.Ready).servers.map { it.guid })
        val cleared = resolveRealDelayScope("sub-1", servers, "", true)
        assertEquals(servers.map { it.guid }, (cleared as RealDelayScope.Ready).servers.map { it.guid })
    }
}
