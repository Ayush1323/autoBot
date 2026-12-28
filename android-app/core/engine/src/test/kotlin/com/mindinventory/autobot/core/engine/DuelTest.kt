package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.rules.CardRules
import com.mindinventory.autobot.core.rules.Rules
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random

/** Whole games on boards like the real ones: 8x6 dots with about 20 given lines, or square ones with about 15, no box open. */
class DuelTest {
    private fun interface Chooser { fun move(state: BoardState): Edge }

    private fun start(r: Random, gifts: Double, square: Int? = null, values: Boolean = false): BoardState {
        val g = if (square == null) BoardGeometry(8, 6) else BoardGeometry(square + 1, square + 1)
        val drawn = HashSet<Edge>()
        val lines = if (square == null) 18 + r.nextInt(7) else g.edgeCount / 4 + r.nextInt(3)
        for (e in g.allEdges().shuffled(r)) {
            if (drawn.size >= lines) break
            if (g.boxesOf(e).all { b -> g.edgesOf(b).count { it in drawn } < 2 }) drawn.add(e)
        }
        return withGifts(BoardState(g, drawn), gifts, r).let { if (values) withValues(it, r) else it }
    }

    /** Final lead of ME in points. Rules.apply refuses illegal moves. */
    private fun play(me: Chooser, opponent: Chooser, from: BoardState): Int {
        var s = from
        var soldier = System.getenv("DUEL_SOLDIER") == "1"
        val judge = HybridEngine(Random(1))
        val advisor = CardAdvisor()
        while (!Rules.isGameOver(s)) {
            if (s.toMove == Player.OPPONENT && s.opponentOpens > 0 && onlyChainsLeft(s)) {
                s = usePhoenix(s)
                continue
            }
            if (soldier && s.toMove == Player.ME) {
                val rest = judge.chooseMove(s, SearchBudget(maxMillis = 20)).score
                advisor.advise(s, listOf(PowerCard.SOLDIER), rest)?.let {
                    s = CardRules.blast(s, it.box)
                    soldier = false
                }
            }
            s = Rules.apply(s, (if (s.toMove == Player.ME) me else opponent).move(s)).state
        }
        return s.score(Player.ME) - s.score(Player.OPPONENT)
    }

    private fun onlyChainsLeft(s: BoardState) = Position(s).let { p ->
        p.sideCounts[3] == 0 && (0 until p.edgeCount).none { !p.isDrawn(it) && p.isSafe(it) }
    }

    /** As in the recorded matches: three lines at once that open boxes, and the turn goes on. */
    private fun usePhoenix(s: BoardState): BoardState {
        val p = Position(s)
        val chains = structuresOf(p).let { all ->
            if (System.getenv("DUEL_PHOENIX") == "best") all.sortedByDescending { it.boxes.size } else all.shuffled(Random(p.hash))
        }
        val lines = chains.take(s.opponentOpens).map { openingOf(p, it) }
        var next = s.copy(opponentOpens = 0)
        for (e in lines) next = Rules.apply(next, s.geometry.edgeAt(e)).state.copy(toMove = Player.OPPONENT)
        return next
    }

    private fun engine(e: StrategyEngine, millis: Long) = Chooser { e.chooseMove(it, SearchBudget(maxMillis = millis)).move }

    @Test fun hybridPlaysLegalGames() {
        for (i in 0 until 2) {
            play(engine(HybridEngine(Random(i)), 5), engine(HybridEngine(Random(-i), threads = 3), 5), start(Random(i), 0.15))
            play(
                engine(HybridEngine(Random(i), threads = 3), 5), engine(HybridEngine(Random(-i)), 5),
                start(Random(i), 0.0, square = 5).copy(opponentOpens = 3),
            )
            play(
                engine(HybridEngine(Random(i), threads = 3), 5), engine(HybridEngine(Random(-i)), 5),
                start(Random(i), 0.0, values = true).copy(opponentOpens = 3 * i),
            )
        }
    }

    /**
     * A measurement, not a check: DUEL=<pairs of games> ./gradlew :core:engine:test --tests '*DuelTest*' -i
     * DUEL_VALUES=1 (boxes worth -1 to 4, which DUEL_OLD is not told), DUEL_GIFTS, DUEL_MILLIS, DUEL_OLD_MILLIS, DUEL_THREADS, DUEL_SQUARE (boxes per side) and DUEL_LEAD (this
     * version's lead from earlier boards, not counted in the result) vary it. DUEL_OLD names a folder with the compiled classes of an earlier version to play against. With DUEL_PHOENIX=any or
     * best (chains opened by it) this version is the opponent, has the card (DUEL_OPENS=1: a penguin), and plays against DUEL_OLD or itself.
     * DUEL_SOLDIER=1 adds a soldier card for the other side.
     */
    @Test fun duel() {
        val pairs = System.getenv("DUEL")?.toIntOrNull()
        assumeTrue(pairs != null)
        val gifts = System.getenv("DUEL_GIFTS")?.toDouble() ?: 0.0
        val millis = System.getenv("DUEL_MILLIS")?.toLong() ?: 60
        val oldMillis = System.getenv("DUEL_OLD_MILLIS")?.toLong() ?: millis
        val old = System.getenv("DUEL_OLD")
        // Loaded once: classes loaded again for every game would start uncompiled and slow.
        val earlier = old?.let { earlier(File(it), oldMillis) }
        fun opponent() = earlier?.invoke() ?: engine(MinimaxEngine(), oldMillis)
        val threads = System.getenv("DUEL_THREADS")?.toInt() ?: 1
        val square = System.getenv("DUEL_SQUARE")?.toInt()
        val lead = System.getenv("DUEL_LEAD")?.toInt() ?: 0
        val phoenix = System.getenv("DUEL_PHOENIX") != null
        val values = System.getenv("DUEL_VALUES") != null
        val pool = Executors.newFixedThreadPool(maxOf(1, 5 / threads))
        val games = (0 until pairs!!).map { i ->
            pool.submit(Callable {
                val s = start(Random(5000L + i), gifts, square, values)
                val me = engine(HybridEngine(Random(i), threads), millis)
                if (phoenix) {
                    val tested = earlier?.invoke() ?: engine(HybridEngine(Random(-i), threads), millis)
                    val card = s.copy(opponentOpens = System.getenv("DUEL_OPENS")?.toInt() ?: BoardState.PHOENIX_OPENS)
                    listOf(play(tested, me, card), play(tested, me, card.copy(toMove = Player.OPPONENT)))
                } else {
                    listOf(play(me, opponent(), s.copy(headStart = lead)), -play(opponent(), me, s.copy(headStart = -lead)))
                }
            })
        }.flatMap { it.get() }
        pool.shutdown()
        println("DUEL wins=${games.count { it > 0 }} losses=${games.count { it < 0 }} draws=${games.count { it == 0 }} margin=${games.average()} matches=${games.count { it + lead > 0 }}")
    }

    /** The engine classes come from [classes], everything else (such as the board model) from this version. */
    private fun earlier(classes: File, millis: Long): () -> Chooser {
        val prefix = "com.mindinventory.autobot.core.engine."
        val loader = object : URLClassLoader(arrayOf(classes.toURI().toURL()), javaClass.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> =
                if (name.startsWith(prefix)) findLoadedClass(name) ?: findClass(name) else super.loadClass(name, resolve)
        }
        val type = loader.loadClass(prefix + "HybridEngine")
        val budgetType = loader.loadClass(prefix + "SearchBudget")
        val random = Class.forName("kotlin.random.Random")
        val create = type.getConstructor(random)
        val budget = budgetType.getConstructor(Long::class.java, Long::class.java, Int::class.java).newInstance(millis, 2_000_000L, 64)
        val choose = type.getMethod("chooseMove", BoardState::class.java, budgetType)
        val move = loader.loadClass(prefix + "MoveDecision").getMethod("getMove")
        return {
            val engine = create.newInstance(Random(7))
            // Versions up to 0.5.4 cannot read the points of boxes with pictures, nor who owns them.
            val blind = System.getenv("DUEL_BLIND") != "0"
            Chooser { s ->
                val seen = if (blind && s.values.isNotEmpty()) s.copy(values = emptyMap(), owners = emptyMap()) else s
                move.invoke(choose.invoke(engine, seen, budget)) as Edge
            }
        }
    }
}
