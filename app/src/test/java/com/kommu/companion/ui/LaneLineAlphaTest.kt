package com.kommu.companion.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LaneLineAlphaTest {
    @Test
    fun lowConfidencePriorLaneHidden() {
        assertEquals(0f, laneLineAlpha(0.0), 0f)
        assertEquals(0f, laneLineAlpha(0.01), 0f)
        assertEquals(0f, laneLineAlpha(0.149), 0f)
    }

    @Test
    fun confidentLaneDrawnProportionalToProb() {
        assertEquals(0.135f, laneLineAlpha(0.15), 1e-4f)
        assertEquals(0.45f, laneLineAlpha(0.5), 1e-4f)
        assertEquals(0.9f, laneLineAlpha(1.0), 1e-4f)
        assertEquals(0.9f, laneLineAlpha(1.5), 1e-4f)
    }
}
