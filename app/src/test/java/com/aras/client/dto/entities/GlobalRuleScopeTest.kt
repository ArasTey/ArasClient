package com.aras.client.dto.entities

import com.aras.client.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class GlobalRuleScopeTest {
    @Test
    fun `app exceptions do not contribute to shared DNS or LAN bypass`() {
        val lan = RulesetItem(ip = listOf(AppConfig.GEOIP_PRIVATE), outboundTag = AppConfig.TAG_DIRECT)
        val dns = RulesetItem(domain = listOf("domain:example.org"), outboundTag = AppConfig.TAG_BLOCKED, process = emptyList())
        val apps = listOf("example.one")
        val rules = listOf(lan.copy(process = apps), dns.copy(process = apps), lan.copy(enabled = false), lan, dns)
        assertEquals(listOf(lan, dns), rules.filter { it.appliesToAllApps })
    }
}
