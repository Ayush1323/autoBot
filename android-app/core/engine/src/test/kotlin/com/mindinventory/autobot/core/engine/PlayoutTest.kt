package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Orientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlayoutTest {
    /** Without safe moves, open boxes and joints there is nothing random left, so the value must be exact. */
    @Test fun chainsAndLoopsAreValuedExactly() {
        val geometry = BoardGeometry(8, 6)
        val random = Random(5)
        val loony = LoonyEndgame()
        var checked = 0
        var loops = 0
        repeat(4000) {
            var state = BoardState(geometry)
            val p = Position(state)
            for (e in (0 until p.edgeCount).shuffled(random)) if (p.isSafe(e)) {
                p.draw(e)
                state = state.copy(occupied = state.occupied + geometry.edgeAt(e))
            }
            if (p.sideCounts[2] + p.sideCounts[4] != p.boxCount) return@repeat
            val structures = structuresOf(p)
            loops += structures.count { it.kind == StructureKind.LOOP }
            assertEquals("${state.occupied}", loony.value(p, structures), Playout(p).run(random))
            checked++
        }
        assertTrue("$checked positions, $loops loops", checked > 50 && loops > 20)
    }

    /** Two chains of five: whoever opens one gives control away, unless a card opens them. */
    @Test fun cardsDecideTheChains() {
        val g = BoardGeometry(3, 6)
        val position = Position(BoardState(g, g.allEdges().filter { it.orientation == Orientation.HORIZONTAL }.toSet()))
        val playout = Playout(position)
        val plain = playout.run(Random(1))
        assertTrue("the player to open loses", plain < 0)
        assertEquals("takes both chains", 10, playout.run(Random(1), opens = 3))
        assertEquals("the other one takes both", -10, playout.run(Random(1), opens = -3))
        assertTrue("one is worth less than three", playout.run(Random(1), opens = 1) in plain..10)
    }

    @Test fun leavesThePositionUnchanged() {
        val random = Random(6)
        repeat(300) {
            val state = randomState(BoardGeometry(8, 6), random.nextInt(1, 83), random)
            val p = Position(state)
            val hash = p.hash
            val sides = p.sides.toList()
            Playout(p).run(random)
            assertEquals(hash, p.hash)
            assertEquals(sides, p.sides.toList())
        }
    }

    /** Nobody can win more points than there are. */
    @Test fun resultIsWithinTheRemainingPoints() {
        val random = Random(7)
        repeat(2000) {
            val state = withGifts(randomState(BoardGeometry(8, 6), random.nextInt(0, 83), random), 0.15, random)
            val p = Position(state)
            val left = (0 until p.boxCount).filter { p.sides[it] < 4 }.sumOf { p.points[it] }
            val value = Playout(p).run(random)
            assertTrue("$value of $left", kotlin.math.abs(value) <= left)
        }
    }
}
