package com.prosincerity.ghostwriter.waveform.domain

import java.util.NavigableSet

/** Divide overlapping touch areas at the midpoint so every distinct marker line stays reachable. */
internal fun waveformMarkerHitBounds(
    markerX: Float,
    radiusPx: Float,
    labelWidthPx: Float,
    labelPaddingPx: Float,
    markerXs: NavigableSet<Float>,
): ClosedFloatingPointRange<Float> {
    var left = markerX - radiusPx
    var right = markerX + maxOf(radiusPx, labelPaddingPx + labelWidthPx)
    // Only the nearest distinct line on either side can tighten a bound.
    markerXs.lower(markerX)?.let { left = maxOf(left, (markerX + it) / 2f) }
    markerXs.higher(markerX)?.let { right = minOf(right, (markerX + it) / 2f) }
    return left..right
}
