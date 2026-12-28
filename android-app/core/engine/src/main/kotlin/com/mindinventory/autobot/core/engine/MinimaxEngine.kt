package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Edge
import kotlin.random.Random

/**
 * Iterative-deepening negamax with alpha-beta pruning and a transposition table. A capturing move
 * keeps the turn, so its subtree is not negated. Positions beyond the search horizon are estimated
 * from chain structure; [MoveDecision.exact] is true only if no estimate or pruning heuristic
 * contributed. Special board mechanics are not modelled.
 *
 * Each call owns its own search data, so one instance may be shared between threads.
 */
class MinimaxEngine : StrategyEngine {
    override fun chooseMove(state: BoardState, budget: SearchBudget): MoveDecision {
        val start = System.nanoTime()
        val p = Position(state)
        require(p.remaining > 0) { "The game is over" }
        return Search(p, budget, start).run()
    }
}

private object OutOfBudget : RuntimeException() {
    private fun readResolve(): Any = OutOfBudget
    override fun fillInStackTrace(): Throwable = this
}

/** Above this many undrawn edges the root only considers safe moves, when there are any. */
private const val ROOT_PRUNE_EDGES = 24

private class Search(private val p: Position, private val budget: SearchBudget, private val start: Long) {
    private val deadline = budget.maxMillis.coerceIn(0, Long.MAX_VALUE / 2_000_000) * 1_000_000
    private var nodes = 0L

    /** Incremented whenever an estimate is used, so callers can tell whether a subtree was solved. */
    private var estimates = 0L
    private val loony = LoonyEndgame()
    private var table: TranspositionTable? = null
    private val history = IntArray(p.edgeCount)
    private var pruned = false
    private val playout by lazy { Playout(p) }
    private val random = Random(1)

    fun run(): MoveDecision {
        var move = fallbackMove()
        var score = estimate()
        var exact = false
        var depthReached = 0
        if (budget.maxDepth > 0 && budget.maxNodes > 0 && !outOfTime()) {
            var sizeBits = 10
            while (sizeBits < 18 && (1L shl sizeBits) < budget.maxNodes) sizeBits++
            table = TranspositionTable(sizeBits, p.words)
            var rootMoves = rootMoves(move)
            try {
                for (depth in 1..budget.maxDepth) {
                    val before = estimates
                    var alpha = -INFINITY
                    var best = -1
                    for (e in rootMoves) {
                        val value = child(e, depth, alpha, INFINITY)
                        if (value > alpha) {
                            alpha = value
                            best = e
                        }
                    }
                    move = best
                    score = alpha
                    depthReached = depth
                    exact = estimates == before && !pruned
                    if (estimates == before) break
                    rootMoves = intArrayOf(best) + rootMoves.filter { it != best }.toIntArray()
                }
            } catch (_: OutOfBudget) {
                // Keep the result of the last completed iteration.
            }
        }
        return MoveDecision(
            move = p.geometry.edgeAt(move),
            score = score,
            exact = exact,
            depthReached = depthReached,
            nodes = nodes,
            elapsedMillis = (System.nanoTime() - start) / 1_000_000,
        )
    }

    private fun outOfTime() = System.nanoTime() - start >= deadline

    /** A sensible legal move that needs no search: free box, then safe move, then smallest gift. */
    private fun fallbackMove(): Int {
        val forced = p.forcedCapture()
        if (forced >= 0) return forced
        for (b in 0 until p.boxCount) if (p.sides[b] == 3) return p.openEdgeOf(b)
        var best = -1
        var bestGift = Int.MAX_VALUE
        val taken = IntArray(p.edgeCount + 1)
        for (e in 0 until p.edgeCount) {
            if (p.isDrawn(e)) continue
            if (p.isSafe(e)) return e
            // Only measure gifts while there is time; the first legal move is good enough otherwise.
            if (best >= 0 && outOfTime()) continue
            p.draw(e)
            val gift = p.greedyCapture(taken)
            for (i in 0 until taken[p.edgeCount]) p.undo(taken[i])
            p.undo(e)
            if (gift < bestGift) {
                bestGift = gift
                best = e
            }
        }
        return best
    }

    private fun rootMoves(first: Int): IntArray {
        val captures = p.captureMoves()
        if (captures != null) return captures
        val moves = quietMoves(first)
        if (p.remaining > ROOT_PRUNE_EDGES && !p.mixed) {
            val safe = moves.filter { p.isSafe(it) }
            if (safe.isNotEmpty() && safe.size < moves.size) {
                pruned = true
                return safe.toIntArray()
            }
        }
        return moves
    }

    /**
     * Moves when nothing can be taken: [first], safe moves with the most successful ones in front, then one
     * way to open each chain or loop. Where a chain is opened makes no difference, except that the middle
     * edge of a pair leaves the opponent no way to decline.
     */
    private fun quietMoves(first: Int): IntArray {
        if (p.mixed) return p.otherMoves().sortedByDescending { if (it == first) Int.MAX_VALUE else history[it] }.toIntArray()
        val moves = IntArray(p.remaining)
        var n = 0
        for (e in 0 until p.edgeCount) if (!p.isDrawn(e) && p.isSafe(e)) {
            var i = n++
            while (i > 0 && history[moves[i - 1]] < history[e]) {
                moves[i] = moves[i - 1]
                i--
            }
            moves[i] = e
        }
        for (s in structuresOf(p).sortedBy { it.boxes.size }) moves[n++] = openingOf(p, s)
        val at = if (first < 0) -1 else (0 until n).firstOrNull { moves[it] == first } ?: -1
        if (at > 0) {
            System.arraycopy(moves, 0, moves, 1, at)
            moves[0] = first
        }
        return moves.copyOf(n)
    }

    /** Value of playing [e], from the point of view of the player making the move. */
    private fun child(e: Int, depth: Int, alpha: Int, beta: Int): Int {
        val completed = p.draw(e)
        try {
            return if (completed != Position.NONE) completed + negamax(depth - 1, alpha - completed, beta - completed)
            else -negamax(depth - 1, -beta, -alpha)
        } finally {
            p.undo(e)
        }
    }

    private fun negamax(depth: Int, alphaIn: Int, betaIn: Int): Int {
        if (nodes >= budget.maxNodes || (nodes and 15L == 0L && outOfTime())) throw OutOfBudget
        nodes++
        if (p.remaining == 0) return 0

        // Taking a box that cannot usefully be declined does not use up search depth.
        val forced = p.forcedCapture()
        if (forced >= 0) return child(forced, depth + 1, alphaIn, betaIn)

        // Every open box has two sides: only independent chains and loops are left.
        if (!p.mixed && p.sideCounts[2] + p.sideCounts[4] == p.boxCount) return loonyValue()

        if (depth <= 0) {
            estimates++
            return estimate()
        }

        val tt = table!!
        var alpha = alphaIn
        var beta = betaIn
        var hint = -1
        val slot = tt.find(p)
        if (slot >= 0) {
            hint = tt.moves[slot]
            val stored = tt.depths[slot]
            if (stored >= depth) {
                val score = tt.scores[slot]
                val flag = tt.flags[slot]
                if (flag == LOWER) alpha = maxOf(alpha, score)
                if (flag == UPPER) beta = minOf(beta, score)
                if (flag == EXACT || alpha >= beta) {
                    if (stored != SOLVED) estimates++
                    return score
                }
                if (stored != SOLVED) {
                    // Do not narrow the window on the strength of an estimate.
                    alpha = alphaIn
                    beta = betaIn
                }
            }
        }

        val before = estimates
        val floor = alpha
        var best = -INFINITY
        var bestMove = -1
        for (e in p.captureMoves() ?: quietMoves(hint)) {
            val value = child(e, depth, alpha, beta)
            if (value > best) {
                best = value
                bestMove = e
            }
            if (best > alpha) alpha = best
            if (alpha >= beta) {
                history[e] += depth * depth
                break
            }
        }
        val flag = if (best <= floor) UPPER else if (best >= beta) LOWER else EXACT
        tt.store(p, if (estimates == before) SOLVED else depth, best, flag, bestMove)
        return best
    }

    private fun loonyValue(): Int = loony.value(p, structuresOf(p))

    /**
     * Heuristic net points for the player to move: collect what is on offer, then either solve the
     * chains as if independent (no safe move left) or guess who will be forced to open first from
     * the parity of safe moves.
     */
    private fun estimate(): Int {
        if (p.mixed) return playout.run(random)
        val taken = IntArray(p.edgeCount + 1)
        val captured = p.greedyCapture(taken)
        var safe = 0
        for (e in 0 until p.edgeCount) if (!p.isDrawn(e) && p.isSafe(e)) safe++
        val rest = when {
            p.remaining == 0 -> 0
            safe == 0 -> loonyValue()
            else -> {
                val longBoxes = structuresOf(p).filter { it.kind == StructureKind.LOOP || it.boxes.size >= 3 }
                    .sumOf { it.boxes.size }
                val swing = minOf(3, longBoxes / 2)
                if (safe % 2 == 1) swing else -swing
            }
        }
        for (i in 0 until taken[p.edgeCount]) p.undo(taken[i])
        return captured + rest
    }

    private companion object {
        const val INFINITY = 1_000_000
    }
}
