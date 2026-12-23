package com.aras.client.core

import com.aras.client.AppConfig
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real wall-clock timeout enforcement for ping measurements.
 *
 * Native ping calls block a JNI thread and have their own multi-second timeout, so
 * a coroutine cancellation cannot shorten them. Every call runs on a daemon worker
 * and the caller waits only for the remaining deadline; when the deadline passes
 * the caller receives a timeout result immediately while the native call finishes
 * on its own worker (and, for batch calls, is cancelled through the native batch id).
 */
object PingTimeout {
    const val DEFAULT_TIMEOUT_MS = AppConfig.PING_TIMEOUT_MS

    private val threadCounter = AtomicInteger(0)
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "aras-ping-${threadCounter.incrementAndGet()}").apply { isDaemon = true }
    }

    /**
     * A shared wall-clock budget measured with the monotonic clock.
     */
    class Deadline(
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        private val clock: () -> Long = System::nanoTime
    ) {
        private val deadlineNanos = clock() + timeoutMs.coerceAtLeast(0L) * 1_000_000L

        fun remainingMillis(): Long =
            ((deadlineNanos - clock()) / 1_000_000L).coerceAtLeast(0L)

        fun expired(): Boolean = remainingMillis() <= 0L
    }

    data class CallOutcome<T>(
        val value: T? = null,
        val timedOut: Boolean = false,
        val error: Throwable? = null
    )

    fun <T> call(
        timeoutMs: Long,
        onTimeout: () -> Unit = {},
        block: () -> T
    ): CallOutcome<T> {
        if (timeoutMs <= 0L) {
            runCatching(onTimeout)
            return CallOutcome(timedOut = true)
        }
        val future = executor.submit(Callable { block() })
        return try {
            CallOutcome(value = future.get(timeoutMs, TimeUnit.MILLISECONDS))
        } catch (_: TimeoutException) {
            future.cancel(true)
            runCatching(onTimeout)
            CallOutcome(timedOut = true)
        } catch (e: Exception) {
            CallOutcome(error = e)
        }
    }
}
