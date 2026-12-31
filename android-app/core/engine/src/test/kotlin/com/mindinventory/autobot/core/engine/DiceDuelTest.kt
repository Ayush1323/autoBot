package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Dice
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.rules.CardRules
import com.mindinventory.autobot.core.rules.Rules
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Whole games on the board of the Las Vegas arena, where dice decide which lines may be drawn. */
class DiceDuelTest {
    private fun interface Chooser { fun move(state: BoardState): Edge }

    private fun start(r: Random): BoardState {
        val g = BoardGeometry(8, 6)
        val drawn = HashSet<Edge>()
        for (e in g.allEdges().shuffled(r)) {
            if (drawn.size >= 18 + r.nextInt(3)) break
            if (g.boxesOf(e).all { b -> g.edgesOf(b).count { it in drawn } < 2 }) drawn.add(e)
        }
        return BoardState(g, drawn)
    }

    private fun play(me: Chooser, other: Chooser, from: BoardState, dice: Random, cards: Set<PowerCard> = emptySet()): Int {
        var s = from
        val left = cards.toMutableSet()
        val judge = HybridEngine(Random(1))
        val advisor = CardAdvisor(judge = judge)
        while (!Rules.isGameOver(s)) {
            val roll = dice.nextInt(1, 7)
            if (lines(s, roll).isEmpty()) {
                s = s.copy(toMove = s.toMove.other())
                continue
            }
            s = s.copy(roll = roll)
            if (s.toMove == Player.ME && left.isNotEmpty()) {
                val play = advisor.advise(s, left, judge.chooseMove(s, SearchBudget(maxMillis = 40)).score)
                if (play != null) {
                    left.remove(play.card)
                    if (play.card == PowerCard.MASKED_MAN) {
                        s = CardRules.steal(s, play.box)
                    } else if (play.card == PowerCard.ORANGE_BULL || play.card == PowerCard.BLUE_BULL) {
                        s = CardRules.erase(s, CardRules.bullLines(s, play.card, play.box))
                    } else {
                        val after = if (play.card == PowerCard.PENGUIN) CardRules.deliver(s, play.box) else CardRules.run(s, play.card, play.box)
                        s = after.copy(values = after.values + (after.owners.keys - s.owners.keys).associateWith { roll }, roll = null)
                        continue
                    }
                }
            }
            val move = (if (s.toMove == Player.ME) me else other).move(s)
            assertEquals(Dice.allowed(roll), move.orientation)
            val done = Rules.apply(s, move)
            s = done.state.copy(values = s.values + done.completed.associateWith { roll }, roll = null)
        }
        return s.lead(Player.ME)
    }

    /** Closes boxes, else draws a safe line, else gives away as little as possible: a sensible player without a plan. */
    private fun simple(r: Random) = Chooser { s ->
        fun sides(e: Edge, n: Int) = s.geometry.boxesOf(e).count { b -> s.geometry.edgesOf(b).count { it in s.occupied } == n }
        val moves = Rules.legalMoves(s).filter { it.orientation == Dice.allowed(s.roll!!) }.shuffled(r)
        moves.filter { sides(it, 3) > 0 }.maxByOrNull { sides(it, 3) } ?: moves.minBy { sides(it, 2) }
    }

    private fun engine(seed: Int, millis: Long, threads: Int = 1): Chooser {
        val e = HybridEngine(Random(seed), threads)
        return Chooser { e.chooseMove(it, SearchBudget(maxMillis = millis)).move }
    }

    /** DICE_TUNING=<exploration>,<clear lead>,<few> */
    private fun tuned(seed: Int, millis: Long): Chooser {
        val v = (System.getenv("DICE_TUNING") ?: return engine(seed, millis)).split(",")
        val e = DiceEngine(Random(seed), 1, DiceTuning(v[0].toDouble(), v[1].toDouble(), v[2].toInt())) { error("one thread") }
        return Chooser { e.chooseMove(it, SearchBudget(maxMillis = millis)).move }
    }

    /** The chance of [Player.ME] to win with the best play of both, straight from the rules. */
    private fun chance(s: BoardState, known: HashMap<Triple<Set<Edge>, Player, Int>, Double>): Double {
        val lead = s.lead(Player.ME)
        if (Rules.isGameOver(s)) return if (lead > 0) 1.0 else if (lead == 0) 0.5 else 0.0
        return known.getOrPut(Triple(s.occupied, s.toMove, lead)) {
            val rolls = Dice.NUMBERS.filter { lines(s, it).isNotEmpty() }
            fun mean(who: Player) = rolls.sumOf { roll ->
                val values = lines(s, roll).map { chance(after(s.copy(toMove = who), it, roll), known) }
                if (who == Player.ME) values.max() else values.min()
            } / 6
            // Passing to and fro until a line can be drawn.
            val pass = 1 - rolls.size / 6.0
            (mean(s.toMove) + pass * mean(s.toMove.other())) / (1 - pass * pass)
        }
    }

    /** The lines that may be drawn. Without any the turn passes, as seen on 2026-12-29 at 18:49. */
    private fun lines(s: BoardState, roll: Int): List<Edge> = Rules.legalMoves(s).filter { it.orientation == Dice.allowed(roll) }

    private fun after(s: BoardState, line: Edge, paid: Int): BoardState =
        Rules.apply(s, line).let { r -> r.state.copy(values = s.values + r.completed.associateWith { paid }, roll = null) }

    @Test fun theLastLinesArePlayedPerfectly() {
        val g = BoardGeometry(4, 4)
        for (seed in 1..12) {
            val r = Random(seed)
            val drawn = g.allEdges().shuffled(r).drop(8).toSet()
            val closed = g.allBoxes().filter { b -> g.edgesOf(b).all { it in drawn } }
            val s = BoardState(
                g, drawn, closed.associateWith { if (r.nextBoolean()) Player.ME else Player.OPPONENT },
                values = closed.associateWith { r.nextInt(1, 7) },
            ).let { s -> s.copy(roll = Dice.NUMBERS.shuffled(r).first { lines(s, it).isNotEmpty() }) }
            val known = HashMap<Triple<Set<Edge>, Player, Int>, Double>()
            val options = lines(s, s.roll!!).associateWith { chance(after(s, it, s.roll!!), known) }
            val decision = HybridEngine(Random(seed)).chooseMove(s, SearchBudget(maxMillis = 20))
            assertTrue(decision.exact)
            assertEquals("seed $seed", options.values.max(), options.getValue(decision.move), 1e-3)
        }
    }

    @Test fun playsLegalGames() {
        for (i in 0 until 2) play(engine(i, 5, threads = 1 + 2 * i), simple(Random(i)), start(Random(i)), Random(i))
    }

    /** A measurement, not a check: DICE=<pairs of games>, DICE_MILLIS, DICE_AGAINST=<milliseconds of the engine it plays against>, DICE_TUNING, DICE_CARDS=<of the first player> */
    @Test fun duel() {
        val pairs = System.getenv("DICE")?.toIntOrNull()
        assumeTrue(pairs != null)
        val millis = System.getenv("DICE_MILLIS")?.toLong() ?: 60
        val against = System.getenv("DICE_AGAINST")?.toLong()
        val cards = System.getenv("DICE_CARDS")?.split(",")?.map(PowerCard::valueOf)?.toSet().orEmpty()
        val pool = Executors.newFixedThreadPool(5)
        val games = (0 until pairs!!).map { i ->
            pool.submit(Callable {
                val seed = (System.getenv("DICE_SEED")?.toInt() ?: 7000) + i
                val s = start(Random(seed))
                fun other() = if (against == null) simple(Random(-seed)) else engine(-seed, against)
                listOf(
                    play(tuned(seed, millis), other(), s, Random(seed), cards),
                    play(tuned(seed, millis), other(), s.copy(toMove = Player.OPPONENT), Random(seed), cards),
                )
            })
        }.flatMap { it.get() }
        pool.shutdown()
        println("DICE wins=${games.count { it > 0 }} losses=${games.count { it < 0 }} draws=${games.count { it == 0 }} margin=${games.average()}")
        assertTrue(games.isNotEmpty())
    }
}
