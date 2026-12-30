package com.aras.client.core

import android.content.Context
import com.aras.client.AppConfig
import com.aras.client.dto.CoreConfigContext
import com.aras.client.dto.XrayConfig
import com.aras.client.dto.entities.RulesetItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

class CoreConfigDnsTest {

    private fun context(
        routingRegion: String? = null,
        vararg rules: CoreConfigContext.RoutingDomainRule,
    ) = CoreConfigContext(
        context = mock(Context::class.java),
        guid = "test",
        routingRegion = routingRegion,
        routingDomainRules = rules.toList(),
    )

    private fun rule(vararg domains: String) =
        CoreConfigContext.RoutingDomainRule(domain = domains.toList(), outboundTag = AppConfig.TAG_DIRECT)

    @Test
    fun `validate region adds region domains to local DNS and remote fallback`() {
        val servers = ArrayList<Any>()
        val tags = CoreConfigManager.buildDnsValidateRegionFromRoutingRules(
            configContext = context("ir", rule("geosite:ir", "domain:example.com")),
            servers = servers,
            remoteDns = listOf("1.1.1.1"),
            domesticDns = listOf("217.218.127.127"),
            validateRegion = true,
        )

        assertEquals(listOf("${AppConfig.TAG_DOMESTIC_DNS}_region_0"), tags)
        assertEquals(2, servers.size)

        val local = servers[0] as XrayConfig.DnsBean.ServersBean
        assertEquals("217.218.127.127", local.address)
        assertEquals(listOf("geosite:ir"), local.domains)
        assertEquals(listOf("geoip:ir"), local.expectIPs)
        assertEquals(true, local.skipFallback)

        val remote = servers[1] as XrayConfig.DnsBean.ServersBean
        assertEquals("1.1.1.1", remote.address)
        assertEquals(listOf("geosite:ir"), remote.domains)
        assertNull(remote.expectIPs)
        assertEquals(true, remote.skipFallback)
    }

    @Test
    fun `validate region adds nothing when disabled`() {
        val servers = ArrayList<Any>()
        val tags = CoreConfigManager.buildDnsValidateRegionFromRoutingRules(
            configContext = context("ir", rule("geosite:ir")),
            servers = servers,
            remoteDns = listOf("1.1.1.1"),
            domesticDns = listOf("217.218.127.127"),
            validateRegion = false,
        )

        assertTrue(tags.isEmpty())
        assertTrue(servers.isEmpty())
    }

    @Test
    fun `validate region adds nothing when the rules name no region`() {
        val servers = ArrayList<Any>()
        val tags = CoreConfigManager.buildDnsValidateRegionFromRoutingRules(
            configContext = context(null, rule("geosite:cn")),
            servers = servers,
            remoteDns = listOf("1.1.1.1"),
            domesticDns = listOf("217.218.127.127"),
            validateRegion = true,
        )

        assertTrue(tags.isEmpty())
        assertTrue(servers.isEmpty())
    }

    @Test
    fun `routing region is read from a matching geoip and geosite pair`() {
        val region = CoreConfigContextBuilder.calculateRoutingRegionForDns(
            listOf(
                RulesetItem(id = "1", ip = listOf("geoip:ir"), outboundTag = AppConfig.TAG_DIRECT),
                RulesetItem(id = "2", domain = listOf("geosite:ir"), outboundTag = AppConfig.TAG_DIRECT),
            )
        )
        assertEquals("ir", region)
    }

    @Test
    fun `routing region is null when the pair disagrees`() {
        val region = CoreConfigContextBuilder.calculateRoutingRegionForDns(
            listOf(
                RulesetItem(id = "1", ip = listOf("geoip:ir"), outboundTag = AppConfig.TAG_DIRECT),
                RulesetItem(id = "2", domain = listOf("geosite:cn"), outboundTag = AppConfig.TAG_DIRECT),
            )
        )
        assertNull(region)
    }

    @Test
    fun `routing region is null when the pair is not direct`() {
        val region = CoreConfigContextBuilder.calculateRoutingRegionForDns(
            listOf(
                RulesetItem(id = "1", ip = listOf("geoip:ir"), outboundTag = AppConfig.TAG_PROXY),
                RulesetItem(id = "2", domain = listOf("geosite:ir"), outboundTag = AppConfig.TAG_DIRECT),
            )
        )
        assertNull(region)
    }

    @Test
    fun `user DNS hosts keep IPv6 values and trim surrounding whitespace`() {
        val parsed = CoreConfigManager.parseUserDnsHosts(
            " dns.google : 2001:4860:4860::8888 , example.com:1.2.3.4 ",
        )

        assertEquals(
            mapOf(
                "dns.google" to "2001:4860:4860::8888",
                "example.com" to "1.2.3.4",
            ),
            parsed,
        )
    }

    @Test
    fun `user DNS hosts drop malformed and incomplete entries`() {
        val parsed = CoreConfigManager.parseUserDnsHosts(
            ", :1.2.3.4, ::1, example.com:, example.org, no-colon, ok.example:2001:db8::1,  :  ",
        )

        assertEquals(mapOf("ok.example" to "2001:db8::1"), parsed)
    }

    @Test
    fun `user DNS hosts are empty when unset or blank`() {
        assertTrue(CoreConfigManager.parseUserDnsHosts(null).isEmpty())
        assertTrue(CoreConfigManager.parseUserDnsHosts("  , , ").isEmpty())
    }
}
