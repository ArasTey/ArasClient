package com.aras.client.ui.perappproxy

import com.aras.client.AngApplication
import com.aras.client.AppConfig
import com.aras.client.core.TestSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock

class PerAppProxyViewModelTest {

    @Test
    fun `the VPN app itself is never kept as a proxied app`() {
        val self = "com.aras.client.debug"
        val storage = TestSettings.install()
        `when`(storage.decodeStringSet(AppConfig.PREF_PER_APP_PROXY_SET)).thenReturn(
            mutableSetOf(self, "org.example.browser")
        )
        val app = mock(AngApplication::class.java)
        `when`(app.packageName).thenReturn(self)

        val viewModel = PerAppProxyViewModel(app)

        assertEquals(setOf("org.example.browser"), viewModel.blacklist.value)
    }
}
