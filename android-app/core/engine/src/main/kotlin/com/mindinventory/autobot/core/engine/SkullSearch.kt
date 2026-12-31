package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.SpecialType
import com.mindinventory.autobot.core.rules.SkullRules
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * A board with skulls that is played on in place: who closes a skull's box opens a random way ([SkullRules]) and goes on. The way can
 * cut the chain that is being taken, so what follows is played out instead of counted as an average.
 */
internal class SkullBoard(state: BoardState) {
    val p = Position(state)

    /** 1 for boxes of the player who searches, -1 for those of the other one, 0 for open ones. */
    val owner = IntArray(p.boxCount)
    val skull = BooleanArray(p.boxCount)
    private val shield = BooleanArray(p.boxCount)
    var skulls = 0
        private set

    /** The lines crossed by each way of each skull. They do not depend on what is drawn. */
    private val ways: Array<Array<IntArray>>

    /** Whether a skull has changed all numbers. The new ones are not known before, so every box then counts [NEW_POINTS]. */
    private var renumbered = false

    /** Lead of the player who searches. */
    var lead = state.lead(state.toMove)
        private set

    /** 1 while the player who searches is to move, otherwise -1. */
    var mover = 1
        private set

    /** Counts the skulls closed: lines that were unsafe may be safe again. */
    var bursts = 0
        private set

    init {
        val g = state.geometry
        fun id(row: Int, col: Int) = row * g.boxCols + col
        for ((box, player) in state.owners) owner[id(box.row, box.col)] = if (player == state.toMove) 1 else -1
        for (box in state.shielded) shield[id(box.row, box.col)] = true
        ways = Array(p.boxCount) { emptyArray() }
        for (s in state.specials) {
            val box = s.box ?: continue
            if (s.type != SpecialType.SKULL || p.sides[id(box.row, box.col)] == 4) continue
            skull[id(box.row, box.col)] = true
            ways[id(box.row, box.col)] = SkullRules.ways(g, box).map { w -> w.lines.map(g::indexOf).toIntArray() }.toTypedArray()
            skulls++
        }
    }

    fun copyFrom(other: SkullBoard) {
        p.copyFrom(other.p)
        System.arraycopy(other.owner, 0, owner, 0, owner.size)
        System.arraycopy(other.skull, 0, skull, 0, skull.size)
        System.arraycopy(other.shield, 0, shield, 0, shield.size)
        skulls = other.skulls
        renumbered = other.renumbered
        lead = other.lead
        mover = other.mover
        bursts = other.bursts
    }

    fun closesSkull(e: Int): Boolean {
        for (b in p.boxesOf(e)) if (skull[b] && p.sides[b] == 3) return true
        return false
    }

    fun draw(e: Int, random: Random) {
        val completed = p.draw(e)
        if (completed == Position.NONE) {
            mover = -mover
            return
        }
        lead += mover * completed
        val boxes = p.boxesOf(e)
        for (b in boxes) if (p.sides[b] == 4) owner[b] = mover
        for (b in boxes) if (skull[b] && p.sides[b] == 4) burst(b, random)
    }

    private fun burst(box: Int, random: Random) {
        skull[box] = false
        skulls--
        bursts++
        val from = ways[box]
        if (from.isNotEmpty()) {
            val way = from[random.nextInt(from.size)]
            for (e in way) {
                val sides = p.boxesOf(e)
                if (!p.isDrawn(e) || sides.any { shield[it] }) continue
                for (b in sides) if (owner[b] != 0) {
                    lead -= owner[b] * p.points[b]
                    owner[b] = 0
                }
                p.undo(e)
            }
            // The shields break instead of the lines.
            for (e in way) for (b in p.boxesOf(e)) shield[b] = false
        }
        p.points.fill(NEW_POINTS)
        renumbered = true
    }

    /** Everything that matters for the rest of the match. */
    fun key(): Long {
        var h = (lead * 2L + (if (mover > 0) 1 else 0)) * MIX
        if (skulls > 0) for (b in owner.indices) {
            val x = owner[b] + 1 + (if (skull[b]) 4 else 0) + (if (shield[b]) 8 else 0)
            h = (h xor x.toLong()) * MIX2 + (h ushr 31)
        }
        if (renumbered) h = h xor MIX2
        return p.hash xor h
    }

    companion object {
        /** Two numbers from 1 to 3 added up. */
        const val NEW_POINTS = 4
        private const val MIX = -0x61c8864680b583ebL
        private const val MIX2 = 0x2545F4914F6CDD1DL
    }
}

/** Grown together by all threads, without locks: an update lost now and then does no harm. */
internal class SkullTree(state: BoardState, concurrent: Boolean, val opens: Int) {
    class Node {
        var visits = 0
        var net = 0L
        var total = 0.0

        @Volatile var children: Children? = null
    }

    /** The results are counted for each move, too: after a skull the same move leads to different positions. */
    class Children(val moves: IntArray, val chance: BooleanArray) {
        val nodes = arrayOfNulls<Node>(moves.size)
        val chosen = IntArray(moves.size)
        val total = DoubleArray(moves.size)
        val net = LongArray(moves.size)
        var tried = 0
    }

    val start = SkullBoard(state)
    val root = Node()

    @Volatile var stop = false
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

/** Monte Carlo tree search on a [SkullBoard]. Each thread needs its own instance. */
internal class SkullSearch(state: BoardState, private val tree: SkullTree, private val random: Random) {
    private val board = SkullBoard(state)
    private val p = board.p
    private val playout = Playout(p)
    private val path = arrayOfNulls<SkullTree.Children>(MAX_DEPTH)
    private val picked = IntArray(MAX_DEPTH)
    private val visited = arrayOfNulls<SkullTree.Node>(MAX_DEPTH + 1)
    private val chooser = IntArray(MAX_DEPTH)
    private val open = IntArray(p.edgeCount)
    private val seen = IntArray(p.boxCount)
    private var round = 0

    fun run(end: Long) {
        // At least once, so that there is always a move.
        do repeat(8) { iterate() } while (System.nanoTime() < end && !tree.stop)
    }

    /** The moves worth considering at the start. */
    fun choices(): IntArray {
        board.copyFrom(tree.start)
        return moves()
    }

    private fun iterate() {
        board.copyFrom(tree.start)
        var node = tree.root
        var depth = 0
        visited[0] = node
        node.visits++
        while (p.remaining > 0 && depth < MAX_DEPTH) {
            var children = node.children
            if (children == null) {
                if ((node.visits <= 1 && node !== tree.root) || tree.full) break
                val moves = moves()
                if (moves.isEmpty()) break
                moves.shuffle(random)
                children = SkullTree.Children(moves, BooleanArray(moves.size) { board.closesSkull(moves[it]) })
                node.children = children
            }
            val mine = board.mover > 0
            val i = select(children, mine)
            children.chosen[i]++
            if (!mine) children.total[i] += 1.0
            path[depth] = children
            picked[depth] = i
            chooser[depth] = board.mover
            depth++
            board.draw(children.moves[i], random)
            val next = if (children.chance[i]) tree.node(board.key())
            else children.nodes[i] ?: tree.node(board.key()).also { children.nodes[i] = it }
            next.visits++
            if (!mine) next.total += 1.0
            visited[depth] = next
            node = next
        }
        val net = finish()
        val reward = reward(net)
        tree.root.net += net
        for (d in 0 until depth) {
            // What the other player chose was counted as a loss for them until now.
            val gain = if (chooser[d] < 0) reward - 1.0 else reward
            visited[d + 1]!!.let {
                it.total += gain
                it.net += net
            }
            path[d]!!.let {
                it.total[picked[d]] += gain
                it.net[picked[d]] += net
            }
        }
    }

    private fun select(children: SkullTree.Children, mine: Boolean): Int {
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
            val mean = if (children.chance[i]) children.total[i] / times else {
                val c = children.nodes[i] ?: return i
                c.total / maxOf(1, c.visits)
            }
            val value = (if (mine) mean else 1 - mean) + EXPLORATION * sqrt(log / times)
            if (value > bestValue) {
                bestValue = value
                best = i
            }
        }
        return best
    }

    private fun moves(): IntArray {
        if (board.skulls == 0) {
            p.captureMoves()?.let { return it }
            val safe = safe()
            return if (safe.isEmpty() || safe.size > GIFT_SAFE_MOVES) safe else safe + openings(2)
        }
        if (p.sideCounts[3] > 0) return captures()
        val safe = safe()
        if (safe.size > GIFT_SAFE_MOVES) return safe
        return safe + openings(if (safe.isEmpty()) p.boxCount else 2)
    }

    private fun safe(): IntArray = (0 until p.edgeCount).filter { !p.isDrawn(it) && p.isSafe(it) }.toIntArray()

    private fun openings(longest: Int): IntArray =
        structuresOf(p).filter { it.kind == StructureKind.CHAIN && it.boxes.size <= longest || longest > 4 }.map { openingOf(p, it) }.toIntArray()

    /**
     * Boxes without a skull are taken first: a skull could open them again. Leaving the end of a chain to the other player is a
     * choice as without skulls. A skull can also be left alone.
     */
    private fun captures(): IntArray {
        val plain = LinkedHashSet<Int>()
        val skulls = LinkedHashSet<Int>()
        val declines = LinkedHashSet<Int>()
        for (b in 0 until p.boxCount) {
            if (p.sides[b] != 3) continue
            val take = p.openEdgeOf(b)
            if (board.closesSkull(take)) {
                skulls.add(take)
            } else {
                val second = p.across(take, b)
                if (second < 0 || p.sides[second] != 2) return intArrayOf(take)
                plain.add(take)
            }
            declineOf(b, take)?.let(declines::add)
        }
        // With several open chains, all but one are taken first.
        if (plain.isNotEmpty()) return (if (plain.size + skulls.size == 1 || p.sideCounts[3] == 2) plain + declines else plain).toIntArray()
        val safe = safe()
        val other = if (safe.isNotEmpty()) safe.take(OTHERS) else if (skulls.size == 1) openings(p.boxCount).take(OTHERS) else emptyList()
        return (skulls + declines + other).toIntArray()
    }

    /** The line that leaves the last boxes of the open chain at [b] to the other player, if only those are left. */
    private fun declineOf(b: Int, take: Int): Int? {
        val second = p.across(take, b)
        if (second < 0 || p.sides[second] != 2) return null
        val leave = p.otherOpenEdge(second, take)
        val third = p.across(leave, second)
        if (third < 0 || p.sides[third] < 2) return leave
        if (p.sides[third] != 2) return null
        val fourth = p.across(p.otherOpenEdge(third, leave), third)
        return if (fourth >= 0 && p.sides[fourth] == 3) leave else null
    }

    /** Plays [board] to the end and returns the final lead of the player who searches. */
    private fun finish(): Int {
        var free = -1
        var burst = board.bursts
        while (p.remaining > 0) {
            if (board.skulls == 0) return board.lead + board.mover * playout.run(random, board.mover * tree.opens)
            if (free < 0 || burst != board.bursts) {
                free = 0
                burst = board.bursts
                for (e in 0 until p.edgeCount) if (!p.isDrawn(e) && p.isSafe(e)) open[free++] = e
            }
            if (p.sideCounts[3] > 0) {
                board.draw(capture(free), random)
                continue
            }
            var move = -1
            while (free > 0) {
                val i = random.nextInt(free)
                val e = open[i]
                open[i] = open[--free]
                if (!p.isDrawn(e) && p.isSafe(e)) {
                    move = e
                    break
                }
            }
            board.draw(if (move >= 0) move else cheapestOpening(), random)
        }
        return board.lead
    }

    /** The next line for a player who can take a box: skulls last, and the end of the last chain is left if that pays. */
    private fun capture(free: Int): Int {
        var skull = -1
        var last = -1
        for (b in 0 until p.boxCount) {
            if (p.sides[b] != 3) continue
            val take = p.openEdgeOf(b)
            last = b
            if (board.closesSkull(take)) {
                skull = take
                continue
            }
            val second = p.across(take, b)
            if (second < 0 || p.sides[second] != 2 || p.sideCounts[3] > 2) return take
        }
        val take = p.openEdgeOf(last)
        val leave = declineOf(last, take)
        if (leave != null && (0 until free).none { !p.isDrawn(open[it]) && p.isSafe(open[it]) }) {
            val second = p.across(take, last)
            val third = p.across(leave, second)
            val both = third >= 0 && p.sides[third] == 2
            // A decline closes no other box; with a second chain open that one is taken first.
            if (p.sideCounts[3] == (if (both) 2 else 1)) {
                var cost = p.points[last] + p.points[second]
                val far = if (both) p.otherOpenEdge(third, leave) else -1
                if (both) cost += p.points[third] + p.points[p.across(far, third)]
                p.draw(take)
                p.draw(leave)
                if (far >= 0) p.draw(far)
                val rest = if (p.remaining == 0) 0 else playout.run(random)
                if (far >= 0) p.undo(far)
                p.undo(leave)
                p.undo(take)
                if (rest < -cost) return leave
            }
        }
        return if (skull >= 0) skull else take
    }

    /** Opens the chain or loop that gives the other player least. */
    private fun cheapestOpening(): Int {
        round++
        var best = -1
        var least = Int.MAX_VALUE
        for (start in 0 until p.boxCount) {
            if (p.sides[start] != 2 || seen[start] == round) continue
            // To one end first, then back along the whole chain.
            var b = start
            var from = -1
            var loop = false
            while (true) {
                val e = if (from < 0) p.openEdgeOf(b) else p.otherOpenEdge(b, from)
                val next = p.across(e, b)
                if (next < 0 || p.sides[next] != 2) {
                    from = e
                    break
                }
                if (next == start) {
                    loop = true
                    from = e
                    break
                }
                from = e
                b = next
            }
            val outer = from
            var sum = 0
            var length = 0
            var inner = -1
            while (true) {
                seen[b] = round
                sum += p.points[b]
                length++
                val e = p.otherOpenEdge(b, from)
                if (length == 1) inner = e
                val next = p.across(e, b)
                if (next < 0 || p.sides[next] != 2 || seen[next] == round) break
                from = e
                b = next
            }
            if (sum < least) {
                least = sum
                best = if (length == 2 && !loop) inner else outer
            }
        }
        return best
    }

    companion object {
        /**
         * What a final lead of [net] points is worth, from 0 to 1. The next skull can change any lead by many points, so there is no step at zero as in
         * matches without skulls (in duels 74-46 instead of 64-54, and 77-42 instead of 70-50 while safe moves are left).
         */
        fun reward(net: Int): Double = 0.5 + 0.5 * tanh(net / CLEAR_LEAD)

        /** Eight boxes. */
        private const val CLEAR_LEAD = 8.0 * SkullBoard.NEW_POINTS
        private const val EXPLORATION = 0.4
        private const val GIFT_SAFE_MOVES = 24
        private const val OTHERS = 12

        /** Skulls give lines back, so a game can have more moves than the board has lines. */
        private const val MAX_DEPTH = 160
    }
}
