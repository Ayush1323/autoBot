package com.mindinventory.autobot.core.models

enum class Orientation { HORIZONTAL, VERTICAL }

enum class Player {
    ME, OPPONENT;

    fun other(): Player = if (this == ME) OPPONENT else ME
}

/**
 * HORIZONTAL (row, col) joins dot (row, col) to dot (row, col + 1).
 * VERTICAL (row, col) joins dot (row, col) to dot (row + 1, col).
 */
data class Edge(val orientation: Orientation, val row: Int, val col: Int)

data class BoxId(val row: Int, val col: Int)

/** Board size in dots. The reference game is about 8 rows by 6 columns (7 x 5 boxes). */
data class BoardGeometry(val dotRows: Int, val dotCols: Int) {
    init {
        require(dotRows >= 2 && dotCols >= 2) { "A board needs at least 2x2 dots" }
    }

    val boxRows: Int get() = dotRows - 1
    val boxCols: Int get() = dotCols - 1
    val horizontalEdgeCount: Int get() = dotRows * boxCols
    val verticalEdgeCount: Int get() = boxRows * dotCols
    val edgeCount: Int get() = horizontalEdgeCount + verticalEdgeCount
    val boxCount: Int get() = boxRows * boxCols

    operator fun contains(edge: Edge): Boolean = when (edge.orientation) {
        Orientation.HORIZONTAL -> edge.row in 0 until dotRows && edge.col in 0 until boxCols
        Orientation.VERTICAL -> edge.row in 0 until boxRows && edge.col in 0 until dotCols
    }

    /** Dense index in [0, edgeCount): all horizontal edges first, then all vertical edges. */
    fun indexOf(edge: Edge): Int {
        require(edge in this) { "$edge is outside $this" }
        return if (edge.orientation == Orientation.HORIZONTAL) edge.row * boxCols + edge.col
        else horizontalEdgeCount + edge.row * dotCols + edge.col
    }

    fun edgeAt(index: Int): Edge {
        require(index in 0 until edgeCount) { "Edge index $index is outside $this" }
        if (index < horizontalEdgeCount) return Edge(Orientation.HORIZONTAL, index / boxCols, index % boxCols)
        val v = index - horizontalEdgeCount
        return Edge(Orientation.VERTICAL, v / dotCols, v % dotCols)
    }

    fun allEdges(): List<Edge> = List(edgeCount) { edgeAt(it) }

    fun boxAt(index: Int): BoxId = BoxId(index / boxCols, index % boxCols)

    fun allBoxes(): List<BoxId> = List(boxCount, ::boxAt)

    /** Top, bottom, left, right. */
    fun edgesOf(box: BoxId): List<Edge> = listOf(
        Edge(Orientation.HORIZONTAL, box.row, box.col),
        Edge(Orientation.HORIZONTAL, box.row + 1, box.col),
        Edge(Orientation.VERTICAL, box.row, box.col),
        Edge(Orientation.VERTICAL, box.row, box.col + 1),
    )

    /** The one or two boxes that border [edge]. */
    fun boxesOf(edge: Edge): List<BoxId> {
        require(edge in this) { "$edge is outside $this" }
        val (o, r, c) = edge
        return if (o == Orientation.HORIZONTAL) {
            listOfNotNull(if (r > 0) BoxId(r - 1, c) else null, if (r < boxRows) BoxId(r, c) else null)
        } else {
            listOfNotNull(if (c > 0) BoxId(r, c - 1) else null, if (c < boxCols) BoxId(r, c) else null)
        }
    }
}

/**
 * The dice of the Las Vegas arena. An odd number allows only vertical lines, an even one only horizontal ones. A box that is closed pays
 * the number, and whoever closes one rolls again. When no line of the rolled kind is left, the turn passes.
 */
object Dice {
    val NUMBERS = 1..6

    fun allowed(roll: Int): Orientation = if (roll % 2 == 1) Orientation.VERTICAL else Orientation.HORIZONTAL
}

/** Board elements. Only the effect of GIFT is known; see docs/SPECIAL_MECHANICS.md. */
enum class SpecialType { HEART, SPIDER, BEETLE, POWER_UP, GIFT, SKULL, UNKNOWN }

data class SpecialElement(val type: SpecialType, val box: BoxId?)

data class BoardState(
    val geometry: BoardGeometry,
    val occupied: Set<Edge> = emptySet(),
    val owners: Map<BoxId, Player> = emptyMap(),
    val toMove: Player = Player.ME,
    val specials: List<SpecialElement> = emptyList(),
    /** Lead of [Player.ME] beyond what the boxes are worth now: from earlier boards, or from before their numbers changed. */
    val headStart: Int = 0,
    /** False if another board follows in this match, so that every point counts and not only who leads. */
    val lastBoard: Boolean = true,
    /**
     * How many chains the opponent can still open with cards and take without giving the turn away:
     * [PHOENIX_OPENS] for a phoenix, [PENGUIN_OPENS] for a penguin.
     */
    val opponentOpens: Int = 0,
    /** Points of boxes that the game shows a value for; may be negative. A box that loses its owner costs what it is worth then. */
    val values: Map<BoxId, Int> = emptyMap(),
    /** Boxes under a turtle's shield. They keep their owner; what else it does is not known, so no card is used on them. */
    val shielded: Set<BoxId> = emptySet(),
    /** What [toMove] has rolled where dice decide (Las Vegas), otherwise null. See [Dice]. */
    val roll: Int? = null,
) {
    /** Open boxes with a skull in them. */
    val skulls: List<BoxId> get() = specials.mapNotNull { s -> s.box.takeIf { s.type == SpecialType.SKULL } }

    /** Points by which [player] leads the match. */
    fun lead(player: Player): Int =
        score(player) - score(player.other()) + if (player == Player.ME) headStart else -headStart

    /** What the game shows in [values]; otherwise one point, or [GIFT_POINTS] for a box with a gift in it. */
    fun pointsOf(box: BoxId): Int =
        values[box] ?: if (specials.any { it.box == box && it.type == SpecialType.GIFT }) GIFT_POINTS else 1

    /** Points of [player]; gifts count only if they are still listed in [specials]. */
    fun score(player: Player): Int = owners.entries.sumOf { if (it.value == player) pointsOf(it.key) else 0 }

    companion object {
        /** Four of the five gifts recorded gave two extra points, one gave one. */
        const val GIFT_POINTS = 3

        /** The phoenix draws three lines at once, in all three recorded uses. */
        const val PHOENIX_OPENS = 3

        /** The penguin completes a box that lacks two lines, in all three clear recordings. */
        const val PENGUIN_OPENS = 1
    }
}
