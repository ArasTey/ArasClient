package com.aras.client.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

class ProcessCompatTest {

    private class FakeProcess(@Volatile var code: Int? = null) : Process() {
        var destroyed = false

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = code ?: throw IllegalThreadStateException()

        override fun exitValue(): Int = code ?: throw IllegalThreadStateException()

        override fun destroy() {
            destroyed = true
        }
    }

    @Test
    fun `isAlive reflects whether the process has exited`() {
        val process = FakeProcess()
        assertTrue(ProcessCompat.isAlive(process))

        process.code = 0
        assertFalse(ProcessCompat.isAlive(process))
    }

    @Test
    fun `waitFor returns true immediately for an exited process`() {
        val process = FakeProcess(code = 0)
        assertTrue(ProcessCompat.waitFor(process, 5, TimeUnit.SECONDS))
    }

    @Test
    fun `waitFor times out without killing a running process`() {
        val process = FakeProcess()
        val startedAt = System.nanoTime()
        val finished = ProcessCompat.waitFor(process, 60, TimeUnit.MILLISECONDS)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

        assertFalse(finished)
        assertFalse(process.destroyed)
        assertTrue("waitFor returned too early: ${elapsedMs}ms", elapsedMs >= 45)
    }

    @Test
    fun `waitFor observes a process that exits before the timeout`() {
        val process = FakeProcess()
        val exitThread = Thread {
            Thread.sleep(50)
            process.code = 0
        }
        exitThread.start()
        try {
            assertTrue(ProcessCompat.waitFor(process, 2, TimeUnit.SECONDS))
        } finally {
            exitThread.join()
        }
        assertFalse(process.destroyed)
    }

    @Test
    fun `destroyForcibly falls back to destroy on old API levels`() {
        val process = FakeProcess()
        ProcessCompat.destroyForcibly(process)
        assertTrue(process.destroyed)
    }

    @Test
    fun `environment entry matches a complete NUL separated variable`() {
        val environ = "PATH=/system/bin\u0000ARASCLIENT_AETHER_OWNER=1234\u0000HOME=/data"
            .toByteArray(Charsets.ISO_8859_1)

        assertTrue(ProcessCompat.hasEnvironmentEntry(environ, "ARASCLIENT_AETHER_OWNER=1234"))
        assertTrue(ProcessCompat.hasEnvironmentEntry(environ, "HOME=/data"))
    }

    @Test
    fun `environment entry does not match a longer owner pid with the same prefix`() {
        val environ = "ARASCLIENT_AETHER_OWNER=12345\u0000".toByteArray(Charsets.ISO_8859_1)

        assertFalse(ProcessCompat.hasEnvironmentEntry(environ, "ARASCLIENT_AETHER_OWNER=1234"))
    }

    @Test
    fun `environment entry does not match an embedded substring or a partial variable name`() {
        val environ = "X_ARASCLIENT_AETHER_OWNER=1234\u0000NOTE=ARASCLIENT_AETHER_OWNER=1234\u0000"
            .toByteArray(Charsets.ISO_8859_1)

        assertFalse(ProcessCompat.hasEnvironmentEntry(environ, "ARASCLIENT_AETHER_OWNER=1234"))
    }
}
