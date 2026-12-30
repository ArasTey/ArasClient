package com.aras.client.ui.main

/**
 * Tracks one dispatched test request. Real Delay and Smart Connect each own a
 * separate tracker, so finishing or cancelling one lane can never invalidate
 * the other, and the service request id lets tagged broadcasts find their lane.
 */
internal class TestRoundTracker {
    class Round(
        val requestId: String,
        val groupId: String,
        val candidates: List<String>,
        val smartConnect: Boolean,
    ) {
        internal var dispatched = false
        internal var finishing = false
        /** Candidates whose result has not arrived yet; drives per-card spinners. */
        val pendingGuids: MutableSet<String> = candidates.toMutableSet()
        /** Fresh results measured by this request only. */
        val results: MutableMap<String, Long> = mutableMapOf()
    }

    var current: Round? = null
        private set

    fun begin(
        requestId: String,
        groupId: String,
        candidates: List<String>,
        smartConnect: Boolean,
    ): Round? {
        current = candidates.takeIf { it.isNotEmpty() && requestId.isNotBlank() }?.let {
            Round(requestId, groupId, it.distinct(), smartConnect)
        }
        return current
    }

    fun invalidate() { current = null }
    fun isCurrent(round: Round): Boolean = current === round

    fun dispatched(round: Round) {
        if (isCurrent(round)) round.dispatched = true
    }

    fun claimFinish(requestId: String): Round? = current
        ?.takeIf { it.requestId == requestId && it.dispatched && !it.finishing }
        ?.also { it.finishing = true }

    fun claimFinish(): Round? = current?.takeIf { it.dispatched && !it.finishing }?.also {
        it.finishing = true
    }
}

/**
 * Never consider cached pings outside this exact request or outside its
 * subscription: only delays this Smart Connect round measured itself may win,
 * so a concurrent Real Delay run can never change the target it picks.
 */
internal fun bestSmartConnectCandidate(
    round: TestRoundTracker.Round,
    selectedGroupId: String,
    currentMembers: Set<String>,
    subscriptionOf: (String) -> String?,
): String? {
    if (!round.smartConnect || round.groupId.isEmpty() || selectedGroupId != round.groupId) return null
    return round.candidates.asSequence()
        .filter { it in currentMembers && subscriptionOf(it) == round.groupId }
        .mapNotNull { guid -> round.results[guid]?.takeIf { it > 0L }?.let { guid to it } }
        .minByOrNull { it.second }?.first
}
