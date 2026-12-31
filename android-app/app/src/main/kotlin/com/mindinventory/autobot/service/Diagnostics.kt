package com.mindinventory.autobot.service

import android.content.Context
import android.graphics.Bitmap
import com.mindinventory.autobot.core.models.ArgbImage
import com.mindinventory.autobot.core.models.BoardDetector
import com.mindinventory.autobot.core.models.BoardObservation
import com.mindinventory.autobot.core.models.CardReader
import com.mindinventory.autobot.core.models.CardState
import com.mindinventory.autobot.core.models.CardTable
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.Player
import com.mindinventory.autobot.core.models.ScreenClassification
import com.mindinventory.autobot.core.models.ScreenClassifier
import com.mindinventory.autobot.core.models.ScreenState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A text log, and pictures of boards that could not be read, kept in the app's own folder on the phone
 * so that a problem can be examined later. Nothing is sent anywhere. Old entries are removed.
 */
class Diagnostics(context: Context) : AutoCloseable {
    private val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "diagnostics").apply { mkdirs() }
    private val log = File(dir, "log.txt")
    private val writer = Executors.newSingleThreadExecutor()
    private val saving = AtomicBoolean(false)
    @Volatile private var lastPicture = 0L
    @Volatile private var lastCardPicture = 0L
    @Volatile private var cardPicturesUntil = 0L
    @Volatile private var lastBoard: Set<Edge> = emptySet()
    @Volatile private var lastRoll: Int? = null
    @Volatile private var lastDice = false

    fun note(message: String) {
        val line = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date()) + " " + message + "\n"
        run {
            if (log.length() > MAX_LOG_BYTES) log.renameTo(File(dir, "log-old.txt"))
            log.appendText(line)
        }
    }

    /** Wraps [detector]; a low-confidence reading is noted and its screen kept, at most one every few seconds. */
    fun watching(detector: BoardDetector, minConfidence: Double) = object : BoardDetector {
        override fun detect(image: ArgbImage): BoardObservation? {
            val board = detector.detect(image)
            if (board == null || board.confidence < minConfidence) {
                // In the Las Vegas arena the board is always too dark to read in the other player's turn.
                if (board != null || !lastDice) keep(image, board)
            } else if (board.occupied != lastBoard || (board.roll != null && board.roll != lastRoll)) {
                // Enough to replay the match and judge the moves afterwards.
                lastBoard = board.occupied
                lastRoll = board.roll
                lastDice = board.dice
                val lines = String(CharArray(board.geometry.edgeCount) { if (board.geometry.edgeAt(it) in board.occupied) '1' else '0' })
                val mine = board.owners.values.count { it == Player.ME }
                val dice = if (!board.dice) "" else {
                    fun points(of: Player) = board.owners.filterValues { it == of }.keys.sumOf { board.values[it] ?: 0 }
                    " points ${points(Player.ME)}-${points(Player.OPPONENT)} dice ${board.roll}"
                }
                note("Board $lines boxes $mine-${board.owners.size - mine}$dice")
            }
            return board
        }
    }

    /**
     * Notes when a card is used, by either player, and keeps pictures from just before until a few
     * seconds after. The effect of most cards is not documented; this is how it can be learned.
     */
    fun watching(reader: CardReader) = object : CardReader {
        private var states: List<CardState> = emptyList()
        private val noted = HashSet<Int>()
        private var before: ArgbImage? = null

        override fun read(image: ArgbImage): CardTable {
            val table = reader.read(image)
            val now = (table.own + table.opponent).map { it.state }
            if (states.size == now.size) for (i in now.indices) {
                // Grey twice in a row: a card can look grey for a moment while the turn changes.
                if (now[i] != CardState.USED) noted.remove(i)
                if (now[i] != CardState.USED || states[i] != CardState.USED || !noted.add(i)) continue
                note("Card place ${i + 1} used (1-3 own, 4-6 opponent)")
                before?.let { keepCard(it, System.currentTimeMillis() - 1) }
                cardPicturesUntil = System.currentTimeMillis() + CARD_PICTURES_MILLIS
            }
            states = now
            before = image
            val time = System.currentTimeMillis()
            if (time < cardPicturesUntil && time - lastCardPicture >= CARD_PICTURE_GAP_MILLIS) keepCard(image, time)
            return table
        }
    }

    /**
     * Keeps pictures of what the game shows in the middle of a match that is not recognized as a turn, such as
     * its view for using a card.
     */
    fun watching(classifier: ScreenClassifier) = object : ScreenClassifier {
        private var lastTurn = 0L

        override fun classify(image: ArgbImage): ScreenClassification {
            val screen = classifier.classify(image)
            val time = System.currentTimeMillis()
            if (screen.state == ScreenState.PLAYER_TURN || screen.state == ScreenState.OPPONENT_TURN) {
                lastTurn = time
            } else if (screen.state == ScreenState.UNKNOWN && time - lastTurn < UNKNOWN_VIEW_MILLIS) {
                val gap = if (time < cardPicturesUntil) CARD_PICTURE_GAP_MILLIS else UNKNOWN_VIEW_GAP_MILLIS
                if (time - lastCardPicture >= gap) keepCard(image, time)
            }
            return screen
        }
    }

    /** Keeps pictures for the next seconds, while the bot uses a card. */
    fun keepCardPictures() {
        cardPicturesUntil = System.currentTimeMillis() + OWN_CARD_PICTURES_MILLIS
    }

    private fun keepCard(image: ArgbImage, time: Long) {
        lastCardPicture = time
        run { save(image, File(dir, "card-$time.jpg"), Bitmap.CompressFormat.JPEG, MAX_CARD_PICTURES) }
    }

    private fun keep(image: ArgbImage, board: BoardObservation?) {
        val now = System.currentTimeMillis()
        if (now - lastPicture < PICTURE_GAP_MILLIS || !saving.compareAndSet(false, true)) return
        lastPicture = now
        note("Unclear board, confidence ${board?.confidence}, lines ${board?.occupied?.size}: $now.png")
        run {
            try {
                save(image, File(dir, "$now.png"), Bitmap.CompressFormat.PNG, MAX_PICTURES)
            } finally {
                saving.set(false)
            }
        }
    }

    /** Writes a picture and removes the oldest of its kind. */
    private fun save(image: ArgbImage, file: File, format: Bitmap.CompressFormat, limit: Int) {
        val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(format, 85, it) }
        bitmap.recycle()
        dir.listFiles { f -> f.extension == file.extension }.orEmpty().sortedBy { it.name }.dropLast(limit).forEach { it.delete() }
    }

    /** A full disk must not disturb the session. */
    private fun run(work: () -> Unit) {
        if (!writer.isShutdown) writer.execute { runCatching(work) }
    }

    override fun close() = writer.shutdown()

    private companion object {
        const val MAX_LOG_BYTES = 500_000L
        const val MAX_PICTURES = 40
        const val PICTURE_GAP_MILLIS = 3_000L
        const val MAX_CARD_PICTURES = 120
        const val CARD_PICTURES_MILLIS = 6_000L
        const val OWN_CARD_PICTURES_MILLIS = 20_000L
        const val UNKNOWN_VIEW_MILLIS = 8_000L
        const val UNKNOWN_VIEW_GAP_MILLIS = 1_500L
        const val CARD_PICTURE_GAP_MILLIS = 400L
    }
}
