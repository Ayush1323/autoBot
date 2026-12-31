package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Dice
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Las Vegas arena, where the dice decide which lines may be drawn. */
class DiceTest {
    private val across = Edge(Orientation.HORIZONTAL, 0, 0)

    private fun turn(
        roll: Int?, lines: Set<Edge> = emptySet(), owners: Map<BoxId, Player> = emptyMap(), values: Map<BoxId, Int> = emptyMap(),
        screen: ScreenState = ScreenState.PLAYER_TURN,
    ) = obs(screen, lines, owners = owners).let {
        it.copy(board = it.board!!.copy(dice = true, roll = roll, values = values))
    }

    private fun Harness.playAllowedLines() {
        engine.choose = { s -> s.geometry.allEdges().first { it !in s.occupied && it.orientation == Dice.allowed(s.roll!!) } }
    }

    @Test fun waitsForTheDiceThenPlaysWithTheirNumber() = runTest {
        val h = Harness(this)
        h.playAllowedLines()
        h.adapter.current = turn(null)
        h.start()
        h.advance(20_000)
        assertTrue(h.sent.isEmpty())
        assertEquals(0, h.engine.calls)
        var seen: BoardState? = null
        h.engine.choose = { s -> seen = s; across }
        val box = BoxId(2, 2)
        h.adapter.current = turn(4, GEOMETRY.edgesOf(box).toSet(), mapOf(box to Player.OPPONENT), mapOf(box to 5))
        h.advance(3_000)
        assertEquals(across, h.sent.first().move)
        assertEquals(4, seen!!.roll)
        assertEquals(-5, seen!!.lead(Player.ME))
        h.end()
    }

    /** On 2026-12-29 the dice fell again while a move was chosen. */
    @Test fun aNewRollDuringTheSearchCallsForANewSearch() = runTest {
        val h = Harness(this)
        h.playAllowedLines()
        h.adapter.current = turn(2)
        h.engine.during = { h.adapter.current = turn(3) }
        h.start()
        h.advance(4_000)
        assertTrue(h.sent.isNotEmpty())
        assertTrue(h.sent.all { it.move.orientation == Orientation.VERTICAL })
        h.end()
    }

    /** The board turns dark with the turn, so the line itself may never be seen. */
    @Test fun theOpponentsTurnConfirmsTheMove() = runTest {
        val h = Harness(this)
        h.playAllowedLines()
        h.adapter.current = turn(2)
        h.adapter.onExecute = {
            h.adapter.current = obs(ScreenState.OPPONENT_TURN)
            ExecuteResult.Sent
        }
        h.start()
        h.advance(4_000)
        assertEquals(1, h.status.movesMade)
        assertEquals(0, h.status.errors)
        h.end()
    }

    /** Something covers the dice: the glow would look like drawn lines. */
    @Test fun aBoardWithoutItsDiceIsNotTrusted() = runTest {
        val h = Harness(this, SessionConfig(acceptChangedBoardAfter = 3))
        h.playAllowedLines()
        h.adapter.current = turn(2)
        h.adapter.onExecute = {
            h.adapter.current = myTurn(GEOMETRY.allEdges().filter { it.orientation == Orientation.HORIZONTAL }.toSet())
            ExecuteResult.Sent
        }
        h.start()
        h.advance(30_000)
        assertEquals(1, h.sent.size)
        assertEquals(0, h.status.movesMade)
        h.end()
    }

    /** The last box counts the number of its roll although its color was never seen. Mine: 3 + 5, theirs: 7 boxes with 1. */
    @Test fun theLastBoxCountsItsNumber() = runTest {
        val h = Harness(this)
        val last = Edge(Orientation.VERTICAL, 0, 0)
        val mine = BoxId(1, 1)
        val owners = GEOMETRY.allBoxes().filter { it != BoxId(0, 0) }.associateWith { if (it == mine) Player.ME else Player.OPPONENT }
        val values = owners.mapValues { if (it.value == Player.ME) 3 else 1 }
        val lines = GEOMETRY.allEdges().toSet() - last
        h.engine.choose = { last }
        h.adapter.current = turn(5, lines, owners, values)
        h.adapter.onExecute = {
            h.adapter.current = turn(null, lines + last, owners, values)
            ExecuteResult.Sent
        }
        h.start()
        h.advance(4_000)
        h.adapter.current = obs(ScreenState.MATCH_RESULT)
        h.advance(4_000)
        // 3 + 5 against 7.
        assertEquals(MatchOutcome.WIN, h.log.matches.single().outcome)
    }
}
