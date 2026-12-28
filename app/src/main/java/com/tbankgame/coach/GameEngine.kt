package com.tbankgame.coach

/**
 * Pure game logic for the 3x3 capture game shown in the screenshots.
 *
 * Rules taken from the in-game help ("О колоде и коллекции"):
 *  - Board is 3x3. Players alternate placing one card onto an empty cell.
 *  - At the start of the match each player gets 3 random cards from their
 *    own 8-card deck; after every played card they draw 1 more.
 *  - Each card has a number on every edge (top/right/bottom/left).
 *  - When you place a card, it captures an adjacent enemy card if YOUR
 *    number on the shared edge is STRICTLY greater than the enemy's.
 *  - A card that is already on the table does NOT capture a newly placed
 *    neighbour (verified on the screenshots: a stronger pre-existing
 *    neighbour does not flip the card that was just placed next to it).
 *  - The player owning more cells at the end wins.
 *
 * The engine evaluates every (hand card x empty cell) pair, simulates the
 * direct captures, then models the opponent's best reply with proxy cards
 * (cards we have already seen the opponent play + generic average/strong
 * cards) and penalises moves that let the opponent flip our cards next turn.
 * No Android dependencies here, so it is fully unit-testable on the JVM.
 */

/** Directions: 0 = top, 1 = right, 2 = bottom, 3 = left (clockwise). */
object Dir {
    const val TOP = 0
    const val RIGHT = 1
    const val BOTTOM = 2
    const val LEFT = 3

    /** Row delta for a direction. */
    fun dr(dir: Int): Int = when (dir) {
        TOP -> -1
        BOTTOM -> 1
        else -> 0
    }

    /** Column delta for a direction. */
    fun dc(dir: Int): Int = when (dir) {
        RIGHT -> 1
        LEFT -> -1
        else -> 0
    }

    fun opposite(dir: Int): Int = (dir + 2) % 4

    /** Russian word for "the enemy card is located in this direction from the placed card". */
    fun whereRu(dir: Int): String = when (dir) {
        TOP -> "сверху"
        RIGHT -> "справа"
        BOTTOM -> "снизу"
        else -> "слева"
    }

    /** Russian cell name, e.g. row 2 col 0 -> "низ-слева". */
    fun cellNameRu(row: Int, col: Int): String {
        val vertical = when (row) {
            0 -> "верх"
            1 -> "центр"
            else -> "низ"
        }
        val horizontal = when (col) {
            0 -> "слева"
            1 -> "по горизонтали"
            else -> "справа"
        }
        return if (row == 1 && col == 1) "центр поля" else "$vertical-$horizontal"
    }
}

data class CardNumbers(val top: Int, val right: Int, val bottom: Int, val left: Int) {
    fun edge(dir: Int): Int = when (dir) {
        Dir.TOP -> top
        Dir.RIGHT -> right
        Dir.BOTTOM -> bottom
        else -> left
    }

    fun sum(): Int = top + right + bottom + left

    /** Compact "top/right/bottom/left", e.g. "5/5/5/5". */
    fun signature(): String = "$top/$right/$bottom/$left"

    companion object {
        fun of(top: Int, right: Int, bottom: Int, left: Int) = CardNumbers(top, right, bottom, left)
    }
}

enum class Owner { ME, ENEMY }

data class PlacedCell(val numbers: CardNumbers, val owner: Owner)

/**
 * One fully evaluated move.
 * @param handIndex index inside the hand list given to the engine
 * @param handSlot  visual slot of the card on screen (0..2), used by the overlay.
 *                  Equals handIndex unless the capture path compacted the hand.
 */
data class Recommendation(
    val handIndex: Int,
    val handSlot: Int,
    val row: Int,
    val col: Int,
    val card: CardNumbers,
    val cardName: String,
    val captures: Int,
    val captureDescriptions: List<String>,
    val myCellsAfter: Int,
    val enemyCellsAfter: Int,
    val opponentBestReplyCaptures: Int,
    /** Directions (0..3) in which the placed card faces a still-empty cell. */
    val exposedDirections: List<Int> = emptyList(),
    /**
     * Exposed directions from which the opponent CAN capture the placed card
     * on the next move: some known/proxy enemy card placed into that empty
     * cell has a strictly greater facing edge than ours.
     */
    val vulnerableDirections: List<Int> = emptyList(),
    /** True when no known/proxy enemy card can knock this card out next move. */
    val safeAgainstKnown: Boolean = true,
    /**
     * True when the card cannot be knocked out by ANY card: either it has no
     * empty neighbouring cells at all, or every exposed edge is 5 (the maximum
     * edge value seen in the game, and capture requires strictly greater).
     */
    val fullySafe: Boolean = false,
    /** Smallest (our edge - best enemy threat) over exposed directions; 99 if none exposed. */
    val minSafetyMargin: Int = 99,
    val score: Double,
    val explanation: String,
    /** Top alternatives (shallow copies, their own alternatives are empty). */
    val alternatives: List<Recommendation> = emptyList()
)

object GameEngine {

    /** Generic opponent proxy cards used when their remaining hand is unknown. */
    private val PROXY_CARDS = listOf(
        CardNumbers.of(2, 2, 2, 2),
        CardNumbers.of(3, 2, 3, 2),
        CardNumbers.of(4, 3, 4, 3)
    )

    private fun idx(row: Int, col: Int) = row * 3 + col
    private fun inBoard(row: Int, col: Int) = row in 0..2 && col in 0..2

    fun countOwner(board: List<PlacedCell?>, owner: Owner): Int =
        board.count { it?.owner == owner }

    /**
     * Simulate placing [card] (owned by [owner]) at ([row],[col]).
     * Returns the resulting board and the indices of flipped enemy cells.
     * Only direct captures by the newly placed card are applied (see rules above).
     */
    fun simulate(
        board: List<PlacedCell?>,
        card: CardNumbers,
        row: Int,
        col: Int,
        owner: Owner
    ): Pair<List<PlacedCell?>, List<Int>> {
        val next = board.toMutableList()
        next[idx(row, col)] = PlacedCell(card, owner)
        val flipped = mutableListOf<Int>()
        for (dir in 0..3) {
            val nr = row + Dir.dr(dir)
            val nc = col + Dir.dc(dir)
            if (!inBoard(nr, nc)) continue
            val neighbour = next[idx(nr, nc)] ?: continue
            if (neighbour.owner == owner) continue
            if (card.edge(dir) > neighbour.numbers.edge(Dir.opposite(dir))) {
                next[idx(nr, nc)] = neighbour.copy(owner = owner)
                flipped.add(idx(nr, nc))
            }
        }
        return next to flipped
    }

    /**
     * How many of our cells can the opponent capture on their very next move?
     * Tries every empty cell with every proxy card (seen enemy cards + generics).
     */
    fun opponentBestReplyCaptures(
        boardAfterOurMove: List<PlacedCell?>,
        seenEnemyCards: List<CardNumbers>
    ): Int {
        val proxies = (seenEnemyCards + PROXY_CARDS).distinct()
        var best = 0
        for (r in 0..2) for (c in 0..2) {
            if (boardAfterOurMove[idx(r, c)] != null) continue
            for (proxy in proxies) {
                val (_, flipped) = simulate(boardAfterOurMove, proxy, r, c, Owner.ENEMY)
                if (flipped.size > best) best = flipped.size
            }
        }
        return best
    }

    /** Evaluate a single candidate move. */
    fun evaluate(
        board: List<PlacedCell?>,
        hand: List<CardNumbers>,
        seenEnemyCards: List<CardNumbers>,
        handIndex: Int,
        row: Int,
        col: Int
    ): Recommendation {
        val card = hand[handIndex]
        val (after, flipped) = simulate(board, card, row, col, Owner.ME)
        val myAfter = countOwner(after, Owner.ME)
        val enemyAfter = countOwner(after, Owner.ENEMY)
        val captures = flipped.size
        val boardFullAfter = after.all { it != null }

        val oppReply = if (boardFullAfter) 0 else opponentBestReplyCaptures(after, seenEnemyCards)

        var score = 0.0
        // 1) Material: every cell of ours vs theirs.
        score += (myAfter - enemyAfter) * 100.0
        // 2) Tempo: capturing now is doubly good - the card is removed and
        //    the cell can never be used against us.
        score += captures * 30.0
        // 3) Risk: do not hand the opponent a free multi-capture next turn.
        score -= oppReply * 70.0
        if (oppReply >= 2) score -= 60.0
        // 4) Game-over swing.
        if (boardFullAfter) {
            score += when {
                myAfter > enemyAfter -> 500.0
                myAfter < enemyAfter -> -500.0
                else -> 0.0
            }
        }
        // 5) SAFETY of the placed card - the user explicitly wants moves that
        //    cannot be knocked out. Look at every edge facing a still-empty
        //    cell: the opponent plays there next turn and captures us if any
        //    of their known/proxy cards has a greater facing edge.
        //    Corners normally win here: only 2 neighbours can be exposed,
        //    versus 3 on an edge cell and 4 in the centre.
        val threatCards = (seenEnemyCards + PROXY_CARDS).distinct()
        fun threatIntoUs(dir: Int): Int =
            threatCards.maxOfOrNull { it.edge(Dir.opposite(dir)) } ?: 0
        val exposedDirections = mutableListOf<Int>()
        val vulnerableDirections = mutableListOf<Int>()
        var minSafetyMargin = 99
        for (dir in 0..3) {
            val nr = row + Dir.dr(dir)
            val nc = col + Dir.dc(dir)
            if (!inBoard(nr, nc)) continue
            if (after[idx(nr, nc)] != null) continue
            exposedDirections.add(dir)
            val edge = card.edge(dir)
            // Defence value of a strong edge toward an empty cell.
            score += edge * 2.0
            val threat = threatIntoUs(dir)
            minSafetyMargin = minOf(minSafetyMargin, edge - threat)
            if (threat > edge) vulnerableDirections.add(dir)
        }
        val safeAgainstKnown = vulnerableDirections.isEmpty()
        val fullySafe = exposedDirections.isEmpty() ||
            exposedDirections.all { dir -> card.edge(dir) >= 5 }
        // Every exposed side is a door the opponent can attack through.
        score -= exposedDirections.size * 12.0
        // A door they can actually walk through next move is heavily punished:
        // prefer a safe non-capturing move over a capture that gets knocked out.
        score -= vulnerableDirections.size * 90.0
        if (safeAgainstKnown) {
            score += if (exposedDirections.isEmpty()) 80.0 else 60.0
        }
        if (fullySafe && exposedDirections.isNotEmpty()) score += 40.0
        if (exposedDirections.isNotEmpty()) {
            score += minSafetyMargin.coerceIn(-3, 3) * 4.0
        }
        // 6) Position micro-bonuses: centre touches 4 neighbours, corners are
        //    the easiest cells to defend (only 2 neighbours).
        score += when {
            row == 1 && col == 1 -> 3.0
            row != 1 && col != 1 -> 2.0
            else -> 1.0
        }
        // 7) Mild preference for developing strong cards now.
        score += card.sum() * 0.6

        val captureDescriptions = flipped.map { cellIdx ->
            val er = cellIdx / 3
            val ec = cellIdx % 3
            val dir = dirFromTo(row, col, er, ec)
            val victim = board[cellIdx]?.numbers
            val victimName = victim?.let { CardLibrary.nameFor(it) } ?: "карта соперника"
            "захватит «$victimName» ${Dir.whereRu(dir)} (число ${card.edge(dir)})"
        }

        val cardName = CardLibrary.nameFor(card)
        val cellName = Dir.cellNameRu(row, col)
        val explanation = buildString {
            append("Карта №${handIndex + 1} «$cardName» (${card.signature()}) → $cellName")
            if (captures > 0) {
                append(": ")
                append(captureDescriptions.joinToString("; "))
            } else {
                append(": захвата нет, клетка защищена числами ${card.signature()}")
            }
            append(". Счёт после хода: $myAfter:$enemyAfter")
            if (oppReply > 0 && !boardFullAfter) {
                append("; соперник следующим ходом может захватить: $oppReply")
            }
            // Safety verdict for the placed card itself.
            when {
                exposedDirections.isEmpty() ->
                    append(". Место полностью безопасное: пустых соседних клеток нет — выбить карту неоткуда")
                vulnerableDirections.isNotEmpty() -> {
                    val dir = vulnerableDirections.first()
                    append(
                        ". Осторожно: грань ${Dir.whereRu(dir)} открыта (ваше число ${card.edge(dir)}) — " +
                            "соперник может выбить карту с этого места"
                    )
                }
                fullySafe ->
                    append(". Место безопасное: все открытые грани — по 5, такую карту выбить нельзя")
                else ->
                    append(". Место безопасное: открытые грани закрыты сильными числами, выбить карту отсюда нельзя")
            }
        }

        return Recommendation(
            handIndex = handIndex,
            handSlot = handIndex,
            row = row,
            col = col,
            card = card,
            cardName = cardName,
            captures = captures,
            captureDescriptions = captureDescriptions,
            myCellsAfter = myAfter,
            enemyCellsAfter = enemyAfter,
            opponentBestReplyCaptures = oppReply,
            exposedDirections = exposedDirections.toList(),
            vulnerableDirections = vulnerableDirections.toList(),
            safeAgainstKnown = safeAgainstKnown,
            fullySafe = fullySafe,
            minSafetyMargin = minSafetyMargin,
            score = score,
            explanation = explanation
        )
    }

    private fun dirFromTo(fromRow: Int, fromCol: Int, toRow: Int, toCol: Int): Int {
        if (toRow == fromRow - 1) return Dir.TOP
        if (toRow == fromRow + 1) return Dir.BOTTOM
        if (toCol == fromCol + 1) return Dir.RIGHT
        return Dir.LEFT
    }

    /**
     * Recommend the best move for the player to move ("ME").
     * @param board 9 cells, null = empty
     * @param hand our cards in hand (1..3 usually)
     * @param seenEnemyCards numbers of cards the opponent has already played
     *                       (used as stronger opponent proxies)
     * @return best recommendation with top alternatives, or null if no move exists
     */
    fun recommend(
        board: List<PlacedCell?>,
        hand: List<CardNumbers>,
        seenEnemyCards: List<CardNumbers> = emptyList()
    ): Recommendation? {
        require(board.size == 9) { "board must contain exactly 9 cells" }
        if (hand.isEmpty()) return null
        val empties = (0..8).filter { board[it] == null }
        if (empties.isEmpty()) return null

        val all = mutableListOf<Recommendation>()
        for (hi in hand.indices) {
            for (cell in empties) {
                all.add(evaluate(board, hand, seenEnemyCards, hi, cell / 3, cell % 3))
            }
        }
        all.sortByDescending { it.score }
        val best = all.first()
        val alternatives = all.drop(1).take(2).map { it.copy(alternatives = emptyList()) }
        return best.copy(alternatives = alternatives)
    }
}
