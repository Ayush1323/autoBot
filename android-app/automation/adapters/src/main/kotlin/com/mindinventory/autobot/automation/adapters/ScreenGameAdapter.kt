package com.mindinventory.autobot.automation.adapters

import com.mindinventory.autobot.automation.session.ExecuteResult
import com.mindinventory.autobot.automation.session.GameAdapter
import com.mindinventory.autobot.automation.session.Observation
import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.BoardDetector
import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.CardReader
import com.mindinventory.autobot.core.models.CardTable
import com.mindinventory.autobot.core.models.Dice
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.PixelPoint
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.models.ScreenClassifier
import com.mindinventory.autobot.core.models.ScreenState
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** The user names the one app that may be controlled and confirms they are authorized to automate it. */
data class AuthorizationPolicy(val packageName: String, val acknowledged: Boolean) {
    fun allows(foregroundPackage: String?): Boolean =
        acknowledged && packageName.isNotBlank() && foregroundPackage == packageName
}

/** Latest screen frame at display resolution, or null if none is available. */
fun interface FrameSource {
    suspend fun capture(): ArgbImage?
}

interface GestureDriver {
    fun foregroundPackage(): String?
    suspend fun tap(point: PixelPoint): Boolean
    suspend fun drag(from: PixelPoint, to: PixelPoint): Boolean
}

enum class MoveGesture { TAP_EDGE, DRAG_BETWEEN_DOTS }

/** Plays through screen capture and input gestures, only inside the authorized app. */
class ScreenGameAdapter(
    private val frames: FrameSource,
    private val classifier: ScreenClassifier,
    private val detector: BoardDetector,
    private val gestures: GestureDriver,
    private val policy: AuthorizationPolicy,
    private val moveGesture: MoveGesture = MoveGesture.TAP_EDGE,
    private val minConfidence: Double = 0.85,
    private val cards: CardReader = CardReader { CardTable() },
) : GameAdapter {

    /** A held or lagging frame can make a registered move look missing, so never tap again. */
    override val canResend: Boolean get() = false

    override suspend fun observe(): Observation = observe {}

    private suspend fun observe(onFrame: (ArgbImage) -> Unit): Observation {
        if (!policy.allows(gestures.foregroundPackage())) return Observation.UNKNOWN
        val image = frames.capture() ?: return Observation.UNKNOWN
        onFrame(image)
        val screen = classifier.classify(image)
        val hasBoard = screen.state == ScreenState.PLAYER_TURN ||
            screen.state == ScreenState.OPPONENT_TURN ||
            screen.state == ScreenState.MATCH_BOARD
        if (!hasBoard) return Observation(screen)
        return Observation(screen, detector.detect(image), cards = cards.read(image))
    }

    /**
     * Taps the card and then the middle of the box or line. While a card is selected the game shows its own view, which is
     * not recognized as a turn; the board is still in its place, and only then is the box tapped. The card itself is
     * tapped only once, because a second tap selects nothing any more.
     *
     * A bull chooses its row or column itself about two seconds after the card is tapped, so nothing else is tapped.
     */
    override suspend fun playCard(card: PowerCard, box: BoxId, line: Edge?, stillAllowed: () -> Boolean): ExecuteResult {
        var analyzed: ArgbImage? = null
        val seen = observe { analyzed = it }
        if (!isMyTurn(seen)) return ExecuteResult.Rejected("Not confidently the player's turn")
        val board = seen.board?.takeIf { it.confidence >= minConfidence }
            ?: return ExecuteResult.Rejected("Board not read confidently")
        // Around a complete box every line is drawn, so a tap on it can never draw a line by mistake. The penguin needs an
        // open box; there the tap is sent only while the game shows the view of the card.
        val complete = box in board.owners
        if (complete == (card == PowerCard.PENGUIN)) return ExecuteResult.Rejected("The card does not fit the box")
        if (line != null && line !in board.occupied) return ExecuteResult.Rejected("The line is not drawn")
        val slot = seen.cards.own.firstOrNull { it.card == card } ?: return ExecuteResult.Rejected("The card is not ready")
        blocked(stillAllowed)?.let { return it }
        if (!gestures.tap(slot.center)) return ExecuteResult.Rejected("The system did not accept the gesture")
        if (card == PowerCard.ORANGE_BULL || card == PowerCard.BLUE_BULL) return ExecuteResult.Sent

        val before = analyzed!!
        val first = board.dots.first().first()
        val last = board.dots.last().last()
        val a = board.dots[box.row][box.col]
        val b = board.dots[box.row + 1][box.col + 1]
        val target = if (line == null) PixelPoint((a.x + b.x) / 2, (a.y + b.y) / 2) else middleOf(board, line)
        var steady = 0
        var boxTaps = 0
        var wait = 0
        for (look in 1..CARD_LOOKS) {
            delay(CARD_LOOK_MILLIS)
            blocked(stillAllowed)?.let { return if (boxTaps > 0) ExecuteResult.Sent else it }
            val frame = frames.capture() ?: continue
            val screen = classifier.classify(frame)
            val sure = screen.confidence >= minConfidence
            val plain = sure && screen.state == ScreenState.PLAYER_TURN
            if (boxTaps > 0 && plain) return ExecuteResult.Sent
            if (sure && (screen.state == ScreenState.OPPONENT_TURN || screen.state == ScreenState.MATCH_RESULT)) {
                return if (boxTaps > 0) ExecuteResult.Sent else ExecuteResult.Rejected("The turn ended before the card was used")
            }
            // Dimmed or tinted is fine, something else in its place is not.
            val there = similarity(before, frame, first, last) >= SAME_PLACE && similarity(before, frame, a, b) >= SAME_PLACE
            steady = if (there) steady + 1 else 0
            if (--wait > 0 || steady < 2 || (plain && (look < PLAIN_LOOKS || !complete))) continue
            if (!gestures.tap(target)) {
                return ExecuteResult.Rejected("The system did not accept the gesture")
            }
            if (++boxTaps == MAX_BOX_TAPS) return ExecuteResult.Sent
            wait = LOOKS_BETWEEN_BOX_TAPS
        }
        return if (boxTaps > 0) ExecuteResult.Sent
        else ExecuteResult.Rejected("The board was not visible after the card was tapped")
    }

    private fun middleOf(board: BoardObservation, line: Edge): PixelPoint {
        val a = board.dots[line.row][line.col]
        val b = if (line.orientation == Orientation.HORIZONTAL) board.dots[line.row][line.col + 1] else board.dots[line.row + 1][line.col]
        return PixelPoint((a.x + b.x) / 2, (a.y + b.y) / 2)
    }

    /** How alike the two pictures are between the corners, whatever their brightness: 1 the same, about 0 unrelated. */
    private fun similarity(p: ArgbImage, q: ArgbImage, from: PixelPoint, to: PixelPoint): Double {
        if (p.width != q.width || p.height != q.height) return 0.0
        val margin = (to.x - from.x) / 10
        fun light(i: ArgbImage, n: Int): Double {
            val x = from.x - margin + (to.x - from.x + 2 * margin) * (n % SAMPLES) / (SAMPLES - 1)
            val y = from.y - margin + (to.y - from.y + 2 * margin) * (n / SAMPLES) / (SAMPLES - 1)
            val c = i[x.toInt().coerceIn(0, i.width - 1), y.toInt().coerceIn(0, i.height - 1)]
            return ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3.0
        }
        val u = DoubleArray(SAMPLES * SAMPLES) { light(p, it) }
        val v = DoubleArray(SAMPLES * SAMPLES) { light(q, it) }
        val mu = u.average()
        val mv = v.average()
        var uv = 0.0
        var uu = 0.0
        var vv = 0.0
        for (n in u.indices) {
            uv += (u[n] - mu) * (v[n] - mv)
            uu += (u[n] - mu) * (u[n] - mu)
            vv += (v[n] - mv) * (v[n] - mv)
        }
        return if (uu < 1.0 || vv < 1.0) 0.0 else uv / sqrt(uu * vv)
    }

    private fun isMyTurn(seen: Observation) =
        seen.screen.state == ScreenState.PLAYER_TURN && seen.screen.confidence >= minConfidence

    /** The last checks before any input. */
    private suspend fun blocked(stillAllowed: () -> Boolean): ExecuteResult? {
        if (!policy.allows(gestures.foregroundPackage())) return ExecuteResult.Rejected("The game is not in front")
        currentCoroutineContext().ensureActive()
        return if (stillAllowed()) null else ExecuteResult.Interrupted
    }

    override suspend fun execute(move: Edge, stillAllowed: () -> Boolean): ExecuteResult {
        var analyzed: ArgbImage? = null
        val seen = observe { analyzed = it }
        if (!isMyTurn(seen)) return ExecuteResult.Rejected("Not confidently the player's turn")
        val board = seen.board?.takeIf { it.confidence >= minConfidence }
            ?: return ExecuteResult.Rejected("Board not read confidently")
        if (move !in board.geometry || move in board.occupied) return ExecuteResult.Rejected("Move is not legal")
        if (board.dice && move.orientation != board.roll?.let(Dice::allowed)) return ExecuteResult.Rejected("The dice do not allow the line")

        val a = board.dots[move.row][move.col]
        val b = if (move.orientation == Orientation.HORIZONTAL) board.dots[move.row][move.col + 1]
        else board.dots[move.row + 1][move.col]
        // A banner or dialog may have appeared over the target while the frame was being analyzed.
        val fresh = frames.capture() ?: return ExecuteResult.Rejected("No current frame")
        // Only the middle of the target line: neighboring lines blink and would always look changed.
        val length = maxOf(abs(a.x - b.x), abs(a.y - b.y))
        val horizontal = move.orientation == Orientation.HORIZONTAL
        val halfWidth = length * if (horizontal) ALONG else ACROSS
        val halfHeight = length * if (horizontal) ACROSS else ALONG
        if (changed(analyzed!!, fresh, (a.x + b.x) / 2, (a.y + b.y) / 2, halfWidth, halfHeight, board.dice)) {
            return ExecuteResult.Rejected("The screen changed around the target")
        }
        // The app in front, or whether to go on, can change while the frame was being analyzed.
        blocked(stillAllowed)?.let { return it }
        val sent = when (moveGesture) {
            MoveGesture.TAP_EDGE -> gestures.tap(PixelPoint((a.x + b.x) / 2, (a.y + b.y) / 2))
            MoveGesture.DRAG_BETWEEN_DOTS -> gestures.drag(a, b)
        }
        return if (sent) ExecuteResult.Sent else ExecuteResult.Rejected("The system did not accept the gesture")
    }

    /** With [glows], more or less gold over the same picture is no change: the lines that the dice allow pulse. */
    private fun changed(
        before: ArgbImage, after: ArgbImage, x: Float, y: Float, rx: Float, ry: Float, glows: Boolean,
    ): Boolean {
        if (before.width != after.width || before.height != after.height) return true
        var total = 0
        var different = 0
        for (py in (y - ry).toInt().coerceAtLeast(0)..(y + ry).toInt().coerceAtMost(before.height - 1)) {
            for (px in (x - rx).toInt().coerceAtLeast(0)..(x + rx).toInt().coerceAtMost(before.width - 1)) {
                val p = before[px, py]
                val q = after[px, py]
                val delta = abs((p shr 16 and 255) - (q shr 16 and 255)) +
                    abs((p shr 8 and 255) - (q shr 8 and 255)) + abs((p and 255) - (q and 255))
                total++
                if (delta > SAME_COLOR && !(glows && differsByGold(p, q))) different++
            }
        }
        return total == 0 || different > total / 10
    }

    private fun differsByGold(p: Int, q: Int): Boolean {
        var along = 0.0
        var whole = 0.0
        for (shift in CHANNELS) {
            val toGold = (GOLD shr shift and 255) - (p shr shift and 255)
            along += toGold * ((q shr shift and 255) - (p shr shift and 255))
            whole += toGold * toGold
        }
        if (whole < 1.0) return true
        val share = (along / whole).coerceIn(-MOST_GOLD, MOST_GOLD)
        return CHANNELS.sumOf { shift ->
            val start = p shr shift and 255
            abs((q shr shift and 255) - start - share * ((GOLD shr shift and 255) - start))
        } <= SAME_COLOR
    }

    private companion object {
        /** The view for choosing a box was open for about 5 seconds in a recorded match. */
        const val CARD_LOOKS = 14
        const val CARD_LOOK_MILLIS = 300L

        /** If the screen looks like a normal turn for this many looks, the card may have been selected without a view. */
        const val PLAIN_LOOKS = 5
        const val MAX_BOX_TAPS = 3

        const val LOOKS_BETWEEN_BOX_TAPS = 4
        const val SAMPLES = 48
        const val SAME_PLACE = 0.7
        const val SAME_COLOR = 48

        /** The glow of the lines that the dice allow, and how much of it was seen at most. */
        const val GOLD = 0xCEA50F
        const val MOST_GOLD = 0.6
        val CHANNELS = intArrayOf(16, 8, 0)
        const val ALONG = 0.3f
        const val ACROSS = 0.15f
    }
}
