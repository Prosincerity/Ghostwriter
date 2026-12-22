package com.prosincerity.ghostwriter.waveform.domain

/** At 1× zoom the whole beat fits. [scrollOffsetPx] is measured in zoomed content pixels. */
data class WaveformViewport(
    val zoom: Float = MIN_ZOOM,
    val scrollOffsetPx: Float = 0f,
) {

    fun clamped(viewportWidthPx: Float): WaveformViewport {
        val boundedZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val boundedOffset = scrollOffsetPx.coerceIn(0f, maxScrollPx(viewportWidthPx))
        if (zoom == boundedZoom && scrollOffsetPx == boundedOffset) return this
        return WaveformViewport(boundedZoom, boundedOffset)
    }

    fun contentWidthPx(viewportWidthPx: Float): Float =
        viewportWidthPx.coerceAtLeast(0f) * zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

    fun maxScrollPx(viewportWidthPx: Float): Float =
        (contentWidthPx(viewportWidthPx) - viewportWidthPx.coerceAtLeast(0f)).coerceAtLeast(0f)

    /** Preserves the visible timeline center when the drawing surface changes width. */
    fun resized(previousWidthPx: Float, newWidthPx: Float): WaveformViewport {
        if (previousWidthPx <= 0f || newWidthPx <= 0f) return clamped(newWidthPx)

        val oldViewport = clamped(previousWidthPx)
        val centerFraction = (oldViewport.scrollOffsetPx + previousWidthPx / 2f) /
            oldViewport.contentWidthPx(previousWidthPx)
        val newScrollOffset = centerFraction * oldViewport.contentWidthPx(newWidthPx) - newWidthPx / 2f
        return oldViewport.copy(scrollOffsetPx = newScrollOffset).clamped(newWidthPx)
    }

    /** Return the viewport-relative x coordinate, which may be off screen when zoomed. */
    fun positionToX(positionMs: Long, durationMs: Long, viewportWidthPx: Float): Float {
        if (durationMs <= 0L || viewportWidthPx <= 0f) return 0f
        val fullPosition = positionMs.coerceIn(0L, durationMs).toFloat() / durationMs
        return fullPosition * contentWidthPx(viewportWidthPx) - clamped(viewportWidthPx).scrollOffsetPx
    }

    /** Maps an x coordinate in the visible viewport to a clamped playback position. */
    fun xToPositionMs(xPx: Float, durationMs: Long, viewportWidthPx: Float): Long {
        if (durationMs <= 0L || viewportWidthPx <= 0f) return 0L
        val viewport = clamped(viewportWidthPx)
        val contentWidth = viewport.contentWidthPx(viewportWidthPx)
        val contentPosition = (xPx + viewport.scrollOffsetPx)
            .coerceIn(0f, contentWidth)
        return (contentPosition.toDouble() * durationMs / contentWidth)
            .toLong()
            .coerceIn(0L, durationMs)
    }

    /** Keep the timeline point under [focalXpx] fixed where the zoom and scroll bounds permit. */
    fun zoomBy(scaleFactor: Float, focalXpx: Float, viewportWidthPx: Float): WaveformViewport {
        if (viewportWidthPx <= 0f || !scaleFactor.isFinite() || scaleFactor <= 0f) {
            return clamped(viewportWidthPx)
        }

        val oldViewport = clamped(viewportWidthPx)
        val newZoom = (oldViewport.zoom * scaleFactor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val focalContentFraction = (oldViewport.scrollOffsetPx + focalXpx)
            .coerceIn(0f, oldViewport.contentWidthPx(viewportWidthPx)) /
            oldViewport.contentWidthPx(viewportWidthPx)
        val newContentWidth = viewportWidthPx * newZoom
        val newScroll = focalContentFraction * newContentWidth - focalXpx

        return WaveformViewport(newZoom, newScroll).clamped(viewportWidthPx)
    }

    /** Dragging left advances the timeline. Dragging right moves toward the start. */
    fun panBy(dragDeltaXPx: Float, viewportWidthPx: Float): WaveformViewport {
        if (!dragDeltaXPx.isFinite()) return clamped(viewportWidthPx)
        val viewport = clamped(viewportWidthPx)
        return viewport.copy(scrollOffsetPx = viewport.scrollOffsetPx - dragDeltaXPx)
            .clamped(viewportWidthPx)
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 64f
    }
}
