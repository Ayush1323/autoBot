package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.CardSlot
import com.mindinventory.autobot.core.models.CardState
import com.mindinventory.autobot.core.models.CardTable
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.PixelPoint
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.models.ScreenState
import com.mindinventory.autobot.core.rules.CardRules
import com.mindinventory.autobot.core.models.BoardState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardTest {
    private val board = BoardGeometry(8, 6)
    private val center = BoxId(2, 2)
    private val cross = listOf(center, BoxId(1, 2), BoxId(3, 2), BoxId(2, 1), BoxId(2, 3))
    private val owners = cross.associateWith { Player.OPPONENT }
    private val lines: Set<Edge> = cross.flatMap(board::edgesOf).toSet()
    private val config = SessionConfig(useCards = true, acceptChangedBoardAfter = 3)

    private fun table(state: CardState, card: PowerCard?) = CardTable(own = listOf(CardSlot(state, card, PixelPoint(1f, 1f))))
    private val ready = table(CardState.READY, PowerCard.SOLDIER)
    private val used = table(CardState.USED, null)

    private fun turn(lines: Set<Edge>, owners: Map<BoxId, Player>, cards: CardTable) =
        obs(ScreenState.PLAYER_TURN, lines, owners = owners, geometry = board).copy(cards = cards)

    @Test fun usesTheCardOnceAndPlaysOn() = runTest {
        val h = Harness(this, config)
        h.adapter.current = turn(lines, owners, ready)
        h.adapter.onCard = {
            val after = CardRules.blast(BoardState(board, lines, owners), center)
            h.adapter.current = turn(after.occupied, after.owners, used)
            ExecuteResult.Sent
        }
        h.registerMoves()
        h.start()
        h.advance(6_000)
        assertEquals(listOf(PowerCard.SOLDIER to center), h.adapter.cardsPlayed)
        assertEquals(1, h.status.cardsUsed)
        assertEquals(0, h.status.errors)
        assertTrue("goes on with a line", h.sent.isNotEmpty())
        h.end()
    }

    @Test fun aCardWithoutEffectIsGivenUp() = runTest {
        val h = Harness(this, config)
        h.adapter.current = turn(lines, owners, ready)
        h.start()
        h.advance(40_000)
        assertEquals(2, h.adapter.cardsPlayed.size)
        assertEquals(0, h.status.cardsUsed)
        assertTrue("goes on with a line", h.sent.isNotEmpty())
        h.end()
    }

    /** A line beside the box blinks; on 2026-12-25 this was taken for the effect of the card. */
    @Test fun aBlinkingLineIsNotTheEffectOfTheCard() = runTest {
        val h = Harness(this, config)
        h.adapter.current = turn(lines, owners, ready)
        h.adapter.onCard = {
            h.adapter.current = turn(lines - board.edgesOf(center).first(), owners, ready)
            ExecuteResult.Sent
        }
        h.start()
        h.advance(20_000)
        assertEquals(0, h.status.cardsUsed)
        h.end()
    }

    @Test fun aRejectedCardDoesNotStopTheMatch() = runTest {
        val h = Harness(this, config)
        h.adapter.current = turn(lines, owners, ready)
        h.adapter.onCard = { ExecuteResult.Rejected("The card is not ready") }
        h.start()
        h.advance(10_000)
        assertEquals(2, h.adapter.cardsPlayed.size)
        assertTrue(h.sent.isNotEmpty())
        h.end()
    }

    /** The phoenix is recognized only while it is lit, in the opponent's turn. */
    @Test fun theOpponentsPhoenixIsRememberedUntilItIsUsed() = runTest {
        val h = Harness(this, config)
        val seen = ArrayList<BoardState>()
        h.engine.choose = { s -> seen += s; s.geometry.allEdges().first { it !in s.occupied } }
        fun cards(state: CardState, card: PowerCard?) =
            CardTable(opponent = listOf(CardSlot(state, card, PixelPoint(1f, 1f)), CardSlot(CardState.OTHER, null, PixelPoint(2f, 1f))))
        val mine = cross.associateWith { Player.ME }

        h.adapter.current = obs(ScreenState.OPPONENT_TURN, lines, owners = mine, geometry = board)
            .copy(cards = cards(CardState.READY, PowerCard.PHOENIX))
        h.start()
        h.advance(2_000)
        h.adapter.current = turn(lines, mine, cards(CardState.WAITING, null))
        h.advance(3_000)
        assertEquals(BoardState.PHOENIX_OPENS, seen.last().opponentOpens)
        assertEquals("a small lead is not safe while the opponent has cards", 0, seen.last().lead(Player.ME))

        h.adapter.current = turn(lines + seen.last().geometry.allEdges().first { it !in lines }, mine, cards(CardState.USED, null))
        h.advance(6_000)
        assertEquals(0, seen.last().opponentOpens)
        assertEquals(1, seen.last().lead(Player.ME))
        h.end()
    }

    @Test fun cardsStayUntouchedWhenSwitchedOff() = runTest {
        val h = Harness(this, config.copy(useCards = false))
        h.adapter.current = turn(lines, owners, ready)
        h.start()
        h.advance(5_000)
        assertTrue(h.adapter.cardsPlayed.isEmpty())
        assertTrue(h.sent.isNotEmpty())
        h.end()
    }

    @Test fun cardsWaitForTheOwnTurn() = runTest {
        val h = Harness(this, config)
        h.adapter.current = turn(lines, owners, ready).let { it.copy(screen = it.screen.copy(state = ScreenState.OPPONENT_TURN)) }
        h.start()
        h.advance(5_000)
        assertTrue(h.adapter.cardsPlayed.isEmpty())
        h.end()
    }

    /** A match on several boards: the second one is played on, and the points of the first still count. */
    @Test fun theNextBoardOfAMatchIsPlayed() = runTest {
        val h = Harness(this, SessionConfig(acceptChangedBoardAfter = 3, boardsBeforeLast = setOf(2)))
        val states = mutableListOf<BoardState>()
        h.engine.choose = { state -> states += state; state.geometry.allEdges().first { it !in state.occupied } }
        val won = GEOMETRY.allBoxes().associateWith { Player.ME }
        h.adapter.current = obs(ScreenState.OPPONENT_TURN, GEOMETRY.allEdges().toSet(), owners = won)
        h.start()
        h.advance(2_000)
        h.registerMoves()
        h.adapter.current = obs(ScreenState.PLAYER_TURN, emptySet(), geometry = board)
        h.advance(8_000)
        assertEquals(1, h.sent.size)
        assertEquals(4, states.last().headStart)
        assertTrue(states.last().lastBoard)
        assertEquals(0, h.status.errors)
        h.adapter.current = obs(ScreenState.MATCH_RESULT)
        h.advance(2_000)
        assertEquals("one match, not two", 1, h.log.matches.size)
        h.end()
    }
}
