package com.ar.dosarcusina.app.share

import com.ar.dosarcusina.core.text.UnicodePattern
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Why something shared from another app didn't arrive, as a kind only: what the confirmation says
 * ([ShareConfirmation]) and what the share log keeps ([ShareFailureLog]), as the iPhone app's
 * `ShareFailure` (ios/Shared/ShareFailure.swift). Worked out from the error the phone gave
 * ([of]), never from a file's name or path. [stored] is the iPhone app's raw value, so both apps
 * keep the same kinds.
 */
enum class ShareFailure(val stored: String) {
    /** The file is in a cloud service and couldn't be downloaded now. */
    STILL_IN_CLOUD("stillInCloud"),

    /** Downloading it needs the internet, and the phone isn't connected. */
    OFFLINE("offline"),

    /** The phone has no room left for the copy. */
    NO_ROOM("noRoom"),

    /** The app it came from didn't let the share read it. */
    NO_ACCESS("noAccess"),

    /** A file, or the whole share, is bigger than the inbox accepts ([ShareInbox.MAX_FILE_BYTES]). */
    TOO_LARGE("tooLarge"),

    /** Text longer than text may be ([ShareInbox.MAX_TEXT_BYTES]): text is read whole. */
    TEXT_TOO_LONG("textTooLong"),

    /** The app it came from handed over nothing: no file, no text. */
    NOT_HANDED_OVER("notHandedOver"),

    /** The inbox's folder can't be made, so there is nowhere to put it. */
    INBOX_UNAVAILABLE("inboxUnavailable"),

    /** Copying failed for a reason the phone didn't name. */
    COULD_NOT_COPY("couldNotCopy"),

    /** Nothing the inbox can take: not a photo, a PDF or text. Left without copying anything. */
    UNSUPPORTED_TYPE("unsupportedType"),

    /** Past the files one share takes ([ShareInbox.MAX_FILES]): left without trying. */
    OVER_FILE_LIMIT("overFileLimit"),
    ;

    /** Whether the share left the file without trying to copy it ([LEFT_UNTRIED]). */
    val isLeftUntried: Boolean get() = this in LEFT_UNTRIED

    /**
     * The files of one share that didn't arrive. Those it tried to copy are told together, under the
     * most telling reason among theirs and how many had it ([failed]); those it left untried, each
     * reason with its own count ([left]). What the confirmation counts, with [ShareFailureWording].
     */
    data class Missed(val failed: Part?, val left: List<Part> = emptyList()) {
        /**
         * How many files, and why: [failure] is true of [ofReason] of the [files], of all of them
         * unless the files tried in vain failed for different reasons. A count is only ever said of
         * what is true of every file it counts ([ShareFailureWording.line]).
         */
        data class Part(val files: Int, val failure: ShareFailure, private val reasonCount: Int? = null) {
            /** How many of [files] had [failure]. */
            val ofReason: Int get() = minOf(reasonCount ?: files, files)

            /** Whether the files had different reasons, so [failure] is true of only some. */
            val isMixed: Boolean get() = ofReason < files
        }

        /** Every part, in the order the note tells them: the files tried first, then each left one. */
        val parts: List<Part> get() = listOfNotNull(failed) + left

        companion object {
            /** The files that didn't arrive for one reason: tried in vain, or left untried. */
            fun of(files: Int, failure: ShareFailure): Missed {
                val part = Part(files, failure)
                return if (failure.isLeftUntried) Missed(failed = null, left = listOf(part)) else Missed(failed = part)
            }
        }
    }

    /**
     * Counts what didn't arrive as a share goes: each item that failed, with how many files it held
     * (photos sorted into one document count each), and each file left untried.
     */
    class Tally {
        private var tried = 0
        private val reasons = mutableMapOf<ShareFailure, Int>()
        private val left = mutableMapOf<ShareFailure, Int>()

        fun add(failure: ShareFailure, files: Int = 1) {
            val counted = maxOf(files, 1)
            if (failure.isLeftUntried) {
                left[failure] = (left[failure] ?: 0) + counted
            } else {
                tried += counted
                reasons[failure] = (reasons[failure] ?: 0) + counted
            }
        }

        /**
         * How many didn't arrive and why; null while nothing failed. The files tried in vain are one
         * part, under the most telling reason, with how many of them had it.
         */
        val missed: Missed?
            get() {
                val failed = mostTelling(reasons.keys)?.let { Missed.Part(tried, it, reasons[it]) }
                val leftParts = LEFT_UNTRIED.mapNotNull { reason -> left[reason]?.let { Missed.Part(it, reason) } }
                if (failed == null && leftParts.isEmpty()) return null
                return Missed(failed, leftParts)
            }
    }

    companion object {
        /** The reasons a share leaves a file without trying to copy it, in the order they are told. */
        val LEFT_UNTRIED: List<ShareFailure> = listOf(UNSUPPORTED_TYPE, OVER_FILE_LIMIT)

        /**
         * The order in which a reason says more, so a file that failed several ways is told the most
         * useful one: a known cause before an unnamed one. The reasons for a file left untried come last.
         */
        val MOST_TELLING_FIRST: List<ShareFailure> = listOf(
            NO_ROOM, TOO_LARGE, TEXT_TOO_LONG, OFFLINE, STILL_IN_CLOUD, NO_ACCESS, INBOX_UNAVAILABLE,
            NOT_HANDED_OVER, COULD_NOT_COPY,
        ) + LEFT_UNTRIED

        /** The reason a log keeps under [stored], or none for a kind this build doesn't know. */
        fun of(stored: String?): ShareFailure? = entries.firstOrNull { it.stored == stored }

        /** The most telling of several reasons, or none for none. */
        fun mostTelling(failures: Iterable<ShareFailure>): ShareFailure? {
            val found = failures.toSet()
            return MOST_TELLING_FIRST.firstOrNull { it in found }
        }

        /**
         * What an error means for a share, from its kind and those under it ([Throwable.cause]): the
         * phone often wraps the telling one. The words of a system error are read only to tell its
         * cause (`ENOSPC`, `EACCES`), never kept.
         */
        fun of(error: Throwable): ShareFailure = when (error) {
            is ShareInbox.TooLarge -> TOO_LARGE
            is ShareInbox.TextTooLong -> TEXT_TOO_LONG
            is ShareInbox.NothingToSave -> NOT_HANDED_OVER
            else -> layers(error).firstNotNullOfOrNull(::known) ?: COULD_NOT_COPY
        }

        /** The error and the ones it wraps, outermost first, a few deep. */
        internal fun layers(error: Throwable): List<Throwable> {
            val layers = mutableListOf<Throwable>()
            var next: Throwable? = error
            while (next != null && layers.size < MAX_LAYERS && next !in layers) {
                layers += next
                next = next.cause
            }
            return layers
        }

        private fun known(error: Throwable): ShareFailure? = when (error) {
            is ShareInbox.TooLarge -> TOO_LARGE
            is ShareInbox.TextTooLong -> TEXT_TOO_LONG
            is SecurityException -> NO_ACCESS
            is UnknownHostException, is ConnectException, is NoRouteToHostException, is SocketTimeoutException ->
                OFFLINE
            else -> when (Errno.of(error)) {
                Errno.ENOSPC, Errno.EDQUOT -> NO_ROOM
                Errno.EACCES, Errno.EPERM -> NO_ACCESS
                Errno.ENOENT -> NOT_HANDED_OVER
                null -> if (error is FileNotFoundException) NOT_HANDED_OVER else null
            }
        }

        private const val MAX_LAYERS = 4
    }
}

/**
 * The few system error numbers a share tells apart, read from what Android's own I/O errors say
 * („write failed: ENOSPC (No space left on device)”), with their POSIX numbers for the log.
 */
@Suppress("MagicNumber") // POSIX's own numbers, named by each entry.
internal enum class Errno(val code: Int) {
    EPERM(1),
    ENOENT(2),
    EACCES(13),
    ENOSPC(28),
    EDQUOT(122),
    ;

    companion object {
        /** The error number an I/O error names, or none. */
        fun of(error: Throwable): Errno? {
            if (error !is IOException && error.javaClass.name != ERRNO_EXCEPTION) return null
            val words = error.message ?: return null
            return entries.firstOrNull { UnicodePattern.regex("\\b${it.name}\\b").containsMatchIn(words) }
        }

        private const val ERRNO_EXCEPTION = "android.system.ErrnoException"
    }
}
