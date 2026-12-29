package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import kotlin.math.roundToInt

/**
 * The skulls of the Mexico arena, as recorded in a match (docs/SPECIAL_MECHANICS.md). Who closes a box with a skull gets the box as usual.
 * Then a way of three or four boxes, from a neighbor of the skull to the edge of the board, loses the lines that it crosses, and
 * with them the owners of its boxes. The same player goes on, and can take the boxes on the way one after the other. Which way it is cannot be
 * foreseen; here all are taken as equally likely. A shielded box on the way only loses its shield.
 */
object SkullRules {
    /** Boxes from a neighbor of the skull on, and the lines crossed: those between them and the last one on the edge of the board. */
    data class Way(val boxes: List<BoxId>, val lines: Set<Edge>)

    private val LENGTHS = 3..4

    fun ways(geometry: BoardGeometry, skull: BoxId): List<Way> {
        val found = ArrayList<Way>()
        fun go(boxes: List<BoxId>, lines: Set<Edge>) {
            for (e in geometry.edgesOf(boxes.last())) {
                if (e in lines) continue
                val next = geometry.boxesOf(e).firstOrNull { it != boxes.last() }
                if (next == null) {
                    if (boxes.size in LENGTHS) found.add(Way(boxes, lines + e))
                } else if (next != skull && next !in boxes && boxes.size < LENGTHS.last) {
                    go(boxes + next, lines + e)
                }
            }
        }
        for (e in geometry.edgesOf(skull)) geometry.boxesOf(e).firstOrNull { it != skull }?.let { go(listOf(it), emptySet()) }
        return found
    }

    /**
     * [state] with the points that a skull is worth beyond its box added to it: the average way. Its boxes are opened, and the
     * same player then takes them: twice their points for a box of the other player, nothing for an own one, so their points on average.
     * Open boxes count the same, because most are closed before the skulls are; counting them for half was weaker in duels (154-84 instead of 162-78).
     */
    fun priced(state: BoardState): BoardState {
        val skulls = state.skulls
        if (skulls.isEmpty()) return state
        val extra = skulls.associateWith { skull ->
            val ways = ways(state.geometry, skull)
            if (ways.isEmpty()) 0.0 else ways.sumOf { way ->
                way.boxes.filter { it !in state.shielded }.sumOf(state::pointsOf)
            }.toDouble() / ways.size
        }
        return state.copy(values = state.values + extra.mapValues { (box, points) -> state.pointsOf(box) + points.roundToInt() })
    }
}
