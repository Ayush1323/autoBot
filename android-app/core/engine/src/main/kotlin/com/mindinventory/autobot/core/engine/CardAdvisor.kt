package com.mindinventory.autobot.core.engine

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.rules.CardRules
import com.mindinventory.autobot.core.rules.Rules

/** [gain] is the expected change of the lead in points. */
data class CardPlay(val card: PowerCard, val box: BoxId, val gain: Int)

/**
 * Decides whether to use a power card now. An unused card is kept after a win, but every card is lost
 * after a defeat, so a card is saved only when the match looks won without it. Otherwise it is used at a
 * good opportunity, or when waiting is not expected to bring more: the rest of the board is played out quickly to see how much the
 * card would gain in the turns to come, and whether there will be one.
 */
class CardAdvisor(private val player: StrategyEngine = MinimaxEngine()) {
    /** [rest] is the expected net points of the remaining moves for the player to move. */
    fun advise(state: BoardState, ready: Collection<PowerCard>, rest: Int): CardPlay? {
        val now = ready.distinct().mapNotNull { best(state, it) }.filter { it.gain > 0 }
        if (now.isEmpty()) return null
        val lead = state.lead(state.toMove) + rest
        if (!state.lastBoard) {
            // The next board gives another chance, so only the best opportunities count, or a good one when behind.
            return now.filter { it.gain >= if (lead < 0) GOOD else FULL }.maxByOrNull { it.gain }
        }
        val open = state.geometry.boxCount - state.owners.size
        if (lead >= SAFE_LEAD || (open <= 2 && lead > 0)) return null
        // Good enough: a slightly better moment might never come.
        now.filter { it.gain >= if (it.card == PowerCard.SOLDIER) GOOD else GOOD_STEAL }.maxByOrNull { it.gain }?.let { return it }
        val later = laterGains(state, now.map { it.card })
        return now.filter { play ->
            val next = later.getValue(play.card)
            play.gain > next || (play.gain == next && open <= LAST_BOXES)
        }.maxByOrNull { it.gain }
    }

    private fun best(state: BoardState, card: PowerCard): CardPlay? = when (card) {
        PowerCard.SOLDIER -> bestBlast(state)
        PowerCard.MASKED_MAN -> bestSteal(state)
        PowerCard.PHOENIX, PowerCard.PENGUIN -> null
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

    /** The dearest box; among equals one that a later blast would not win anyway. */
    private fun bestSteal(state: BoardState): CardPlay? {
        val blast = bestBlast(state)?.box
        val near = if (blast == null) emptySet() else state.geometry.edgesOf(blast).flatMap { state.geometry.boxesOf(it) }.toSet()
        return state.owners.filterValues { it == state.toMove.other() }.keys
            .maxWithOrNull(compareBy<BoxId> { state.pointsOf(it) }.thenBy { it !in near })
            ?.let { CardPlay(PowerCard.MASKED_MAN, it, 2 * state.pointsOf(it)) }
    }

    private companion object {
        /** A lead that even a well placed enemy card does not turn around. */
        const val SAFE_LEAD = 12

        /** Four boxes of the opponent. */
        const val GOOD = 8

        /** A box with a gift. */
        const val GOOD_STEAL = 6
        const val LAST_BOXES = 12

        /** A box and all four around it, all of the opponent. */
        const val FULL = 10

        /** For each move of the quick playing out; solved positions need less. */
        const val PLAY_MILLIS = 8L
    }
}
