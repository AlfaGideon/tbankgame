package com.tbankgame.coach

import android.graphics.Bitmap
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** One OCR token (a word/element) with its centre in bitmap pixels. */
data class OcrToken(
    val text: String,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float
)

data class DetectedHandCard(val numbers: CardNumbers, val slot: Int, val digitsFound: Int)

data class DetectionResult(
    val board: List<PlacedCell?>,
    val hand: List<DetectedHandCard>,
    val handLayoutCount: Int,
    val seenEnemyCards: List<CardNumbers>,
    val ourTurn: Boolean?,
    val occupiedCells: Int,
    val emptyCells: Int,
    val warnings: List<String>
)

/**
 * Turns a screenshot + OCR tokens into a [DetectionResult].
 *
 * Strategy (geometry-first, tuned to this game screen):
 *  1. Board/hand card rectangles come from [LayoutConfig] (normalised
 *     coordinates measured on the screenshots, user-calibratable).
 *  2. Each card has 4 digit badges in the middle of its edges. Every OCR
 *     token that looks like a single digit is assigned to the nearest badge.
 *  3. Cell owner is sampled from the card border colour:
 *     blue border = ours, red border = enemy (exactly as in the game).
 *  4. An empty cell is a black rectangle: very low mean luminance inside.
 *  5. "Ваш ход / Ход соперника" is searched in the OCR text.
 */
object BoardDetector {

    /** Map a raw OCR word to a single game digit 1..9, or null if not a digit. */
    fun digitFromText(raw: String): Int? {
        val mapped = StringBuilder()
        for (ch in raw.trim()) {
            val d: Char? = when (ch) {
                in '0'..'9' -> ch
                'l', 'I', '|', 'i', '!' -> '1'
                'Z', 'z' -> '2'
                'S', 's' -> '5'
                'B' -> '8'
                'g', 'q' -> '9'
                'O', 'o', 'Q' -> '0'
                else -> null
            }
            if (d != null) mapped.append(d)
        }
        val s = mapped.toString()
        if (s.length != 1) return null
        val v = s[0] - '0'
        return if (v in 1..9) v else null
    }

    /**
     * Assign digit tokens to badge centres.
     * @return per-card arrays of 4 nullable digits (top, right, bottom, left)
     */
    fun assignDigits(
        tokens: List<OcrToken>,
        badgeCentersPerCard: List<List<Pair<Float, Float>>>,
        maxDistancePx: Float
    ): List<Array<Int?>> {
        val result = badgeCentersPerCard.map { arrayOf<Int?>(null, null, null, null) }
        val bestDist = badgeCentersPerCard.map { FloatArray(4) { Float.MAX_VALUE } }
        for (token in tokens) {
            val digit = digitFromText(token.text) ?: continue
            // A badge digit is small relative to the screen; ignore huge tokens.
            if (token.width <= 0f || token.height <= 0f) continue
            var bestCard = -1
            var bestDir = -1
            var bestD = Float.MAX_VALUE
            for (ci in badgeCentersPerCard.indices) {
                val centers = badgeCentersPerCard[ci]
                for (dir in 0..3) {
                    val (bx, by) = centers[dir]
                    val d = hypot(token.centerX - bx, token.centerY - by)
                    if (d < bestD) {
                        bestD = d
                        bestCard = ci
                        bestDir = dir
                    }
                }
            }
            if (bestCard >= 0 && bestD <= maxDistancePx && bestD < bestDist[bestCard][bestDir]) {
                bestDist[bestCard][bestDir] = bestD
                result[bestCard][bestDir] = digit
            }
        }
        return result
    }

    fun fillNumbers(digits: Array<Int?>): Pair<CardNumbers, Int> {
        val found = digits.filterNotNull()
        val fallback = if (found.isEmpty()) 2 else found.average().roundToInt().coerceIn(1, 9)
        val nums = IntArray(4) { i -> digits[i] ?: fallback }
        return CardNumbers.of(nums[0], nums[1], nums[2], nums[3]) to found.size
    }

    /** Sample border colour: blue -> ME, red -> ENEMY, otherwise null. */
    fun sampleOwner(bitmap: Bitmap, rect: RectF): Owner? {
        var blue = 0
        var red = 0
        val insetX = maxOf(2f, rect.width() * 0.020f)
        val insetY = maxOf(2f, rect.height() * 0.015f)
        val l = rect.left + insetX
        val r = rect.right - insetX
        val t = rect.top + insetY
        val b = rect.bottom - insetY
        fun classify(x: Float, y: Float) {
            val xi = x.toInt().coerceIn(0, bitmap.width - 1)
            val yi = y.toInt().coerceIn(0, bitmap.height - 1)
            val px = bitmap.getPixel(xi, yi)
            val redC = android.graphics.Color.red(px)
            val greenC = android.graphics.Color.green(px)
            val blueC = android.graphics.Color.blue(px)
            if (blueC > redC + 35 && blueC > greenC + 5) blue++
            else if (redC > blueC + 35 && redC > greenC + 15) red++
        }
        val steps = 9
        for (i in 0..steps) {
            val f = i / steps.toFloat()
            classify(l + (r - l) * f, t)   // top border
            classify(l + (r - l) * f, b)   // bottom border
            classify(l, t + (b - t) * f)   // left border
            classify(r, t + (b - t) * f)   // right border
        }
        return when {
            blue >= red + 4 -> Owner.ME
            red >= blue + 4 -> Owner.ENEMY
            blue > red -> Owner.ME
            red > blue -> Owner.ENEMY
            else -> null
        }
    }

    /** Mean luminance (0..255) of the inner part of a rect. */
    fun meanLuminance(bitmap: Bitmap, rect: RectF): Float {
        var sum = 0L
        var count = 0
        val x0 = rect.left + rect.width() * 0.18f
        val x1 = rect.right - rect.width() * 0.18f
        val y0 = rect.top + rect.height() * 0.18f
        val y1 = rect.bottom - rect.height() * 0.18f
        val stepsX = 6
        val stepsY = 6
        for (iy in 0..stepsY) {
            for (ix in 0..stepsX) {
                val x = (x0 + (x1 - x0) * ix / stepsX).toInt().coerceIn(0, bitmap.width - 1)
                val y = (y0 + (y1 - y0) * iy / stepsY).toInt().coerceIn(0, bitmap.height - 1)
                val px = bitmap.getPixel(x, y)
                sum += (android.graphics.Color.red(px) + android.graphics.Color.green(px) + android.graphics.Color.blue(px)) / 3
                count++
            }
        }
        return if (count == 0) 0f else sum.toFloat() / count
    }

    fun analyze(
        bitmap: Bitmap,
        tokens: List<OcrToken>,
        fullText: String,
        layout: LayoutConfig = LayoutConfig()
    ): DetectionResult {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val warnings = mutableListOf<String>()

        // ---- Board ----
        val cellNorms = layout.boardCells()
        val cellRects = cellNorms.map { it.toPixels(w, h) }
        val boardBadges = cellNorms.map { layout.badgeCenters(it, w, h) }
        val cellDigits = assignDigits(tokens, boardBadges, maxDistancePx = w * 0.085f)

        val board = MutableList<PlacedCell?>(9) { null }
        var occupied = 0
        var unknownOwners = 0
        var unreadableCards = 0
        for (i in 0..8) {
            val rect = cellRects[i]
            val luminance = meanLuminance(bitmap, rect)
            val digitsFound = cellDigits[i].filterNotNull().size
            val looksEmpty = luminance < 55f && digitsFound < 2
            if (looksEmpty) {
                board[i] = null
                continue
            }
            occupied++
            val (numbers, _) = fillNumbers(cellDigits[i])
            if (digitsFound < 3) unreadableCards++
            val owner = sampleOwner(bitmap, rect)
            if (owner == null) unknownOwners++
            board[i] = PlacedCell(numbers, owner ?: Owner.ME)
        }
        val emptyCount = 9 - occupied
        if (unreadableCards > 0) {
            warnings.add("Не все числа на поле прочитаны ($unreadableCards карт) — часть грани оценена приблизительно")
        }
        if (unknownOwners > 0) {
            warnings.add("Не удалось определить цвет рамки у $unknownOwners карт — считаем их своими; результат может быть неточным")
        }

        // ---- Hand: try 3, 2 and 1 card layouts, keep the best-scoring one ----
        var bestHand: List<DetectedHandCard> = emptyList()
        var bestHandLayoutCount = 3
        var bestScore = -1
        for (count in listOf(3, 2, 1)) {
            val slotNorms = (0 until count).map { layout.handSlotRect(it, count) }
            val slotRects = slotNorms.map { it.toPixels(w, h) }
            val badges = slotNorms.map { layout.badgeCenters(it, w, h) }
            val digits = assignDigits(tokens, badges, maxDistancePx = w * 0.075f)
            var score = 0
            val cards = mutableListOf<DetectedHandCard>()
            for (slot in 0 until count) {
                val found = digits[slot].filterNotNull().size
                score += found
                val luminance = meanLuminance(bitmap, slotRects[slot])
                val present = found >= 3 || (found >= 2 && luminance >= 55f)
                if (present) {
                    val (numbers, _) = fillNumbers(digits[slot])
                    cards.add(DetectedHandCard(numbers, slot, found))
                }
            }
            // Prefer the layout with more read digits; on ties prefer more cards.
            val layoutScore = score * 10 + cards.size
            if (layoutScore > bestScore) {
                bestScore = layoutScore
                bestHand = cards
                bestHandLayoutCount = count
            }
        }
        if (bestHand.isEmpty()) {
            warnings.add("Карты внизу экрана не распознаны. Если вы на экране матча — попробуйте подвигать ползунки калибровки на главном экране или используйте ручной режим")
        }

        val seenEnemy = board.filter { it?.owner == Owner.ENEMY }.map { it!!.numbers }

        val normalizedText = fullText.replace('\n', ' ')
        val ourTurn: Boolean? = when {
            normalizedText.contains("Ваш ход") -> true
            normalizedText.contains("Ход соперника") -> false
            normalizedText.contains("соперник") -> false
            else -> null
        }
        if (occupied == 0) {
            warnings.add("Поле не найдено: откройте экран матча (3x3) с вашим ходом")
        }

        return DetectionResult(
            board = board,
            hand = bestHand,
            handLayoutCount = bestHandLayoutCount,
            seenEnemyCards = seenEnemy,
            ourTurn = ourTurn,
            occupiedCells = occupied,
            emptyCells = emptyCount,
            warnings = warnings
        )
    }

    /** Small helper used in tests/debug: absolute difference guard. */
    fun approxEqual(a: Float, b: Float, eps: Float = 0.001f): Boolean = abs(a - b) <= eps
}
