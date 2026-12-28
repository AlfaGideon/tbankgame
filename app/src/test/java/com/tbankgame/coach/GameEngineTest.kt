package com.tbankgame.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameEngineTest {

    // Position from the match screenshot (score 6:2, bottom-right empty,
    // hand: onion / tiger / magic ball). Kept as a test fixture only.
    private fun screenshotBoard(): List<PlacedCell?> =
        ManualState.decodeBoard("B1414;B3124;B1133;B2242;B5213;R2332;R3241;B1232;.")

    private fun screenshotHand(): List<CardNumbers?> =
        ManualState.decodeHand("2224;3221;5555")

    private fun screenshotSeenEnemyCards(): List<CardNumbers> =
        screenshotBoard().filter { it?.owner == Owner.ENEMY }.map { it!!.numbers }

    /** Exact position from the last match screenshot (score 6:2, our turn). */
    @Test
    fun screenshotPositionRecommendsMagicBallInBottomRightCorner() {
        val board = screenshotBoard()
        val hand = screenshotHand().filterNotNull()
        val rec = GameEngine.recommend(board, hand, screenshotSeenEnemyCards())

        assertNotNull(rec)
        rec!!
        // Card #3 is the magic ball 5/5/5/5.
        assertEquals(2, rec.handIndex)
        assertEquals(CardNumbers.of(5, 5, 5, 5), rec.card)
        assertEquals(2, rec.row)
        assertEquals(2, rec.col)
        // Magic ball only touches the cucumber above it (5 > 3): the bunny
        // at bottom-left is NOT adjacent (the unicorn sits between them).
        assertEquals(1, rec.captures)
        assertEquals(8, rec.myCellsAfter)
        assertEquals(1, rec.enemyCellsAfter)
        assertTrue(rec.explanation.contains("Магический шар"))
    }

    @Test
    fun capturesPreferredOverNonCapturingMove() {
        // Enemy 2/2/2/2 in the centre. Our strong card 3/1/1/1 played below
        // the centre attacks upward with its top edge 3 > 2 and captures.
        val board = MutableList<PlacedCell?>(9) { null }
        board[4] = PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ENEMY)
        val hand = listOf(
            CardNumbers.of(1, 1, 1, 1),
            CardNumbers.of(3, 1, 1, 1)
        )
        val rec = GameEngine.recommend(board, hand)
        assertNotNull(rec)
        assertEquals(1, rec!!.handIndex)
        assertEquals(1, rec.captures)
        assertEquals(2, rec.row) // below the centre
        assertEquals(1, rec.col)
    }

    @Test
    fun equalEdgeDoesNotCapture() {
        // Strictly greater is required: 2 vs 2 must not flip.
        val board = MutableList<PlacedCell?>(9) { null }
        board[4] = PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ENEMY)
        val hand = listOf(CardNumbers.of(2, 1, 1, 1))
        val (_, flipped) = GameEngine.simulate(board, hand[0], 2, 1, Owner.ME)
        assertTrue(flipped.isEmpty())
    }

    @Test
    fun preExistingStrongerNeighbourDoesNotFlipNewCard() {
        // Rule verified on screenshots: our new card next to a stronger
        // enemy card stays ours (capture only happens for the placed card).
        val board = MutableList<PlacedCell?>(9) { null }
        board[1] = PlacedCell(CardNumbers.of(1, 4, 1, 4), Owner.ENEMY) // frog: bottom=1... use left-heavy below
        board[1] = PlacedCell(CardNumbers.of(3, 1, 4, 4), Owner.ENEMY) // bottom edge 4
        val hand = listOf(CardNumbers.of(3, 2, 4, 1)) // top edge 3 < 4
        val (after, flipped) = GameEngine.simulate(board, hand[0], 2, 1, Owner.ME)
        assertTrue(flipped.isEmpty())
        assertEquals(Owner.ME, after[7]?.owner)
    }

    @Test
    fun returnsNullWhenBoardFullOrHandEmpty() {
        val full = List(9) { PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ME) }
        assertNull(GameEngine.recommend(full, listOf(CardNumbers.of(5, 5, 5, 5))))
        assertNull(GameEngine.recommend(List(9) { null }, emptyList()))
    }

    @Test
    fun endgameLastCellPicksCapturingCard() {
        // Only bottom-right is empty. Neighbours: enemy above (bottom 2) and
        // enemy on the left (right 2). Magic ball captures both; onion
        // (top 2) captures neither (2 is not > 2) except left edge 4? No:
        // onion left=4 faces the board edge; its right=2 faces that enemy.
        val board = MutableList<PlacedCell?>(9) { PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ME) }
        board[5] = PlacedCell(CardNumbers.of(3, 1, 2, 4), Owner.ENEMY) // cucumber-like, top=2 facing our cell via bottom? placed above our cell
        board[7] = PlacedCell(CardNumbers.of(3, 2, 4, 1), Owner.ENEMY) // bunny-like, right=2
        board[8] = null
        val hand = listOf(
            CardNumbers.of(2, 2, 2, 4), // onion: top2 vs 2 no, left4 off-board, right off-board, bottom off-board... left faces bunny? bunny is left neighbour, onion left=4 > bunny right=2 -> captures 1
            CardNumbers.of(5, 5, 5, 5)  // magic ball: captures both
        )
        val rec = GameEngine.recommend(board, hand)
        assertNotNull(rec)
        assertEquals(1, rec!!.handIndex)
        assertEquals(2, rec.captures)
        assertEquals(2, rec.row)
        assertEquals(2, rec.col)
    }

    @Test
    fun opponentReplyIsDetectedAfterGreedyCapture() {
        // If we capture in the centre with a weak card, the opponent can
        // immediately flip several of ours with a strong proxy card.
        val board = MutableList<PlacedCell?>(9) { null }
        board[0] = PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ENEMY)
        board[1] = PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ME)
        board[3] = PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ME)
        val reply = GameEngine.opponentBestReplyCaptures(
            boardAfterOurMove = board,
            seenEnemyCards = listOf(CardNumbers.of(4, 3, 4, 3))
        )
        assertTrue("expected opponent reply >= 1, was $reply", reply >= 1)
    }

    @Test
    fun knownCardNamesFromScreenshots() {
        assertEquals("Магический шар", CardLibrary.nameFor(CardNumbers.of(5, 5, 5, 5)))
        assertEquals("Клевер", CardLibrary.nameFor(CardNumbers.of(1, 1, 3, 3)))
        assertEquals("Лук", CardLibrary.nameFor(CardNumbers.of(2, 2, 2, 4)))
        assertEquals("карта 9/9/9/9", CardLibrary.nameFor(CardNumbers.of(9, 9, 9, 9)))
    }

    @Test
    fun firstMoveOnEmptyBoardPicksSafeCardInCorner() {
        // We move first on an empty board. The 4/4/4/4 card in a corner has
        // only two exposed neighbours and every exposed edge is too strong
        // for any known/proxy enemy card to knock it out next move.
        val board = List<PlacedCell?>(9) { null }
        val hand = listOf(
            CardNumbers.of(1, 1, 1, 1),
            CardNumbers.of(2, 2, 2, 2),
            CardNumbers.of(4, 4, 4, 4)
        )
        val rec = GameEngine.recommend(board, hand)
        assertNotNull(rec)
        rec!!
        assertEquals(2, rec.handIndex)
        assertEquals(0, rec.captures)
        assertTrue(rec.safeAgainstKnown)
        assertTrue("vulnerable: ${rec.vulnerableDirections}", rec.vulnerableDirections.isEmpty())
        assertEquals(2, rec.exposedDirections.size)
        assertTrue(
            "expected a corner, was row=${rec.row} col=${rec.col}",
            rec.row != 1 && rec.col != 1
        )
        assertTrue(rec.explanation.contains("безопасное"))
    }

    @Test
    fun safeMovePreferredOverUnsafeCapture() {
        // Greedy capture of the centre with the weak-edged card would be
        // knocked out immediately. Instead the engine keeps the strong card
        // in a safe corner where no exposed edge can be beaten.
        val board = MutableList<PlacedCell?>(9) { null }
        board[4] = PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ENEMY)
        val hand = listOf(
            CardNumbers.of(3, 1, 1, 1), // captures centre from below, then gets knocked out
            // Strong card: every capturing placement exposes a weak edge,
            // but the bottom-right corner (top=4, left=4) is fully safe.
            CardNumbers.of(4, 1, 1, 4)
        )
        val rec = GameEngine.recommend(
            board, hand,
            seenEnemyCards = listOf(CardNumbers.of(2, 2, 2, 2))
        )
        assertNotNull(rec)
        rec!!
        assertEquals(1, rec.handIndex)
        assertEquals(0, rec.captures)
        assertEquals(2, rec.row)
        assertEquals(2, rec.col)
        assertTrue(rec.safeAgainstKnown)
        assertTrue(rec.vulnerableDirections.isEmpty())
    }

    @Test
    fun winningMoveIsFullySafeWithNoExposedNeighbours() {
        val rec = GameEngine.recommend(
            screenshotBoard(),
            screenshotHand().filterNotNull(),
            screenshotSeenEnemyCards()
        )
        assertNotNull(rec)
        rec!!
        // Bottom-right corner: neighbours are the captured cucumber above
        // and our own unicorn on the left - nothing empty to attack from.
        assertTrue(rec.exposedDirections.isEmpty())
        assertTrue(rec.safeAgainstKnown)
        assertTrue(rec.fullySafe)
        assertEquals(99, rec.minSafetyMargin)
    }

    @Test
    fun manualEncodingRoundTrip() {
        val board = screenshotBoard()
        val encoded = ManualState.encodeBoard(board)
        val decoded = ManualState.decodeBoard(encoded)
        assertEquals(board, decoded)

        val hand = screenshotHand()
        assertEquals(hand, ManualState.decodeHand(ManualState.encodeHand(hand)))
    }
}
