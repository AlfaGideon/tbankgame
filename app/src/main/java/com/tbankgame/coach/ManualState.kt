package com.tbankgame.coach

import android.content.Context

/**
 * Manual board/hand entry, persisted as compact strings.
 *
 * Board encoding: 9 cells separated by ';', each cell is:
 *   "."            -> empty
 *   "B" + 4 digits -> our card, digits are top/right/bottom/left
 *   "R" + 4 digits -> enemy card
 * Example: "B1414;R3124;."
 *
 * Hand encoding: up to 3 entries separated by ';', "." = no card.
 */
object ManualState {

    private const val PREFS = "coach_manual"
    private const val KEY_BOARD = "board"
    private const val KEY_HAND = "hand"

    fun encodeBoard(board: List<PlacedCell?>): String {
        require(board.size == 9)
        return board.joinToString(";") { cell ->
            if (cell == null) "." else {
                val ownerChar = if (cell.owner == Owner.ME) "B" else "R"
                val n = cell.numbers
                "$ownerChar${n.top}${n.right}${n.bottom}${n.left}"
            }
        }
    }

    fun decodeBoard(raw: String?): List<PlacedCell?> {
        val parts = (raw ?: "").split(";")
        return List(9) { i ->
            val p = parts.getOrNull(i)?.trim() ?: "."
            if (p.length == 5 && (p[0] == 'B' || p[0] == 'R')) {
                val owner = if (p[0] == 'B') Owner.ME else Owner.ENEMY
                val digits = p.substring(1).map { (it - '0').coerceIn(1, 9) }
                if (digits.size == 4) PlacedCell(CardNumbers.of(digits[0], digits[1], digits[2], digits[3]), owner)
                else null
            } else null
        }
    }

    fun encodeHand(hand: List<CardNumbers?>): String =
        hand.take(3).joinToString(";") { card ->
            if (card == null) "." else "${card.top}${card.right}${card.bottom}${card.left}"
        }

    fun decodeHand(raw: String?): List<CardNumbers?> {
        val parts = (raw ?: "").split(";")
        return List(3) { i ->
            val p = parts.getOrNull(i)?.trim() ?: "."
            if (p.length == 4 && p.all { it.isDigit() }) {
                val d = p.map { (it - '0').coerceIn(1, 9) }
                CardNumbers.of(d[0], d[1], d[2], d[3])
            } else null
        }
    }

    /** Hand as the engine wants it: non-null cards, illuminated slots tracked aside. */
    data class CompactHand(val cards: List<CardNumbers>, val slotOfIndex: List<Int>)

    fun compactHand(hand: List<CardNumbers?>): CompactHand {
        val cards = mutableListOf<CardNumbers>()
        val slots = mutableListOf<Int>()
        hand.forEachIndexed { slot, card ->
            if (card != null) {
                cards.add(card)
                slots.add(slot)
            }
        }
        return CompactHand(cards, slots)
    }

    fun save(context: Context, board: List<PlacedCell?>, hand: List<CardNumbers?>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BOARD, encodeBoard(board))
            .putString(KEY_HAND, encodeHand(hand))
            .apply()
    }

    fun loadBoard(context: Context): List<PlacedCell?> =
        decodeBoard(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BOARD, null))

    fun loadHand(context: Context): List<CardNumbers?> =
        decodeHand(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HAND, null))

    fun hasSavedState(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY_BOARD)

    /**
     * Demo position reconstructed from the last match screenshot:
     * score 6:2 on the field, we hold onion / tiger / magic ball,
     * bottom-right cell is empty. Correct play: magic ball (5/5/5/5)
     * into the bottom-right cell captures the cucumber above it (5 > 3),
     * making the score 8:1 (the bunny stays: the unicorn is between it
     * and the bottom-right cell, so it is not adjacent).
     */
    fun demoBoard(): List<PlacedCell?> = listOf(
        PlacedCell(CardNumbers.of(1, 4, 1, 4), Owner.ME),      // frog
        PlacedCell(CardNumbers.of(3, 1, 2, 4), Owner.ME),      // bird
        PlacedCell(CardNumbers.of(1, 1, 3, 3), Owner.ME),      // clover
        PlacedCell(CardNumbers.of(2, 2, 4, 2), Owner.ME),      // broccoli
        PlacedCell(CardNumbers.of(5, 2, 1, 3), Owner.ME),      // slimes
        PlacedCell(CardNumbers.of(2, 3, 3, 2), Owner.ENEMY),   // cucumber
        PlacedCell(CardNumbers.of(3, 2, 4, 1), Owner.ENEMY),   // bunny with dice
        PlacedCell(CardNumbers.of(1, 2, 3, 2), Owner.ME),      // unicorn
        null                                                    // bottom-right: empty
    )

    fun demoHand(): List<CardNumbers?> = listOf(
        CardNumbers.of(2, 2, 2, 4), // onion
        CardNumbers.of(3, 2, 2, 1), // tiger
        CardNumbers.of(5, 5, 5, 5)  // magic ball
    )

    fun demoSeenEnemyCards(): List<CardNumbers> =
        demoBoard().filter { it?.owner == Owner.ENEMY }.map { it!!.numbers }
}

/**
 * Shared in-memory state between the capture service, the manual screen
 * and the overlay window. The overlay polls this object a few times a second.
 */
object CoachRuntime {
    @Volatile
    var recommendation: Recommendation? = null

    @Volatile
    var handCount: Int = 3

    @Volatile
    var handSlotOfIndex: List<Int> = listOf(0, 1, 2)

    @Volatile
    var titleText: String = "Т-тренер карт"

    @Volatile
    var bodyText: String = "Ожидаю экран матча…"

    @Volatile
    var detailText: String = ""

    @Volatile
    var ourTurn: Boolean? = null

    @Volatile
    var capturePaused: Boolean = false

    @Volatile
    var manualMode: Boolean = false

    @Volatile
    var lastLayout: LayoutConfig = LayoutConfig()

    /** Slot that should be highlighted for a hand index of the current recommendation. */
    fun slotFor(handIndex: Int): Int =
        handSlotOfIndex.getOrElse(handIndex) { handIndex }.coerceIn(0, 2)

    fun clearRecommendation() {
        recommendation = null
    }
}
