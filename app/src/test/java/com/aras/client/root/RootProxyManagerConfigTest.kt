package com.aras.client.root

import com.aras.client.AppConfig
import com.aras.client.core.TestSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.`when`

class RootProxyManagerConfigTest {

    @Test
    fun `hev config escapes single quotes in socks credentials`() {
        TestSettings.install()

        val config = RootProxyManager.buildHevConfig("us'er", "p'ass'word", 1080, ipv6 = false)

        assertTrue(config.contains("username: 'us''er'"))
        assertTrue(config.contains("password: 'p''ass''word'"))
        assertFalse(config.contains("username: 'us'er'"))
    }

    @Test
    fun `hev config leaves credentials out unless both are set`() {
        TestSettings.install()

        val config = RootProxyManager.buildHevConfig("user", null, 1080, ipv6 = true)

        assertFalse(config.contains("username:"))
        assertFalse(config.contains("password:"))
        assertTrue(config.contains("socks5:"))
        assertTrue(config.contains("ipv6: '${AppConfig.ROOT_TUN_ADDR_V6.substringBefore("/")}'"))
    }

    @Test
    fun `ip6tables DNS DNAT targets an IPv6 resolver`() {
        val storage = TestSettings.install()
        `when`(storage.decodeString(AppConfig.PREF_REMOTE_DNS))
            .thenReturn("1.1.1.1, 2606:4700:4700::1111")

        val v6 = RootProxyManager.buildDnsDnat("ip6tables")
        assertTrue(v6.contains("-d fe80::/10 -p udp --dport 53 -j DNAT --to 2606:4700:4700::1111"))
        assertFalse(v6.contains("--to 1.1.1.1"))

        val v4 = RootProxyManager.buildDnsDnat("iptables")
        assertTrue(v4.contains("-d 192.168.0.0/16 -p udp --dport 53 -j DNAT --to 1.1.1.1"))
        assertFalse(v4.contains("2606:4700:4700::1111"))
    }

    @Test
    fun `ip6tables DNS DNAT falls back to a public IPv6 resolver`() {
        val storage = TestSettings.install()
        `when`(storage.decodeString(AppConfig.PREF_REMOTE_DNS)).thenReturn("1.1.1.1")

        val v6 = RootProxyManager.buildDnsDnat("ip6tables")

        assertTrue(v6.contains("-j DNAT --to ${AppConfig.ROOT_LAN_DNS_V6}"))
        assertTrue(AppConfig.ROOT_LAN_DNS_V6.contains(':'))
    }
}
