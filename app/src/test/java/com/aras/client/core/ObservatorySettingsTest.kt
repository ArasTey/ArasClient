package com.aras.client.core

import com.aras.client.AppConfig
import com.aras.client.enums.BalancerStrategyType
import com.aras.client.handler.SettingsManager
import com.tencent.mmkv.MMKV
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock

class ObservatorySettingsTest {
    private val saved = mutableMapOf<String, String>()
    private lateinit var storage: MMKV

    @Before
    fun setUp() {
        storage = TestSettings.install()
        `when`(storage.decodeString(anyString())).thenAnswer { saved[it.getArgument<String>(0)] }
        `when`(storage.decodeString(anyString(), anyString())).thenAnswer {
            saved[it.getArgument<String>(0)] ?: it.getArgument<String?>(1)
        }
        `when`(storage.encode(anyString(), anyString())).thenAnswer {
            saved[it.getArgument<String>(0)] = it.getArgument<String>(1)
            true
        }
    }

    @After
    fun tearDown() {
        TestSettings.install()
    }

    @Test
    fun `leastPing probes every five seconds by default`() {
        val strategy = CoreConfigManager.buildBalancerStrategy(
            BalancerStrategyType.LEAST_PING,
            listOf("proxy"),
            "balancer",
        )

        val observatory = strategy.observatory!!
        assertEquals("5s", AppConfig.OBSERVATORY_LEAST_PING_INTERVAL)
        assertEquals("5s", observatory.probeInterval)
        assertEquals(AppConfig.DELAY_TEST_URL, observatory.probeUrl)
        assertEquals(listOf("proxy"), observatory.subjectSelector)
        assertTrue(observatory.enableConcurrency)
        assertNull(strategy.burstObservatory)
    }

    @Test
    fun `saved observatory settings reach the generated balancer config`() {
        saved[AppConfig.PREF_DELAY_TEST_URL] = "https://probe.example/204"
        saved[AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL] = "12s"
        saved[AppConfig.PREF_OBSERVATORY_LEAST_LOAD_INTERVAL] = "2m"
        saved[AppConfig.PREF_OBSERVATORY_LEAST_LOAD_METHOD] = " get "
        saved[AppConfig.PREF_OBSERVATORY_LEAST_LOAD_SAMPLING] = "4"
        saved[AppConfig.PREF_OBSERVATORY_LEAST_LOAD_TIMEOUT] = "7s"

        val leastPing = CoreConfigManager.buildBalancerStrategy(
            BalancerStrategyType.LEAST_PING,
            listOf("a", "b"),
            "balancer",
        )
        val leastPingObservatory = leastPing.observatory!!
        assertEquals("https://probe.example/204", leastPingObservatory.probeUrl)
        assertEquals("12s", leastPingObservatory.probeInterval)

        val leastLoad = CoreConfigManager.buildBalancerStrategy(
            BalancerStrategyType.LEAST_LOAD,
            listOf("a", "b"),
            "balancer",
        )
        val pingConfig = leastLoad.burstObservatory!!.pingConfig
        assertEquals("https://probe.example/204", pingConfig.destination)
        assertEquals("2m", pingConfig.interval)
        assertEquals("GET", pingConfig.httpMethod)
        assertEquals(4, pingConfig.sampling)
        assertEquals("7s", pingConfig.timeout)
    }

    @Test
    fun `invalid stored observatory values fall back to defaults`() {
        saved[AppConfig.PREF_DELAY_TEST_URL] = "   "
        saved[AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL] = "soon"
        saved[AppConfig.PREF_OBSERVATORY_LEAST_LOAD_INTERVAL] = "5"
        saved[AppConfig.PREF_OBSERVATORY_LEAST_LOAD_METHOD] = "POST"
        saved[AppConfig.PREF_OBSERVATORY_LEAST_LOAD_SAMPLING] = "0"
        saved[AppConfig.PREF_OBSERVATORY_LEAST_LOAD_TIMEOUT] = "-3s"

        val leastPing = CoreConfigManager.buildBalancerStrategy(
            BalancerStrategyType.LEAST_PING,
            listOf("a"),
            "balancer",
        )
        val leastPingObservatory = leastPing.observatory!!
        assertEquals(AppConfig.DELAY_TEST_URL, leastPingObservatory.probeUrl)
        assertEquals(AppConfig.OBSERVATORY_LEAST_PING_INTERVAL, leastPingObservatory.probeInterval)

        val leastLoad = CoreConfigManager.buildBalancerStrategy(
            BalancerStrategyType.LEAST_LOAD,
            listOf("a"),
            "balancer",
        )
        val pingConfig = leastLoad.burstObservatory!!.pingConfig
        assertEquals(AppConfig.OBSERVATORY_LEAST_LOAD_INTERVAL, pingConfig.interval)
        assertEquals(AppConfig.OBSERVATORY_LEAST_LOAD_METHOD, pingConfig.httpMethod)
        assertEquals(AppConfig.OBSERVATORY_LEAST_LOAD_SAMPLING.toInt(), pingConfig.sampling)
        assertEquals(AppConfig.OBSERVATORY_LEAST_LOAD_TIMEOUT, pingConfig.timeout)
    }

    @Test
    fun `app defaults seed the five second interval and migrate the old three minute seed`() {
        saved[AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL] = "3m"
        invokeEnsureDefaultSettings()

        assertEquals("5s", saved[AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL])
        assertEquals(
            AppConfig.DEFAULT_PING_MODE,
            saved[AppConfig.PREF_PING_MODE]
        )

        // A choice made after the migration is kept.
        saved[AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL] = "30s"
        invokeEnsureDefaultSettings()
        assertEquals("30s", saved[AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL])
    }

    private fun invokeEnsureDefaultSettings() {
        val method = SettingsManager::class.java.getDeclaredMethod("ensureDefaultSettings")
        method.isAccessible = true
        method.invoke(SettingsManager)
    }

    @Test
    fun `ping mode defaults to standard and reads fast when selected`() {
        assertEquals(AppConfig.PING_MODE_STANDARD, SettingsManager.getPingMode())
        assertFalse(SettingsManager.isFastPingMode())

        saved[AppConfig.PREF_PING_MODE] = AppConfig.PING_MODE_FAST
        assertEquals(AppConfig.PING_MODE_FAST, SettingsManager.getPingMode())
        assertTrue(SettingsManager.isFastPingMode())

        saved[AppConfig.PREF_PING_MODE] = "unknown"
        assertEquals(AppConfig.PING_MODE_STANDARD, SettingsManager.getPingMode())
        assertFalse(SettingsManager.isFastPingMode())
    }
}
