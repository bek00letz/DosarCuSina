package com.ar.dosarcusina.archive

/** The `.dosar` format this build reads and writes (shared/schemas/dosar-v3.md). */
object DosarArchiveFormat {
    /** The manifest's `schemaVersion`; a higher one is refused with a request to update the app. */
    const val SCHEMA_VERSION: Int = 3

    /** A backup file's extension. */
    const val FILE_EXTENSION: String = "dosar"

    /**
     * The most bytes a backup file can have: the largest archive the reader takes
     * ([DosarZipEngine.Limits.standard]), sealed with a password as the app seals one (a header, and
     * a tag for each chunk of [ArchiveEncryption.DEFAULT_CHUNK_SIZE]). A file larger than this is no
     * backup, so nothing larger is copied in to find out.
     */
    val largestFile: Long
        get() {
            val plain = DosarZipEngine.Limits.standard.maxArchiveBytes
            val chunks = plain / ArchiveEncryption.DEFAULT_CHUNK_SIZE + 1
            return plain + ArchiveEncryption.HEADER_SIZE + chunks * ArchiveEncryption.TAG_SIZE
        }

    /** How a backup file starts: a zip, or one sealed with a password ([ArchiveEncryption]). */
    enum class Start { ZIP, SEALED }

    /** How many first bytes [start] needs to tell: the sealed format's magic, the longer of the two. */
    val headerLength: Int get() = ArchiveEncryption.magic.size

    /**
     * How a file whose first bytes are [header] starts, if it starts as a backup does: by the
     * sealed format's own magic ([ArchiveEncryption.isEncrypted]) or a zip's own signature
     * ([DosarZipEngine.startsLikeZip]). None for anything else. Only how it starts: whether it is
     * a backup whole is the reader's to say ([DossierArchiveReader]), which refuses one that isn't.
     */
    fun start(header: ByteArray): Start? = when {
        ArchiveEncryption.isEncrypted(header) -> Start.SEALED
        DosarZipEngine.startsLikeZip(header) -> Start.ZIP
        else -> null
    }
}
