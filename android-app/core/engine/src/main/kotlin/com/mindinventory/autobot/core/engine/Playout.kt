package com.mindinventory.autobot.core.engine

import kotlin.random.Random

/**
 * Finishes a game quickly from the current state of [p], which it does not change: the player to move
 * takes what is open, both play random safe moves, and the chains that are left are solved.
 *
 * Cards that open chains (phoenix, penguin) are taken into account when only chains are left: whoever has them
 * opens the dearest ones, takes them and is to move again. That is how they were used in the recorded matches.
 */
internal class Playout(private val p: Position) {
    private val sides = IntArray(p.boxCount)
    private val drawn = LongArray(p.words)
    private val open = IntArray(p.edgeCount)
    private val stack = IntArray(p.boxCount * 4)
    private val parts = IntArray(p.boxCount)
    private val others = IntArray(p.boxCount)
    private val chain = IntArray(p.boxCount)
    private val seen = IntArray(p.boxCount)
    private var round = 0
    private val loony = LoonyEndgame()
    private var seed = 0L

    private val worths = IntArray(p.boxCount)

    // Only for boards on which some boxes cost points.
    private val valued = if (p.mixed) ValuedEndgame() else null
    private val refused = IntArray(p.edgeCount)

    /** What open boxes that nobody wants cost the player who has to take them in the end. */
    private var pot = 0

    private fun isDrawn(e: Int) = drawn[e shr 6] and (1L shl e) != 0L

    private fun mark(e: Int) {
        drawn[e shr 6] = drawn[e shr 6] or (1L shl e)
    }

    private fun below(n: Int): Int {
        seed = seed xor (seed shl 13)
        seed = seed xor (seed ushr 7)
        seed = seed xor (seed shl 17)
        return (((seed ushr 33) * n) ushr 31).toInt()
    }

    /**
     * Net points for the player to move. [opens] is the number of chains that player can open with cards; it is
     * negative if the other player has the cards.
     */
    fun run(random: Random, opens: Int = 0): Int {
        while (seed == 0L) seed = random.nextLong()
        System.arraycopy(p.sides, 0, sides, 0, sides.size)
        System.arraycopy(p.bits, 0, drawn, 0, drawn.size)
        if (valued != null) return runMixed(opens)
        val pass = if (p.sideCounts[3] > 0) passCost() else -1
        val captured = if (p.sideCounts[3] > 0) capture() else 0

        var free = 0
        for (e in 0 until p.edgeCount) if (!isDrawn(e) && isSafe(e)) open[free++] = e
        var played = 0
        while (free > 0) {
            val i = below(free)
            val e = open[i]
            open[i] = open[--free]
            // An edge that is not safe now never becomes safe again, so one pass finds them all.
            if (isSafe(e)) {
                mark(e)
                for (b in p.boxesOf(e)) sides[b]++
                played++
            }
        }
        val n = chains()
        if (played > 0) return captured + if (played % 2 == 0) open(n, opens) else -open(n, -opens)
        // Without safe moves the last boxes of an open chain may be left to the other player to keep control.
        val rest = open(n, opens)
        return if (pass >= 0) maxOf(captured + rest, captured - 2 * pass - open(n, -opens)) else captured + rest
    }

    /**
     * Points of the boxes that stay behind when the turn is passed on: the last two of an open chain, or four if it is open at
     * both ends. The least of all open chains counts, because the others can be taken first. -1 if no chain is long enough.
     */
    private fun passCost(): Int {
        var least = -1
        round++
        for (start in sides.indices) {
            if (sides[start] != 3 || seen[start] == round) continue
            var n = 0
            var b = start
            var from = -1
            var both = false
            while (true) {
                seen[b] = round
                worths[n++] = p.points[b]
                if (from >= 0 && sides[b] == 3) {
                    both = true
                    break
                }
                val e = nextEdge(b, from)
                val next = p.across(e, b)
                if (next < 0 || sides[next] < 2) break
                from = e
                b = next
            }
            val left = if (both) 4 else 2
            if (n < left) continue
            for (first in (if (both) 0 else n - left)..n - left) {
                var sum = 0
                for (i in first until first + left) sum += worths[i]
                if (least < 0 || sum < least) least = sum
            }
        }
        return least
    }

    /**
     * [run] when some boxes cost points: boxes are taken only as far as that pays, and a line that opens only
     * boxes not worth taking is as good as a safe one.
     */
    private fun runMixed(opens: Int): Int {
        val pass = passGain()
        val captured = takeWorthwhile()
        var free = 0
        for (e in 0 until p.edgeCount) if (!isDrawn(e)) open[free++] = e
        var played = 0
        for (round in 0..1) {
            var later = 0
            val before = played
            while (free > 0) {
                val i = below(free)
                val e = open[i]
                open[i] = open[--free]
                if (p.isHarmless(e, sides, drawn)) {
                    mark(e)
                    for (b in p.boxesOf(e)) sides[b]++
                    played++
                } else if (!isDrawn(e)) {
                    refused[later++] = e
                }
            }
            if (played == before) break
            // Lines drawn since can have made others harmless.
            System.arraycopy(refused, 0, open, 0, later)
            free = later
        }
        val more = takeWorthwhile()
        clearPot()
        val n = chains()
        val even = played % 2 == 0
        val stay = captured + if (even) more + open(n, opens) else -more - open(n, -opens)
        if (pass == ValuedEndgame.IMPOSSIBLE) return stay
        return maxOf(stay, captured + pass + if (even) -more - open(n, -opens) else more + open(n, opens))
    }

    /**
     * What passing the turn on, by leaving the last boxes of an open chain, brings compared to staying on the move, or
     * [ValuedEndgame.IMPOSSIBLE].
     */
    private fun passGain(): Int {
        var best = ValuedEndgame.IMPOSSIBLE
        round++
        for (start in sides.indices) {
            if (sides[start] != 3 || seen[start] == round) continue
            var n = 0
            var b = start
            var from = -1
            var both = false
            while (true) {
                seen[b] = round
                worths[n++] = p.points[b]
                if (from >= 0 && sides[b] == 3) {
                    both = true
                    break
                }
                val e = nextEdge(b, from)
                val next = p.across(e, b)
                if (next < 0 || sides[next] < 2) break
                from = e
                b = next
            }
            valued!!.open(worths, n, both)
            if (valued.openPass != ValuedEndgame.IMPOSSIBLE) best = maxOf(best, valued.openPass - valued.openStay)
        }
        return best
    }

    /** Takes open boxes, and those behind them, as long as that wins points. */
    private fun takeWorthwhile(): Int {
        var points = 0
        var b = 0
        while (b < sides.size) {
            if (sides[b] != 3 || p.worth(b, -1, sides, drawn) <= 0) {
                b++
                continue
            }
            var box = b
            while (true) {
                val e = openEdge(box)
                mark(e)
                sides[box] = 4
                points += p.points[box]
                val next = p.across(e, box)
                if (next < 0) break
                sides[next]++
                if (sides[next] == 4) points += p.points[next]
                if (sides[next] != 3) break
                box = next
                if (p.worth(box, -1, sides, drawn) <= 0) break
            }
            b = 0
        }
        return points
    }

    private fun openEdge(b: Int): Int {
        for (e in p.edgesOf(b)) if (!isDrawn(e)) return e
        error("Box $b has no open edge")
    }

    /** Puts aside the open boxes that are left, with those behind them. */
    private fun clearPot() {
        pot = 0
        for (b in sides.indices) {
            var box = b
            while (sides[box] == 3) {
                val e = openEdge(box)
                mark(e)
                sides[box] = 4
                pot -= p.points[box]
                val next = p.across(e, box)
                if (next < 0) break
                sides[next]++
                if (sides[next] == 4) pot -= p.points[next]
                box = next
            }
        }
    }

    private fun value(parts: IntArray, n: Int): Int {
        if (valued == null) return loony.value(parts, n)
        valued.sort(parts, n)
        return valued.value(parts, n, pot)
    }

    private fun total(part: Int) = if (valued == null) LoonyEndgame.total(part) else valued.total(part)

    /** What stays behind when the turn is passed back, or -1 if it cannot be. */
    private fun cost(part: Int): Int {
        if (valued != null) return valued.cost(part)
        val cost = LoonyEndgame.cost(part)
        return if (cost == LoonyEndgame.NONE) -1 else maxOf(0, cost)
    }

    /** Value of the first [n] parts for the player who has to open one; [opens] as in [run], for that player. */
    private fun open(n: Int, opens: Int): Int {
        val plain = value(parts, n)
        if (opens == 0 || n == 0) return plain
        if (opens > 0) return maxOf(plain, withCards(0, n, opens))
        // The other player takes the opened part and uses the cards at once, or keeps control and needs to
        // leave nothing behind in the last parts.
        var saved = 0
        var total = 0
        for (i in 0 until n) total += total(parts[i])
        for (i in maxOf(1, n + opens) until n) saved += 2 * maxOf(0, cost(parts[i]))
        val control = if (plain < 0) maxOf(-total, plain - saved) else plain
        return minOf(control, -(total(parts[0]) + withCards(1, n, -opens)))
    }

    /**
     * Takes the [opens] dearest parts of those from [from] to [n] (sorted). Then the same player opens the rest, or leaves the
     * end of one of the parts taken, so that the other one has to.
     */
    private fun withCards(from: Int, n: Int, opens: Int): Int {
        val kept = maxOf(from, n - opens)
        var sum = 0
        var least = Int.MAX_VALUE
        for (i in kept until n) {
            sum += total(parts[i])
            val cost = cost(parts[i])
            if (cost in 0 until least) least = cost
        }
        for (i in from until kept) others[i - from] = parts[i]
        val rest = value(others, kept - from)
        return sum + if (least < Int.MAX_VALUE) maxOf(rest, -rest - 2 * least) else rest
    }

    private fun isSafe(e: Int): Boolean {
        for (b in p.boxesOf(e)) if (sides[b] >= 2) return false
        return true
    }

    private fun capture(): Int {
        var points = 0
        var n = 0
        for (b in sides.indices) if (sides[b] == 3) stack[n++] = b
        while (n > 0) {
            val b = stack[--n]
            if (sides[b] != 3) continue
            var e = -1
            for (x in p.edgesOf(b)) if (!isDrawn(x)) e = x
            mark(e)
            for (x in p.boxesOf(e)) {
                sides[x]++
                if (sides[x] == 4) points += p.points[x]
                if (sides[x] == 3) stack[n++] = x
            }
        }
        return points
    }

    /**
     * Fills [parts] with the chains and loops that are left and returns their number. A box with fewer than two sides joins three or four
     * chains. The shortest of them is counted on its own, as if opened and taken first; the others grow together.
     */
    private fun chains(): Int {
        var n = 0
        while (true) {
            var joints = 0
            for (b in sides.indices) if (sides[b] < 2) joints++
            var shortest = -1
            var shortestLength = Int.MAX_VALUE
            val before = n
            round++
            for (b in sides.indices) {
                if (sides[b] != 2 || seen[b] == round) continue
                val length = trace(b)
                if (joints == 0) {
                    parts[n++] = part(length)
                } else if (!loop && length < shortestLength && (touches(chain[0]) || touches(chain[length - 1]))) {
                    shortest = b
                    shortestLength = length
                }
            }
            if (joints == 0) return n
            if (shortest < 0) {
                // Only possible when joints border nothing but other joints or the edge: nothing left to separate.
                n = before
                round++
                for (b in sides.indices) if (sides[b] == 2 && seen[b] != round) parts[n++] = part(trace(b))
                return n
            }
            parts[n++] = separate(shortest)
        }
    }

    /**
     * Takes the chain through [start] out and returns its [part]. If both its ends lead to the same joint, that box
     * opens too and the taking goes on through it.
     */
    private fun separate(start: Int): Int {
        val length = trace(start)
        val alone = part(length)
        var through = -1
        for (i in 0 until length) {
            for (e in p.edgesOf(chain[i])) if (!isDrawn(e)) {
                mark(e)
                for (x in p.boxesOf(e)) if (sides[x] < 2) sides[x]++ else if (sides[x] == 2 && !inChain(x, length)) through = x
            }
        }
        for (i in 0 until length) sides[chain[i]] = 4
        if (through < 0) return alone
        if (valued != null) return through(through, length)
        var total = 0
        for (i in 0 until length) total += p.points[chain[i]]
        var last = p.points[chain[length - 1]]
        var cost = 0
        var b = through
        while (true) {
            // Here b has one open edge left.
            sides[b] = 4
            total += p.points[b]
            cost = last + p.points[b]
            last = p.points[b]
            var e = -1
            for (x in p.edgesOf(b)) if (!isDrawn(x)) e = x
            if (e < 0) break
            mark(e)
            val next = p.across(e, b)
            if (next < 0) break
            if (sides[next] < 2) {
                sides[next]++
                break
            }
            b = next
        }
        return LoonyEndgame.part(total, cost)
    }

    /** The part made of the first [length] boxes of [chain] and those reached through the joint [box]. */
    private fun through(box: Int, length: Int): Int {
        for (i in 0 until length) worths[i] = p.points[chain[i]]
        var n = length
        var b = box
        while (true) {
            sides[b] = 4
            worths[n++] = p.points[b]
            var e = -1
            for (x in p.edgesOf(b)) if (!isDrawn(x)) e = x
            if (e < 0) break
            mark(e)
            val next = p.across(e, b)
            if (next < 0) break
            if (sides[next] < 2) {
                sides[next]++
                break
            }
            b = next
        }
        return valued!!.part(worths, n, false)
    }

    private fun inChain(box: Int, length: Int): Boolean {
        for (i in 0 until length) if (chain[i] == box) return true
        return false
    }

    private fun touches(b: Int): Boolean {
        for (e in p.edgesOf(b)) if (!isDrawn(e)) {
            val other = p.across(e, b)
            if (other >= 0 && sides[other] < 2) return true
        }
        return false
    }

    private var loop = false

    /** Writes the run of two-sided boxes through [start] to [chain], in order, and returns its length. */
    private fun trace(start: Int): Int {
        loop = false
        // Walk to one end first.
        var b = start
        var from = -1
        while (true) {
            val e = nextEdge(b, from)
            val next = p.across(e, b)
            if (next < 0 || sides[next] != 2) break
            if (next == start) {
                loop = true
                break
            }
            from = e
            b = next
        }
        // Back from that end to the other one.
        var n = 0
        if (loop) {
            b = start
            from = -1
        } else {
            from = nextEdge(b, from)
        }
        while (true) {
            chain[n++] = b
            seen[b] = round
            val e = nextEdge(b, from)
            val next = p.across(e, b)
            if (next < 0 || sides[next] != 2 || next == start && loop) return n
            from = e
            b = next
        }
    }

    private fun nextEdge(b: Int, not: Int): Int {
        for (e in p.edgesOf(b)) if (e != not && !isDrawn(e)) return e
        error("Box $b has no other open edge")
    }

    private fun part(length: Int): Int {
        if (valued != null) {
            for (i in 0 until length) worths[i] = p.points[chain[i]]
            return valued.part(worths, length, loop)
        }
        var total = 0
        for (i in 0 until length) total += p.points[chain[i]]
        val cost = when {
            loop -> {
                var least = Int.MAX_VALUE
                for (i in 0 until length) {
                    var sum = 0
                    for (k in 0..3) sum += p.points[chain[(i + k) % length]]
                    least = minOf(least, sum)
                }
                least
            }
            length < 3 -> LoonyEndgame.NONE
            else -> maxOf(
                p.points[chain[0]] + p.points[chain[1]], p.points[chain[length - 1]] + p.points[chain[length - 2]],
            )
        }
        return LoonyEndgame.part(total, cost)
    }
}
