package com.mindinventory.autobot.core.models

/** Platform-independent image: row-major 0xAARRGGBB pixels. */
class ArgbImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0 && pixels.size == width * height) { "Bad image ${width}x$height" }
    }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]
}

data class PixelPoint(val x: Float, val y: Float)

enum class ScreenState {
    SPLASH, LOADING, POWER_UP_SELECTION, MATCH_BOARD, PLAYER_TURN, OPPONENT_TURN, MATCH_RESULT, HOME, UNKNOWN
}

enum class MatchOutcome { WIN, LOSS, DRAW, UNKNOWN }

data class ScreenClassification(val state: ScreenState, val confidence: Double)

/** A board as seen on screen. [dots] is indexed [row][col] in screen pixels. */
data class BoardObservation(
    val geometry: BoardGeometry,
    val occupied: Set<Edge>,
    val owners: Map<BoxId, Player>,
    val specials: List<SpecialElement>,
    val dots: List<List<PixelPoint>>,
    val confidence: Double,
    /** Points of the boxes whose picture was recognized, in arenas that show a legend. */
    val values: Map<BoxId, Int> = emptyMap(),
    /** Boxes tinted by the turtle's shield. They are in [owners] too. */
    val shielded: Set<BoxId> = emptySet(),
    /** Whether dice decide which lines may be drawn; see [Dice]. */
    val dice: Boolean = false,
    /** What the player has rolled, or null while that is not certain. */
    val roll: Int? = null,
)

interface ScreenClassifier {
    fun classify(image: ArgbImage): ScreenClassification
}

interface BoardDetector {
    /** Returns null when no regular dot lattice can be found. */
    fun detect(image: ArgbImage): BoardObservation?
}
