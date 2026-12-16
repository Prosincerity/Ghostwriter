package com.prosincerity.ghostwriter.waveform.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class WaveformDrawingGeometryTest {
    @Test
    fun peakBatchesMatchIndividualLinesAcrossZoomAndPartialBuffers() {
        val samples = IntArray(1_000) { (it * 377) % 40_000 }
        val lines = FloatArray(4 * 1024)
        for (viewport in listOf(WaveformViewport(), WaveformViewport(4f, 210f))) {
            val geometry = WaveformDrawingGeometry(viewport, 200f, samples.size)
            val expected = (geometry.firstSample..geometry.lastSample).flatMap { index ->
                val x = geometry.sampleX(index)
                val half = waveformPeakHalfHeight(samples[index], 100f)
                listOf(x, 80f - half, x, 80f + half)
            }
            for (buffer in listOf(lines, FloatArray(4 * 7))) {
                val actual = mutableListOf<Float>()
                var draws = 0
                geometry.drawPeaks(samples, 80f, 100f, buffer) { batch, count ->
                    draws++
                    for (i in 0 until count) actual += batch[i]
                }
                assertEquals(expected, actual)
                assertEquals((expected.size + buffer.size - 1) / buffer.size, draws)
            }
        }
    }

    @Test
    fun wholeBeatSpansTheViewportAndIncludesEverySample() {
        val geometry = WaveformDrawingGeometry(WaveformViewport(), 200f, 5)

        assertEquals(0, geometry.firstSample)
        assertEquals(4, geometry.lastSample)
        assertEquals(0f, geometry.sampleX(0), DELTA)
        assertEquals(100f, geometry.sampleX(2), DELTA)
        assertEquals(200f, geometry.sampleX(4), DELTA)
    }

    @Test
    fun zoomAndScrollPreserveVisibleEdgeSamples() {
        val geometry = WaveformDrawingGeometry(WaveformViewport(4f, 210f), 200f, 9)

        assertEquals(2, geometry.firstSample)
        assertEquals(5, geometry.lastSample)
        assertEquals(-10f, geometry.sampleX(2), DELTA)
        assertEquals(190f, geometry.sampleX(4), DELTA)
        assertEquals(290f, geometry.sampleX(5), DELTA)
    }

    @Test
    fun scrollingToTheEndIncludesTheLastSample() {
        val geometry = WaveformDrawingGeometry(WaveformViewport(4f, 600f), 200f, 9)

        assertEquals(6, geometry.firstSample)
        assertEquals(8, geometry.lastSample)
        assertEquals(200f, geometry.sampleX(8), DELTA)
    }

    @Test
    fun emptySamplesOrUnmeasuredWidthsHaveNoSampleRange() {
        for (geometry in listOf(
            WaveformDrawingGeometry(WaveformViewport(), 200f, 0),
            WaveformDrawingGeometry(WaveformViewport(), 0f, 5),
            WaveformDrawingGeometry(WaveformViewport(), -100f, 5),
        )) {
            assertEquals(0, geometry.firstSample)
            assertEquals(-1, geometry.lastSample)
            geometry.drawPeaks(intArrayOf(), 0f, 0f, FloatArray(4)) { _, _ -> error("Empty waveform") }
        }
    }

    @Test
    fun oneSampleStaysAtTheContentStartWithoutDivisionByZero() {
        val geometry = WaveformDrawingGeometry(WaveformViewport(2f, 100f), 200f, 1)

        assertEquals(0, geometry.firstSample)
        assertEquals(0, geometry.lastSample)
        assertEquals(-100f, geometry.sampleX(0), DELTA)
    }

    @Test
    fun invalidViewportBoundsAreClampedForSamplesAndPositions() {
        val geometry = WaveformDrawingGeometry(WaveformViewport(100f, Float.MAX_VALUE), 200f, 1000)

        assertEquals(984, geometry.firstSample)
        assertEquals(999, geometry.lastSample)
        assertEquals(200f, geometry.sampleX(999), DELTA)
        assertEquals(200f, geometry.positionToX(1000L, 1000L), DELTA)
    }

    @Test
    fun positionsClampToBeatBoundsAndRespectTheViewport() {
        val geometry = WaveformDrawingGeometry(WaveformViewport(2f, 100f), 200f, 5)

        assertEquals(-100f, geometry.positionToX(-1L, 1000L), DELTA)
        assertEquals(100f, geometry.positionToX(500L, 1000L), DELTA)
        assertEquals(300f, geometry.positionToX(1001L, 1000L), DELTA)
        assertEquals(0f, geometry.positionToX(500L, 0L), DELTA)
        assertEquals(0f, WaveformDrawingGeometry(WaveformViewport(), 0f, 5).positionToX(500L, 1000L), DELTA)
    }

    @Test
    fun peakHeightNormalizesAndClampsAmplitude() {
        assertEquals(0f, waveformPeakHalfHeight(-1, 100f), DELTA)
        assertEquals(0f, waveformPeakHalfHeight(0, 100f), DELTA)
        assertEquals(25f, waveformPeakHalfHeight(16384, 100f), DELTA)
        assertEquals(50f, waveformPeakHalfHeight(32768, 100f), DELTA)
        assertEquals(50f, waveformPeakHalfHeight(Int.MAX_VALUE, 100f), DELTA)
        assertEquals(0f, waveformPeakHalfHeight(32768, 0f), DELTA)
    }

    private companion object {
        const val DELTA = 0.001f
    }
}
