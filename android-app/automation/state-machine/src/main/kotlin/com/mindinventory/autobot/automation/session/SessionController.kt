package com.mindinventory.autobot.automation.session

import com.mindinventory.autobot.core.engine.CardAdvisor
import com.mindinventory.autobot.core.engine.CardPlay
import com.mindinventory.autobot.core.engine.SearchBudget
import com.mindinventory.autobot.core.engine.StrategyEngine
import com.mindinventory.autobot.core.engine.pointScale
import com.mindinventory.autobot.core.engine.safeMoves
import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.BoxId
import com.mindinventory.autobot.core.models.CardSlot
import com.mindinventory.autobot.core.models.CardState
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.MatchOutcome
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.PowerCard
import com.mindinventory.autobot.core.models.ScreenState
import com.mindinventory.autobot.core.models.SpecialElement
import com.mindinventory.autobot.core.models.SpecialType
import com.mindinventory.autobot.core.rules.CardRules
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Drives one session. An instance is single use: call [run] once.
 *
 * A move is sent only when the screen is confidently PLAYER_TURN and two consecutive confident
 * board readings agree.
 */
class SessionController(
    private val adapter: GameAdapter,
    private val engine: StrategyEngine,
    private val config: SessionConfig,
    private val safety: SafetyMonitor,
    log: SessionLog,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val engineContext: CoroutineContext = Dispatchers.Default,
) {
    val sessionId: String = UUID.randomUUID().toString()

    /** A failing log (for example a full disk) must not crash or derail the session. */
    private val log: SessionLog = TolerantLog(log)

    private val _status = MutableStateFlow(SessionStatus(sessionId = sessionId))
    val status: StateFlow<SessionStatus> = _status.asStateFlow()

    @Volatile private var paused = false
    @Volatile private var stopReason: String? = null
    @Volatile private var runJob: kotlinx.coroutines.Job? = null

    private var activeMillis = 0L
    private var lastTick = 0L
    private val match = MatchProgress()
    private var waitSince: Long? = null
    private var waitKind = ""
    private var progressAt = 0L
    private val advisor = CardAdvisor()
    private var rejections = 0
    private var unconfirmed = 0

    private class MatchProgress {
        var startedAt = 0L
        var startedActive = 0L
        var moves = 0
        var evalTotal = 0L
        var confidenceTotal = 0.0
        var last: BoardObservation? = null
        var inProgress = false
        var inconsistencies = 0
        var changed: BoardObservation? = null
        var changedSeen = 0

        /** Boxes with a gift, including those already won: they no longer show it but still count more. */
        var gifts: Set<BoxId> = emptySet()

        /** How often each box was read as worth how many points. An effect can hide or tint a picture for a moment. */
        val valuesSeen = HashMap<BoxId, HashMap<Int, Int>>()
        var valuesNoted = false

        /** Whether this board had skulls: closing one gives all boxes new points. */
        var skulls = false

        /** My lead beyond what the closed boxes are worth now: the score of the game stays when their points change. */
        var leadKept = 0

        /** Boxes that the last confirmed move of the player closed. */
        var closedLast: Set<BoxId> = emptySet()

        /** What the dice showed for that move. */
        var closedFor: Int? = null
        val cardTries = HashMap<PowerCard, Int>()

        /** Recognized cards of the opponent that are not used yet, by place. */
        val opponentCards = HashMap<Int, PowerCard>()

        /** My lead from the boards of this match that are finished. */
        var headStart = 0

        fun forgetValues() {
            valuesSeen.clear()
            skulls = false
            leadKept = 0
        }
    }

    private class Stop(val reason: String, val isError: Boolean) : Exception(reason)

    fun pause() {
        paused = true
    }

    fun resume() {
        paused = false
    }

    /** Finishes at the next step. */
    fun stop(reason: String = "Stopped by user") {
        stopReason = reason
    }

    /** Cancels immediately, including any wait or search. */
    fun emergencyStop() {
        stopReason = "Emergency stop"
        runJob?.cancel()
    }

    suspend fun run() {
        check(_status.value.state == SessionState.IDLE) { "A SessionController can only run once" }
        try {
            coroutineScope {
                // A child job so emergencyStop cancels the loop without cancelling the caller.
                val job = launch {
                    lastTick = clock()
                    moveTo(SessionState.INITIALIZING, "Starting")
                    log.event(sessionId, LogLevel.INFO, "Session started")
                    moveTo(SessionState.WAITING, "Looking for the game")
                    while (true) step()
                }
                runJob = job
                if (stopReason == "Emergency stop") job.cancel()
            }
            finish(stopReason ?: "Cancelled")
        } catch (e: Stop) {
            if (e.isError) countError(e.reason)
            finish(e.reason)
        } catch (e: CancellationException) {
            finish(stopReason ?: "Cancelled")
            throw e
        } catch (e: Exception) {
            countError("Unexpected failure: ${e.message}")
            finish("Unexpected failure: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun finish(reason: String) = withContext(NonCancellable) {
        moveTo(SessionState.STOPPED, reason)
        log.event(sessionId, LogLevel.INFO, "Session stopped: $reason")
        log.sessionFinished(sessionId, activeMillis, reason)
    }

    private fun moveTo(state: SessionState, detail: String) {
        _status.update {
            check(it.state.canMoveTo(state)) { "Illegal transition ${it.state} -> $state" }
            it.copy(state = state, detail = detail, activeMillis = activeMillis)
        }
    }

    private suspend fun countError(message: String) = withContext(NonCancellable) {
        _status.update { it.copy(errors = it.errors + 1) }
        log.event(sessionId, LogLevel.ERROR, message)
    }

    private fun tick() {
        val now = clock()
        if (_status.value.state != SessionState.PAUSED) activeMillis += now - lastTick
        lastTick = now
        _status.update { it.copy(activeMillis = activeMillis) }
    }

    /** Stop, runtime, safety and pause checks. Returns true if the session was paused. */
    private suspend fun checkpoint(): Boolean {
        var wasPaused = false
        while (true) {
            tick()
            stopReason?.let { throw Stop(it, false) }
            if (activeMillis >= config.maxRuntimeMillis) throw Stop("Maximum runtime reached", false)
            safety.unsafeReason()?.let { throw Stop(it, false) }
            if (!paused) break
            if (!wasPaused) {
                wasPaused = true
                moveTo(SessionState.PAUSED, "Paused")
                log.event(sessionId, LogLevel.INFO, "Paused")
            }
            delay(config.pollMillis)
        }
        if (wasPaused) {
            waitSince = null
            progressAt = activeMillis
            moveTo(SessionState.WAITING, "Resumed")
            log.event(sessionId, LogLevel.INFO, "Resumed")
        }
        return wasPaused
    }

    private fun confident(o: Observation) = o.screen.confidence >= config.minConfidence

    private fun confidentBoard(o: Observation): BoardObservation? =
        o.board?.takeIf { confident(o) && it.confidence >= config.minConfidence && !missesDice(it) }

    /** Something can cover the bar with the dice for a moment. Without it, the lines that glow would be taken for drawn ones. */
    private fun missesDice(board: BoardObservation): Boolean = !board.dice && match.last.let {
        it != null && it.dice && it.geometry == board.geometry && board.occupied.containsAll(it.occupied)
    }

    private suspend fun waitFor(
        kind: String, timeout: Long, state: SessionState, pause: Long = config.pollMillis,
    ) {
        if (waitKind != kind || waitSince == null) {
            waitKind = kind
            waitSince = activeMillis
        }
        moveTo(state, kind)
        if (activeMillis - waitSince!! >= timeout) throw Stop("Timed out: $kind", true)
        // Screens that alternate reset the timer above, so also limit the time without progress.
        if (activeMillis - progressAt >= 2 * config.waitTimeoutMillis) throw Stop("Timed out: no progress", true)
        delay(pause)
    }

    private suspend fun step() {
        if (checkpoint()) return
        val seen = adapter.observe()
        val screen = if (confident(seen)) seen.screen.state else ScreenState.UNKNOWN
        _status.update { it.copy(lastConfidence = seen.screen.confidence) }
        watchCards(seen.cards.opponent)
        val idle = if (_status.value.state == SessionState.WAITING_FOR_OPPONENT)
            SessionState.WAITING_FOR_OPPONENT else SessionState.WAITING

        when (screen) {
            ScreenState.UNKNOWN ->
                waitFor(
                    "Waiting for a match board", config.unknownTimeoutMillis, idle,
                    config.idlePollMillis ?: config.pollMillis,
                )
            ScreenState.HOME -> {
                if (match.inProgress) throw Stop("Unexpected home screen during a match", true)
                waitFor("Home screen; open a match", config.waitTimeoutMillis, SessionState.WAITING)
            }
            ScreenState.SPLASH, ScreenState.LOADING -> {
                if (match.inProgress) throw Stop("Unexpected ${screen.name} screen during a match", true)
                waitFor("Game loading", config.waitTimeoutMillis, SessionState.WAITING)
            }
            ScreenState.POWER_UP_SELECTION -> waitFor(
                "Power-up rules are unverified; choose manually", config.waitTimeoutMillis, SessionState.WAITING,
            )
            ScreenState.MATCH_BOARD -> waitFor("Waiting for a turn", config.waitTimeoutMillis, idle)
            ScreenState.OPPONENT_TURN -> {
                confidentBoard(seen)?.let { track(it) }
                waitFor("Opponent's turn", config.waitTimeoutMillis, SessionState.WAITING_FOR_OPPONENT)
            }
            ScreenState.PLAYER_TURN -> playTurn(seen)
            ScreenState.MATCH_RESULT -> completeMatch(seen)
        }
    }

    /** Records a confident reading. Returns false if it contradicts the match so far. */
    private suspend fun track(board: BoardObservation): Boolean {
        val previous = match.last
        if (previous != null) {
            var contradicts = previous.geometry != board.geometry || !board.occupied.containsAll(previous.occupied)
            if (contradicts && config.acceptChangedBoardAfter > 0) {
                val same = match.changed.let { it != null && it.geometry == board.geometry && it.occupied == board.occupied }
                match.changedSeen = if (same) match.changedSeen + 1 else 1
                match.changed = board
                if (match.changedSeen < config.acceptChangedBoardAfter) return false
                contradicts = false
                if (previous.geometry != board.geometry) {
                    // The next board of the same match; the points go on.
                    match.headStart = stateOf(previous).lead(Player.ME)
                    match.gifts = emptySet()
                    match.forgetValues()
                    log.event(sessionId, LogLevel.INFO, "Next board ${board.geometry}, lead ${match.headStart}")
                }
            }
            if (contradicts) {
                countError("Board reading contradicts the previous one")
                if (++match.inconsistencies > config.maxRetries) throw Stop("Board readings are inconsistent", false)
                return false
            }
        } else {
            match.inProgress = true
            match.startedAt = wallClock()
            match.startedActive = activeMillis
        }
        match.changed = null
        match.changedSeen = 0
        if (previous?.occupied != board.occupied) progressAt = activeMillis
        match.last = board
        if (!board.dice) noteValues(board, previous)
        val shown = board.specials.filter { it.type == SpecialType.GIFT }.mapNotNull { it.box }
        // A gift disappears when its box is closed. One in an open box that is no longer shown was a misreading.
        match.gifts = match.gifts.filter { g -> board.geometry.edgesOf(g).all { it in board.occupied } }.toSet() + shown
        return true
    }

    private fun noteValues(board: BoardObservation, previous: BoardObservation?) {
        match.skulls = match.skulls || skullsOf(board).isNotEmpty()
        board.values.forEach { (box, points) ->
            val seen = match.valuesSeen.getOrPut(box) { HashMap() }
            // New points after a skull: two equal readings in a row replace all earlier ones.
            val before = mostSeen(seen)
            if (match.skulls && previous?.values?.get(box) == points && before != null && before != points) {
                board.owners[box]?.let { match.leadKept += if (it == Player.ME) before - points else points - before }
                seen.clear()
                seen[points] = 1
            }
            seen.merge(points, 1, Int::plus)
        }
    }

    private fun mostSeen(readings: Map<Int, Int>): Int? = readings.maxByOrNull { it.value }?.key

    private fun skullsOf(board: BoardObservation): List<SpecialElement> = board.specials.filter { it.type == SpecialType.SKULL }

    private suspend fun playTurn(first: Observation) {
        val board = confidentBoard(first)
        if (board == null) {
            waitFor("Board not clear yet", config.unknownTimeoutMillis, SessionState.WAITING)
            return
        }
        if (board.occupied.size == board.geometry.edgeCount) {
            track(board)
            waitFor("Board full; waiting for result", config.waitTimeoutMillis, SessionState.WAITING)
            return
        }
        if (board.dice && board.roll == null) {
            waitFor("Waiting for the dice", config.waitTimeoutMillis, SessionState.WAITING)
            return
        }
        delay(config.pollMillis)
        if (checkpoint()) return
        if (!matches(adapter.observe(), board)) {
            waitFor("Board still changing", config.unknownTimeoutMillis, SessionState.WAITING)
            return
        }
        if (!track(board)) {
            delay(config.pollMillis)
            return
        }
        waitSince = null
        moveTo(SessionState.BOARD_DETECTED, "Board read")
        moveTo(SessionState.ANALYZING, "Choosing a move")
        val state = stateOf(board)
        if (!board.dice && !match.valuesNoted && state.values.isNotEmpty()) {
            match.valuesNoted = true
            val points = board.geometry.allBoxes().chunked(board.geometry.boxCols).joinToString(" / ") { row ->
                row.joinToString(" ") { state.values[it]?.toString() ?: "?" }
            }
            log.event(sessionId, LogLevel.INFO, "Points of the boxes: $points")
        }
        val decision = withContext(engineContext) {
            val decisive = !board.dice && safeMoves(state) <= DECISIVE_MOVES
            val millis = if (decisive) config.decisiveSearchMillis else config.searchMillis
            engine.chooseMove(careful(state, first.cards.opponent), SearchBudget(maxMillis = millis))
        }
        _status.update { it.copy(lastEvalMillis = decision.elapsedMillis) }
        if (checkpoint()) return
        val now = adapter.observe()
        if (!matches(now, board)) {
            moveTo(SessionState.WAITING, "Board changed during analysis")
            return
        }
        withContext(engineContext) { cardToPlay(state, now, decision.score) }?.let {
            playCard(it, now, board)
            return
        }
        match.evalTotal += decision.elapsedMillis
        match.confidenceTotal += board.confidence
        makeMove(decision.move, board)
    }

    private fun stateOf(board: BoardObservation): BoardState = BoardState(
        board.geometry, board.occupied, board.owners, Player.ME,
        specials = match.gifts.map { SpecialElement(SpecialType.GIFT, it) } + skullsOf(board),
        headStart = match.headStart + match.leadKept,
        lastBoard = board.geometry.boxRows != board.geometry.boxCols || board.geometry.boxRows !in config.boardsBeforeLast,
        opponentOpens = match.opponentCards.values.sumOf {
            when (it) {
                PowerCard.PHOENIX -> BoardState.PHOENIX_OPENS
                PowerCard.PENGUIN -> BoardState.PENGUIN_OPENS
                else -> 0
            }
        },
        // With dice only closed boxes have a number, and it stays.
        values = if (board.dice) board.values else match.valuesSeen.mapValues { (_, seen) -> mostSeen(seen)!! },
        shielded = board.shielded,
        roll = board.roll,
    )

    /** Cards are recognized while they are lit, in the opponent's turn, and remembered until they turn grey. */
    private fun watchCards(cards: List<CardSlot>) = cards.forEachIndexed { place, slot ->
        slot.card?.let { match.opponentCards[place] = it }
        if (slot.state == CardState.USED) match.opponentCards.remove(place)
    }

    /**
     * The search plays safe with a lead, which wins most matches but gives points away. Cards of the opponent
     * can cost several points, so until they are used only a larger lead counts as one.
     */
    private fun careful(state: BoardState, cards: List<CardSlot>): BoardState {
        if (cards.isEmpty() || state.roll != null) return state
        // A place without a card looks like neither; a card that is not recognized as unused still counts as one of the usual two.
        val left = maxOf(2 - cards.count { it.state == CardState.USED }, minOf(3, match.opponentCards.size))
        val risk = (CARD_RISK * pointScale(state) * left).roundToInt()
        val lead = state.lead(Player.ME)
        if (risk <= 0 || lead <= 0) return state
        return state.copy(headStart = state.headStart - minOf(lead, risk))
    }

    private fun cardToPlay(state: BoardState, seen: Observation, rest: Int): CardPlay? {
        if (!config.useCards) return null
        val ready = seen.cards.own.mapNotNull { it.card }.filter { (match.cardTries[it] ?: 0) < config.cardTries }
        return advisor.advise(state, ready, rest)
    }

    /** Uses a card and waits for its effect. The board is read again afterwards, whatever happened. */
    private suspend fun playCard(play: CardPlay, seen: Observation, before: BoardObservation) {
        val name = "${play.card} on " + (play.line?.let { "line $it" } ?: "box ${play.box.row},${play.box.col}")
        moveTo(SessionState.MAKING_MOVE, "Using card $name")
        if (checkpoint()) return
        match.cardTries.merge(play.card, 1, Int::plus)
        when (val result = adapter.playCard(play.card, play.box, play.line, ::inputAllowed)) {
            ExecuteResult.Interrupted -> return
            is ExecuteResult.Rejected -> {
                countError("Card not used: ${result.reason}")
                moveTo(SessionState.WAITING, "Card not used: ${result.reason}")
                return
            }
            ExecuteResult.Sent -> Unit
        }
        val used = usedCards(seen)
        val deadline = activeMillis + config.cardTimeoutMillis
        var plainSince: Long? = null
        while (activeMillis < deadline) {
            delay(config.pollMillis)
            if (checkpoint()) return
            val latest = adapter.observe()
            if (usedCards(latest) > used || confidentBoard(latest)?.let { shows(play, it, before) } == true) {
                // Lines and owners may differ from the last reading without contradicting it.
                match.last = match.last?.copy(occupied = emptySet(), owners = emptyMap())
                progressAt = activeMillis
                _status.update { it.copy(cardsUsed = it.cardsUsed + 1) }
                log.event(sessionId, LogLevel.INFO, "Card used: $name, expected gain ${play.gain}")
                moveTo(SessionState.WAITING, "Card used: $name")
                return
            }
            // The game has its own view while a card works. Back to a normal turn with the card still lit: it was not used.
            val plain = confident(latest) && latest.screen.state == ScreenState.PLAYER_TURN &&
                latest.cards.own.any { it.card == play.card }
            if (!plain) plainSince = null
            else if (activeMillis - (plainSince ?: activeMillis.also { plainSince = it }) >= config.cardUnusedMillis) break
        }
        countError("Card had no visible effect: $name")
        moveTo(SessionState.WAITING, "Card had no visible effect")
    }

    /** Single lines can blink, so only the complete effect counts. */
    private fun shows(play: CardPlay, now: BoardObservation, before: BoardObservation): Boolean =
        now.geometry == before.geometry && when (play.card) {
            PowerCard.SOLDIER -> now.geometry.edgesOf(play.box).none { it in now.occupied }
            PowerCard.ORANGE_BULL, PowerCard.BLUE_BULL ->
                CardRules.bullLines(stateOf(now), play.card, play.box).none { it in now.occupied }
            PowerCard.BLACK_FOX, PowerCard.ORANGE_FOX ->
                CardRules.foxBoxes(stateOf(before), play.card, play.box).let { way -> way.isNotEmpty() && way.all { now.owners[it] == Player.ME } }
            PowerCard.ARCHER -> play.line !in now.occupied && now.owners.keys.none { play.line in now.geometry.edgesOf(it) }
            else -> now.owners[play.box] == Player.ME && before.owners[play.box] != Player.ME
        }

    private fun usedCards(seen: Observation) = seen.cards.own.count { it.state == CardState.USED }

    private fun matches(o: Observation, board: BoardObservation): Boolean {
        val now = confidentBoard(o) ?: return false
        return o.screen.state == ScreenState.PLAYER_TURN &&
            now.geometry == board.geometry && now.occupied == board.occupied && now.roll == board.roll
    }

    /** Checked by the adapter immediately before it sends input. */
    private fun inputAllowed(): Boolean {
        val active = activeMillis + if (paused) 0 else clock() - lastTick
        return !paused && stopReason == null && active < config.maxRuntimeMillis && safety.unsafeReason() == null
    }

    private suspend fun makeMove(move: Edge, before: BoardObservation) {
        check(move in before.geometry && move !in before.occupied) { "Engine returned an illegal move $move" }
        moveTo(SessionState.MAKING_MOVE, "Playing $move")
        if (checkpoint()) return
        when (val result = adapter.execute(move, ::inputAllowed)) {
            ExecuteResult.Interrupted -> return
            is ExecuteResult.Rejected -> {
                countError("Move rejected: ${result.reason}")
                moveTo(SessionState.WAITING, result.reason)
                delay(config.pollMillis)
                if (++rejections > config.maxRetries) throw Stop("Too many rejected moves", false)
                return
            }
            ExecuteResult.Sent -> rejections = 0
        }
        // An input is now outstanding: do not leave until it is confirmed or the session stops.
        var resends = 0
        while (true) {
            val latest = awaitConfirmation(move, before) ?: return
            // Resend only if a fresh, confident reading shows it is still our turn and the edge is free.
            if (!adapter.canResend && unconfirmed < config.toleratedUnconfirmed) {
                unconfirmed++
                countError("Could not confirm that the move registered; reading the board again")
                moveTo(SessionState.WAITING, "Move not confirmed")
                return
            }
            if (!adapter.canResend || !matches(latest, before)) throw Stop("Could not confirm that the move registered", true)
            countError("Move did not register (attempt ${resends + 1})")
            if (resends >= config.maxRetries) {
                throw Stop("Move did not register after ${resends + 1} attempts", false)
            }
            when (val result = adapter.execute(move, ::inputAllowed)) {
                ExecuteResult.Sent -> resends++
                ExecuteResult.Interrupted -> Unit
                is ExecuteResult.Rejected -> {
                    resends++
                    countError("Move rejected: ${result.reason}")
                }
            }
        }
    }

    /** Returns null once the move is confirmed, otherwise the last observation at timeout. */
    private suspend fun awaitConfirmation(move: Edge, before: BoardObservation): Observation? {
        var deadline = activeMillis + config.confirmTimeoutMillis
        var latest: Observation
        do {
            delay(config.pollMillis)
            if (checkpoint()) {
                moveTo(SessionState.BOARD_DETECTED, "Resumed with a move outstanding")
                moveTo(SessionState.ANALYZING, "Resumed with a move outstanding")
                moveTo(SessionState.MAKING_MOVE, "Confirming $move")
                deadline = activeMillis + config.confirmTimeoutMillis
            }
            latest = adapter.observe()
            if (confident(latest) && latest.screen.state == ScreenState.MATCH_RESULT) {
                registered()
                completeMatch(latest)
                return null
            }
            if (before.dice && confident(latest) && latest.screen.state == ScreenState.OPPONENT_TURN) {
                // The board gets too dark to read at once. Without a line the turn would not have passed: time running out does not end it.
                registered()
                match.closedLast = emptySet()
                moveTo(SessionState.WAITING_FOR_OPPONENT, "Move confirmed")
                return null
            }
            val now = confidentBoard(latest)
            if (now != null && now.geometry == before.geometry && move in now.occupied) {
                registered()
                match.closedFor = before.roll
                match.closedLast = before.geometry.boxesOf(move)
                    .filter { b -> before.geometry.edgesOf(b).all { it == move || it in before.occupied } }.toSet()
                track(now)
                moveTo(SessionState.WAITING_FOR_OPPONENT, "Move confirmed")
                if (closesSkull(move, before)) awaitSkull()
                return null
            }
            // While the dice roll the board is dark.
            val dark = before.dice && now == null && activeMillis < deadline + config.confirmTimeoutMillis
        } while (activeMillis < deadline || dark)
        return latest
    }

    private fun closesSkull(move: Edge, before: BoardObservation): Boolean = skullsOf(before).any { skull ->
        val lines = skull.box?.let(before.geometry::edgesOf).orEmpty()
        move in lines && lines.all { it == move || it in before.occupied }
    }

    /** For a moment the board looks as if the turn went on, but the game takes no input until the skull is done. */
    private suspend fun awaitSkull() {
        val end = activeMillis + config.skullMillis
        while (activeMillis < end) {
            delay(config.pollMillis)
            if (checkpoint()) return
        }
        progressAt = activeMillis
    }

    private fun registered() {
        unconfirmed = 0
        match.moves++
        _status.update { it.copy(movesMade = it.movesMade + 1) }
    }

    private fun outcomeOf(seen: Observation): MatchOutcome {
        if (seen.outcome != MatchOutcome.UNKNOWN) return seen.outcome
        val board = match.last ?: return MatchOutcome.UNKNOWN
        // The last box takes a moment to get its color, and the result may come first.
        val late = if (board.occupied.size == board.geometry.edgeCount) match.closedLast - board.owners.keys else emptySet()
        val end = stateOf(board).let { state ->
            val paid = match.closedFor?.let { roll -> late.associateWith { roll } }.orEmpty()
            state.copy(owners = state.owners + late.associateWith { Player.ME }, values = state.values + paid)
        }
        if (end.owners.size != board.geometry.boxCount) return MatchOutcome.UNKNOWN
        val lead = end.lead(Player.ME)
        return when {
            lead > 0 -> MatchOutcome.WIN
            lead < 0 -> MatchOutcome.LOSS
            else -> MatchOutcome.DRAW
        }
    }

    private suspend fun completeMatch(seen: Observation) {
        if (!match.inProgress) {
            // A result screen with no tracked match, e.g. left over from before the session.
            waitFor("Match over. Open the next match", config.waitTimeoutMillis, SessionState.WAITING)
            return
        }
        val outcome = outcomeOf(seen)
        moveTo(SessionState.MATCH_COMPLETE, "Match finished: $outcome")
        progressAt = activeMillis
        val moves = match.moves
        log.matchFinished(
            MatchRecord(
                sessionId = sessionId,
                startedAtEpochMillis = match.startedAt,
                durationMillis = activeMillis - match.startedActive,
                outcome = outcome,
                movesMade = moves,
                averageEvalMillis = if (moves == 0) 0 else match.evalTotal / moves,
                averageConfidence = if (moves == 0) 0.0 else match.confidenceTotal / moves,
            ),
        )
        _status.update {
            it.copy(
                matches = it.matches + 1,
                wins = it.wins + if (outcome == MatchOutcome.WIN) 1 else 0,
                losses = it.losses + if (outcome == MatchOutcome.LOSS) 1 else 0,
                draws = it.draws + if (outcome == MatchOutcome.DRAW) 1 else 0,
            )
        }
        match.apply {
            inProgress = false; last = null; this.moves = 0; evalTotal = 0; confidenceTotal = 0.0; inconsistencies = 0
            gifts = emptySet(); forgetValues(); closedLast = emptySet(); closedFor = null; valuesNoted = false; cardTries.clear(); opponentCards.clear(); headStart = 0
            changed = null; changedSeen = 0
        }
        val played = _status.value.matches
        if (config.stayForNextMatch) {
            waitSince = null
            moveTo(SessionState.WAITING, "Match finished. Open the next match")
            return
        }
        if (!config.restartMatches || !adapter.canRestart || played >= config.maxMatches) {
            throw Stop("Match complete", false)
        }
        // Pause or stop may have arrived meanwhile. After a pause, the result screen must still be there.
        while (checkpoint()) {
            val now = adapter.observe()
            if (!confident(now) || now.screen.state != ScreenState.MATCH_RESULT) return
        }
        if (!adapter.restart()) throw Stop("Could not restart the match", true)
        waitSince = null
        moveTo(SessionState.WAITING, "Restarting")
    }

    private companion object {
        /** Points one unused card of the opponent may cost. Opponents had two; the dearest seen cost about 8. */
        const val CARD_RISK = 4
        const val DECISIVE_MOVES = 16
    }
}
