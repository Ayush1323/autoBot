package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.rules.CardRules
import com.mindinventory.autobot.core.rules.Rules
import com.mindinventory.autobot.core.rules.SkullRules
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

    private fun start(r: Random, gifts: Double, square: Int? = null, values: String? = null): BoardState {
        val g = if (square == null) BoardGeometry(8, 6) else BoardGeometry(square + 1, square + 1)
        val drawn = HashSet<Edge>()
        val lines = if (square == null) 18 + r.nextInt(7) else g.edgeCount / 4 + r.nextInt(3)
        for (e in g.allEdges().shuffled(r)) {
            if (drawn.size >= lines) break
            if (g.boxesOf(e).all { b -> g.edgesOf(b).count { it in drawn } < 2 }) drawn.add(e)
        }
        return withGifts(BoardState(g, drawn), gifts, r).let {
            when (values) {
                null -> it
                "x" -> withMultipliers(it, r)
                "+" -> withSums(it, r)
                else -> withValues(it, r)
            }
        }
    }

    /** Final lead of ME in points. Rules.apply refuses illegal moves. */
    private fun play(me: Chooser, opponent: Chooser, from: BoardState, holder: Player = Player.ME): Int {
        var s = from
        val began = from.headStart
        val cards = System.getenv("DUEL_CARDS").orEmpty().split(",").filter { it.isNotEmpty() }.map(PowerCard::valueOf).toMutableList()
        val judge = HybridEngine(Random(1))
        // The dragon burns another corner each time, up to four times in the recorded matches.
        val dragon = System.getenv("DUEL_DRAGON") != null
        val fire = Random(from.occupied.hashCode())
        var next = 30 + fire.nextInt(5)
        val phoenixAt = 30 + Random(from.occupied.hashCode() + 1).nextInt(12)
        var drawn = 0
        var seen = 0
        var last: Int? = null
        val advisor = CardAdvisor()
        while (!Rules.isGameOver(s)) {
            val early = System.getenv("DUEL_PHOENIX") == "early"
            if (s.toMove == Player.OPPONENT && s.opponentOpens > 0 && (onlyChainsLeft(s) || (early && s.occupied.size >= phoenixAt))) {
                s = if (early) phoenix(s).copy(opponentOpens = 0) else usePhoenix(s)
                continue
            }
            if (cards.isNotEmpty() && s.toMove == holder) {
                val rest = judge.chooseMove(s, SearchBudget(maxMillis = 20)).score
                val play = advisor.advise(s, cards, rest)
                if (play != null) {
                    if (System.getenv("DUEL_SHOW") != null) println("CARD ${play.card} gain ${play.gain} lead ${s.lead(holder)} rest $rest open ${s.geometry.boxCount - s.owners.size}")
                    cards.remove(play.card)
                    s = afterCard(s, play)
                    continue
                }
            }
            val mover = s.toMove
            val before = s.skulls
            s = Rules.apply(s, (if (s.toMove == Player.ME) me else opponent).move(s)).state
            for (skull in before) if (skull in s.owners) s = burst(s, skull, fire).copy(toMove = mover)
            drawn++
            if (dragon && seen < 4 && drawn >= next) {
                last = (0..3).filter { it != last }.random(fire)
                s = burn(s, last)
                next = 8 + fire.nextInt(18)
                drawn = 0
                seen++
            }
        }
        return s.lead(Player.ME) - began
    }

    private fun afterCard(s: BoardState, play: CardPlay): BoardState = when (play.card) {
        PowerCard.SOLDIER -> CardRules.blast(s, play.box)
        PowerCard.MASKED_MAN -> CardRules.steal(s, play.box)
        PowerCard.PENGUIN -> CardRules.deliver(s, play.box)
        PowerCard.ARCHER -> CardRules.erase(s, setOf(play.line!!))
        PowerCard.BLACK_FOX, PowerCard.ORANGE_FOX -> CardRules.run(s, play.card, play.box)
        else -> CardRules.erase(s, CardRules.bullLines(s, play.card, play.box))
    }

    /** What follows when the box of [skull] is closed: see [SkullRules]. All numbers change, but not the score. */
    private fun burst(s: BoardState, skull: BoxId, random: Random): BoardState {
        val way = SkullRules.ways(s.geometry, skull).random(random)
        val fresh = sums(s.geometry, random)
        val next = CardRules.erase(s, way.lines)
        val opened = next.copy(owners = next.owners - way.boxes.toSet(), specials = next.specials.filter { it.box != skull })
        val changed = opened.copy(values = fresh)
        return changed.copy(headStart = opened.lead(Player.ME) - changed.lead(Player.ME) + opened.headStart)
    }

    /** Erases the lines of a corner of two by three boxes, but not those shared with the rest of the board. */
    private fun burn(s: BoardState, corner: Int): BoardState {
        val rows = if (corner < 2) 0..2 else 4..6
        val cols = if (corner % 2 == 0) 0..1 else 3..4
        val lines = s.geometry.allBoxes().filter { it.row in rows && it.col in cols }.flatMap { s.geometry.edgesOf(it) }.filter { e ->
            s.geometry.boxesOf(e).all { it.row in rows && it.col in cols }
        }.toSet()
        return s.copy(occupied = s.occupied - lines, owners = s.owners.filterKeys { it.row !in rows || it.col !in cols })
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
                start(Random(i), 0.0, values = if (i == 0) "x" else "disco").copy(opponentOpens = 3 * i),
            )
        }
    }

    /**
     * A measurement, not a check: DUEL=<pairs of games> ./gradlew :core:engine:test --tests '*DuelTest*' -i
     * DUEL_VALUES=1 (boxes worth -1 to 4), x (row times column, each 1 to 3) or + (row plus column, with skulls), both not told to DUEL_OLD unless DUEL_BLIND=0, DUEL_GIFTS, DUEL_MILLIS, DUEL_OLD_MILLIS, DUEL_THREADS, DUEL_SQUARE (boxes per side) and DUEL_SEED (other boards), DUEL_LEAD (this
     * version's lead from earlier boards, not counted in the result) vary it. DUEL_OLD names a folder with the compiled classes of an earlier version to play against. With DUEL_PHOENIX=any or
     * best (chains opened by it) this version is the opponent, has the card (DUEL_OPENS=1: a penguin), and plays against DUEL_OLD or itself.
     * With DUEL_PHOENIX=early it uses the card after 30 to 41 lines, as recorded in Mexico; DUEL_HIDE=1 then does not tell the other side of it.
     * With DUEL_DRAGON=1 corners burn as in the arena with multipliers.
     * DUEL_CARDS=SOLDIER,PENGUIN and so on gives these cards to this version.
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
        val values = System.getenv("DUEL_VALUES")
        val pool = Executors.newFixedThreadPool(maxOf(1, 5 / threads))
        val games = (0 until pairs!!).map { i ->
            pool.submit(Callable {
                val s = start(Random((System.getenv("DUEL_SEED")?.toLong() ?: 5000L) + i), gifts, square, values)
                val me = engine(HybridEngine(Random(i), threads), millis)
                if (phoenix) {
                    val knows = earlier?.invoke() ?: engine(HybridEngine(Random(-i), threads), millis)
                    val tested = if (System.getenv("DUEL_HIDE") == null) knows else Chooser { knows.move(it.copy(opponentOpens = 0)) }
                    val card = s.copy(opponentOpens = System.getenv("DUEL_OPENS")?.toInt() ?: BoardState.PHOENIX_OPENS)
                    listOf(play(tested, me, card), play(tested, me, card.copy(toMove = Player.OPPONENT)))
                } else {
                    listOf(play(me, opponent(), s.copy(headStart = lead)), -play(opponent(), me, s.copy(headStart = -lead), Player.OPPONENT))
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
