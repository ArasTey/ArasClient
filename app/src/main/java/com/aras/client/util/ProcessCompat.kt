package com.aras.client.util

import android.os.Build
import java.util.concurrent.TimeUnit

/**
 * Process APIs added in API 26 ([Process.isAlive], [Process.waitFor] with a timeout,
 * [Process.destroyForcibly]) with fallbacks for API 24/25, which the app still supports.
 */
object ProcessCompat {

    private const val POLL_INTERVAL_NANOS = 25_000_000L

    fun isAlive(process: Process): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) return process.isAlive
        return exitCodeOrNull(process) == null
    }

    @Throws(InterruptedException::class)
    fun waitFor(process: Process, timeout: Long, unit: TimeUnit): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) return process.waitFor(timeout, unit)
        val timeoutNanos = unit.toNanos(timeout).coerceAtLeast(0L)
        val startedAt = System.nanoTime()
        while (exitCodeOrNull(process) == null) {
            val remaining = timeoutNanos - (System.nanoTime() - startedAt)
            if (remaining <= 0L) return false
            TimeUnit.NANOSECONDS.sleep(minOf(remaining, POLL_INTERVAL_NANOS))
        }
        return true
    }

    fun destroyForcibly(process: Process) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            process.destroyForcibly()
        } else {
            process.destroy()
        }
    }

    /**
     * True when the NUL-separated environment block of a `/proc/<pid>/environ` file
     * contains [entry] as a complete `NAME=value` variable. Matching whole entries
     * keeps an owner pid from matching a longer pid that merely starts with it.
     */
    fun hasEnvironmentEntry(environ: ByteArray, entry: String): Boolean =
        String(environ, Charsets.ISO_8859_1)
            .split('\u0000')
            .any { it == entry }

    private fun exitCodeOrNull(process: Process): Int? =
        try {
            process.exitValue()
        } catch (_: IllegalThreadStateException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
}
