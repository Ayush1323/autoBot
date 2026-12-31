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
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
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

    /** Boxes of the player, because cards wait while most boxes are open. */
    private val far = board.allBoxes().filter { it.row == 0 || it.row >= 5 }.drop(1)
    private val owners = cross.associateWith { Player.OPPONENT } + far.associateWith { Player.ME }
    private val lines: Set<Edge> = owners.keys.flatMap(board::edgesOf).toSet()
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

    /** The black fox closes the column below a box of the top row; seen by the boxes, before the card turns grey. */
    @Test fun aFoxIsUsedAndItsEffectSeen() = runTest {
        val h = Harness(this, config)
        val mine = board.allBoxes().filter { it.row == 0 }.associateWith { Player.ME }
        val theirs = board.allBoxes().filter { it.row > 0 && it.col < 2 }.associateWith { Player.OPPONENT }
        val drawn = (mine + theirs).keys.flatMap(board::edgesOf).toSet()
        h.adapter.current = turn(drawn, mine + theirs, table(CardState.READY, PowerCard.BLACK_FOX))
        h.adapter.onCard = {
            val after = CardRules.run(BoardState(board, drawn, mine + theirs), PowerCard.BLACK_FOX, h.adapter.cardsPlayed.last().second)
            h.adapter.current = turn(after.occupied, after.owners, table(CardState.OTHER, null))
            ExecuteResult.Sent
        }
        h.registerMoves()
        h.start()
        h.advance(6_000)
        assertEquals(listOf(PowerCard.BLACK_FOX), h.adapter.cardsPlayed.map { it.first })
        assertEquals(0, h.adapter.cardsPlayed.single().second.row)
        assertEquals(1, h.status.cardsUsed)
        assertEquals(0, h.status.errors)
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

    /** One wrong reading, for example while something flies over the box, does not change what it is worth. */
    @Test fun thePointsOfTheBoxesReachTheEngine() = runTest {
        val h = Harness(this, config)
        val seen = ArrayList<BoardState>()
        h.engine.choose = { s -> seen += s; s.geometry.allEdges().first { it !in s.occupied } }
        fun reading(state: ScreenState, values: Map<BoxId, Int>, lines: Set<Edge> = this@CardTest.lines) =
            obs(state, lines, geometry = board).let { it.copy(board = it.board!!.copy(values = values)) }
        h.adapter.current = reading(ScreenState.OPPONENT_TURN, mapOf(center to -1, BoxId(0, 0) to 4))
        h.start()
        h.advance(3_000)
        h.adapter.current = reading(ScreenState.PLAYER_TURN, mapOf(center to 3))
        h.advance(2_000)
        assertEquals(-1, seen.last().pointsOf(center))
        assertEquals("remembered while it is covered", 4, seen.last().pointsOf(BoxId(0, 0)))
        assertEquals("not read", 1, seen.last().pointsOf(BoxId(0, 1)))
        h.end()
    }

    /**
     * The Mexico arena: closing a box with a skull changes the numbers, which counts after two equal readings. The score stays, but a
     * box that is lost later costs what it is worth then: on 2026-12-28 at 18:54 a blue bull took 56 to 41, by the numbers of that moment.
     */
    @Test fun theScoreStaysWhenTheNumbersChange() = runTest {
        val h = Harness(this, config)
        val seen = ArrayList<BoardState>()
        h.engine.choose = { s -> seen += s; s.geometry.allEdges().first { it !in s.occupied } }
        val open = BoxId(0, 0)
        val skull = SpecialElement(SpecialType.SKULL, BoxId(3, 4))
        fun reading(state: ScreenState, points: Int, lines: Set<Edge> = this@CardTest.lines) = obs(state, lines, geometry = board).let {
            val owners = if (lines.containsAll(board.edgesOf(center))) mapOf(center to Player.ME) else emptyMap()
            it.copy(board = it.board!!.copy(values = mapOf(open to points, center to points), specials = listOf(skull), owners = owners))
        }
        h.adapter.onExecute = { move ->
            h.adapter.current = reading(ScreenState.OPPONENT_TURN, 5, lines + move)
            ExecuteResult.Sent
        }
        h.adapter.current = reading(ScreenState.OPPONENT_TURN, 2)
        h.start()
        h.advance(3_000)
        h.adapter.current = reading(ScreenState.OPPONENT_TURN, 5)
        h.advance(2_000)
        h.adapter.current = reading(ScreenState.PLAYER_TURN, 5)
        h.advance(2_000)
        assertEquals(listOf(skull), seen.last().specials)
        assertEquals("open", 5, seen.last().pointsOf(open))
        assertEquals("closed", 5, seen.last().pointsOf(center))
        assertEquals("closed when it was worth 2", 2, seen.last().lead(Player.ME))
        h.adapter.current = reading(ScreenState.OPPONENT_TURN, 5, lines - board.edgesOf(center))
        h.advance(3_000)
        h.adapter.current = reading(ScreenState.PLAYER_TURN, 5, lines - board.edgesOf(center))
        h.advance(2_000)
        assertEquals("lost when it was worth 5", -3, seen.last().lead(Player.ME))
        h.end()
    }

    /** After a skull is closed the game takes no input for a while, although the board looks ready. */
    @Test fun waitsAfterClosingASkull() = runTest {
        fun gap(specials: List<SpecialElement>): Long {
            val h = Harness(this, config.copy(skullMillis = 9_000))
            fun with(o: Observation) = o.copy(board = o.board!!.copy(specials = specials))
            var lines = GEOMETRY.allEdges().toSet() - edges(0, 1, 4)
            h.adapter.current = with(myTurn(lines))
            h.adapter.onExecute = { move ->
                lines = lines + move
                h.adapter.current = with(myTurn(lines))
                ExecuteResult.Sent
            }
            h.start()
            h.advance(25_000)
            h.end()
            return h.sent[1].atMillis - h.sent[0].atMillis
        }
        val closed = GEOMETRY.boxesOf(GEOMETRY.edgeAt(0)).first()
        val lacking = GEOMETRY.edgesOf(closed).filter { it in edges(0, 1, 4) }
        assertEquals("the first line closes it", listOf(GEOMETRY.edgeAt(0)), lacking)
        assertTrue(gap(emptyList()) < 9_000)
        assertTrue(gap(listOf(SpecialElement(SpecialType.SKULL, closed))) >= 9_000)
        assertTrue("another box", gap(listOf(SpecialElement(SpecialType.SKULL, BoxId(1, 1)))) < 9_000)
    }

    /** Boxes under a shield count for their owner. In the match of 2026-12-28 14:23 the game showed 41 - 41 and the bot counted 41 - 0. */
    @Test fun shieldedBoxesKeepTheirOwner() = runTest {
        val h = Harness(this, config)
        val seen = ArrayList<BoardState>()
        h.engine.choose = { s -> seen += s; s.geometry.allEdges().first { it !in s.occupied } }
        val owners = cross.associateWith { if (it == cross[1]) Player.ME else Player.OPPONENT }
        h.adapter.current = obs(ScreenState.PLAYER_TURN, lines, owners = owners, geometry = board)
            .let { it.copy(board = it.board!!.copy(shielded = cross.toSet())) }
        h.start()
        h.advance(3_000)
        assertEquals(owners, seen.last().owners)
        assertEquals(cross.toSet(), seen.last().shielded)
        h.end()
    }

    /** What was seen in one match says nothing about the next. */
    @Test fun nothingIsCarriedOverToTheNextMatch() = runTest {
        val h = Harness(this, config.copy(stayForNextMatch = true))
        val seen = ArrayList<BoardState>()
        h.engine.choose = { s -> seen += s; s.geometry.allEdges().first { it !in s.occupied } }
        val phoenix = CardTable(opponent = listOf(CardSlot(CardState.READY, PowerCard.PHOENIX, PixelPoint(1f, 1f))))
        h.adapter.current = obs(ScreenState.OPPONENT_TURN, lines, geometry = board)
            .let { it.copy(board = it.board!!.copy(values = mapOf(center to 4)), cards = phoenix) }
        h.start()
        h.advance(2_000)
        h.adapter.current = obs(ScreenState.MATCH_RESULT)
        h.advance(2_000)
        h.adapter.current = obs(ScreenState.PLAYER_TURN, emptySet(), geometry = board)
        h.advance(3_000)
        assertEquals(0, seen.last().opponentOpens)
        assertTrue(seen.last().values.isEmpty())
        h.end()
    }
}
