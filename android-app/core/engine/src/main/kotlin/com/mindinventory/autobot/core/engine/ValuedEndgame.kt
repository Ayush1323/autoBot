package com.mindinventory.autobot.core.engine

/**
 * Estimates endgames made only of chains and loops when some boxes cost points ([Position.mixed]). It takes the
 * place of [LoonyEndgame], whose assumption that every open box is taken does not hold then.
 *
 * Whoever answers an opened chain has two results to choose from: the points taken when staying on the move, and
 * the net points when passing the turn back, usually by leaving the last two boxes. Boxes that cost points are left
 * alone where possible; the player who has to make the very last moves gets them. Chains are assumed to be
 * opened from the cheapest to the dearest, so values are estimates, unlike those of [LoonyEndgame].
 *
 * Not thread safe.
 */
internal class ValuedEndgame {
    private val known = HashMap<Long, Int>()
    private var stay = IntArray(1024 * OPTIONS)
    private var pass = IntArray(1024 * OPTIONS)
    private var left = IntArray(1024)
    private var most = IntArray(1024)

    /** The way of opening that gives the other player least, as found by [examine]. */
    private var ways = 0
    private var mostStay = 0
    private val wayStay = IntArray(MAX_BOXES + 1)
    private val wayPass = IntArray(MAX_BOXES + 1)
    private val wayAt = IntArray(MAX_BOXES + 1)
    private val sums = IntArray(MAX_BOXES + 1)
    private val run = IntArray(MAX_BOXES)
    private var width = 0
    private val both = IntArray((MAX_BOXES + 1) * (MAX_BOXES + 1))
    private val before = IntArray(MAX_BOXES + 1)
    private val behind = IntArray(MAX_BOXES + 1)
    private val passBefore = IntArray(MAX_BOXES + 1)
    private val passBehind = IntArray(MAX_BOXES + 1)

    /** A number for the chain or loop whose boxes are worth the first [n] of [points], in order. */
    fun part(points: IntArray, n: Int, loop: Boolean): Int {
        var key = if (loop) 1L else 2L
        for (i in 0 until n) key = key * 1_000_003 + points[i] + 64
        known[key]?.let { return it }
        val id = known.size
        if (id == left.size) {
            left = left.copyOf(2 * id)
            most = most.copyOf(2 * id)
            stay = stay.copyOf(2 * id * OPTIONS)
            pass = pass.copyOf(2 * id * OPTIONS)
        }
        examine(points, n, loop)
        for (o in 0 until OPTIONS) {
            val way = minOf(o, ways - 1)
            stay[id * OPTIONS + o] = wayStay[way]
            pass[id * OPTIONS + o] = wayPass[way]
        }
        // What nobody wants to take.
        var total = 0
        for (i in 0 until n) total += points[i]
        left[id] = maxOf(0, wayStay[0] - total)
        most[id] = mostStay
        known[key] = id
        return id
    }

    /** Points for a player who opens the part and takes it at once. */
    fun total(part: Int): Int = most[part]

    /** Points that stay behind when the turn is passed back, or -1 if that is not possible. */
    fun cost(part: Int): Int = pass[part * OPTIONS].let { if (it == IMPOSSIBLE) -1 else maxOf(0, (stay[part * OPTIONS] - it) / 2) }

    /** Sorts the first [n] of [parts], the cheapest first. */
    fun sort(parts: IntArray, n: Int) {
        for (i in 1 until n) {
            val x = parts[i]
            var j = i - 1
            while (j >= 0 && after(parts[j], x)) {
                parts[j + 1] = parts[j]
                j--
            }
            parts[j + 1] = x
        }
    }

    private fun after(a: Int, b: Int): Boolean {
        val difference = stay[a * OPTIONS] - stay[b * OPTIONS]
        return if (difference != 0) difference > 0 else pass[a * OPTIONS] > pass[b * OPTIONS]
    }

    /**
     * Net points for the player who has to open one of the first [n] of [parts], which are sorted. [pot] is what the boxes that
     * nobody wants cost the player who makes the last moves.
     */
    fun value(parts: IntArray, n: Int, pot: Int): Int {
        var value = -pot
        for (i in 0 until n) value -= left[parts[i]]
        for (i in n - 1 downTo 0) {
            val at = parts[i] * OPTIONS
            var least = Int.MAX_VALUE
            for (o in at until at + OPTIONS) {
                val answer = if (pass[o] == IMPOSSIBLE) stay[o] + value else maxOf(stay[o] + value, pass[o] - value)
                if (answer < least) least = answer
            }
            value = -least
        }
        return value
    }

    /** Edges that open [s], leaving out those that are never better for the player who opens it than another one. */
    fun openings(p: Position, s: RawStructure): List<Int> {
        val n = s.boxes.size
        examine(IntArray(n) { p.points[s.boxes[it]] }, n, s.kind == StructureKind.LOOP)
        return (0 until ways).map { edgeAt(p, s, wayAt[it]) }
    }

    /** Edge [k] of a chain is the one before its box number [k]. */
    private fun edgeAt(p: Position, s: RawStructure, k: Int): Int {
        val n = s.boxes.size
        fun shared(a: Int, b: Int) = p.edgesOf(a).first { !p.isDrawn(it) && p.across(it, a) == b }
        if (s.kind == StructureKind.LOOP) return shared(s.boxes[(k + n - 1) % n], s.boxes[k % n])
        if (k in 1 until n) return shared(s.boxes[k - 1], s.boxes[k])
        val end = s.boxes[if (k == 0) 0 else n - 1]
        val open = p.edgesOf(end).filter { !p.isDrawn(it) }
        if (n == 1) return open[if (k == 0) 0 else 1]
        val inner = shared(end, s.boxes[if (k == 0) 1 else n - 2])
        return open.first { it != inner }
    }

    /** Finds the results of every way to open a part and keeps those that may be best for the opener. */
    private fun examine(points: IntArray, n: Int, loop: Boolean) {
        ways = 0
        mostStay = 0
        if (!loop) {
            System.arraycopy(points, 0, run, 0, n)
            prepare(n)
        }
        for (k in if (loop) 0 until n else 0..n) {
            val stays: Int
            var passes = IMPOSSIBLE
            if (loop) {
                for (i in 0 until n) run[i] = points[(k + i) % n]
                prepare(n)
                stays = closed(0, n)
                passes = closedPass(n)
            } else {
                stays = before[k] + behind[k]
                if (passBefore[k] != IMPOSSIBLE) passes = passBefore[k] + behind[k]
                if (passBehind[k] != IMPOSSIBLE) passes = maxOf(passes, passBehind[k] + before[k])
            }
            mostStay = maxOf(mostStay, stays)
            keep(k, stays, passes)
        }
    }

    /** Points for the player to move from an open chain, when staying on the move. Set by [open]. */
    var openStay = 0
        private set

    /** The same when passing the turn on, or [IMPOSSIBLE]. */
    var openPass = 0
        private set

    /** Examines a chain that can be taken now from its first box on, and from its last one too if [both]. */
    fun open(points: IntArray, n: Int, both: Boolean) {
        System.arraycopy(points, 0, run, 0, n)
        prepare(n)
        openStay = if (both) closed(0, n) else behind[0]
        openPass = if (both) closedPass(n) else passBehind[0]
    }

    private fun keep(at: Int, stays: Int, passes: Int) {
        for (i in 0 until ways) if (wayStay[i] <= stays && wayPass[i] <= passes) return
        var n = 0
        for (i in 0 until ways) if (wayStay[i] < stays || wayPass[i] < passes) {
            wayStay[n] = wayStay[i]
            wayPass[n] = wayPass[i]
            wayAt[n++] = wayAt[i]
        }
        // The least passed back first: that is the usual fight. Only OPTIONS of them are used by value().
        var i = n
        while (i > 0 && wayPass[i - 1] > passes) {
            wayStay[i] = wayStay[i - 1]
            wayPass[i] = wayPass[i - 1]
            wayAt[i] = wayAt[i - 1]
            i--
        }
        wayStay[i] = stays
        wayPass[i] = passes
        wayAt[i] = at
        ways = n + 1
    }

    /**
     * Fills the tables for the first [n] boxes of [run], for every place k between two boxes: the most points from taking
     * boxes in order from there and stopping anywhere ([behind], and [before] in the other direction); and the net points
     * when some are taken and the turn is then passed by drawing a line between or behind the others ([passBehind],
     * [passBefore]). The boxes before that line can then be taken from both ends.
     */
    private fun prepare(n: Int) {
        width = n + 1
        sums[0] = 0
        for (i in 0 until n) sums[i + 1] = sums[i] + run[i]
        for (i in 0..n) {
            both[i * width + i] = 0
            var highest = IMPOSSIBLE
            var least = 0
            for (j in i + 1..n) {
                val total = sums[j] - sums[i]
                if (j == i + 1) {
                    // A single box left is taken last.
                    both[i * width + j] = maxOf(0, total)
                } else {
                    // Either all are taken, or two or more in a row are left.
                    highest = maxOf(highest, sums[j - 2])
                    least = minOf(least, sums[j] - highest)
                    both[i * width + j] = maxOf(total - least, 0)
                }
            }
        }
        before[0] = 0
        for (k in 1..n) before[k] = maxOf(0, run[k - 1] + before[k - 1])
        behind[n] = 0
        for (k in n - 1 downTo 0) behind[k] = maxOf(0, run[k] + behind[k + 1])
        for (k in 0..n) {
            var best = if (k == 0 || passBefore[k - 1] == IMPOSSIBLE) IMPOSSIBLE else run[k - 1] + passBefore[k - 1]
            for (line in 0..k - 2) best = maxOf(best, -closed(line, k) - before[line])
            passBefore[k] = best
        }
        for (k in n downTo 0) {
            var best = if (k == n || passBehind[k + 1] == IMPOSSIBLE) IMPOSSIBLE else run[k] + passBehind[k + 1]
            for (line in k + 2..n) best = maxOf(best, -closed(k, line) - behind[line])
            passBehind[k] = best
        }
    }

    /** Most points from boxes [from] until [to] when they can be taken from both ends. */
    private fun closed(from: Int, to: Int) = both[from * width + to]

    /** Passing the turn on when both ends are open: two or more boxes stay on each side of the line. */
    private fun closedPass(n: Int): Int {
        var best = IMPOSSIBLE
        var before = 0
        for (first in 0..n - 4) {
            var behind = 0
            for (last in n downTo first + 4) {
                for (line in first + 2..last - 2) {
                    best = maxOf(best, before + behind - closed(first, line) - closed(line, last))
                }
                behind += run[last - 1]
            }
            before += run[first]
        }
        return best
    }

    companion object {
        const val IMPOSSIBLE = -1_000
        private const val OPTIONS = 3
        private const val MAX_BOXES = 128
    }
}
