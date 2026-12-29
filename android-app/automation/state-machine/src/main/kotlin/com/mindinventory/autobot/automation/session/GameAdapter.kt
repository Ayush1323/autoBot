package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.CardTable
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.models.ScreenClassification
import com.mindinventory.autobot.core.models.ScreenState

data class Observation(
    val screen: ScreenClassification,
    val board: BoardObservation? = null,
    val outcome: MatchOutcome = MatchOutcome.UNKNOWN,
    val cards: CardTable = CardTable(),
) {
    companion object {
        val UNKNOWN = Observation(ScreenClassification(ScreenState.UNKNOWN, 0.0))
    }
}

sealed interface ExecuteResult {
    /** The input was sent. It still has to be confirmed by observing the board. */
    data object Sent : ExecuteResult
    data class Rejected(val reason: String) : ExecuteResult

    /** The session was paused or stopped before any input was sent. */
    data object Interrupted : ExecuteResult
}

/** Pluggable connection to an authorized game or test environment. */
interface GameAdapter {
    suspend fun observe(): Observation

    /**
     * Must re-validate the screen and the move before sending any input, and must check
     * [stillAllowed] and coroutine cancellation immediately before sending it.
     */
    suspend fun execute(move: Edge, stillAllowed: () -> Boolean = { true }): ExecuteResult

    /**
     * Uses a power card of the player on [box], or on [line] beside it, with the same checks as [execute] before each input.
     * Whether it had an effect has to be confirmed by observing the match.
     */
    suspend fun playCard(card: PowerCard, box: BoxId, line: Edge? = null, stillAllowed: () -> Boolean = { true }): ExecuteResult =
        ExecuteResult.Rejected("Cards are not supported")

    /**
     * False when an unconfirmed input must never be repeated, for example because observations can be
     * stale or lag behind the game.
     */
    val canResend: Boolean get() = true

    val canRestart: Boolean get() = false

    suspend fun restart(): Boolean = false
}
