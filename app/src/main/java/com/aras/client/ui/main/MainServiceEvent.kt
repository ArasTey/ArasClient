package com.aras.client.ui.main

import com.aras.client.dto.ConnectionTestResult
import com.aras.client.dto.QuickConnectResult

sealed class MainServiceEvent {
    data object StateRunning : MainServiceEvent()
    data object StateNotRunning : MainServiceEvent()
    data object StateStartSuccess : MainServiceEvent()
    // Carries the core's own startup error, which is far more actionable than a
    // generic "failed to start" string. Null when the sender had nothing to report.
    data class StateStartFailure(val message: String?) : MainServiceEvent()
    data object StateStopSuccess : MainServiceEvent()
    data class MeasureDelayResult(val result: ConnectionTestResult) : MainServiceEvent()
    data class MeasureConfigSuccess(
        val guid: String,
        val requestId: String = "",
        val delayMillis: Long? = null,
    ) : MainServiceEvent()
    data class MeasureConfigNotify(val progress: String, val requestId: String = "") : MainServiceEvent()
    data class MeasureConfigFinish(
        val finishedCount: String?,
        val requestId: String = "",
        /** True when the test service stopped this request (e.g. notification stop), not a completed run. */
        val cancelled: Boolean = false,
    ) : MainServiceEvent()
    data class QuickConnectFinished(val result: QuickConnectResult) : MainServiceEvent()
    data object QuickConnectStarted : MainServiceEvent()
}
