package com.mindinventory.autobot.automation.adapters

import com.mindinventory.autobot.automation.session.ExecuteResult
import com.mindinventory.autobot.automation.session.LogLevel
import com.mindinventory.autobot.automation.session.MatchRecord
import com.mindinventory.autobot.automation.session.SessionConfig
import com.mindinventory.autobot.automation.session.SessionController
import com.mindinventory.autobot.automation.session.SessionLog
import com.mindinventory.autobot.core.engine.MoveDecision
import com.mindinventory.autobot.core.engine.SearchBudget
import com.mindinventory.autobot.core.engine.StrategyEngine
import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.BoardDetector
import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.CardSlot
import com.mindinventory.autobot.core.models.CardState
import com.mindinventory.autobot.core.models.CardTable
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Orientation
import com.mindinventory.autobot.core.models.PixelPoint
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.models.ScreenClassification
import com.mindinventory.autobot.core.models.ScreenClassifier
import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val APP = "com.example.authorized"
private val GEOMETRY = BoardGeometry(3, 3)
private val H = Edge(Orientation.HORIZONTAL, 1, 0)
private val V = Edge(Orientation.VERTICAL, 0, 2)

private class Rig(moveGesture: MoveGesture = MoveGesture.TAP_EDGE, policy: AuthorizationPolicy = AuthorizationPolicy(APP, true)) {
    var foreground: String? = APP
    var screen = ScreenClassification(ScreenState.PLAYER_TURN, 0.99)
    var occupied = emptySet<Edge>()
    var owners = emptyMap<BoxId, Player>()
    var cards = CardTable()
    var boardConfidence = 0.99
    var noBoard = false
    var noFrame = false
    var accept = true
    var captures = 0
    var onCapture: () -> Unit = {}
    var onDetect: () -> Unit = {}
    var fill = 0
    var roll: Int? = null
    var dice = false

    /** Draws a pattern at this brightness (0 to 255) instead of [fill]; it moves with [shift]. */
    var pattern = 0
    var shift = 0

    val gestures = mutableListOf<List<PixelPoint>>()

    val adapter = ScreenGameAdapter(
        { captures++; onCapture(); if (noFrame) null else ArgbImage(300, 500, IntArray(300 * 500, ::pixel)) },
        object : ScreenClassifier {
            override fun classify(image: ArgbImage) = screen
        },
        object : BoardDetector {
            override fun detect(image: ArgbImage): BoardObservation? {
                onDetect()
                if (noBoard) return null
                val dots = List(3) { r -> List(3) { c -> PixelPoint(c * 100f, r * 200f) } }
                return BoardObservation(GEOMETRY, occupied, owners, emptyList(), dots, boardConfidence, dice = dice, roll = roll)
            }
        },
        object : GestureDriver {
            override fun foregroundPackage() = foreground
            override suspend fun tap(point: PixelPoint): Boolean {
                gestures += listOf(point)
                return accept
            }

            override suspend fun drag(from: PixelPoint, to: PixelPoint): Boolean {
                gestures += listOf(from, to)
                return accept
            }
        },
        policy,
        moveGesture,
        cards = { cards },
    )

    private fun pixel(i: Int): Int {
        if (pattern == 0) return fill
        val block = (i % 300 + shift) / 23 * 7 + (i / 300 + shift) / 31 * 13
        return pattern * (block * block % 5) / 4 * 0x010101
    }
}

class PlayCardTest {
    private val box = BoxId(1, 0)
    private fun rig() = Rig().apply {
        owners = mapOf(box to Player.OPPONENT)
        occupied = GEOMETRY.edgesOf(box).toSet()
        cards = CardTable(own = listOf(CardSlot(CardState.READY, PowerCard.SOLDIER, PixelPoint(20f, 30f))))
        pattern = 200
    }
    private val card = listOf(PixelPoint(20f, 30f))
    private val middle = listOf(PixelPoint(50f, 300f))
    private val choosing = ScreenClassification(ScreenState.UNKNOWN, 0.3)
    private val myTurn = ScreenClassification(ScreenState.PLAYER_TURN, 0.99)

    @Test fun tapsTheCardThenTheMiddleOfTheBox() = runTest {
        val rig = rig()
        assertEquals(ExecuteResult.Sent, rig.adapter.playCard(PowerCard.SOLDIER, box) { true })
        assertEquals(listOf(card, middle), rig.gestures)
    }

    /** As in the match of 2026-12-25 17:14, where the bot gave up at this point and then selected nothing. */
    @Test fun tapsTheBoxInTheDimmedViewForChoosingIt() = runTest {
        val rig = rig()
        rig.onCapture = {
            if (rig.captures == 2) {
                rig.screen = choosing
                rig.pattern = 90
            }
            if (rig.gestures.size == 2) rig.screen = myTurn
        }
        assertEquals(ExecuteResult.Sent, rig.adapter.playCard(PowerCard.SOLDIER, box) { true })
        assertEquals("the card is tapped only once", listOf(card, middle), rig.gestures)
    }

    @Test fun waitsWhileSomethingCoversTheBoard() = runTest {
        val rig = rig()
        rig.onCapture = {
            rig.screen = if (rig.captures == 1) myTurn else choosing
            rig.shift = if (rig.captures in 2..6) 47 else 0
            if (rig.gestures.size == 2) assertTrue(rig.captures > 7)
        }
        assertEquals(ExecuteResult.Sent, rig.adapter.playCard(PowerCard.SOLDIER, box) { true })
        assertEquals(listOf(card, middle), rig.gestures.distinct())
    }

    @Test fun noBlindTapWhenTheBoardDoesNotComeBack() = runTest {
        val rig = rig()
        rig.onCapture = {
            rig.screen = if (rig.captures == 1) myTurn else choosing
            rig.shift = if (rig.captures == 1) 0 else 47
        }
        assertTrue(rig.adapter.playCard(PowerCard.SOLDIER, box) { true } is ExecuteResult.Rejected)
        assertEquals(listOf(card), rig.gestures)
    }

    private fun rigWith(card: PowerCard) = rig().apply {
        cards = CardTable(own = listOf(CardSlot(CardState.READY, card, PixelPoint(20f, 30f))))
    }

    @Test fun archerAimsAtTheLine() = runTest {
        val rig = rigWith(PowerCard.ARCHER)
        assertEquals(ExecuteResult.Sent, rig.adapter.playCard(PowerCard.ARCHER, box, H) { true })
        assertEquals(listOf(card, listOf(PixelPoint(50f, 200f))), rig.gestures)
        val free = rigWith(PowerCard.ARCHER)
        assertTrue(free.adapter.playCard(PowerCard.ARCHER, box, V) { true } is ExecuteResult.Rejected)
        assertTrue(free.gestures.isEmpty())
    }

    /** The game chooses the row, so only the card is tapped. */
    @Test fun aBullIsNotAimed() = runTest {
        for (bull in listOf(PowerCard.ORANGE_BULL, PowerCard.BLUE_BULL)) {
            val rig = rigWith(bull)
            assertEquals(ExecuteResult.Sent, rig.adapter.playCard(bull, box) { true })
            assertEquals(listOf(card), rig.gestures)
        }
    }

    /** A fox starts from a closed box of the player, chosen after the card. */
    @Test fun aFoxStartsFromTheChosenBox() = runTest {
        for (fox in listOf(PowerCard.BLACK_FOX, PowerCard.ORANGE_FOX)) {
            val rig = rigWith(fox).apply { owners = mapOf(box to Player.ME) }
            rig.onCapture = { rig.screen = if (rig.captures == 1 || rig.gestures.size == 2) myTurn else choosing }
            assertEquals(ExecuteResult.Sent, rig.adapter.playCard(fox, box) { true })
            assertEquals(listOf(card, middle), rig.gestures)
            val open = rigWith(fox).apply { owners = emptyMap() }
            assertTrue(open.adapter.playCard(fox, box) { true } is ExecuteResult.Rejected)
            assertTrue(open.gestures.isEmpty())
        }
    }

    /** Around an open box a tap could draw a line, so it is sent only while the game shows the view of the card. */
    @Test fun penguinIsAimedOnlyInItsOwnView() = runTest {
        fun open() = rigWith(PowerCard.PENGUIN).apply {
            owners = emptyMap()
            occupied = GEOMETRY.edgesOf(box).take(2).toSet()
        }
        val plain = open()
        assertTrue(plain.adapter.playCard(PowerCard.PENGUIN, box) { true } is ExecuteResult.Rejected)
        assertEquals(listOf(card), plain.gestures)
        val rig = open()
        rig.onCapture = { rig.screen = if (rig.captures == 1 || rig.gestures.size == 2) myTurn else choosing }
        assertEquals(ExecuteResult.Sent, rig.adapter.playCard(PowerCard.PENGUIN, box) { true })
        assertEquals(listOf(card, middle), rig.gestures)
    }

    @Test fun nothingUnlessEverythingIsRight() = runTest {
        val rigs = listOf(
            rig().apply { cards = CardTable() },
            rig().apply { cards = CardTable(opponent = cards.own) },
            rig().apply { owners = emptyMap() },
            rig().apply { boardConfidence = 0.5 },
            rig().apply { screen = ScreenClassification(ScreenState.OPPONENT_TURN, 0.99) },
            rig().apply { foreground = "com.other" },
        )
        for (rig in rigs) {
            assertTrue(rig.adapter.playCard(PowerCard.SOLDIER, box) { true } is ExecuteResult.Rejected)
            assertTrue(rig.gestures.isEmpty())
        }
        val stopped = rig()
        assertEquals(ExecuteResult.Interrupted, stopped.adapter.playCard(PowerCard.SOLDIER, box) { false })
        assertTrue(stopped.gestures.isEmpty())
    }

    @Test fun noSecondTapWhenTheTurnEnds() = runTest {
        val rig = rig()
        rig.onCapture = { if (rig.captures == 2) rig.screen = ScreenClassification(ScreenState.OPPONENT_TURN, 0.99) }
        assertTrue(rig.adapter.playCard(PowerCard.SOLDIER, box) { true } is ExecuteResult.Rejected)
        assertEquals(1, rig.gestures.size)
    }
}

class ScreenGameAdapterTest {
    private suspend fun Rig.assertRejected(move: Edge = H) {
        assertTrue(adapter.execute(move) is ExecuteResult.Rejected)
        assertTrue(gestures.isEmpty())
    }

    @Test fun tapsTheMiddleOfTheEdge() = runTest {
        val rig = Rig()
        assertEquals(ExecuteResult.Sent, rig.adapter.execute(H))
        assertEquals(ExecuteResult.Sent, rig.adapter.execute(V))
        assertEquals(listOf(listOf(PixelPoint(50f, 200f)), listOf(PixelPoint(200f, 100f))), rig.gestures)
    }

    @Test fun dragsBetweenTheDots() = runTest {
        val rig = Rig(MoveGesture.DRAG_BETWEEN_DOTS)
        rig.adapter.execute(V)
        assertEquals(listOf(listOf(PixelPoint(200f, 0f), PixelPoint(200f, 200f))), rig.gestures)
    }

    @Test fun nothingOutsideTheAuthorizedAppOrWithoutAcknowledgement() = runTest {
        val rigs = listOf(
            Rig(policy = AuthorizationPolicy(APP, false)),
            Rig(policy = AuthorizationPolicy("", true)).apply { foreground = "" },
            Rig().apply { foreground = null },
            Rig().apply { foreground = "com.other" },
            Rig().apply { foreground = "$APP.other" },
        )
        for (rig in rigs) {
            assertEquals(ScreenState.UNKNOWN, rig.adapter.observe().screen.state)
            rig.assertRejected()
            assertEquals("the screen of another app must not even be captured", 0, rig.captures)
        }
    }

    @Test fun appSwitchDuringAnalysisBlocksTheGesture() = runTest {
        val rig = Rig()
        rig.onDetect = { rig.foreground = "com.other" }
        rig.assertRejected()
    }

    @Test fun revalidatesScreenBoardAndMove() = runTest {
        for (state in ScreenState.entries - ScreenState.PLAYER_TURN) {
            Rig().apply { screen = ScreenClassification(state, 0.99) }.assertRejected()
        }
        Rig().apply { screen = ScreenClassification(ScreenState.PLAYER_TURN, 0.84) }.assertRejected()
        Rig().apply { boardConfidence = 0.84 }.assertRejected()
        Rig().apply { noBoard = true }.assertRejected()
        Rig().apply { noFrame = true }.assertRejected()
        Rig().apply { occupied = setOf(H) }.assertRejected()
        Rig().assertRejected(Edge(Orientation.HORIZONTAL, 0, 2))
        Rig().assertRejected(Edge(Orientation.VERTICAL, -1, 0))
    }

    @Test fun refusedGestureIsReported() = runTest {
        val rig = Rig()
        rig.accept = false
        assertTrue(rig.adapter.execute(H) is ExecuteResult.Rejected)
    }
}

private class Api(var screen: ScreenState, val permitted: Boolean = false) : DevTestApi {
    var board: BoardState? = BoardState(GEOMETRY)
    val played = mutableListOf<Edge>()
    var restarts = 0
    var accept = true
    override suspend fun snapshot() = DevSnapshot(screen, board)
    override suspend fun play(move: Edge): Boolean {
        played += move
        return accept
    }

    override suspend fun restart(): Boolean {
        restarts++
        return true
    }

    override val restartPermitted get() = permitted
}

class DevTestGameAdapterTest {
    @Test fun playsOnlyLegalMovesOnThePlayersTurn() = runTest {
        val api = Api(ScreenState.OPPONENT_TURN)
        val adapter = DevTestGameAdapter(api)
        assertTrue(adapter.execute(H) is ExecuteResult.Rejected)
        api.screen = ScreenState.PLAYER_TURN
        api.board = BoardState(GEOMETRY, setOf(H))
        assertTrue(adapter.execute(H) is ExecuteResult.Rejected)
        assertTrue(adapter.execute(Edge(Orientation.VERTICAL, 5, 0)) is ExecuteResult.Rejected)
        assertTrue(api.played.isEmpty())
        assertEquals(ExecuteResult.Sent, adapter.execute(V))
        api.accept = false
        assertTrue(adapter.execute(V) is ExecuteResult.Rejected)
        api.board = null
        assertTrue(adapter.execute(V) is ExecuteResult.Rejected)
    }

    @Test fun restartOnlyWhenPermitted() = runTest {
        val denied = Api(ScreenState.MATCH_RESULT, permitted = false)
        assertTrue(!DevTestGameAdapter(denied).canRestart)
        assertTrue(!DevTestGameAdapter(denied).restart())
        assertEquals(0, denied.restarts)
        val allowed = Api(ScreenState.MATCH_RESULT, permitted = true)
        assertTrue(DevTestGameAdapter(allowed).restart())
        assertEquals(1, allowed.restarts)
    }
}

/**
 * The controller's last check comes before adapter.execute, which captures and analyzes a frame before
 * it touches the screen. Pause or stop arriving in that window must still prevent the gesture.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InterruptDuringExecuteTest {
    private object NoLog : SessionLog {
        override suspend fun event(sessionId: String, level: LogLevel, message: String) {}
        override suspend fun matchFinished(record: MatchRecord) {}
        override suspend fun sessionFinished(sessionId: String, activeMillis: Long, stopReason: String) {}
    }

    private fun TestScope.interrupt(event: (SessionController) -> Unit): Rig {
        val rig = Rig()
        val engine = object : StrategyEngine {
            override fun chooseMove(state: BoardState, budget: SearchBudget) = MoveDecision(H, 0, false, 1, 1, 1)
        }
        val controller = SessionController(
            rig.adapter, engine, SessionConfig(), { null }, NoLog,
            clock = { testScheduler.currentTime },
            engineContext = StandardTestDispatcher(testScheduler),
        )
        // Captures 1 and 2 are the two agreeing readings; capture 3 is inside execute().
        rig.onCapture = { if (rig.captures == 3) event(controller) }
        val job = launch { controller.run() }
        advanceTimeBy(3_000)
        controller.stop()
        advanceUntilIdle()
        assertTrue(job.isCompleted)
        assertTrue(rig.captures >= 3)
        return rig
    }

    @Test fun pauseDuringExecute() = runTest {
        assertEquals("tapped while paused", 0, interrupt { it.pause() }.gestures.size)
    }

    @Test fun stopDuringExecute() = runTest {
        assertEquals("tapped after stop()", 0, interrupt { it.stop() }.gestures.size)
    }

    @Test fun emergencyStopDuringExecute() = runTest {
        assertEquals("tapped after emergencyStop()", 0, interrupt { it.emergencyStop() }.gestures.size)
    }
}

class ScreenChangeAndResendTest {
    @Test fun onlyLinesThatTheDiceAllow() = runTest {
        fun rig(number: Int?) = Rig().apply { dice = true; roll = number }
        assertEquals(ExecuteResult.Sent, rig(4).adapter.execute(H))
        for (number in listOf(3, null)) {
            val rig = rig(number)
            assertTrue(rig.adapter.execute(H) is ExecuteResult.Rejected)
            assertEquals(0, rig.gestures.size)
        }
    }

    /** Colors of a free line and of its glow in the Las Vegas arena. */
    @Test fun theGlowOfAnAllowedLineIsNoChange() = runTest {
        fun rig(withDice: Boolean, after: Int) = Rig().apply {
            dice = withDice
            roll = 4
            fill = 0x570A38
            onDetect = { fill = after }
        }
        val glowing = 0x874B28
        assertEquals(ExecuteResult.Sent, rig(true, glowing).adapter.execute(H))
        assertTrue(rig(false, glowing).adapter.execute(H) is ExecuteResult.Rejected)
        // A banner is a change here too.
        assertTrue(rig(true, 0xFFFFFF).adapter.execute(H) is ExecuteResult.Rejected)
        assertTrue(rig(true, 0xE91E5C).adapter.execute(H) is ExecuteResult.Rejected)
    }

    @Test fun rejectsWhenTheTargetAreaChangesDuringAnalysis() = runTest {
        val rig = Rig()
        rig.onDetect = { rig.fill = 0xFFFFFF }
        assertTrue(rig.adapter.execute(H) is ExecuteResult.Rejected)
        assertEquals(0, rig.gestures.size)
    }

    @Test fun anUnconfirmedScreenMoveIsNeverRepeated() = runTest {
        val rig = Rig()
        val engine = object : StrategyEngine {
            override fun chooseMove(state: BoardState, budget: SearchBudget) = MoveDecision(H, 0, false, 1, 1, 1)
        }
        val log = object : SessionLog {
            var reason = ""
            override suspend fun event(sessionId: String, level: LogLevel, message: String) {}
            override suspend fun matchFinished(record: MatchRecord) {}
            override suspend fun sessionFinished(sessionId: String, activeMillis: Long, stopReason: String) {
                reason = stopReason
            }
        }
        SessionController(
            rig.adapter, engine, SessionConfig(), { null }, log,
            clock = { testScheduler.currentTime },
            engineContext = StandardTestDispatcher(testScheduler),
        ).run()
        assertEquals(1, rig.gestures.size)
        assertEquals("Could not confirm that the move registered", log.reason)
    }
}
