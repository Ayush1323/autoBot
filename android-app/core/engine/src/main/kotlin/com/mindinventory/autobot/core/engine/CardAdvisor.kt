package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.rules.CardRules
import com.mindinventory.autobot.core.rules.Rules

/**
 * Use [card] on [box], or on [line] beside it. A bull runs through the row or column of [box], but cannot be aimed; nor can the archer.
 * [gain] is the expected change of the lead in points.
 */
data class CardPlay(val card: PowerCard, val box: BoxId, val gain: Int, val line: Edge? = null)

/** What a box is worth on average compared to a normal board, on which every box counts one point. */
fun pointScale(state: BoardState): Double =
    if (state.values.isEmpty()) 1.0 else maxOf(1.0, state.geometry.allBoxes().sumOf(state::pointsOf).toDouble() / state.geometry.boxCount)

/**
 * Decides whether to use a power card now. An unused card is kept after a win, but every card is lost
 * after a defeat, so a card is saved only when the match looks won without it. Otherwise it is used at a
 * good opportunity, or when waiting is not expected to bring more: the rest of the board is played out quickly to see how much the
 * card would gain in the turns to come, and whether there will be one.
 *
 * On the last board no card is used while many boxes are open: what it wins then is fought over again, and in one arena may burn.
 * In duels against the same engine without cards, waiting raised the wins with a penguin from 25 to 40 of 50, with an orange bull
 * from 23 to 38, and with a masked man from 62 to 82 %.
 *
 * What the soldier, the archer and the masked man bring is won in the same turn and can be counted. A bull or a penguin
 * changes how the rest of the board will go, so the board with and without it is searched.
 */
class CardAdvisor(
    private val player: StrategyEngine = MinimaxEngine(),
    private val judge: StrategyEngine = HybridEngine(),
) {
    /** [rest] is the expected net points of the remaining moves for the player to move. */
    fun advise(state: BoardState, ready: Collection<PowerCard>, rest: Int): CardPlay? {
        val lead = state.lead(state.toMove) + rest
        val scale = pointScale(state)
        val open = state.geometry.boxCount - state.owners.size
        if (state.lastBoard && open > LATE * state.geometry.boxCount) return null
        // The surest way comes first: a searched gain is only an estimate.
        return advisePlain(state, ready, lead, scale, open) ?: adviseSearched(state, ready, lead, scale, open)
    }

    private fun adviseSearched(state: BoardState, ready: Collection<PowerCard>, lead: Int, scale: Double, open: Int): CardPlay? {
        val plays = ready.distinct().flatMap { searched(state, it) }
        if (plays.isEmpty() || lead >= SAFE_LEAD * scale || (open <= 2 && lead > 0)) return null
        val needed = scale * if (!state.lastBoard) FULL else if (open <= LAST_BOXES || lead < 0) LITTLE else GOOD
        /** The lead expected at the end. */
        fun outcome(of: BoardState) = of.lead(state.toMove) +
            if (Rules.isGameOver(of)) 0 else judge.chooseMove(of, SearchBudget(maxMillis = JUDGE_MILLIS)).score
        val without = outcome(state)
        return plays.map { (play, after) -> play.copy(gain = outcome(after) - without) }.filter { it.gain >= needed }.maxByOrNull { it.gain }
    }

    /** The most promising uses of [card] with the board after each. */
    private fun searched(state: BoardState, card: PowerCard): List<Pair<CardPlay, BoardState>> = when (card) {
        PowerCard.ORANGE_BULL, PowerCard.BLUE_BULL -> CardRules.bullTarget(state, card)?.let { box ->
            val lines = CardRules.bullLines(state, card, box)
            val hit = state.owners.keys.filter { b -> state.geometry.edgesOf(b).any { it in lines } }
            val lost = hit.sumOf { if (state.owners[it] == state.toMove) -state.pointsOf(it) else state.pointsOf(it) }
            if (lost <= 0 || hit.any { it in state.shielded }) null else CardPlay(card, box, 0) to CardRules.erase(state, lines)
        }.let(::listOfNotNull)
        PowerCard.PENGUIN -> {
            val p = Position(state)
            structuresOf(p).sortedByDescending { s -> s.boxes.sumOf { p.points[it] } }.take(TRIED)
                .map { s -> state.geometry.boxAt(s.boxes.maxBy { p.points[it] }) }
                .map { box -> CardPlay(card, box, 0) to CardRules.deliver(state, box) }
        }
        else -> emptyList()
    }

    private fun advisePlain(state: BoardState, ready: Collection<PowerCard>, lead: Int, scale: Double, open: Int): CardPlay? {
        val now = ready.distinct().mapNotNull { best(state, it) }.filter { it.gain > 0 }
        if (now.isEmpty()) return null
        if (!state.lastBoard) {
            // The next board gives another chance, so only the best opportunities count, or a good one when behind.
            return now.filter { it.gain >= (if (lead < 0) GOOD else FULL) * scale }.maxByOrNull { it.gain }
        }
        if (lead >= SAFE_LEAD * scale || (open <= 2 && lead > 0)) return null
        // Good enough: a slightly better moment might never come.
        val dearest = state.values.values.maxOrNull() ?: 0
        fun good(card: PowerCard): Double = when (card) {
            PowerCard.SOLDIER -> GOOD * scale
            PowerCard.ARCHER -> maxOf(GOOD_SHOT, 3 * dearest).toDouble()
            else -> maxOf(GOOD_STEAL, 2 * dearest).toDouble()
        }
        now.filter { it.gain >= good(it.card) }
            .maxByOrNull { it.gain }?.let { return it }
        val later = laterGains(state, now.map { it.card })
        return now.filter { play ->
            val next = later.getValue(play.card)
            play.gain > next || (play.gain == next && open <= LAST_BOXES)
        }.maxByOrNull { it.gain }
    }

    private fun best(state: BoardState, card: PowerCard): CardPlay? = when (card) {
        PowerCard.SOLDIER -> bestBlast(state)
        PowerCard.MASKED_MAN -> bestSteal(state)
        PowerCard.ARCHER -> bestShot(state)
        PowerCard.PHOENIX, PowerCard.PENGUIN, PowerCard.ORANGE_BULL, PowerCard.BLUE_BULL -> null
    }

    /** The most each card would gain in a later turn of the player, 0 if none is expected. */
    private fun laterGains(from: BoardState, cards: List<PowerCard>): Map<PowerCard, Int> {
        val gains = cards.associateWith { 0 }.toMutableMap()
        val me = from.toMove
        var state = from
        var opponentMoved = false
        while (!Rules.isGameOver(state)) {
            if (state.toMove != me) opponentMoved = true
            else if (opponentMoved) for (card in cards) {
                gains[card] = maxOf(gains.getValue(card), best(state, card)?.gain ?: 0)
            }
            state = Rules.apply(state, player.chooseMove(state, SearchBudget(maxMillis = PLAY_MILLIS)).move).state
        }
        return gains
    }

    private fun bestBlast(state: BoardState): CardPlay? = state.geometry.allBoxes()
        .mapNotNull { box -> CardRules.blastGain(state, box)?.let { CardPlay(PowerCard.SOLDIER, box, it) } }
        .maxByOrNull { it.gain }

    private fun bestShot(state: BoardState): CardPlay? = CardRules.archerTarget(state)?.let { line ->
        CardRules.shotGain(state, line)?.let { CardPlay(PowerCard.ARCHER, state.geometry.boxesOf(line).first { b -> b in state.owners }, it, line) }
    }

    /** The dearest box; among equals one that a later blast would not win anyway. */
    private fun bestSteal(state: BoardState): CardPlay? {
        val blast = bestBlast(state)?.box
        val near = if (blast == null) emptySet() else state.geometry.edgesOf(blast).flatMap { state.geometry.boxesOf(it) }.toSet()
        return state.owners.filterValues { it == state.toMove.other() }.keys.filter { it !in state.shielded }
            .maxWithOrNull(compareBy<BoxId> { state.pointsOf(it) }.thenBy { it !in near })
            ?.let { CardPlay(PowerCard.MASKED_MAN, it, 2 * state.pointsOf(it)) }
    }

    private companion object {
        /** The share of open boxes above which cards wait: 20 of 35. */
        const val LATE = 0.58

        /** A lead that even a well placed enemy card does not turn around. */
        const val SAFE_LEAD = 12

        /** Four boxes of the opponent. */
        const val GOOD = 8

        /** A box with a gift; where boxes show their points, the dearest kind of box. */
        const val GOOD_STEAL = 6

        /** Two boxes, one of them with a gift. */
        const val GOOD_SHOT = 8
        const val LAST_BOXES = 12

        /** Enough for a card whose effect is searched, when behind or near the end. */
        const val LITTLE = 3

        /** How many uses of such a card are searched, and for how long each. */
        const val TRIED = 3
        const val JUDGE_MILLIS = 40L

        /** A box and all four around it, all of the opponent. */
        const val FULL = 10

        /** For each move of the quick playing out; solved positions need less. */
        const val PLAY_MILLIS = 8L
    }
}
