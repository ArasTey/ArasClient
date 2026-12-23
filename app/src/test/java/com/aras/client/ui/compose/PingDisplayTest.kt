package com.aras.client.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Test

class PingDisplayTest {

    @Test
    fun `a failed or timed out ping is shown as a dash`() {
        assertEquals("-", pingDelayText(-1L, "12 ms"))
        assertEquals("-", pingDelayText(Long.MIN_VALUE, "12 ms"))
    }

    @Test
    fun `a measured delay is shown as measured`() {
        assertEquals("0 ms", pingDelayText(0L, "0 ms"))
        assertEquals("12 ms", pingDelayText(12L, "12 ms"))
    }
}
