package com.aras.client.service

import android.net.Network
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

class UpstreamTrackerTest {

    private val cellular = mock(Network::class.java)
    private val wifi = mock(Network::class.java)

    @Test
    fun `first network becomes upstream without a handover`() {
        val tracker = UpstreamTracker()

        assertFalse(tracker.available(cellular))
        assertTrue(tracker.isCurrent(cellular))
    }

    @Test
    fun `a replacement network triggers one handover`() {
        val tracker = UpstreamTracker()

        assertFalse(tracker.available(cellular))
        assertTrue(tracker.available(wifi))
        assertTrue(tracker.isCurrent(wifi))
        assertFalse(tracker.available(wifi))
    }

    @Test
    fun `loss of the replaced network leaves the new upstream in place`() {
        val tracker = UpstreamTracker()
        tracker.available(cellular)
        tracker.available(wifi)

        assertFalse(tracker.lost(cellular))
        assertTrue(tracker.isCurrent(wifi))
        assertFalse(tracker.isCurrent(cellular))
    }

    @Test
    fun `loss of the current network clears the upstream once`() {
        val tracker = UpstreamTracker()
        tracker.available(wifi)

        assertTrue(tracker.lost(wifi))
        assertFalse(tracker.isCurrent(wifi))
        assertFalse(tracker.lost(wifi))
    }

    @Test
    fun `clear drops the tracked network`() {
        val tracker = UpstreamTracker()
        tracker.available(wifi)

        tracker.clear()

        assertFalse(tracker.isCurrent(wifi))
        assertFalse(tracker.lost(wifi))
    }
}
