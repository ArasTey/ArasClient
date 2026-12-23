package com.aras.client.core

import com.aras.client.AppConfig
import com.aras.client.dto.entities.RulesetItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoreConfigProcessRuleTest {
    private val direct = RulesetItem(domain = listOf("domain:example.org"), process = listOf("app.one", "app.two"), outboundTag = AppConfig.TAG_DIRECT)

    @Test
    fun `missing process matches cannot turn an app exception into a global direct rule`() {
        assertNull(CoreConfigManager.buildUserRule(direct) { emptyList() })
        val global = direct.copy(process = null)
        assertEquals(global.domain, CoreConfigManager.buildUserRule(global) { error("No packages") }?.domain)
    }

    @Test
    fun `partially resolved rules retain both the UID and domain constraints`() {
        val rule = requireNotNull(CoreConfigManager.buildUserRule(direct) { listOf("12345") })
        assertEquals(listOf("12345"), rule.process)
        assertEquals(direct.domain, rule.domain)
        assertEquals(direct.outboundTag, rule.outboundTag)
    }
}
