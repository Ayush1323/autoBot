package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.engine.MoveDecision
import com.mindinventory.autobot.core.engine.SearchBudget
import com.mindinventory.autobot.core.engine.StrategyEngine
import com.mindinventory.autobot.core.models.BoardGeometry
import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.models.ScreenClassification
import com.mindinventory.autobot.core.models.ScreenState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

val GEOMETRY = BoardGeometry(3, 3)

fun edges(vararg indices: Int): Set<Edge> = indices.map { GEOMETRY.edgeAt(it) }.toSet()

fun obs(
    screen: ScreenState,
    occupied: Set<Edge>? = null,
    confidence: Double = 1.0,
    boardConfidence: Double = 1.0,
    owners: Map<BoxId, Player> = emptyMap(),
    outcome: MatchOutcome = MatchOutcome.UNKNOWN,
    geometry: BoardGeometry = GEOMETRY,
) = Observation(
    ScreenClassification(screen, confidence),
    occupied?.let { BoardObservation(geometry, it, owners, emptyList(), emptyList(), boardConfidence) },
    outcome,
)

fun myTurn(occupied: Set<Edge> = emptySet()) = obs(ScreenState.PLAYER_TURN, occupied)

class Sent(val move: Edge, val atMillis: Long, val state: SessionState, val pausedRequested: Boolean, val basis: Observation)

/**
 * Deliberately does NOT re-validate in [execute], so that every guard observed here belongs to the
 * controller itself.
 */
class FakeAdapter(private val scope: TestScope) : GameAdapter {
    var current: Observation = Observation.UNKNOWN
    /** When set, produces each observation instead of [current]. */
    var script: ((Int) -> Observation)? = null
    var observeCount = 0
    var last: Observation = Observation.UNKNOWN
    val sent = mutableListOf<Sent>()
    var onExecute: (Edge) -> ExecuteResult = { ExecuteResult.Sent }
    var restartAllowed = false
    var restartSucceeds = true
    var restarts = 0
    var onRestart: () -> Unit = {}
    var controller: SessionController? = null
    var pauseRequested = false
    val statesSeen = mutableListOf<SessionState>()

    override suspend fun observe(): Observation {
        controller?.let { statesSeen += it.status.value.state }
        last = script?.invoke(observeCount) ?: current
        observeCount++
        return last
    }

    override suspend fun execute(move: Edge, stillAllowed: () -> Boolean): ExecuteResult {
        sent += Sent(move, scope.testScheduler.currentTime, controller!!.status.value.state, pauseRequested, last)
        return onExecute(move)
    }

    val cardsPlayed = mutableListOf<Pair<PowerCard, BoxId>>()
    var onCard: () -> ExecuteResult = { ExecuteResult.Sent }

    override suspend fun playCard(card: PowerCard, box: BoxId, line: Edge?, stillAllowed: () -> Boolean): ExecuteResult {
        cardsPlayed += card to box
        return onCard()
    }

    override val canRestart: Boolean get() = restartAllowed

    override suspend fun restart(): Boolean {
        restarts++
        onRestart()
        return restartSucceeds
    }
}

class FakeLog : SessionLog {
    val events = mutableListOf<String>()
    val matches = mutableListOf<MatchRecord>()
    var stopReason: String? = null
    var finished = 0
    var onMatch: () -> Unit = {}

    override suspend fun event(sessionId: String, level: LogLevel, message: String) {
        events += "$level $message"
    }

    override suspend fun matchFinished(record: MatchRecord) {
        matches += record
        onMatch()
    }

    override suspend fun sessionFinished(sessionId: String, activeMillis: Long, stopReason: String) {
        finished++
        this.stopReason = stopReason
    }
}

/** Picks the first free edge. [during] runs inside the search, to simulate events that arrive then. */
class FakeEngine : StrategyEngine {
    var calls = 0
    var during: () -> Unit = {}
    var choose: (BoardState) -> Edge = { s -> s.geometry.allEdges().first { it !in s.occupied } }

    override fun chooseMove(state: BoardState, budget: SearchBudget): MoveDecision {
        calls++
        val move = choose(state)
        during()
        return MoveDecision(move, 0, false, 1, 1, 7)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class Harness(val scope: TestScope, val config: SessionConfig = SessionConfig()) {
    val adapter = FakeAdapter(scope)
    val engine = FakeEngine()
    val log = FakeLog()
    var unsafe: String? = null
    val controller = SessionController(
        adapter, engine, config, { unsafe }, log,
        clock = { scope.testScheduler.currentTime },
        wallClock = { 1_000_000 + scope.testScheduler.currentTime },
        engineContext = StandardTestDispatcher(scope.testScheduler),
    ).also { adapter.controller = it }
    lateinit var job: Job

    val status get() = controller.status.value
    val sent get() = adapter.sent

    fun start() {
        job = scope.launch { controller.run() }
    }

    fun advance(millis: Long) {
        scope.testScheduler.advanceTimeBy(millis)
        scope.testScheduler.runCurrent()
    }

    fun pause() {
        adapter.pauseRequested = true
        controller.pause()
    }

    fun resume() {
        adapter.pauseRequested = false
        controller.resume()
    }

    /** Makes the fake game register every move and hand the turn to the opponent. */
    fun registerMoves() {
        adapter.onExecute = { move ->
            val board = adapter.current.board!!
            adapter.current = obs(ScreenState.OPPONENT_TURN, board.occupied + move, geometry = board.geometry)
            ExecuteResult.Sent
        }
    }

    fun end() {
        controller.stop("test end")
        scope.testScheduler.advanceUntilIdle()
    }
}
