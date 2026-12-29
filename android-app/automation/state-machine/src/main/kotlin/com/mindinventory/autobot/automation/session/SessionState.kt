package com.mindinventory.autobot.automation.session

enum class SessionState {
    IDLE, INITIALIZING, WAITING, BOARD_DETECTED, ANALYZING, MAKING_MOVE, WAITING_FOR_OPPONENT,
    MATCH_COMPLETE, PAUSED, STOPPED;

    fun canMoveTo(next: SessionState): Boolean = when {
        next == this -> true
        this == STOPPED -> false
        next == STOPPED -> true
        next == PAUSED -> this != IDLE
        else -> next in when (this) {
            IDLE -> setOf(INITIALIZING)
            INITIALIZING -> setOf(WAITING)
            WAITING -> setOf(BOARD_DETECTED, WAITING_FOR_OPPONENT, MATCH_COMPLETE)
            BOARD_DETECTED -> setOf(ANALYZING, WAITING, WAITING_FOR_OPPONENT, MATCH_COMPLETE)
            ANALYZING -> setOf(MAKING_MOVE, WAITING, MATCH_COMPLETE)
            MAKING_MOVE -> setOf(BOARD_DETECTED, WAITING_FOR_OPPONENT, WAITING, MATCH_COMPLETE)
            WAITING_FOR_OPPONENT -> setOf(BOARD_DETECTED, WAITING, MATCH_COMPLETE)
            MATCH_COMPLETE -> setOf(WAITING)
            PAUSED -> setOf(WAITING)
            STOPPED -> emptySet()
        }
    }
}

data class SessionConfig(
    val maxRuntimeMillis: Long = 30 * 60_000L,
    val minConfidence: Double = 0.85,
    val pollMillis: Long = 500,
    /** Wait between looks at a screen that is not a match, to save battery. Null uses [pollMillis]. */
    val idlePollMillis: Long? = null,
    /** How long an unknown or low-confidence screen is tolerated before the session stops. */
    val unknownTimeoutMillis: Long = 15_000,
    /** How long any other wait (loading, opponent, power-up choice) may last. */
    val waitTimeoutMillis: Long = 120_000,
    val confirmTimeoutMillis: Long = 5_000,
    val maxRetries: Int = 2,
    val searchMillis: Long = 1_000,
    /** The same once few safe moves are left, when the board is decided. */
    val decisiveSearchMillis: Long = searchMillis,
    val restartMatches: Boolean = false,
    val maxMatches: Int = 1,
    /** After a match, keep watching for the next one the user opens instead of stopping. */
    val stayForNextMatch: Boolean = false,
    /**
     * A board that contradicts the earlier one (a line gone, for example after a power-up) is taken as
     * the new truth once it has been read the same way this many times. 0 stops the session instead.
     */
    val acceptChangedBoardAfter: Int = 0,
    /**
     * How many moves in a row may go unconfirmed before the session stops, for adapters that cannot
     * resend. After each, the board is read afresh. 0 stops at the first.
     */
    val toleratedUnconfirmed: Int = 0,
    /** Boxes per side of the square boards that are followed by another one in the same match. */
    val boardsBeforeLast: Set<Int> = emptySet(),
    /** Use the player's power cards when [com.mindinventory.autobot.core.engine.CardAdvisor] advises it. */
    val useCards: Boolean = false,
    /** How long the effect of a card may take to show. */
    val cardTimeoutMillis: Long = 15_000,
    /** A normal turn for this long, with the card still lit, means that it was not used. */
    val cardUnusedMillis: Long = 2_500,
    /** How often each card is tried in one match when it shows no effect. */
    val cardTries: Int = 2,
    /** How long after closing a box with a skull no input is sent. The game takes about two seconds until it shows what follows. */
    val skullMillis: Long = 3_000,
)

data class SessionStatus(
    val sessionId: String = "",
    val state: SessionState = SessionState.IDLE,
    val detail: String = "",
    val activeMillis: Long = 0,
    val matches: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val draws: Int = 0,
    val movesMade: Int = 0,
    val cardsUsed: Int = 0,
    val lastEvalMillis: Long = 0,
    val lastConfidence: Double = 0.0,
    val errors: Int = 0,
)
