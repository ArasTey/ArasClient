package com.aras.client.core

import com.aras.client.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class PingTimeoutTest {

    @Test
    fun `call returns the measured value when it finishes in time`() {
        val outcome = PingTimeout.call(500L) { 42L }

        assertFalse(outcome.timedOut)
        assertEquals(42L, outcome.value)
    }

    @Test
    fun `call reports a timeout at the deadline instead of waiting for a blocking call`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val onTimeout = AtomicBoolean(false)
        val start = System.nanoTime()

        val outcome = PingTimeout.call(150L, onTimeout = { onTimeout.set(true) }) {
            started.countDown()
            // Mimics a JNI call that ignores interruption for longer than the budget.
            release.await(5, TimeUnit.SECONDS)
            1L
        }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        release.countDown()

        assertTrue(started.await(1, TimeUnit.SECONDS))
        assertTrue(outcome.timedOut)
        assertTrue(onTimeout.get())
        assertTrue("call blocked for ${elapsedMs}ms", elapsedMs < 2000L)
    }

    @Test
    fun `an already expired budget times out without running the block`() {
        val onTimeout = AtomicBoolean(false)
        var ran = false

        val outcome = PingTimeout.call(0L, onTimeout = { onTimeout.set(true) }) {
            ran = true
            7L
        }

        assertTrue(outcome.timedOut)
        assertTrue(onTimeout.get())
        assertFalse(ran)
    }

    @Test
    fun `deadline tracks elapsed monotonic time`() {
        var now = 1_000_000L
        val deadline = PingTimeout.Deadline(5000L) { now }

        assertEquals(5000L, deadline.remainingMillis())
        assertFalse(deadline.expired())

        now += 4_999_000_000L
        assertEquals(1L, deadline.remainingMillis())
        assertFalse(deadline.expired())

        now += 1_000_000L
        assertEquals(0L, deadline.remainingMillis())
        assertTrue(deadline.expired())

        now += 60_000_000_000L
        assertEquals(0L, deadline.remainingMillis())
    }

    @Test
    fun `the default ping timeout is five seconds`() {
        assertEquals(5000L, PingTimeout.DEFAULT_TIMEOUT_MS)
        val deadline = PingTimeout.Deadline { 0L }
        assertEquals(5000L, deadline.remainingMillis())
    }

    @Test
    fun `standard mode timeouts cover the native delay and egress lookup`() {
        // Native MeasureOutboundDelay allows 12 s; WithInfo follows with a 15 s egress lookup.
        assertTrue(PingTimeout.DEFAULT_TIMEOUT_MS < 12_000L)
        assertTrue(AppConfig.STANDARD_DELAY_TIMEOUT_MS >= 12_000L)
        assertTrue(AppConfig.STANDARD_PING_TIMEOUT_MS >= 12_000L + 15_000L)
        val deadline = PingTimeout.Deadline(AppConfig.STANDARD_PING_TIMEOUT_MS) { 0L }
        assertEquals(AppConfig.STANDARD_PING_TIMEOUT_MS, deadline.remainingMillis())
    }
}
