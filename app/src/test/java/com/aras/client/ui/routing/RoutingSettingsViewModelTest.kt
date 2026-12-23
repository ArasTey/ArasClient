package com.aras.client.ui.routing

import android.app.Application
import com.aras.client.AppConfig
import com.aras.client.core.TestSettings
import com.aras.client.dto.entities.RulesetItem
import com.aras.client.util.JsonUtil
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock

class RoutingSettingsViewModelTest {
    private val a = RulesetItem(id = "a", remarks = "a", outboundTag = "proxy")
    private val b = RulesetItem(id = "b", remarks = "b", outboundTag = "direct")
    private lateinit var viewModel: RoutingSettingsViewModel

    @Before
    fun setUp() {
        val storage = TestSettings.install()
        `when`(storage.decodeString(AppConfig.PREF_ROUTING_RULESET))
            .thenReturn(JsonUtil.toJson(listOf(a, b)))
        viewModel = RoutingSettingsViewModel(mock(Application::class.java))
        viewModel.reload()
    }

    @Test
    fun nothingIsChangedWhileAnImportRuns() {
        // As while an import runs, which stores the rules it brings, and the list then reads them anew.
        viewModel.setLoading(true)

        viewModel.update(0, a.copy(enabled = false))
        viewModel.move(0, 1)

        assertEquals(listOf(a, b), viewModel.rulesetsFlow.value)
    }
}
