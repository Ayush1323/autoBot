package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.rules.SkullRules
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * [MinimaxEngine] when it can solve the position, otherwise Monte Carlo tree search. While many safe
 * moves are left, who will have to open the first long chain is decided far beyond minimax depth;
 * playing the safe moves out many times estimates it much better than a static rule.
 *
 * With several [threads], one tries to solve the position while the others grow the same tree. Known are
 * lines, boxes and their points, skulls, and the opponent's phoenix and penguin cards: other elements are not modelled.
 * Skulls count what they are worth on average while safe moves are left. Then they are played out by [SkullSearch].
 */
class HybridEngine @JvmOverloads constructor(
    private val random: Random = Random.Default,
    private val threads: Int = 1,
) : StrategyEngine {
    private val minimax = MinimaxEngine()
    private val pool by lazy {
        Executors.newCachedThreadPool { work -> Thread(work, "autobot-search").apply { isDaemon = true } }
    }

    private val dice by lazy { DiceEngine(random, threads) { pool } }

    override fun chooseMove(state: BoardState, budget: SearchBudget): MoveDecision =
        when {
            state.roll != null -> dice.chooseMove(state, budget)
            state.skulls.isEmpty() -> choose(state, budget)
            // Playing the skulls out sooner, from five safe moves on, was weaker (62-58 instead of 75-45 in duels).
            safeMoves(state) > 0 -> choose(SkullRules.priced(state), budget, skulls = true)
            else -> amongSkulls(state, budget)
        }

    /** While skulls are left, no solver can tell how a chain goes on, so everything is played out. */
    private fun amongSkulls(state: BoardState, budget: SearchBudget): MoveDecision {
        val start = System.nanoTime()
        val opens = if (state.toMove == Player.ME) -state.opponentOpens else state.opponentOpens
        val tree = SkullTree(state, threads > 1, opens)
        fun grow() = SkullSearch(state, tree, Random(random.nextLong()))
        val own = grow()
        // A single sensible move needs no thought, only an idea of what the rest is worth.
        val millis = if (own.choices().size == 1) budget.maxMillis / 10 else budget.maxMillis
        val end = start + maxOf(1, millis) * 1_000_000
        val growing = List(threads - 1) { grow() }.map { pool.submit { it.run(end) } }
        own.run(end)
        growing.forEach { it.get() }
        val root = tree.root.children!!
        val i = root.moves.indices.maxBy { root.chosen[it] }
        return MoveDecision(
            move = state.geometry.edgeAt(root.moves[i]),
            score = (root.net[i].toDouble() / maxOf(1, root.chosen[i]) - tree.start.lead).roundToInt(),
            exact = false,
            depthReached = 0,
            nodes = tree.root.visits.toLong(),
            elapsedMillis = 0,
        ).since(start)
    }

    private fun choose(state: BoardState, budget: SearchBudget, skulls: Boolean = false): MoveDecision {
        val start = System.nanoTime()
        val end = start + budget.maxMillis * 1_000_000
        if (state.opponentOpens > 0) againstCards(state, budget, start, end, skulls)?.let { return it }
        val quick = budget.copy(maxMillis = budget.maxMillis * (if (threads > 1) 10 else 35) / 100)
        val solved = minimax.chooseMove(state, quick)
        val p = Position(state)
        if (solved.exact || p.captureMoves()?.size == 1 || (!p.mixed && !hasSafeMove(p))) return solved.since(start)

        val tree = SearchTree(state.lead(state.toMove), state.lastBoard, threads > 1, skulls = skulls)
        val simple = playsSimply(p)
        fun grow() = TreeSearch(Position(state, simple), tree, Random(random.nextLong()))
        if (threads <= 1) {
            grow().run(end)
            return best(state, solved, tree).since(start)
        }
        val growing = List(threads - 1) { grow() }.map { pool.submit { it.run(end) } }
        val deeper = minimax.chooseMove(state, budget.copy(maxMillis = maxOf(0, (end - System.nanoTime()) / 1_000_000)))
        if (deeper.exact) tree.stop = true
        growing.forEach { it.get() }
        return (if (deeper.exact) deeper else best(state, solved, tree)).since(start)
    }

    /** The solver knows nothing of cards, so its answer counts only if the search has no choice to make. */
    private fun againstCards(state: BoardState, budget: SearchBudget, start: Long, end: Long, skulls: Boolean): MoveDecision? {
        val p = Position(state)
        val captures = p.captureMoves()
        if (if (captures != null) captures.size == 1 else !p.mixed && !hasSafeMove(p)) return null
        val solved = MinimaxEngine().chooseMove(state, budget.copy(maxMillis = budget.maxMillis / 20))
        val opens = if (state.toMove == Player.ME) -state.opponentOpens else state.opponentOpens
        val tree = SearchTree(state.lead(state.toMove), state.lastBoard, threads > 1, opens, skulls)
        val simple = playsSimply(p)
        fun grow() = TreeSearch(Position(state, simple), tree, Random(random.nextLong()))
        val growing = List(threads - 1) { grow() }.map { pool.submit { it.run(end) } }
        grow().run(end)
        growing.forEach { it.get() }
        return best(state, solved, tree).since(start)
    }

    private fun best(state: BoardState, solved: MoveDecision, tree: SearchTree): MoveDecision {
        val root = tree.root.children ?: return solved
        val i = root.nodes.indices.maxByOrNull { root.nodes[it]?.visits ?: 0 } ?: return solved
        val node = root.nodes[i] ?: return solved
        if (node.visits == 0) return solved
        return solved.copy(
            move = state.geometry.edgeAt(root.moves[i]),
            score = (node.net.toDouble() / node.visits - tree.lead).roundToInt(),
            exact = false,
            nodes = solved.nodes + tree.root.visits,
        )
    }

    private fun MoveDecision.since(start: Long) = copy(elapsedMillis = (System.nanoTime() - start) / 1_000_000)
}

private const val EXPLORATION = 0.4

/**
 * While safe moves are left, boxes that cost points are played like all others and only counted right. Refusing them
 * matters near the end, which the solver plays. Searching for it from the start was weaker (74-120 in duels).
 */
private fun playsSimply(p: Position) = p.mixed && hasSafeMove(p)

/** How many lines can be drawn without completing a box or giving one away. */
fun safeMoves(state: BoardState): Int = Position(state).let { p -> (0 until p.edgeCount).count { !p.isDrawn(it) && p.isSafe(it) } }

private fun hasSafeMove(p: Position) = (0 until p.edgeCount).any { !p.isDrawn(it) && p.isSafe(it) }

/**
 * A position. [total] is the summed reward for the root player, [net] their summed final lead.
 * Several threads update the counters without locks: now and then an update is lost, which does no harm.
 */
private class Node {
    var visits = 0
    var net = 0L
    var total = 0.0

    @Volatile var children: Children? = null
}

/** [nodes] are filled in when first visited, in the (shuffled) order of [moves]. */
private class Children(val moves: IntArray) {
    val nodes = arrayOfNulls<Node>(moves.size)

    /** How often each move was chosen here; its node may also have been reached in another way. */
    val chosen = IntArray(moves.size)
    var tried = 0
}

/** Grown together by all threads. The same lines drawn in another order lead to the same [Node]. */
private class SearchTree(val lead: Int, val lastBoard: Boolean, concurrent: Boolean, val opens: Int = 0, val skulls: Boolean = false) {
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
        /** Keeps the tree below about 70 MB; the app may use 256 MB on the test phone. */
        const val MAX_POSITIONS = 200_000
    }
}

private class TreeSearch(private val p: Position, private val tree: SearchTree, private val random: Random) {
    private val path = IntArray(p.edgeCount)
    private val visited = arrayOfNulls<Node>(p.edgeCount + 1)
    private val opponentChose = BooleanArray(p.edgeCount + 1)
    private val playout = Playout(p)
    private val endgame = ValuedEndgame()

    /** A lead that is worth a lot: eight boxes of average points. With a fixed number, dear boxes were played worse (77-99 in duels). */
    private val clearLead = 8 * maxOf(1.0, p.points.average())

    fun run(end: Long) {
        while (System.nanoTime() < end && !tree.stop) repeat(8) { iterate() }
    }

    private fun iterate() {
        var node = tree.root
        var depth = 0
        var rootToMove = true
        var net = tree.lead
        visited[0] = node
        node.visits++
        while (p.remaining > 0) {
            var children = node.children
            if (children == null) {
                if ((node.visits <= 1 && node !== tree.root) || tree.full) break
                val moves = moves()
                if (moves.isEmpty()) break
                moves.shuffle(random)
                children = Children(moves)
                node.children = children
            }
            val i = select(children, rootToMove)
            children.chosen[i]++
            val move = children.moves[i]
            val completed = p.draw(move)
            path[depth++] = move
            val chosenByOpponent = !rootToMove
            if (completed != Position.NONE) net += if (rootToMove) completed else -completed else rootToMove = !rootToMove
            node = children.nodes[i] ?: tree.node(key(rootToMove, net)).also { children.nodes[i] = it }
            // Until the result is known this counts as a loss for whoever chose it, so that other threads
            // look elsewhere.
            node.visits++
            if (chosenByOpponent) node.total += 1.0
            visited[depth] = node
            opponentChose[depth] = chosenByOpponent
        }
        net += if (rootToMove) playout.run(random, tree.opens) else -playout.run(random, -tree.opens)
        val reward = if (tree.skulls) SkullSearch.reward(net) else if (tree.lastBoard) {
            0.75 * (if (net > 0) 1.0 else if (net < 0) 0.0 else 0.5) + 0.25 * (0.5 + 0.5 * tanh(net / clearLead))
        } else {
            0.5 + 0.5 * tanh((net - tree.lead) / clearLead)
        }
        for (d in 0..depth) {
            val n = visited[d]!!
            n.total += if (opponentChose[d]) reward - 1.0 else reward
            n.net += net
        }
        while (depth > 0) p.undo(path[--depth])
    }

    /** The lines drawn, who is to move and the lead: all that matters for the result. */
    private fun key(rootToMove: Boolean, net: Int): Long =
        p.hash xor ((net * 2L + (if (rootToMove) 1 else 0)) * -0x61c8864680b583ebL)

    private fun select(children: Children, rootToMove: Boolean): Int {
        val untried = children.tried
        if (untried < children.moves.size) {
            children.tried = untried + 1
            return untried
        }
        val log = ln(maxOf(1, children.chosen.sum()).toDouble())
        var best = 0
        var bestValue = Double.NEGATIVE_INFINITY
        for (i in children.moves.indices) {
            val c = children.nodes[i] ?: return i
            val mean = c.total / maxOf(1, c.visits)
            val value = (if (rootToMove) mean else 1 - mean) + EXPLORATION * sqrt(log / maxOf(1, children.chosen[i]))
            if (value > bestValue) {
                bestValue = value
                best = i
            }
        }
        return best
    }

    /** Sensible moves only. Empty when only chains and loops are left, which [Playout] values itself. */
    private fun moves(): IntArray {
        p.captureMoves()?.let { return it }
        if (p.mixed) return mixedMoves()
        val safe = (0 until p.edgeCount).filter { !p.isDrawn(it) && p.isSafe(it) }
        if (safe.isEmpty() || safe.size > GIFT_SAFE_MOVES) return safe.toIntArray()
        // Giving away one or two boxes can change who has to open the first long chain.
        val gifts = structuresOf(p).filter { it.kind == StructureKind.CHAIN && it.boxes.size <= 2 }.map { openingOf(p, it) }
        return (safe + gifts).toIntArray()
    }

    /** When some boxes cost points, the playouts only estimate the chains, so the search goes on through them. */
    private fun mixedMoves(): IntArray {
        val all = p.otherMoves()
        val harmless = all.filter { p.isHarmless(it) }
        if (harmless.size > GIFT_SAFE_MOVES) return harmless.toIntArray()
        val moves = LinkedHashSet(harmless)
        for (s in structuresOf(p)) for (e in endgame.openings(p, s)) if (p.boxesOf(e).none { p.sides[it] == 3 }) moves.add(e)
        // Taking a box that costs points can change who has to open the next chain.
        for (e in all) if (p.boxesOf(e).any { p.sides[it] == 3 }) moves.add(e)
        return if (moves.isEmpty()) all else moves.toIntArray()
    }

    private companion object {
        const val GIFT_SAFE_MOVES = 24
    }
}
