package com.ar.dosarcusina.app.share

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant

/**
 * „Renunță” on the share's confirmation, as the iPhone app's `ShareCancellation`: once stopped, the
 * share asks for nothing more, every copy stops between two pieces ([check], which throws
 * [Stopped]), what is still being read from the sending app is closed ([onStop]), and the share
 * keeps nothing and posts no notice ([ShareDelivery]). Shared by the screen, which stops it, and the
 * thread that copies.
 */
class ShareCancellation {
    /** The share was stopped with „Renunță”. */
    class Stopped : IOException("stopped")

    private val lock = Any()
    private var stopped = false
    private val actions = LinkedHashMap<Any, () -> Unit>()

    /** Whether the person stopped the share. */
    val isStopped: Boolean get() = synchronized(lock) { stopped }

    /** Throws [Stopped] once the share is stopped. */
    fun check() {
        if (isStopped) throw Stopped()
    }

    /** Stops the share, once: runs what was waiting to be cancelled. */
    fun stop() {
        val waiting = synchronized(lock) {
            if (stopped) return
            stopped = true
            actions.values.toList().also { actions.clear() }
        }
        waiting.forEach { it() }
    }

    /**
     * Runs [action] when the share is stopped, or at once if it already was. Returns a token for
     * [forget], once the work it would end is over.
     */
    fun onStop(action: () -> Unit): Any {
        val token = Any()
        val runNow = synchronized(lock) {
            if (stopped) return@synchronized true
            actions[token] = action
            false
        }
        if (runNow) action()
        return token
    }

    /** No longer runs what [onStop] registered under [token]. */
    fun forget(token: Any) {
        synchronized(lock) { actions.remove(token) }
    }
}

/**
 * One item another app shared: a file it hands over to read ([Stream]) or text it wrote
 * ([Text]). What [ShareReceiving] receives, so tests hand it items of their own; on the phone they
 * come from the share's intent ([ShareReceiveActivity]).
 */
sealed interface IncomingItem {
    /** A file to read: its type and name as the sender states them, and its bytes when asked for. */
    interface Stream : IncomingItem {
        /** The type the sender gives; none or a wildcard when it says nothing. */
        val mimeType: String?

        /** The file's name in the app it came from, for the item's row (masked when kept). */
        val name: String?

        /** The size the sender states without being read; none when it states none. */
        val statedSize: Long?

        /** Opens the file; none when the sender handed over nothing. Throws when it can't be read. */
        fun open(): InputStream?
    }

    /** Text the sender wrote into the share itself (copied from a message). */
    data class Text(val text: String) : IncomingItem
}

/**
 * How the share's activity receives each shared item as a file in the inbox, as the iPhone app's
 * `ShareReceiving`: every copy goes into the share's own holding folder a piece at a time
 * ([ShareInbox.copyStreaming]), within the room the share has left ([ShareInbox.room]); the share
 * then sorts what arrived into items ([ShareInbox.plan], [ShareDelivery]).
 *
 * Android hands a shared file over one way, as a stream the sending app opens (its own cloud
 * download included), where the iPhone asks each item several ways in turn; text is the share's own.
 * A file never comes whole into memory: one that says it is too large is refused before it is read,
 * and once the share has no room left an item isn't opened at all.
 */
object ShareReceiving {
    /**
     * One item that arrived, in the share's holding folder. [place] is its place in the share as the
     * sender handed it over, the same however many of the others arrive.
     */
    data class Received(
        val file: File,
        val kind: ShareInbox.IncomingKind,
        val bytes: Long,
        val name: String?,
        val place: Int = 0,
    )

    /** How receiving one item ended. */
    sealed interface Outcome {
        data class Arrived(val item: Received) : Outcome

        /** Nothing the inbox takes (a ZIP, a Word document). */
        data object Unsupported : Outcome

        /** It failed: the reason, and each way's. */
        data class Failed(val failure: ShareFailure, val attempts: List<ShareFailureLog.Attempt>) : Outcome

        /** The person stopped the share („Renunță”): nothing kept, nothing logged. */
        data object Stopped : Outcome
    }

    /** What one share received, and what of it didn't arrive. */
    data class Share(
        /** The items that arrived, in the order shared: at most [ShareInbox.MAX_FILES]. */
        val received: List<Received>,
        /** Every file that didn't: tried in vain, not one the inbox takes, or past the limit. */
        val missed: ShareFailure.Tally,
        /** The person stopped the share before every item was asked for. */
        val stopped: Boolean,
    )

    /** The way a file is read from its sender, in the share log. */
    const val STREAM_WAY: String = "file"

    /** The way text the sender wrote is kept, in the share log. */
    const val TEXT_WAY: String = "data"

    private const val UTF8_ONE_BYTE = 0x80
    private const val UTF8_TWO_BYTES = 0x800
    private const val UTF8_THREE_BYTES = 3L
    private const val UTF8_PAIR = 4L

    /**
     * Receives one item into [holding] as `received-<index + 1>`, within [room] bytes. With no room
     * left, the item is refused as too large without being opened. „Renunță” ([stop]) ends it between
     * two pieces of its copy.
     */
    fun receive(item: IncomingItem, holding: File, index: Int, room: Long, stop: ShareCancellation? = null): Outcome {
        if (stop?.isStopped == true) return Outcome.Stopped
        if (room <= 0) {
            return refused("room", ShareFailure.TOO_LARGE)
        }
        val base = "received-${index + 1}"
        val outcome = when (item) {
            is IncomingItem.Text -> receiveText(item, holding, base, room, stop)
            is IncomingItem.Stream -> receiveStream(item, holding, base, room, stop)
        }
        return if (outcome is Outcome.Arrived) Outcome.Arrived(outcome.item.copy(place = index)) else outcome
    }

    private fun receiveText(
        item: IncomingItem.Text,
        holding: File,
        base: String,
        room: Long,
        stop: ShareCancellation?,
    ): Outcome {
        if (item.text.isBlank()) return refused(TEXT_WAY, ShareFailure.NOT_HANDED_OVER)
        // The text came inside the share itself (the system holds it under about a megabyte): its
        // size is counted before a second copy of it is made, as a file's is before it is read.
        val limit = textLimit(room)
        if (utf8Size(item.text) > limit) return failed(TEXT_WAY, pastTextLimit(room))
        return try {
            val bytes = item.text.toByteArray(Charsets.UTF_8)
            val file = File(holding, "$base.txt")
            val copied = ShareInbox.copyStreaming(bytes.inputStream(), file, limit, bytes.size.toLong(), stop)
            Outcome.Arrived(Received(file, ShareInbox.IncomingKind.TEXT, copied, null))
        } catch (_: ShareCancellation.Stopped) {
            Outcome.Stopped
        } catch (error: IOException) {
            failed(TEXT_WAY, error)
        }
    }

    /**
     * The bytes text may take: its own limit ([ShareInbox.MAX_TEXT_BYTES]), or the room the share
     * has left when that is smaller. Text is read whole wherever it is read, so it has a limit of its own.
     */
    internal fun textLimit(room: Long): Long = minOf(room, ShareInbox.MAX_TEXT_BYTES)

    /** Why text past [textLimit] didn't arrive: too long when its own limit was the one, else the share too full. */
    private fun pastTextLimit(room: Long): IOException =
        if (ShareInbox.MAX_TEXT_BYTES < room) ShareInbox.TextTooLong() else ShareInbox.TooLarge()

    /** How many bytes [text] takes in UTF-8, counted without writing it. */
    internal fun utf8Size(text: CharSequence): Long {
        var size = 0L
        var at = 0
        while (at < text.length) {
            val char = text[at]
            val pair = Character.isHighSurrogate(char) && at + 1 < text.length &&
                Character.isLowSurrogate(text[at + 1])
            size += when {
                pair -> UTF8_PAIR
                // A half of a pair alone is written as one „?”, as the encoder writes it.
                char.code < UTF8_ONE_BYTE || Character.isSurrogate(char) -> 1L
                char.code < UTF8_TWO_BYTES -> 2L
                else -> UTF8_THREE_BYTES
            }
            at += if (pair) 2 else 1
        }
        return size
    }

    private fun receiveStream(
        item: IncomingItem.Stream,
        holding: File,
        base: String,
        room: Long,
        stop: ShareCancellation?,
    ): Outcome {
        val verdict = ShareInbox.verdict(item.mimeType)
        if (verdict == ShareInbox.Verdict.Leave) return Outcome.Unsupported
        val declared = (verdict as? ShareInbox.Verdict.Take)?.kind
        val extension = ShareInbox.extension(item.mimeType)
            ?: item.name?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() }
        val file = File(holding, if (extension == null) base else "$base.$extension")
        val isText = declared == ShareInbox.IncomingKind.TEXT
        return try {
            val input = item.open() ?: return refused(STREAM_WAY, ShareFailure.NOT_HANDED_OVER)
            val limit = if (isText) textLimit(room) else room
            val copied = try {
                input.use { ShareInbox.copyStreaming(it, file, limit, item.statedSize, stop) }
            } catch (_: ShareInbox.TooLarge) {
                throw if (isText) pastTextLimit(room) else ShareInbox.TooLarge()
            }
            settled(ShareInbox(holding).settle(file, declared, ShareInbox.typeOfName(item.name)), copied, item.name)
        } catch (_: ShareCancellation.Stopped) {
            Outcome.Stopped
        } catch (
            // Whatever the sending app throws as it is read (it may be a cloud download), the file
            // didn't arrive, and the log keeps why as a kind.
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            if (stop?.isStopped == true) Outcome.Stopped else failed(STREAM_WAY, error)
        }
    }

    /**
     * What a copied file is once its kind is known: nothing the inbox takes, or arrived. A file only
     * its name showed to be text is held to text's limit too, now that its kind is known.
     */
    private fun settled(settled: Pair<File, ShareInbox.IncomingKind>?, copied: Long, name: String?): Outcome = when {
        settled == null -> Outcome.Unsupported
        settled.second == ShareInbox.IncomingKind.TEXT && copied > ShareInbox.MAX_TEXT_BYTES -> {
            settled.first.delete()
            failed(STREAM_WAY, ShareInbox.TextTooLong())
        }
        else -> Outcome.Arrived(Received(settled.first, settled.second, copied, name))
    }

    private fun refused(way: String, failure: ShareFailure): Outcome.Failed =
        Outcome.Failed(failure, listOf(ShareFailureLog.Attempt.of(way, failure)))

    private fun failed(way: String, error: Throwable): Outcome.Failed {
        val attempt = ShareFailureLog.Attempt.of(way, error)
        return Outcome.Failed(attempt.failure, listOf(attempt))
    }

    /**
     * Receives a share's items in order into [holding], within the room the share has left, until
     * [ShareInbox.MAX_FILES] have arrived. Every file that doesn't arrive is counted
     * ([Share.missed]) and kept in [log]'s share log as kinds only: one that failed, with its ways;
     * one the inbox can't take; and those past the limit, one entry for all of them, never opened.
     * „Renunță” ([stop]) ends it at once: no item after is opened, and nothing more is logged. An item
     * at a place [delivered] names (a run of the same share delivered it) is passed over: never
     * opened, never counted.
     */
    fun receiveAll(
        items: List<IncomingItem>,
        holding: File,
        log: ShareInbox?,
        stop: ShareCancellation? = null,
        now: () -> Instant = Instant::now,
        delivered: (Int) -> Boolean = { false },
    ): Share {
        val received = mutableListOf<Received>()
        val missed = ShareFailure.Tally()
        var stopped = false
        var sharedBytes = 0L
        var index = 0
        while (index < items.size && !stopped) {
            if (stop?.isStopped == true) {
                stopped = true
            } else if (delivered(index)) {
                // A run of the same share delivered it already: never opened again, never counted as missed.
                index += 1
            } else if (received.size >= ShareInbox.MAX_FILES) {
                // Never opened: counted, and the share ends here.
                left(ShareFailure.OVER_FILE_LIMIT, "limit", items.size - index, missed, log, now())
                index = items.size
            } else {
                when (val outcome = receive(items[index], holding, index, ShareInbox.room(sharedBytes), stop)) {
                    is Outcome.Arrived -> {
                        received += outcome.item
                        sharedBytes += outcome.item.bytes
                    }
                    Outcome.Unsupported -> left(ShareFailure.UNSUPPORTED_TYPE, "kind", 1, missed, log, now())
                    is Outcome.Failed -> {
                        missed.add(outcome.failure)
                        val failure = outcome.failure
                        val entry = ShareFailureLog.Entry(at = now(), failure = failure, attempts = outcome.attempts)
                        ShareFailureLog.record(entry, log)
                    }
                    Outcome.Stopped -> stopped = true
                }
                index += 1
            }
        }
        return Share(received, missed, stopped)
    }

    /** Files the share left untried: counted, and kept in the log under the step that left them. */
    @Suppress("LongParameterList")
    private fun left(
        failure: ShareFailure,
        way: String,
        files: Int,
        missed: ShareFailure.Tally,
        log: ShareInbox?,
        at: Instant,
    ) {
        missed.add(failure, files)
        val attempt = ShareFailureLog.Attempt.of(way, failure)
        val entry = ShareFailureLog.Entry(at = at, failure = failure, attempts = listOf(attempt), files = files)
        ShareFailureLog.record(entry, log)
    }
}
