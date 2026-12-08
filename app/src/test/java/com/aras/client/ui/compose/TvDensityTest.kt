package com.aras.client.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The TV density rebase exists for boxes that report a very wide dp window
 * (a 1080p panel at density 1.0 says 1920dp). The normal TV case — 1920px at
 * xhdpi, i.e. 960dp — must pass through untouched, or every screen would be
 * scaled twice.
 */
class TvDensityTest {

    @Test
    fun screenAtLeanbackDesignWidthIsNotRebased() {
        assertEquals(1f, tvDensityFactor(960), 0.0001f)
    }

    @Test
    fun wideDpReportsAreScaledTowardTheDesignWidth() {
        assertEquals(2f, tvDensityFactor(1920), 0.0001f)
    }

    @Test
    fun alreadyNarrowScreensAreNeverShrunk() {
        // Phones (and TV windows reported below the baseline) keep the stock
        // density: scaling up would only crop the layout.
        assertEquals(1f, tvDensityFactor(360), 0.0001f)
        assertEquals(1f, tvDensityFactor(720), 0.0001f)
    }
}
