package com.prosincerity.ghostwriter.waveform.domain

import java.util.TreeSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformMarkerHitBoundsTest {
    @Test
    fun isolatedMarker_keepsItsHandleAndFullLabelTarget() {
        assertEquals(76f..180f, bounds(100f, listOf(100f)))
        assertEquals(76f..124f, waveformMarkerHitBounds(100f, 24f, 10f, 4f, TreeSet()))
    }

    @Test
    fun nearbyMarkers_shareMidpointWithoutCoveringEachOthersLines() {
        for (positions in listOf(listOf(100f, 110f), listOf(110f, 100f))) {
            val start = bounds(100f, positions)
            val end = bounds(110f, positions)
            assertEquals(76f..105f, start)
            assertEquals(105f..190f, end)
            assertTrue(100f in start)
            assertTrue(110f in end)
        }
    }

    @Test
    fun middleMarker_remainsReachableWithNeighborsOnBothSides() {
        assertEquals(95f..105f, bounds(100f, listOf(110f, 90f, 100f, 500f)))
    }

    @Test
    fun denseUnorderedMarkersAndCoincidentLinesMatchAllPairMidpoints() {
        val positions = List(300) { ((it * 31) % 211 - 90).toFloat() * 3.5f }
        val lines = TreeSet(positions)
        for (x in positions) {
            var left = x - 24f
            var right = x + 80f
            for (other in positions) {
                if (other < x) left = maxOf(left, (x + other) / 2f)
                if (other > x) right = minOf(right, (x + other) / 2f)
            }
            assertEquals(left..right, waveformMarkerHitBounds(x, 24f, 76f, 4f, lines))
        }
    }

    private fun bounds(x: Float, positions: List<Float>) =
        waveformMarkerHitBounds(x, 24f, 76f, 4f, TreeSet(positions))
}
