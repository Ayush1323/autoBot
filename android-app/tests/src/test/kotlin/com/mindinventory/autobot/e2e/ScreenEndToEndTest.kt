package com.mindinventory.autobot.e2e

import com.mindinventory.autobot.automation.adapters.AuthorizationPolicy
import com.mindinventory.autobot.automation.adapters.GestureDriver
import com.mindinventory.autobot.automation.adapters.MoveGesture
import com.mindinventory.autobot.automation.adapters.ScreenGameAdapter
import com.mindinventory.autobot.automation.session.SessionConfig
import com.mindinventory.autobot.automation.session.SessionController
import com.mindinventory.autobot.core.engine.HybridEngine
import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.PixelPoint
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.ScreenState
import com.mindinventory.autobot.vision.classification.NormalizedRect
import com.mindinventory.autobot.vision.classification.ScreenTemplate
import com.mindinventory.autobot.vision.classification.TemplateScreenClassifier
import com.mindinventory.autobot.vision.detection.LatticeBoardDetector
import kotlin.math.abs
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Test

private const val APP = "com.example.authorized"
private const val WIDTH = 720
private const val HEIGHT = 1280

/** Synthetic frames made of plain shapes. */
private object Frames {
    fun render(screen: ScreenState, state: BoardState): ArgbImage {
        val pixels = IntArray(WIDTH * HEIGHT) { 0xFFFFFFFF.toInt() }
        fun rect(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) {
            for (y in y0 until y1) for (x in x0 until x1) pixels[y * WIDTH + x] = color or (0xFF shl 24)
        }
        if (screen == ScreenState.MATCH_RESULT) {
            rect(0, 0, WIDTH, HEIGHT, 0x203050)
            rect(120, 300, 600, 520, 0xF0C040)
            rect(200, 900, 520, 1000, 0x40C040)
            return ArgbImage(WIDTH, HEIGHT, pixels)
        }
        // Turn indicator.
        if (screen == ScreenState.PLAYER_TURN) rect(36, 30, 324, 130, 0x2060D0) else rect(396, 30, 684, 130, 0xD06020)

        val g = state.geometry
        val pitch = pitch(g)
        state.owners.forEach { (box, player) ->
            val a = dot(g, box.row, box.col)
            val b = dot(g, box.row + 1, box.col + 1)
            val inset = pitch / 8
            rect(
                a.first + inset, a.second + inset, b.first - inset, b.second - inset,
                if (player == Player.ME) 0x96BEFF else 0xFFAAAA,
            )
        }
        val t = maxOf(3, pitch / 14)
        for (e in state.occupied) {
            val (x, y) = dot(g, e.row, e.col)
            if (e.orientation == Orientation.HORIZONTAL) rect(x, y - t / 2, x + pitch, y - t / 2 + t, 0x1E5AC8)
            else rect(x - t / 2, y, x - t / 2 + t, y + pitch, 0x1E5AC8)
        }
        val radius = maxOf(4, pitch / 9)
        for (r in 0 until g.dotRows) for (c in 0 until g.dotCols) {
            val (cx, cy) = dot(g, r, c)
            for (y in -radius..radius) for (x in -radius..radius) {
                if (x * x + y * y <= radius * radius) pixels[(cy + y) * WIDTH + cx + x] = 0xFF303030.toInt()
            }
        }
        return ArgbImage(WIDTH, HEIGHT, pixels)
    }

    fun pitch(g: BoardGeometry) = minOf(WIDTH / (g.dotCols + 1), HEIGHT * 7 / 10 / g.dotRows)

    fun dot(g: BoardGeometry, row: Int, col: Int): Pair<Int, Int> {
        val p = pitch(g)
        return (WIDTH - p * (g.dotCols - 1)) / 2 + col * p to (HEIGHT - p * (g.dotRows - 1)) / 2 + row * p
    }

    fun edgeAt(g: BoardGeometry, point: PixelPoint): Edge? = g.allEdges().firstOrNull { e ->
        val a = dot(g, e.row, e.col)
        val horizontal = e.orientation == Orientation.HORIZONTAL
        val b = if (horizontal) dot(g, e.row, e.col + 1) else dot(g, e.row + 1, e.col)
        abs(point.x - (a.first + b.first) / 2f) < 8 && abs(point.y - (a.second + b.second) / 2f) < 8
    }

    fun classifier(): TemplateScreenClassifier {
        val empty = BoardState(BoardGeometry(4, 4))
        val board = listOf(NormalizedRect(0f, 0.15f, 1f, 0.9f))
        return TemplateScreenClassifier(
            listOf(
                ScreenTemplate(ScreenState.PLAYER_TURN, render(ScreenState.PLAYER_TURN, empty), board),
                ScreenTemplate(ScreenState.OPPONENT_TURN, render(ScreenState.OPPONENT_TURN, empty), board),
                ScreenTemplate(ScreenState.MATCH_RESULT, render(ScreenState.MATCH_RESULT, empty)),
            ),
        )
    }
}

/** One class per board, so that Gradle can run the two long games side by side. */
abstract class ScreenGame {
    companion object {
        @BeforeClass @JvmStatic fun load() = nu.pattern.OpenCV.loadLocally()
    }

    protected suspend fun TestScope.play(geometry: BoardGeometry, seed: Int, opponentStarts: Boolean) {
        val game = SimulatedGame(geometry, seed, { testScheduler.currentTime }, opponentStarts)
        var expected = MatchOutcome.UNKNOWN
        val log = RecordingLog { expected = game.outcome }
        val gestures = object : GestureDriver {
            override fun foregroundPackage() = APP
            override suspend fun tap(point: PixelPoint): Boolean {
                val edge = Frames.edgeAt(geometry, point)
                if (edge == null) game.illegalInputs++ else game.play(edge)
                return true
            }

            override suspend fun drag(from: PixelPoint, to: PixelPoint) = false
        }
        val adapter = ScreenGameAdapter(
            { val screen = game.screen; Frames.render(screen, game.state) },
            Frames.classifier(), LatticeBoardDetector(), gestures,
            AuthorizationPolicy(APP, acknowledged = true), MoveGesture.TAP_EDGE,
        )
        val controller = SessionController(
            adapter, HybridEngine(), SessionConfig(searchMillis = 20), { null }, log,
            clock = { testScheduler.currentTime },
            engineContext = StandardTestDispatcher(testScheduler),
        )
        controller.run()
        val label = "$geometry seed $seed"
        assertEquals("$label ${log.problems}", "Match complete", log.stopReason)
        assertEquals(label, expected, log.matches.single().outcome)
        assertEquals(label, 0, controller.status.value.errors)
        assertEquals(label, 0, game.illegalInputs)
        assertEquals(label, game.myMoves.size, controller.status.value.movesMade)
    }
}

class SmallBoardEndToEndTest : ScreenGame() {
    @Test fun smallBoard() = runTest(timeout = 5.minutes) {
        for (seed in 0 until 3) play(BoardGeometry(4, 4), seed, opponentStarts = seed % 2 == 1)
    }
}

class ReferenceBoardEndToEndTest : ScreenGame() {
    @Test fun referenceSizeBoard() = runTest(timeout = 5.minutes) {
        play(BoardGeometry(8, 6), 5, opponentStarts = true)
    }
}
