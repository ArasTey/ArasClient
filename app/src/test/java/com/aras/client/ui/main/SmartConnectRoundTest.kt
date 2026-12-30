package com.aras.client.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartConnectRoundTest {
    private fun smartRound(
        tracker: TestRoundTracker,
        requestId: String = "smart-1",
        groupId: String = "sub",
        candidates: List<String> = listOf("slow", "fast", "foreign"),
    ): TestRoundTracker.Round {
        val round = tracker.begin(requestId, groupId, candidates, smartConnect = true)!!
        tracker.dispatched(round)
        return round
    }

    @Test
    fun capturesCandidatesAndIgnoresFasterUntestedAndForeignServers() {
        val tracker = TestRoundTracker()
        val candidates = mutableListOf("slow", "fast", "foreign")
        val round = tracker.begin("smart-1", "sub", candidates, smartConnect = true)!!
        tracker.dispatched(round)
        candidates.add("untested")
        round.results["slow"] = 90L
        round.results["fast"] = 20L
        round.results["foreign"] = 1L
        round.results["untested"] = 2L
        assertEquals(
            "fast",
            bestSmartConnectCandidate(
                round,
                "sub",
                setOf("slow", "fast", "foreign"),
                { if (it == "foreign") "other" else "sub" },
            ),
        )
    }

    @Test
    fun onlyThisRoundResultsChooseTheTarget() {
        val tracker = TestRoundTracker()
        val round = smartRound(tracker, candidates = listOf("a", "b"))
        // A measurement from another lane or a previous round lives outside this
        // round's results map and must never influence Smart Connect's choice.
        round.results["a"] = 80L
        assertEquals("a", bestSmartConnectCandidate(round, "sub", setOf("a", "b"), { "sub" }))
    }

    @Test
    fun changedSelectionAndAllTabNeverConnectAcrossSubscriptions() {
        val tracker = TestRoundTracker()
        for (group in listOf("sub", "")) {
            val round = smartRound(tracker, requestId = "req-$group", groupId = group, candidates = listOf("server"))
            round.results["server"] = 1L
            assertNull(bestSmartConnectCandidate(round, "other", setOf("server"), { group }))
        }
        val all = smartRound(tracker, requestId = "req-all", groupId = "", candidates = listOf("server"))
        all.results["server"] = 1L
        assertNull(bestSmartConnectCandidate(all, "", setOf("server"), { "" }))
    }

    @Test
    fun deletedFailedAndUntestedCandidatesCannotWin() {
        val round = smartRound(
            tracker = TestRoundTracker(),
            candidates = listOf("deleted", "zero", "failed", "missing"),
        )
        round.results["deleted"] = 1L
        round.results["zero"] = 0L
        round.results["failed"] = -1L
        assertNull(
            bestSmartConnectCandidate(
                round,
                "sub",
                setOf("zero", "failed", "missing"),
                { "sub" },
            ),
        )
    }

    @Test
    fun cancellationAndEmptyRoundInvalidatePendingCompletion() {
        val tracker = TestRoundTracker()
        val old = smartRound(tracker, requestId = "old")
        assertSame(old, tracker.claimFinish("old"))
        tracker.invalidate()
        assertFalse(tracker.isCurrent(old))
        assertNull(tracker.claimFinish("old"))
        tracker.begin("empty", "sub", emptyList(), smartConnect = true)
        assertNull(tracker.current)
        assertNull(tracker.claimFinish("empty"))
    }

    @Test
    fun newRoundRejectsOldLocalCompletionAndDuplicateFinish() {
        val tracker = TestRoundTracker()
        val old = tracker.begin("old", "sub", listOf("old"), smartConnect = false)!!
        tracker.dispatched(old)
        val completion = tracker.claimFinish("old")!!
        val next = tracker.begin("next", "sub", listOf("next"), smartConnect = false)!!
        assertFalse(tracker.isCurrent(completion))
        tracker.dispatched(old)
        assertNull(tracker.claimFinish("old"))
        tracker.dispatched(next)
        assertNull(tracker.claimFinish("old"))
        assertSame(next, tracker.claimFinish("next"))
        assertFalse(next.smartConnect)
        assertNull(tracker.claimFinish("next"))
    }

    @Test
    fun realDelayAndSmartConnectTrackersAreIndependent() {
        val real = TestRoundTracker()
        val smart = TestRoundTracker()
        val realRound = real.begin("real-1", "sub", listOf("a", "b"), smartConnect = false)!!
        real.dispatched(realRound)
        val smartRound = smart.begin("smart-1", "sub", listOf("a", "b"), smartConnect = true)!!
        smart.dispatched(smartRound)

        // Cancelling or finishing Real Delay cannot claim the Smart Connect round.
        assertNull(smart.claimFinish("real-1"))
        real.invalidate()
        assertFalse(real.isCurrent(realRound))
        assertTrue(smart.isCurrent(smartRound))
        assertSame(smartRound, smart.claimFinish("smart-1"))

        // And a Smart Connect result cannot feed a Real Delay round.
        smartRound.results["a"] = 12L
        assertNull(realRound.results["a"])
    }
}
