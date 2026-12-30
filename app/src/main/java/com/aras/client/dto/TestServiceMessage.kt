package com.aras.client.dto

import java.io.Serializable

data class TestServiceMessage(
    val key: Int,
    val subscriptionId: String = "",
    val serverGuids: List<String> = emptyList(),
    val onlyTcp: Boolean = false,
    /** Identifies one caller's round so concurrent Real Delay / Smart Connect runs stay separate. */
    val requestId: String = "",
    /**
     * Whether the service may auto-remove invalid profiles and re-sort the
     * subscription when this request finishes. Smart Connect never mutates the
     * subscription; Real Delay rounds keep the existing cleanup behavior.
     */
    val finalizeSubscription: Boolean = true,
    /**
     * Whether measured delays/countries may be written to the shared profile
     * store. Real Delay rounds own that store; Smart Connect only keeps its
     * measurements inside its own round so it can never overwrite Real Delay
     * results in the list.
     */
    val persistResults: Boolean = true,
) : Serializable

