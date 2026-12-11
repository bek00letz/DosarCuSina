package com.ar.dosarcusina.app.share

/**
 * Why a file shared from another app didn't arrive, matching iOS `ShareFailure`
 * (`ios/Shared/ShareFailure.swift`).
 */
enum class ShareFailure(val stored: String) {
    STILL_IN_CLOUD("stillInCloud"),
    OFFLINE("offline"),
    NO_ROOM("noRoom"),
    NO_ACCESS("noAccess"),
    TOO_LARGE("tooLarge"),
    NOT_HANDED_OVER("notHandedOver"),
    INBOX_UNAVAILABLE("inboxUnavailable"),
    COULD_NOT_COPY("couldNotCopy"),
    UNSUPPORTED_TYPE("unsupportedType"),
    OVER_FILE_LIMIT("overFileLimit"),
    ;

    companion object {
        fun of(stored: String?): ShareFailure? = entries.firstOrNull { it.stored == stored }
    }
}

/** One line of a missed-files note when some shared files arrived and others failed. */
data class MissedSharePart(
    val files: Int,
    val failure: ShareFailure,
    val ofReason: Int? = null,
) {
    val isMixed: Boolean get() = ofReason != null && ofReason < files
}

/** Summary of files that did not arrive during a multi-file share. */
data class MissedShare(
    val parts: List<MissedSharePart>,
) {
    val failedPart: MissedSharePart? get() = parts.firstOrNull()

    companion object {
        fun from(
            failedReasons: List<ShareFailure>,
            unsupportedCount: Int = 0,
            overLimitCount: Int = 0,
        ): MissedShare? {
            val parts = mutableListOf<MissedSharePart>()
            if (failedReasons.isNotEmpty()) {
                val grouped = failedReasons.groupingBy { it }.eachCount()
                val (topFailure, topCount) = grouped.maxBy { it.value }
                parts += MissedSharePart(
                    files = failedReasons.size,
                    failure = topFailure,
                    ofReason = if (topCount < failedReasons.size) topCount else null,
                )
            }
            if (unsupportedCount > 0) {
                parts += MissedSharePart(files = unsupportedCount, failure = ShareFailure.UNSUPPORTED_TYPE)
            }
            if (overLimitCount > 0) {
                parts += MissedSharePart(files = overLimitCount, failure = ShareFailure.OVER_FILE_LIMIT)
            }
            return if (parts.isEmpty()) null else MissedShare(parts)
        }
    }
}
