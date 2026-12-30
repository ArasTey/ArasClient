package com.aras.client.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DaemonReachabilityTest {

    @Test
    fun `a definitive positive answer means reachable`() {
        assertTrue(daemonReachability(probe = true) { error("process table must not be consulted") })
    }

    @Test
    fun `a definitive no-receiver answer is not overridden by a live daemon process`() {
        assertFalse(
            daemonReachability(probe = false) {
                error("a prompt no-receiver answer must not fall back to the process table")
            }
        )
    }

    @Test
    fun `a timed-out probe falls back to the daemon process table`() {
        assertTrue(daemonReachability(probe = null) { true })
        assertFalse(daemonReachability(probe = null) { false })
    }
}
