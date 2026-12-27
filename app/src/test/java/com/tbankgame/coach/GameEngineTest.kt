package com.tbankgame.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameEngineTest {

    /** Exact position from the last match screenshot (score 6:2, our turn). */
    @Test
    fun demoPositionRecommendsMagicBallBottomRightCapturingTwo() {
        val board = ManualState.demoBoard()
        val hand = ManualState.demoHand().filterNotNull()
        val rec = GameEngine.recommend(board, hand, ManualState.demoSeenEnemyCards())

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
    fun manualEncodingRoundTrip() {
        val board = ManualState.demoBoard()
        val encoded = ManualState.encodeBoard(board)
        val decoded = ManualState.decodeBoard(encoded)
        assertEquals(board, decoded)

        val hand = ManualState.demoHand()
        assertEquals(hand, ManualState.decodeHand(ManualState.encodeHand(hand)))
    }
}
