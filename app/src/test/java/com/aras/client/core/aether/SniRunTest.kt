package com.aras.client.core.aether

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The handle a cancel uses. A stop has to cut the run where it is: the actions it
 * registered close the core and the socket that would otherwise block out their own
 * timeouts.
 */
class SniRunTest {

    @Test
    fun `a stop runs every registered action once`() {
        val run = SniRun()
        var closes = 0
        run.onStop { closes++ }
        run.onStop { closes++ }

        assertFalse(run.stopped)
        run.stop()

        assertTrue(run.stopped)
        assertEquals(2, closes)
        // A second stop has nothing left to close, and must not run the actions again.
        run.stop()
        assertEquals(2, closes)
    }

    @Test
    fun `an action registered after the stop runs at once`() {
        // This is the race a cancel can hit: the stop lands while a test is between
        // registering its core and registering its socket.
        val run = SniRun()
        run.stop()

        var closed = false
        run.onStop { closed = true }

        assertTrue(closed)
    }

    @Test
    fun `an action removed before the stop does not run`() {
        // The normal path: the probe finishes, unregisters its socket, and a later stop
        // must not touch it.
        val run = SniRun()
        var closed = false
        val action = { closed = true }
        run.onStop(action)
        run.offStop(action)

        run.stop()

        assertFalse(closed)
    }
}
