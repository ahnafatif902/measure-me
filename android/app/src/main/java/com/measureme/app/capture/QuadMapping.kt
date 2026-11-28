package com.measureme.app.capture

import com.measureme.app.pipeline.Px
import kotlin.math.max

/**
 * Maps points from the analysis frame onto the PreviewView viewport.
 *
 * `ImageProxy.toBitmap()` does NOT rotate: the bitmap keeps the sensor's
 * orientation, so a quad detected there lives in sensor coordinates. What
 * the screen shows instead is:
 *
 *  1. the frame rotated **clockwise** by `imageInfo.rotationDegrees` to
 *     display upright, the frame's width/height swap for 90°/270°;
 *  2. that upright frame scaled with **FILL_CENTER** into the viewport:
 *     cover scale (the larger of the two), centered crop, exactly what
 *     `PreviewView.ScaleType.FILL_CENTER` does with the surface.
 *
 * Pure Kotlin on [Px], no Android types, so the math is unit-tested on
 * the JVM with hand-verified corner cases.
 */
object QuadMapping {

    /**
     * @param points quads in analysis-frame (sensor orientation) pixels
     * @param analysisWidth sensor-frame width (the bitmap's width)
     * @param analysisHeight sensor-frame height (the bitmap's height)
     * @param rotationDegrees `imageInfo.rotationDegrees` of the analyzed frame
     * @param viewWidth viewport width in the same px units as the result
     * @param viewHeight viewport height
     */
    fun mapToViewport(
        points: List<Px>,
        analysisWidth: Int,
        analysisHeight: Int,
        rotationDegrees: Int,
        viewWidth: Float,
        viewHeight: Float,
    ): List<Px> {
        val quarter = ((rotationDegrees % 360) + 360) % 360
        val upright = points.map { rotateCw(it, analysisWidth, analysisHeight, quarter) }

        val swapped = quarter == 90 || quarter == 270
        val frameWidth = if (swapped) analysisHeight.toFloat() else analysisWidth.toFloat()
        val frameHeight = if (swapped) analysisWidth.toFloat() else analysisHeight.toFloat()
        if (frameWidth <= 0f || frameHeight <= 0f || viewWidth <= 0f || viewHeight <= 0f) {
            return upright
        }

        // FILL_CENTER: cover the viewport, crop the overflow, keep the center.
        val scale = max(viewWidth / frameWidth, viewHeight / frameHeight)
        val dx = (viewWidth - frameWidth * scale) / 2f
        val dy = (viewHeight - frameHeight * scale) / 2f
        return upright.map { Px(dx + it.x * scale, dy + it.y * scale) }
    }

    /**
     * Rotate [p] clockwise by [quarter]·90° within a [w]×[h] frame. In
     * y-down image coordinates a clockwise quarter turn maps the rect's
     * top-left corner onto the new frame's top-right corner:
     * 90° → (h − y, x), 180° → (w − x, h − y), 270° → (y, w − x).
     */
    private fun rotateCw(p: Px, w: Int, h: Int, quarter: Int): Px = when (quarter) {
        90 -> Px(h - p.y, p.x)
        180 -> Px(w - p.x, h - p.y)
        270 -> Px(p.y, w - p.x)
        else -> p
    }
}
