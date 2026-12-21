// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.optics

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Finds small, very bright spots in the camera picture:
 *  - Infrared check: in a dark room, a night-vision camera's IR LEDs show as bright points the eye can't see.
 *  - Lens-glint check: with the flashlight on, a camera lens reflects it back as a small, sharp highlight
 *    that stays in place across frames while the rest of the scene shifts.
 * Works on the luminance plane at a reduced grid, so it runs at full frame rate on the analysis thread.
 */
class OpticsAnalyzer(
    private val mode: () -> Mode,
    private val onSpots: (List<Spot>, Int) -> Unit,
) : ImageAnalysis.Analyzer {

    enum class Mode { INFRARED, GLINT }

    /** A spot in normalised coordinates of the upright picture (0..1), with strength 0..1. */
    data class Spot(val x: Float, val y: Float, val strength: Float, val sizeFrac: Float)

    private val gw = 160
    private val gh = 120
    private val grid = IntArray(gw * gh)
    private val history = ArrayDeque<List<Spot>>()

    override fun analyze(image: ImageProxy) {
        try {
            val plane = image.planes[0]
            val buf = plane.buffer
            val rowStride = plane.rowStride
            val pixStride = plane.pixelStride
            val w = image.width
            val h = image.height
            // block-max downsample: keeps tiny bright points that an average would wash out
            var sum = 0L
            for (gy in 0 until gh) {
                val y0 = gy * h / gh; val y1 = max(y0 + 1, (gy + 1) * h / gh)
                for (gx in 0 until gw) {
                    val x0 = gx * w / gw; val x1 = max(x0 + 1, (gx + 1) * w / gw)
                    var m = 0
                    var y = y0
                    while (y < y1) {
                        var x = x0
                        val row = y * rowStride
                        while (x < x1) {
                            val v = buf.get(row + x * pixStride).toInt() and 0xff
                            if (v > m) m = v
                            x += 2
                        }
                        y += 2
                    }
                    grid[gy * gw + gx] = m
                    sum += m
                }
            }
            val mean = sum.toDouble() / grid.size
            var varSum = 0.0
            for (v in grid) { val d = v - mean; varSum += d * d }
            val sd = sqrt(varSum / grid.size)
            val currentMode = mode()
            val threshold = when (currentMode) {
                Mode.INFRARED -> max(200.0, mean + 4 * sd)
                Mode.GLINT -> max(235.0, mean + 3.5 * sd)
            }.coerceAtMost(254.0)
            val spots = blobs(threshold, mean)
            val result = if (currentMode == Mode.GLINT) persistent(spots) else spots
            onSpots(rotate(result, image.imageInfo.rotationDegrees), mean.toInt())
        } finally {
            image.close()
        }
    }

    /** Connected bright regions that are small (a point, not a lamp or a window). */
    private fun blobs(threshold: Double, mean: Double): List<Spot> {
        val seen = BooleanArray(grid.size)
        val out = ArrayList<Spot>()
        val stack = IntArray(grid.size)
        for (i in grid.indices) {
            if (seen[i] || grid[i] < threshold) continue
            var sp = 0; stack[sp++] = i; seen[i] = true
            var n = 0; var sx = 0.0; var sy = 0.0; var peak = 0
            while (sp > 0) {
                val c = stack[--sp]
                val cx = c % gw; val cy = c / gw
                n++; sx += cx; sy += cy; peak = max(peak, grid[c])
                for ((dx, dy) in NEIGHBOURS) {
                    val nx = cx + dx; val ny = cy + dy
                    if (nx !in 0 until gw || ny !in 0 until gh) continue
                    val j = ny * gw + nx
                    if (!seen[j] && grid[j] >= threshold) { seen[j] = true; stack[sp++] = j }
                }
            }
            val frac = n.toFloat() / grid.size
            if (frac > 0.004f) continue   // too big: a light source, not a point
            val strength = ((peak - mean) / (255 - mean + 1)).toFloat().coerceIn(0f, 1f)
            out += Spot((sx / n / gw).toFloat(), (sy / n / gh).toFloat(), strength, frac)
        }
        return out.sortedByDescending { it.strength }.take(12)
    }

    /** Glint: keep spots seen at about the same place in at least 3 of the last 5 frames. */
    private fun persistent(spots: List<Spot>): List<Spot> {
        history.addLast(spots)
        while (history.size > 5) history.removeFirst()
        return spots.filter { s ->
            history.count { frame -> frame.any { abs(it.x - s.x) < 0.03f && abs(it.y - s.y) < 0.03f } } >= 3
        }
    }

    private fun rotate(spots: List<Spot>, degrees: Int): List<Spot> = when (degrees) {
        90 -> spots.map { it.copy(x = 1 - it.y, y = it.x) }
        180 -> spots.map { it.copy(x = 1 - it.x, y = 1 - it.y) }
        270 -> spots.map { it.copy(x = it.y, y = 1 - it.x) }
        else -> spots
    }

    companion object {
        private val NEIGHBOURS = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    }
}
