package com.mindinventory.autobot.core.models

/** Power cards whose effect is known; see docs/SPECIAL_MECHANICS.md. */
enum class PowerCard {
    /** Erases the four lines around a box. Boxes that lose a line lose their owner. The turn goes on. */
    SOLDIER,

    /** A box of the opponent becomes the player's. The turn goes on. */
    MASKED_MAN,

    /** Three lines appear at once and the turn goes on. Only seen in use by opponents; never used by the bot. */
    PHOENIX,

    /** Completes a box that lacks two lines and the turn goes on. */
    PENGUIN,

    /** Erases the upright lines of a whole row of boxes. Boxes that lose a line lose their owner. The turn goes on. */
    ORANGE_BULL,

    /** The same for the level lines of a column. */
    BLUE_BULL,

    /** Erases one line; both boxes beside it lose their owner. The turn goes on. */
    ARCHER,

    /** Runs down from a closed box of the player to the edge of the board and closes every open box on its way. The turn goes on. */
    BLACK_FOX,

    /** The same to the right. */
    ORANGE_FOX,
}

enum class CardState {
    /** Lit: may be used now. */
    READY,

    /** Dimmed during the other player's turn. */
    WAITING,

    /** Grey for the rest of the match. */
    USED,

    /** An empty or locked place, or not recognized. */
    OTHER,
}

/** One of the card places of a match. [card] is null unless it is a known card that is [CardState.READY]. */
data class CardSlot(val state: CardState, val card: PowerCard?, val center: PixelPoint)

/** The player's own card places first, then those of the opponent. */
data class CardTable(val own: List<CardSlot> = emptyList(), val opponent: List<CardSlot> = emptyList())

fun interface CardReader {
    fun read(image: ArgbImage): CardTable
}
