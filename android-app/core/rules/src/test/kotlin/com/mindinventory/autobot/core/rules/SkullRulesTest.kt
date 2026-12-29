package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkullRulesTest {
    private val geometry = BoardGeometry(8, 6)
    private fun path(vararg at: Pair<Int, Int>) = at.map { (r, c) -> BoxId(r, c) }

    /** Skull and the boxes it opened, in three matches of 2026-12-28. */
    private val recorded = mapOf(
        BoxId(3, 1) to path(2 to 1, 1 to 1, 1 to 0, 2 to 0),
        BoxId(4, 4) to path(4 to 3, 5 to 3, 5 to 4),
        BoxId(2, 3) to path(1 to 3, 1 to 4, 2 to 4, 3 to 4),
        BoxId(1, 2) to path(2 to 2, 3 to 2, 3 to 1, 3 to 0),
        BoxId(6, 0) to path(6 to 1, 5 to 1, 5 to 2, 6 to 2),
        BoxId(2, 1) to path(2 to 2, 2 to 3, 2 to 4, 1 to 4),
        BoxId(4, 3) to path(4 to 2, 4 to 1, 5 to 1, 5 to 0),
    )

    @Test fun recordedWaysArePossible() {
        for ((skull, boxes) in recorded) {
            val ways = SkullRules.ways(geometry, skull).filter { it.boxes == boxes }
            assertTrue("$skull", ways.isNotEmpty())
            // Between the boxes and out at the edge; the line beside the skull stays.
            for (way in ways) {
                assertEquals(boxes.size, way.lines.size)
                assertTrue(way.lines.none { it in geometry.edgesOf(skull) })
            }
        }
    }

    /** 2026-12-28 18:00:43: the skull at (2,1) opened three boxes of the opponent and one of the bot, 47-72 to 42-60. */
    @Test fun boxesOnTheWayLoseOwnerAndPoints() {
        val rows = listOf(1, 3, 2, 1, 3, 1, 2)
        val cols = listOf(1, 2, 3, 1, 2)
        val boxes = recorded.getValue(BoxId(2, 1))
        val state = BoardState(
            geometry, geometry.allEdges().toSet(), geometry.allBoxes().associateWith { if (it.row == 2) Player.OPPONENT else Player.ME },
            values = geometry.allBoxes().associateWith { rows[it.row] + cols[it.col] },
        )
        val after = CardRules.erase(state, SkullRules.ways(geometry, BoxId(2, 1)).first { it.boxes == boxes }.lines)
        assertEquals(boxes.toSet(), state.owners.keys - after.owners.keys)
        assertEquals(5, state.score(Player.ME) - after.score(Player.ME))
        assertEquals(12, state.score(Player.OPPONENT) - after.score(Player.OPPONENT))
    }

    @Test fun waysAreShortAndLeaveTheBoard() {
        for (skull in geometry.allBoxes()) for (way in SkullRules.ways(geometry, skull)) {
            assertTrue(way.boxes.size in 3..4)
            assertTrue(skull !in way.boxes && way.boxes.toSet().size == way.boxes.size)
            assertEquals(1, way.lines.count { geometry.boxesOf(it).size == 1 })
        }
    }

    @Test fun aSkullIsWorthTheAverageWay() {
        val skull = BoxId(3, 2)
        val state = BoardState(
            geometry, values = geometry.allBoxes().associateWith { 4 }, specials = listOf(SpecialElement(SpecialType.SKULL, skull)),
        )
        val priced = SkullRules.priced(state)
        assertTrue("${priced.pointsOf(skull)}", priced.pointsOf(skull) in 4 + 3 * 4..4 + 4 * 4)
        assertEquals(state.values - skull, priced.values - skull)
        // A shield protects a box (2026-12-28 18:06:30: it broke, and the score stayed 5-48).
        assertEquals(state.values, SkullRules.priced(state.copy(shielded = geometry.allBoxes().toSet() - skull)).values)
        val none = state.copy(specials = emptyList())
        assertEquals(none, SkullRules.priced(none))
    }
}
