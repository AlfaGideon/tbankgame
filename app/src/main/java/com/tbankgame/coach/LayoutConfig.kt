package com.tbankgame.coach

import android.content.Context
import android.graphics.RectF

/** Normalised rectangle (0..1 of screen width/height), portrait phone. */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun toPixels(w: Float, h: Float): RectF = RectF(left * w, top * h, right * w, bottom * h)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * Geometric model of the match screen, measured from the screenshots
 * (1080x2400 class devices, game in full screen, portrait).
 *
 * - Board outer box: approx x 0.088..0.912, y 0.365..0.728 of the screen.
 * - Hand cards at the bottom: y approx 0.827..0.952; horizontally they are
 *   centred as a group of 1, 2 or 3 cards.
 *
 * The user can nudge this model with the calibration sliders on the main
 * screen (shifts are stored in per-mille of screen size, -150..150).
 */
class LayoutConfig(
    val boardShiftX: Float = 0f,
    val boardShiftY: Float = 0f,
    val handShiftX: Float = 0f,
    val handShiftY: Float = 0f
) {
    fun withShifts(bx: Float, by: Float, hx: Float, hy: Float) =
        LayoutConfig(bx, by, hx, hy)

    private fun shifted(r: NormRect, dx: Float, dy: Float) =
        NormRect(r.left + dx, r.top + dy, r.right + dx, r.bottom + dy)

    fun boardRect(): NormRect =
        shifted(NormRect(0.093f, 0.373f, 0.907f, 0.720f), boardShiftX, boardShiftY)

    /** The 9 board cells, row-major (0 = top-left, 8 = bottom-right). */
    fun boardCells(): List<NormRect> {
        val b = boardRect()
        val bw = b.right - b.left
        val bh = b.bottom - b.top
        // Outer padding + inter-cell gaps, proportional to the board.
        val padX = bw * 0.022f
        val padY = bh * 0.011f
        val gapX = bw * 0.011f
        val gapY = bh * 0.012f
        val innerL = b.left + padX
        val innerT = b.top + padY
        val innerW = bw - 2 * padX
        val innerH = bh - 2 * padY
        val pitchX = innerW / 3f
        val pitchY = innerH / 3f
        val cells = ArrayList<NormRect>(9)
        for (row in 0..2) {
            for (col in 0..2) {
                val l = innerL + col * pitchX + gapX / 2f
                val t = innerT + row * pitchY + gapY / 2f
                val r = innerL + (col + 1) * pitchX - gapX / 2f
                val bot = innerT + (row + 1) * pitchY - gapY / 2f
                cells.add(NormRect(l, t, r, bot))
            }
        }
        return cells
    }

    fun handSlotRect(slot: Int, count: Int): NormRect {
        val (center, width) = when (count.coerceIn(1, 3)) {
            1 -> 0.500f to 0.250f
            2 -> (if (slot == 0) 0.365f else 0.635f) to 0.250f
            else -> when (slot) {
                0 -> 0.230f to 0.246f
                1 -> 0.500f to 0.246f
                else -> 0.770f to 0.246f
            }
        }
        val base = NormRect(
            left = center - width / 2f,
            top = 0.832f,
            right = center + width / 2f,
            bottom = 0.932f
        )
        return shifted(base, handShiftX, handShiftY)
    }

    /** Badge centres (digit positions) for a card rect: order top, right, bottom, left. */
    fun badgeCenters(rect: NormRect, screenW: Float, screenH: Float): List<Pair<Float, Float>> {
        val px = rect.toPixels(screenW, screenH)
        val cx = (px.left + px.right) / 2f
        val cy = (px.top + px.bottom) / 2f
        return listOf(
            cx to px.top,          // top badge straddles the top edge
            px.right to cy,        // right badge
            cx to px.bottom,       // bottom badge
            px.left to cy          // left badge
        )
    }

    companion object {
        private const val PREFS = "coach_layout"

        fun load(context: Context): LayoutConfig {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            fun read(key: String) = p.getInt(key, 0) / 1000f
            return LayoutConfig(
                boardShiftX = read("board_x"),
                boardShiftY = read("board_y"),
                handShiftX = read("hand_x"),
                handShiftY = read("hand_y")
            )
        }

        fun save(context: Context, config: LayoutConfig) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("board_x", (config.boardShiftX * 1000).toInt())
                .putInt("board_y", (config.boardShiftY * 1000).toInt())
                .putInt("hand_x", (config.handShiftX * 1000).toInt())
                .putInt("hand_y", (config.handShiftY * 1000).toInt())
                .apply()
        }
    }
}
