package com.aras.client.ui.compose

/** A ping that failed or exceeded the five-second real timeout is shown as this. */
const val PING_TIMEOUT_TEXT = "-"

internal fun pingDelayText(delayMillis: Long, positiveText: String): String =
    if (delayMillis < 0L) PING_TIMEOUT_TEXT else positiveText
