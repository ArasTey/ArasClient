package com.aras.client.core.aether

import android.content.Context
import com.aras.client.dto.AetherEndpoint
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.AetherIpVersion
import com.aras.client.enums.AetherProtocol
import com.aras.client.enums.AetherPsiphon
import com.aras.client.enums.AetherTor
import com.aras.client.handler.MmkvManager
import com.aras.client.util.FreePort
import com.aras.client.util.LogUtil
import com.aras.client.AppConfig
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** One address family's result for one SNI. */
data class SniFamilyResult(
    val family: AetherIpVersion,
    val success: Boolean,
    val elapsedMs: Long,
    val message: String,
    val detail: String? = null,
)

/** What one SNI did over IPv4 and IPv6. */
data class SniTestResult(
    val sni: String,
    val families: List<SniFamilyResult>,
    /**
     * Wall time of the whole test. The families may have run side by side, so this is
     * not always the sum of their own times.
     */
    val durationMs: Long = families.sumOf { it.elapsedMs },
) {
    val success: Boolean get() = families.any { it.success }
    val elapsedMs: Long get() = durationMs
}

/**
 * The handle a cancel uses to stop a test or a sweep where it is, not after the name
 * under test.
 *
 * A test blocks on two things: the core's readiness poll, and a socket read through
 * the tunnel. Both would otherwise run out their own timeouts (up to 25 s and 8 s)
 * after the user has already pressed stop. Actions registered here close exactly
 * those handles, so the blocking call returns at once.
 */
internal class SniRun {

    @Volatile
    var stopped: Boolean = false
        private set

    private val actions = java.util.Collections.synchronizedSet(mutableSetOf<() -> Unit>())

    fun onStop(action: () -> Unit) {
        actions.add(action)
        // Registered after a stop already happened: run it now, or the call it guards
        // would block the cancelled run.
        if (stopped) runCatching { action() }
    }

    fun offStop(action: () -> Unit) {
        actions.remove(action)
    }

    fun stop() {
        stopped = true
        val pending = synchronized(actions) { actions.toList() }
        actions.clear()
        pending.forEach { runCatching { it() } }
    }
}

/**
 * Proves an SNI over real MASQUE traffic.
 *
 * A DNS answer or a TLS handshake alone would not prove anything: the core's SOCKS
 * listener comes up before its tunnel is ready on some carriers, and a direct HTTPS
 * request would bypass the tunnel entirely. Here a one-shot Aether core is started
 * with the SNI under test, then a real HTTPS request is sent through that core's
 * loopback SOCKS listener. The request succeeds only if the MASQUE tunnel carries
 * the bytes, which is exactly what the user is choosing an SNI for.
 *
 * IPv4 and IPv6 are tested separately by starting the core with `--ip v4` and
 * `--ip v6`; the two results are reported apart because the network can block one
 * family and not the other.
 */
object AetherSniTester {

    /** A MASQUE tunnel normally comes up in a few seconds; a blocked handshake ends sooner. */
    private const val READY_TIMEOUT_MS = 25_000L
    private const val READY_TIMEOUT_V6_MS = 15_000L
    private const val PROBE_TIMEOUT_MS = 8_000
    private const val MAX_LOG_LINES = 10

    /** The wording a family's result carries when the user stopped the run. */
    internal const val STOPPED = "Stopped"

    /**
     * How long an automatic selection may spend before the session starts. A scan the
     * user runs has no such limit; this one runs inside the connect, so it gives up and
     * lets the core use its default rather than leave the app connecting forever.
     */
    private const val CONNECT_SCAN_BUDGET_MS = 90_000L

    /**
     * How many names a user-run sweep proves at once.
     *
     * Each name starts its own cores (one per address family), so this is also a cap on
     * the native processes alive together: on a phone, a handful is plenty and a full
     * 33-name army would only fight for the same CPU and network. Six names in flight
     * (twelve cores at most) cut a 33-name sweep from ~4.5 minutes to well under one.
     */
    private const val SCAN_PARALLEL_NAMES = 6

    private val lock = Any()

    /** The run in progress, so a cancel can stop it where it is instead of after the name. */
    @Volatile
    private var activeRun: SniRun? = null

    /** Stops a scan or a test at once: the name under test is cut off, not waited out. */
    fun cancel() {
        activeRun?.stop()
    }

    /**
     * Tests [sni] through a real tunnel. Blocks the calling thread; call it from a
     * background dispatcher.
     *
     * @param families the address families to test, IPv4 and IPv6 by default
     */
    fun test(
        context: Context,
        profile: ProfileItem,
        sni: String,
        onOutput: (String) -> Unit = {},
        families: List<AetherIpVersion> = listOf(AetherIpVersion.V4, AetherIpVersion.V6),
    ): SniTestResult = synchronized(lock) {
        val run = SniRun()
        activeRun = run
        try {
            reapIfIdle()
            testLocked(context, profile, sni, onOutput, families, run)
        } finally {
            activeRun = null
        }
    }

    /**
     * Tries [snis] and returns the first in list order that passes over either family.
     *
     * With [stopOnSuccess] the names are tried one by one, in order, because the first
     * one to pass is the answer. A user-run sweep (`stopOnSuccess = false`, "Scan all")
     * proves [SCAN_PARALLEL_NAMES] names at a time instead: the list order only decides
     * which passing name wins, not how long the sweep takes.
     *
     * @param onProgress called after each name as it finishes, with the number done so
     *   far, the name's place in the list (zero-based), the total, the name and the
     *   result; the two differ because a parallel sweep finishes out of list order
     * @param families the address families to test
     * @param deadlineMs a [System.currentTimeMillis] past which the sweep stops; null
     *   for no limit
     * @param stopOnSuccess ends the sweep at the first name that passes; false keeps
     *   going, so the user sees every name's result, and returns the first winner
     */
    fun scan(
        context: Context,
        profile: ProfileItem,
        snis: List<String>,
        onOutput: (String) -> Unit = {},
        families: List<AetherIpVersion> = listOf(AetherIpVersion.V4, AetherIpVersion.V6),
        deadlineMs: Long? = null,
        stopOnSuccess: Boolean = true,
        onProgress: (completed: Int, index: Int, total: Int, sni: String, result: SniTestResult) -> Unit,
    ): SniTestResult? = synchronized(lock) {
        // A sweep only makes sense on a profile that already dials a gateway: the
        // endpoint scan puts one there, and without it every name would spend its
        // wait on the core's own gateway sweep instead of the name under test.
        if (!hasGateway(profile)) return null
        reapIfIdle()
        val run = SniRun()
        activeRun = run
        val startedAt = System.currentTimeMillis()
        LogUtil.i(
            AppConfig.TAG,
            "AetherSniTester: scan start, ${snis.size} names, " +
                if (stopOnSuccess) "one by one" else "$SCAN_PARALLEL_NAMES at a time",
        )
        try {
            if (stopOnSuccess) {
                sweepLocked(context, profile, snis, onOutput, families, deadlineMs, onProgress, run)
            } else {
                sweepParallel(context, profile, snis, onOutput, families, deadlineMs, onProgress, run)
            }
        } finally {
            activeRun = null
            LogUtil.i(
                AppConfig.TAG,
                "AetherSniTester: scan end in ${System.currentTimeMillis() - startedAt}ms" +
                    if (run.stopped) " (stopped)" else "",
            )
        }
    }

    /** Tries the names one by one, in order, and stops at the first pass. */
    private fun sweepLocked(
        context: Context,
        profile: ProfileItem,
        snis: List<String>,
        onOutput: (String) -> Unit,
        families: List<AetherIpVersion>,
        deadlineMs: Long?,
        onProgress: (completed: Int, index: Int, total: Int, sni: String, result: SniTestResult) -> Unit,
        run: SniRun,
    ): SniTestResult? {
        val usable = families.toMutableList()
        // No IPv6 address means every IPv6 attempt waits out its timeout for nothing.
        if (AetherIpVersion.V6 in usable && !hasIpv6Address()) {
            usable.remove(AetherIpVersion.V6)
        }
        var winner: SniTestResult? = null
        snis.forEachIndexed { index, sni ->
            if (run.stopped) return winner
            if (deadlineMs != null && System.currentTimeMillis() > deadlineMs) return winner
            val result = testLocked(context, profile, sni, onOutput, usable, run)
            if (run.stopped) return winner
            onProgress(index + 1, index, snis.size, sni, result)
            if (result.success) return result
            // A first IPv6 failure that says the network has no route makes the rest
            // of the sweep wait for nothing; the family is dropped for this sweep.
            val v6 = result.families.firstOrNull { it.family == AetherIpVersion.V6 }
            if (AetherIpVersion.V6 in usable && v6 != null &&
                (v6.message.contains("unreachable", ignoreCase = true) ||
                    v6.message.contains("no ipv6", ignoreCase = true))
            ) {
                usable.remove(AetherIpVersion.V6)
            }
        }
        return winner
    }

    /**
     * Proves the names with [SCAN_PARALLEL_NAMES] of them in flight, and keeps the
     * passing name that comes first in the list, so the sweep is faster without making
     * the stored choice depend on which handshake happened to finish first.
     *
     * Every worker owns its listen ports and its cores; a stop closes them all through
     * [SniRun], so the workers return at once instead of waiting out their timeouts.
     */
    private fun sweepParallel(
        context: Context,
        profile: ProfileItem,
        snis: List<String>,
        onOutput: (String) -> Unit,
        families: List<AetherIpVersion>,
        deadlineMs: Long?,
        onProgress: (completed: Int, index: Int, total: Int, sni: String, result: SniTestResult) -> Unit,
        run: SniRun,
    ): SniTestResult? {
        val usable = families.toMutableList()
        if (AetherIpVersion.V6 in usable && !hasIpv6Address()) {
            usable.remove(AetherIpVersion.V6)
        }
        val total = snis.size
        val completed = AtomicInteger(0)
        // A shared set keeps the workers from being handed the same loopback port for
        // their cores; each pick binds once to prove the port free.
        val taken = java.util.Collections.synchronizedSet(mutableSetOf(AetherCoreManager.listenPort(profile)))
        val v6Dead = AtomicBoolean(false)
        val winnerLock = Any()
        var winner: SniTestResult? = null
        var winnerRank = Int.MAX_VALUE

        val pool = Executors.newFixedThreadPool(minOf(SCAN_PARALLEL_NAMES, total)) { runnable ->
            Thread(runnable, "aether-sni-scan").apply { isDaemon = true }
        }
        try {
            val futures = snis.mapIndexed { index, sni ->
                pool.submit(
                    Callable {
                        if (run.stopped) return@Callable null
                        if (deadlineMs != null && System.currentTimeMillis() > deadlineMs) return@Callable null
                        val nowFamilies = if (v6Dead.get() && AetherIpVersion.V6 in usable) {
                            usable.filterNot { it == AetherIpVersion.V6 }
                        } else {
                            usable
                        }
                        val ports = synchronized(taken) {
                            nowFamilies.map { FreePort.pick(taken).also { port -> taken.add(port) } }
                        }
                        val result = testLocked(context, profile, sni, onOutput, nowFamilies, run, ports)
                        if (run.stopped) return@Callable null
                        val v6 = result.families.firstOrNull { it.family == AetherIpVersion.V6 }
                        if (AetherIpVersion.V6 in usable && v6 != null &&
                            (v6.message.contains("unreachable", ignoreCase = true) ||
                                v6.message.contains("no ipv6", ignoreCase = true))
                        ) {
                            // One name has proven IPv6 has no route here; the rest do not
                            // need to spend their own timeouts discovering it again.
                            v6Dead.set(true)
                        }
                        onProgress(completed.incrementAndGet(), index, total, sni, result)
                        if (result.success) {
                            synchronized(winnerLock) {
                                if (index < winnerRank) {
                                    winnerRank = index
                                    winner = result
                                }
                            }
                        }
                        result
                    },
                )
            }
            // Each future is read so a worker's exception cannot escape as a crash; the
            // stop path has already closed the handles, so this join is quick.
            futures.forEach { future ->
                runCatching { future.get() }
            }
        } finally {
            pool.shutdownNow()
        }
        return winner
    }

    /**
     * The profile a session should start with when its mode is AUTO.
     *
     * A saved winner is used as it is: re-testing it on every connect would add a
     * handshake to every start. When AUTO has no winner yet, the pool is swept over
     * real traffic before the session starts, within [CONNECT_SCAN_BUDGET_MS], and the
     * first name that passes is stored on the profile, so the next connect is direct.
     *
     * [force] is for the case where the saved winner did not come up: the winner is
     * dropped from the sweep and the rest of the pool is tried, so a network that
     * moved on gets a new name instead of the same failure every time.
     *
     * A profile in any other mode, and one that cannot be tested (a session already
     * running, no gateway), is returned unchanged: a connect must still go ahead.
     */
    fun resolveForSession(context: Context, profile: ProfileItem, force: Boolean = false): ProfileItem {
        if (MasqueSniManager.modeOf(profile) != AetherSniMode.AUTO) return profile
        // A sweep cannot prove a name before the profile has a gateway: the endpoint
        // scan is the step that gives it one, so an unswept profile connects with the
        // core's own gateway scan and its default name instead of stalling here.
        if (!hasGateway(profile)) {
            LogUtil.i(AppConfig.TAG, "AetherSniTester: auto skipped, the profile has no gateway yet")
            return profile
        }
        val saved = MasqueSniManager.normalize(profile.aetherMasqueSni)
        if (!force && saved != null) return profile
        val candidates = MasqueSniManager.candidates(profile).filterNot { force && it == saved }
        if (candidates.isEmpty()) return profile
        val winner = runCatching {
            scan(
                context = context,
                profile = profile,
                snis = candidates,
                families = familiesOf(profile),
                deadlineMs = System.currentTimeMillis() + CONNECT_SCAN_BUDGET_MS,
                onProgress = { completed, _, total, sni, result ->
                    LogUtil.i(
                        AppConfig.TAG,
                        "AetherSniTester: auto $sni ($completed/$total) ${if (result.success) "passed" else "failed"}",
                    )
                },
            )
        }.getOrNull() ?: return profile

        LogUtil.i(AppConfig.TAG, "AetherSniTester: auto selected ${winner.sni}")
        persistWinner(profile, winner.sni)
        return profile.copy(
            aetherMasqueSni = winner.sni,
            aetherMasqueSniMode = AetherSniMode.AUTO.type,
        )
    }

    /**
     * Writes an automatic winner back to the stored profile, when the profile being
     * started is the selected one. A chain hop that is not stored as the selection
     * still runs with the winner for this session; it is just not written anywhere.
     */
    private fun persistWinner(profile: ProfileItem, sni: String) {
        val guid = MmkvManager.getSelectServer() ?: return
        val stored = MmkvManager.decodeServerConfig(guid) ?: return
        if (stored.remarks != profile.remarks || stored.server != profile.server) return
        stored.aetherMasqueSni = sni
        stored.aetherMasqueSniMode = AetherSniMode.AUTO.type
        MmkvManager.encodeServerConfig(guid, stored)
    }

    private fun familiesOf(profile: ProfileItem): List<AetherIpVersion> =
        when (AetherIpVersion.fromString(profile.aetherIpVersion)) {
            AetherIpVersion.V4 -> listOf(AetherIpVersion.V4)
            AetherIpVersion.V6 -> listOf(AetherIpVersion.V6)
            AetherIpVersion.DUAL -> listOf(AetherIpVersion.V4, AetherIpVersion.V6)
        }

    private fun testLocked(
        context: Context,
        profile: ProfileItem,
        sni: String,
        onOutput: (String) -> Unit,
        families: List<AetherIpVersion>,
        run: SniRun,
        ports: List<Int>? = null,
    ): SniTestResult {
        if (run.stopped) return stopped(sni)
        val name = MasqueSniManager.normalize(sni)
            ?: return failed(sni, "The SNI is not a valid domain name")
        if (!AetherProtocol.fromString(profile.aetherProtocol)
                .usesMasqueCarrier(profile.aetherGoolClassic)
        ) {
            return failed(sni, "SNI selection applies to MASQUE, MIM and gool only")
        }
        if (AetherCoreManager.running() != null) {
            return failed(sni, "Disconnect the VPN before testing SNI")
        }
        // A name cannot be proven before there is a gateway to dial: the endpoint scan
        // is what puts one on the profile, and letting each name sweep for one would
        // turn a 33-name scan into an hour of gateway sweeps.
        if (!hasGateway(profile)) {
            return failed(sni, "Run the endpoint scan first: the profile has no gateway yet")
        }

        val startedAt = System.currentTimeMillis()
        val results = if (families.size > 1 && canRunInParallel(profile)) {
            testFamiliesInParallel(context, profile, name, families, onOutput, run, ports)
        } else {
            families.mapIndexed { index, family ->
                testFamilyResult(
                    context, profile, name, family, onOutput,
                    port = ports?.getOrNull(index),
                    run = run,
                )
            }
        }
        if (run.stopped) return stopped(sni, startedAt)
        return SniTestResult(name, results, durationMs = System.currentTimeMillis() - startedAt)
    }

    /**
     * Runs one family's test, with the quick answer for a device that has no IPv6.
     * Without an address there is nothing to dial from, and waiting out a timeout can
     * only end the same way.
     */
    private fun testFamilyResult(
        context: Context,
        profile: ProfileItem,
        sni: String,
        family: AetherIpVersion,
        onOutput: (String) -> Unit,
        port: Int? = null,
        run: SniRun? = null,
    ): SniFamilyResult =
        if (family == AetherIpVersion.V6 && !hasIpv6Address()) {
            SniFamilyResult(family, false, 0, "No IPv6 address on this device")
        } else {
            testFamily(context, profile, sni, family, onOutput, port, run)
        }

    /**
     * Tests the address families side by side. They dial the same gateway over two
     * cores of their own, so one family's handshake does not wait for the other's, and
     * the pair takes about as long as the slower one instead of the sum.
     *
     * Only for a profile whose carriers are all in-process: Psiphon and Tor are
     * separate programs with shared state, so those profiles stay sequential.
     */
    private fun testFamiliesInParallel(
        context: Context,
        profile: ProfileItem,
        sni: String,
        families: List<AetherIpVersion>,
        onOutput: (String) -> Unit,
        run: SniRun,
        ports: List<Int>? = null,
    ): List<SniFamilyResult> {
        val pool = Executors.newFixedThreadPool(families.size) { runnable ->
            Thread(runnable, "aether-sni-probe").apply { isDaemon = true }
        }
        // The two cores must not be told the same listener: a sweep picks their ports
        // under its own lock, and a lone test picks them here, one after the other, so
        // the second never races the first for an ephemeral port.
        val listenPorts = ports ?: run {
            val taken = mutableSetOf(AetherCoreManager.listenPort(profile))
            families.map { FreePort.pick(taken).also { port -> taken.add(port) } }
        }
        return try {
            val futures = families.mapIndexed { index, family ->
                pool.submit(
                    Callable {
                        testFamilyResult(context, profile, sni, family, onOutput, listenPorts[index], run)
                    },
                )
            }
            futures.mapIndexed { index, future ->
                try {
                    future.get()
                } catch (e: Exception) {
                    if (e is InterruptedException) Thread.currentThread().interrupt()
                    val cause = (e as? java.util.concurrent.ExecutionException)?.cause ?: e
                    SniFamilyResult(
                        family = families[index],
                        success = false,
                        elapsedMs = 0,
                        message = if (run.stopped) STOPPED else cause.message ?: cause.javaClass.simpleName,
                    )
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun testFamily(
        context: Context,
        profile: ProfileItem,
        sni: String,
        family: AetherIpVersion,
        onOutput: (String) -> Unit,
        port: Int? = null,
        run: SniRun? = null,
    ): SniFamilyResult {
        if (run?.stopped == true) {
            return SniFamilyResult(family, false, 0, STOPPED)
        }
        val copy = profile.copy(
            aetherIpVersion = family.type,
            aetherMasqueSni = sni,
            aetherMasqueSniMode = AetherSniMode.MANUAL.type,
        )
        val listenPort = port ?: FreePort.pick(setOf(AetherCoreManager.listenPort(profile)))
        val base = AetherCoreManager.buildArguments(copy, listenPort, scan = false, logLevel = "info")
        // The profile's peer is the point of the test; a last-connection shortcut could
        // pick another family's endpoint and hide the family's real result. The exit
        // node's upstream is the app's Xray inbound, which no session is serving while
        // the test runs: the tunnel is proven on its own exit instead.
        val arguments = AetherCoreManager.withoutOption(base, "--upstream")
            .filterNot { it == "--quick-reconnect" } + "--no-quick-reconnect"

        val lines = ArrayDeque<String>()
        val startedAt = System.currentTimeMillis()
        val timeout = if (family == AetherIpVersion.V6) READY_TIMEOUT_V6_MS else READY_TIMEOUT_MS
        val session = AetherCoreManager.startTransient(
            context = context,
            arguments = arguments,
            timeoutMs = timeout,
            source = "aether-sni-${family.type}",
            shouldStop = { run?.stopped == true },
        ) { line ->
            synchronized(lines) {
                lines.addLast(line)
                while (lines.size > MAX_LOG_LINES) lines.removeFirst()
            }
            onOutput(line)
        }

        if (session == null) {
            if (run?.stopped == true) {
                return SniFamilyResult(
                    family = family,
                    success = false,
                    elapsedMs = System.currentTimeMillis() - startedAt,
                    message = STOPPED,
                )
            }
            val last = synchronized(lines) {
                lines.lastOrNull { it.isNotBlank() }?.take(240)
            }
            return SniFamilyResult(
                family = family,
                success = false,
                elapsedMs = System.currentTimeMillis() - startedAt,
                message = "The tunnel did not start",
                detail = last,
            )
        }

        // A stop while the probe runs closes this core too, so the socket read below
        // ends at once instead of waiting out its timeout.
        val stopCore = { session.destroy() }
        run?.onStop(stopCore)
        return try {
            val probe = SocksHttpsProbe.get(session.port, PROBE_TIMEOUT_MS, run)
            val elapsed = System.currentTimeMillis() - startedAt
            if (run?.stopped == true) {
                SniFamilyResult(family, false, elapsed, STOPPED)
            } else if (probe.success) {
                LogUtil.i(AppConfig.TAG, "AetherSniTester: $sni passed over ${family.type} in ${elapsed}ms")
                SniFamilyResult(
                    family = family,
                    success = true,
                    elapsedMs = elapsed,
                    message = "Connected through the tunnel",
                    detail = probe.detail,
                )
            } else {
                val last = synchronized(lines) {
                    lines.lastOrNull { it.isNotBlank() }?.take(240)
                }
                LogUtil.w(
                    AppConfig.TAG,
                    "AetherSniTester: $sni failed over ${family.type} in ${elapsed}ms: ${probe.error}",
                )
                SniFamilyResult(
                    family = family,
                    success = false,
                    elapsedMs = elapsed,
                    message = probe.error ?: "Traffic did not pass",
                    detail = probe.detail ?: last,
                )
            }
        } finally {
            run?.offStop(stopCore)
            session.close()
        }
    }

    /**
     * Whether the profile already dials a gateway.
     *
     * The endpoint scan is what gives a profile one: the address and port for a single
     * hop, both hops for a two-hop tunnel. Until then an SNI test has nothing to dial,
     * and the editor keeps the test and the sweep out of reach (the core would spend
     * its own gateway sweep per name instead of proving the name).
     */
    internal fun hasGateway(profile: ProfileItem): Boolean {
        val protocol = AetherProtocol.fromString(profile.aetherProtocol)
        return if (protocol.twoHops) {
            AetherEndpoint.parse(profile.aetherWiwOuter) != null &&
                AetherEndpoint.parse(profile.aetherWiwInner) != null
        } else {
            AetherEndpoint.of(profile.server, profile.serverPort) != null
        }
    }

    /** The families a profile connects over; the editor's sweep tests the same ones. */
    internal fun familiesFor(profile: ProfileItem): List<AetherIpVersion> = familiesOf(profile)

    /**
     * Whether two family cores can run at once: Psiphon and Tor are programs of their
     * own with shared state, so a profile that carries one stays sequential.
     */
    private fun canRunInParallel(profile: ProfileItem): Boolean =
        AetherPsiphon.fromString(profile.aetherPsiphon) == AetherPsiphon.OFF &&
            AetherTor.fromString(profile.aetherTor) == AetherTor.OFF

    /** Reaps cores a crash left behind, but never a live session's. */
    private fun reapIfIdle() {
        if (AetherCoreManager.running() == null) AetherCoreManager.reapStale()
    }

    private fun failed(sni: String, message: String): SniTestResult = SniTestResult(
        sni = sni,
        families = listOf(
            SniFamilyResult(AetherIpVersion.V4, false, 0, message),
            SniFamilyResult(AetherIpVersion.V6, false, 0, message),
        ),
    )

    /** The result a run reports when the user stopped it. */
    private fun stopped(sni: String, startedAt: Long = System.currentTimeMillis()): SniTestResult =
        SniTestResult(
            sni = sni,
            families = listOf(
                SniFamilyResult(AetherIpVersion.V4, false, 0, STOPPED),
                SniFamilyResult(AetherIpVersion.V6, false, 0, STOPPED),
            ),
            durationMs = System.currentTimeMillis() - startedAt,
        )

    private var ipv6CheckedAt = 0L
    private var ipv6Available = false

    /**
     * Whether this device has an IPv6 address to dial from. It is not proof that the
     * network routes IPv6, but without an address there is nothing to test and the
     * sweep would spend its timeout per name discovering that.
     */
    private fun hasIpv6Address(): Boolean {
        val now = System.currentTimeMillis()
        if (now - ipv6CheckedAt < 30_000) return ipv6Available
        ipv6Available = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .any { it is java.net.Inet6Address && !it.isLoopbackAddress }
        }.getOrDefault(false)
        ipv6CheckedAt = now
        return ipv6Available
    }
}

/**
 * A minimal SOCKS5 CONNECT plus HTTPS GET, used only to prove that a tunnel carries
 * traffic. It speaks to the core's loopback listener; the target is resolved and
 * reached inside the tunnel, never by the app's own network.
 */
internal object SocksHttpsProbe {

    data class Result(
        val success: Boolean,
        val detail: String? = null,
        val error: String? = null,
    )

    private const val TARGET = "www.cloudflare.com"
    private const val PATH = "/cdn-cgi/trace"

    fun get(port: Int, timeoutMs: Int, run: SniRun? = null): Result {
        var raw: Socket? = null
        var tls: SSLSocket? = null
        var stopCloser: (() -> Unit)? = null
        return try {
            val socket = Socket()
            raw = socket
            // A stop closes this socket, so a read waiting on the tunnel returns at
            // once instead of running out its own timeout after the user pressed stop.
            val closer: () -> Unit = { runCatching { socket.close() } }
            stopCloser = closer
            run?.onStop(closer)
            socket.connect(InetSocketAddress(AppConfig.LOOPBACK, port), timeoutMs)
            socket.soTimeout = timeoutMs
            socksConnect(socket, TARGET, 443)

            tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(socket, TARGET, 443, true) as SSLSocket
            tls.soTimeout = timeoutMs
            tls.sslParameters = tls.sslParameters.apply {
                serverNames = listOf(SNIHostName(TARGET))
                endpointIdentificationAlgorithm = "HTTPS"
            }
            tls.startHandshake()

            val request = "GET $PATH HTTP/1.1\r\n" +
                "Host: $TARGET\r\n" +
                "User-Agent: ArasClient-SNI-Test\r\n" +
                "Accept: */*\r\n" +
                "Connection: close\r\n\r\n"
            BufferedOutputStream(tls.outputStream).apply {
                write(request.toByteArray(StandardCharsets.US_ASCII))
                flush()
            }

            val reader = BufferedInputStream(tls.inputStream).bufferedReader(StandardCharsets.UTF_8)
            val statusLine = reader.readLine() ?: throw IOException("empty HTTP response")
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                ?: throw IOException("bad HTTP status: $statusLine")
            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }
            val body = readBody(reader, 2048)
            if (code !in 200..299) {
                Result(false, body.take(240), "HTTP $code")
            } else {
                val trace = body.lineSequence()
                    .filter { it.startsWith("ip=") || it.startsWith("warp=") || it.startsWith("loc=") }
                    .joinToString(" · ")
                Result(
                    success = true,
                    detail = trace.takeIf { it.isNotBlank() } ?: headers["cf-ray"]?.let { "cf-ray $it" },
                )
            }
        } catch (e: SocketTimeoutException) {
            Result(false, error = "Timed out")
        } catch (e: IOException) {
            Result(false, error = e.message?.take(240) ?: e.javaClass.simpleName)
        } catch (e: Exception) {
            Result(false, error = e.message?.take(240) ?: e.javaClass.simpleName)
        } finally {
            stopCloser?.let { run?.offStop(it) }
            runCatching { tls?.close() }
            runCatching { raw?.close() }
        }
    }

    /** Reads at most [limit] characters, so a slow body cannot hold the test. */
    private fun readBody(reader: java.io.Reader, limit: Int): String {
        val out = StringBuilder()
        val buffer = CharArray(512)
        while (out.length < limit) {
            val read = reader.read(buffer, 0, minOf(buffer.size, limit - out.length))
            if (read < 0) break
            out.append(buffer, 0, read)
        }
        return out.toString()
    }

    /** Sends a SOCKS5 CONNECT for [host]:[port] on [socket]. */
    private fun socksConnect(socket: Socket, host: String, port: Int) {
        val out = socket.getOutputStream()
        val input = socket.getInputStream()

        out.write(byteArrayOf(0x05, 0x01, 0x00))
        out.flush()
        val greeting = readFully(input, 2)
        if (greeting[0] != 0x05.toByte() || greeting[1] != 0x00.toByte()) {
            throw IOException("SOCKS5 greeting refused")
        }

        val hostBytes = host.toByteArray(StandardCharsets.US_ASCII)
        val request = ByteArray(5 + hostBytes.size + 2)
        request[0] = 0x05
        request[1] = 0x01
        request[2] = 0x00
        request[3] = 0x03
        request[4] = hostBytes.size.toByte()
        hostBytes.copyInto(request, 5)
        request[5 + hostBytes.size] = ((port shr 8) and 0xFF).toByte()
        request[6 + hostBytes.size] = (port and 0xFF).toByte()
        out.write(request)
        out.flush()

        val head = readFully(input, 4)
        if (head[0] != 0x05.toByte()) throw IOException("SOCKS5 version mismatch")
        if (head[1] != 0x00.toByte()) throw IOException(socksError(head[1].toInt() and 0xFF))
        when (head[3].toInt() and 0xFF) {
            0x01 -> readFully(input, 4)
            0x03 -> readFully(input, readFully(input, 1)[0].toInt() and 0xFF)
            0x04 -> readFully(input, 16)
            else -> throw IOException("SOCKS5 address type ${head[3]}")
        }
        readFully(input, 2)
    }

    private fun socksError(code: Int): String = when (code) {
        1 -> "SOCKS5 general failure"
        2 -> "SOCKS5 connection not allowed"
        3 -> "SOCKS5 network unreachable"
        4 -> "SOCKS5 host unreachable"
        5 -> "SOCKS5 connection refused"
        6 -> "SOCKS5 TTL expired"
        7 -> "SOCKS5 command not supported"
        8 -> "SOCKS5 address type not supported"
        else -> "SOCKS5 error $code"
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(bytes, offset, count - offset)
            if (read < 0) throw EOFException("SOCKS5 stream ended")
            offset += read
        }
        return bytes
    }
}
