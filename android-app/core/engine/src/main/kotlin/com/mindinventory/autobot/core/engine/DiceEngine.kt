package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Dice
import com.mindinventory.autobot.core.models.Orientation
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Plays where dice decide which lines may be drawn ([Dice]). Chains are not simply taken there: a box can be closed only with the right
 * kind of number, so the games are played out with random dice. The last lines are calculated exactly, for the best chance to win.
 *
 * When no line of the rolled kind is left, the turn passes to the other player.
 */
internal class DiceEngine(
    private val random: Random, private val threads: Int, private val tuning: DiceTuning = DiceTuning(), private val pool: () -> ExecutorService,
) {

    fun chooseMove(state: BoardState, budget: SearchBudget): MoveDecision {
        val start = System.nanoTime()
        val board = DiceBoard(state)
        val moves = board.allowed()
        require(moves.isNotEmpty()) { "No move is possible" }
        if (board.p.remaining <= EXACT_LINES) {
            val (move, points) = DiceEndgame(board).best()
            return decision(state, move, points.roundToInt(), true, 0, start)
        }
        val tree = DiceTree(board, threads > 1)
        val end = start + maxOf(1, budget.maxMillis) * 1_000_000
        val growing = List(threads - 1) { DiceSearch(state, tree, Random(random.nextLong()), tuning) }.map { pool().submit { it.run(end) } }
        DiceSearch(state, tree, random, tuning).run(end)
        growing.forEach { it.get() }
        val root = tree.root.children!!
        val i = root.moves.indices.maxBy { root.chosen[it] }
        val points = root.net[i].toDouble() / maxOf(1, root.chosen[i]) - board.lead
        return decision(state, root.moves[i], points.roundToInt(), false, tree.root.visits.toLong(), start)
    }

    private fun decision(state: BoardState, move: Int, points: Int, exact: Boolean, nodes: Long, start: Long) = MoveDecision(
        state.geometry.edgeAt(move), points, exact, 0, nodes, (System.nanoTime() - start) / 1_000_000,
    )

    private companion object {
        const val EXACT_LINES = 11
    }
}

/**
 * How the search weighs things. [clearLead] is the lead in points that counts as nearly won, here five boxes. With at most [few] lines
 * of a kind, all of them are looked at, not only those that close a box or are safe. In duels at 20 ms per move these values won 125 of
 * 200 games against 28 points and 8 lines; looking at all lines always lost 151 of 200.
 */
internal class DiceTuning(val exploration: Double = 0.4, val clearLead: Double = 18.0, val few: Int = 2)

/** A board that is played on in place, with the dice of the player to move. */
internal class DiceBoard(state: BoardState) {
    /** Every box counts one here; what it pays depends on the dice. */
    val p = Position(state.copy(values = emptyMap(), specials = emptyList()))
    val vertical = BooleanArray(p.edgeCount) { state.geometry.edgeAt(it).orientation == Orientation.VERTICAL }

    /** Lead of the player who searches. */
    var lead = state.lead(state.toMove)
        private set

    /** 1 while the player who searches is to move, otherwise -1. */
    var mover = 1
        private set
    var roll = state.roll ?: 1
        private set
    private var openVertical = (0 until p.edgeCount).count { !p.isDrawn(it) && vertical[it] }

    /** The kind of line that may be drawn. */
    val wanted: Boolean get() = roll % 2 == 1

    fun copyFrom(other: DiceBoard) {
        p.copyFrom(other.p)
        lead = other.lead
        mover = other.mover
        roll = other.roll
        openVertical = other.openVertical
    }

    fun draw(e: Int, random: Random) {
        val closed = p.draw(e)
        if (vertical[e]) openVertical--
        if (closed == Position.NONE) mover = -mover else lead += mover * closed * roll
        roll = 1 + random.nextInt(6)
        while (p.remaining > 0 && (if (wanted) openVertical else p.remaining - openVertical) == 0) {
            // "No moves available": the other player rolls.
            mover = -mover
            roll = 1 + random.nextInt(6)
        }
    }

    fun allowed(): IntArray = (0 until p.edgeCount).filter { !p.isDrawn(it) && vertical[it] == wanted }.toIntArray()

    /** The number itself matters only for the boxes closed now, so positions that differ in nothing else count as the same. */
    fun key(): Long = p.hash xor ((lead * 4L + (if (mover > 0) 2 else 0) + (if (wanted) 1 else 0)) * -0x61c8864680b583ebL)
}

/** Grown together by all threads, without locks: an update lost now and then does no harm. */
internal class DiceTree(val start: DiceBoard, concurrent: Boolean) {
    class Node {
        var visits = 0

        @Volatile var children: Children? = null
    }

    class Children(val moves: IntArray) {
        val chosen = IntArray(moves.size)
        val total = DoubleArray(moves.size)
        val net = LongArray(moves.size)
        var tried = 0
    }

    val root = Node()
    private val known: MutableMap<Long, Node> = if (concurrent) ConcurrentHashMap() else HashMap()
    val full: Boolean get() = known.size >= MAX_POSITIONS

    fun node(key: Long): Node {
        known[key]?.let { return it }
        val fresh = Node()
        return known.putIfAbsent(key, fresh) ?: fresh
    }

    private companion object {
        const val MAX_POSITIONS = 200_000
    }
}

/** Monte Carlo tree search with dice. Each thread needs its own instance. */
internal class DiceSearch(
    state: BoardState, private val tree: DiceTree, private val random: Random, private val tuning: DiceTuning,
) {
    private val board = DiceBoard(state)
    private val p = board.p
    private val path = arrayOfNulls<DiceTree.Children>(p.edgeCount)
    private val picked = IntArray(p.edgeCount)
    private val chooser = IntArray(p.edgeCount)
    private val open = Array(2) { IntArray(p.edgeCount) }

    fun run(end: Long) {
        // At least once, so that there is always a move.
        do repeat(8) { iterate() } while (System.nanoTime() < end)
    }

    private fun iterate() {
        board.copyFrom(tree.start)
        var node = tree.root
        var depth = 0
        node.visits++
        while (p.remaining > 0) {
            var children = node.children
            if (children == null) {
                if ((node.visits <= 1 && node !== tree.root) || tree.full) break
                children = DiceTree.Children(moves().also { it.shuffle(random) })
                node.children = children
            }
            val mine = board.mover > 0
            val i = select(children, mine)
            children.chosen[i]++
            if (!mine) children.total[i] += 1.0
            path[depth] = children
            picked[depth] = i
            chooser[depth++] = board.mover
            board.draw(children.moves[i], random)
            node = tree.node(board.key())
            node.visits++
        }
        finish()
        val net = board.lead
        val reward = 0.5 + 0.5 * tanh(net / tuning.clearLead)
        for (d in 0 until depth) path[d]!!.let {
            // What the other player chose was counted as a loss for them until now.
            it.total[picked[d]] += if (chooser[d] < 0) reward - 1.0 else reward
            it.net[picked[d]] += net
        }
    }

    private fun select(children: DiceTree.Children, mine: Boolean): Int {
        val untried = children.tried
        if (untried < children.moves.size) {
            children.tried = untried + 1
            return untried
        }
        val log = ln(maxOf(1, children.chosen.sum()).toDouble())
        var best = 0
        var bestValue = Double.NEGATIVE_INFINITY
        for (i in children.moves.indices) {
            val times = maxOf(1, children.chosen[i])
            val mean = children.total[i] / times
            val value = (if (mine) mean else 1 - mean) + tuning.exploration * sqrt(log / times)
            if (value > bestValue) {
                bestValue = value
                best = i
            }
        }
        return best
    }

    /** Boxes are closed when possible. Otherwise safe lines come first, with the others when few are left. */
    private fun moves(): IntArray {
        val all = board.allowed()
        if (all.size <= tuning.few) return all
        val closing = all.filter { e -> p.boxesOf(e).any { p.sides[it] == 3 } }
        if (closing.isNotEmpty()) return closing.toIntArray()
        val safe = all.filter(p::isSafe)
        return if (safe.size > tuning.few) safe.toIntArray() else all
    }

    /** Both players close what they can, draw safe lines as long as there are any, and then give away as little as possible. */
    private fun finish() {
        val count = IntArray(2)
        for (e in 0 until p.edgeCount) if (!p.isDrawn(e) && p.isSafe(e)) (if (board.vertical[e]) 1 else 0).let { open[it][count[it]++] = e }
        while (p.remaining > 0) board.draw(next(count), random)
    }

    private fun next(count: IntArray): Int {
        if (p.sideCounts[3] > 0) for (b in 0 until p.boxCount) if (p.sides[b] == 3) {
            val e = p.openEdgeOf(b)
            if (board.vertical[e] == board.wanted) return e
        }
        val kind = if (board.wanted) 1 else 0
        while (count[kind] > 0) {
            val i = random.nextInt(count[kind])
            val e = open[kind][i]
            open[kind][i] = open[kind][--count[kind]]
            if (!p.isDrawn(e) && p.isSafe(e)) return e
        }
        var best = -1
        var least = Int.MAX_VALUE
        var equal = 0
        for (e in 0 until p.edgeCount) {
            if (p.isDrawn(e) || board.vertical[e] != board.wanted) continue
            var given = 0
            for (b in p.boxesOf(e)) if (p.sides[b] == 2) given++
            if (given < least) {
                least = given
                equal = 0
            }
            if (given == least && random.nextInt(++equal) == 0) best = e
        }
        return best
    }
}

/** The best chance to win for every way in which the last lines can be drawn and the dice can fall. */
internal class DiceEndgame(private val board: DiceBoard) {
    private val p = board.p
    private val lines = (0 until p.edgeCount).filter { !p.isDrawn(it) }.toIntArray()
    private val n = lines.size

    /** For each line and box beside it, the other open lines of that box. */
    private val missing = lines.map { e ->
        p.boxesOf(e).map { b -> p.edgesOf(b).filter { it != e && !p.isDrawn(it) }.fold(0) { m, x -> m or (1 shl lines.indexOf(x)) } }.toIntArray()
    }.toTypedArray()
    private val most = 6 * lines.flatMap { e -> p.boxesOf(e).toList() }.distinct().size
    private val width = 2 * most + 1

    /** By lines drawn, who is to move (0: the player who searches) and the points since now, from -[most]: the chance of the player who searches. */
    private val chance = FloatArray((1 shl n) * 2 * width)

    private fun closed(drawn: Int, i: Int): Int = missing[i].count { drawn and it == it }

    private fun at(drawn: Int, who: Int, points: Int) = (drawn * 2 + who) * width + points + most

    /** The best line for the roll of [board], and the points expected after it. */
    fun best(): Pair<Int, Double> {
        val points = FloatArray((1 shl n) * 2)
        val full = (1 shl n) - 1
        for (s in -most..most) for (who in 0..1) {
            val lead = board.lead + s
            chance[at(full, who, s)] = if (lead > 0) 1f else if (lead == 0) 0.5f else 0f
        }
        val mean = FloatArray(2)
        for (drawn in full - 1 downTo 1) {
            val rolls = Dice.NUMBERS.filter { hasLine(drawn, it) }
            val pass = 1f - rolls.size / 6f
            // The turn can pass to and fro, so the two values depend on each other: a = mean(a) + pass * b, b = mean(b) + pass * a.
            fun settled(who: Int) = (mean[who] + pass * mean[1 - who]) / (1 - pass * pass)
            for (who in 0..1) mean[who] = rolls.map { value(points, drawn, who, it) }.sum() / 6
            for (who in 0..1) points[drawn * 2 + who] = settled(who)
            for (s in -most..most) {
                for (who in 0..1) {
                    var total = 0f
                    for (roll in rolls) total += chanceAfter(drawn, who, s, roll)
                    mean[who] = total / 6
                }
                for (who in 0..1) chance[at(drawn, who, s)] = settled(who)
            }
        }
        var best = -1
        var bestValue = -1f
        for (i in 0 until n) if (board.vertical[lines[i]] == board.wanted) {
            // Among equal chances the points decide.
            val v = after(0, 0, 0, i, board.roll) + 1e-4f * pointsAfter(points, 0, 0, i, board.roll)
            if (best < 0 || v > bestValue) {
                best = i
                bestValue = v
            }
        }
        return lines[best] to pointsAfter(points, 0, 0, best, board.roll).toDouble()
    }

    private fun hasLine(drawn: Int, roll: Int): Boolean =
        (0 until n).any { i -> drawn and (1 shl i) == 0 && board.vertical[lines[i]] == (roll % 2 == 1) }

    private fun after(drawn: Int, who: Int, s: Int, i: Int, roll: Int): Float {
        val k = closed(drawn, i)
        val next = drawn or (1 shl i)
        if (k == 0) return chance[at(next, 1 - who, s)]
        val won = if (who == 0) s + k * roll else s - k * roll
        // Outside only for sums that cannot happen from here.
        return chance[at(next, who, won.coerceIn(-most, most))]
    }

    private fun chanceAfter(drawn: Int, who: Int, s: Int, roll: Int): Float {
        var best = if (who == 0) -1f else 2f
        for (i in 0 until n) if (drawn and (1 shl i) == 0 && board.vertical[lines[i]] == (roll % 2 == 1)) {
            val v = after(drawn, who, s, i, roll)
            best = if (who == 0) maxOf(best, v) else minOf(best, v)
        }
        return best
    }

    private fun pointsAfter(points: FloatArray, drawn: Int, who: Int, i: Int, roll: Int): Float {
        val k = closed(drawn, i)
        val next = (drawn or (1 shl i)) * 2
        return if (k == 0) points[next + 1 - who] else points[next + who] + (if (who == 0) 1 else -1) * k * roll
    }

    private fun value(points: FloatArray, drawn: Int, who: Int, roll: Int): Float {
        var best = Float.NaN
        for (i in 0 until n) if (drawn and (1 shl i) == 0 && board.vertical[lines[i]] == (roll % 2 == 1)) {
            val v = pointsAfter(points, drawn, who, i, roll)
            if (best.isNaN() || (if (who == 0) v > best else v < best)) best = v
        }
        return best
    }
}
