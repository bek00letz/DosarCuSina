package com.ar.dosarcusina.app.phone

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Serves read-only temporary files from [cacheDir/share] and [cacheDir/backups] for „Trimite” and
 * `.dosar` export sharing without requiring external FileProvider XML dependencies.
 */
class ShareFileProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val file = resolve(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { index ->
            when (cols[index]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String = when (resolve(uri).extension.lowercase()) {
        "pdf" -> "application/pdf"
        "jpg", "jpeg" -> "image/jpeg"
        "heic" -> "image/heic"
        "png" -> "image/png"
        "dosar" -> "application/octet-stream"
        else -> "application/octet-stream"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("ShareFileProvider is read-only")
        val file = resolve(uri)
        if (!file.isFile) throw FileNotFoundException(uri.lastPathSegment)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    private fun resolve(uri: Uri): File {
        val ctx = context ?: error("No context")
        val segments = uri.pathSegments
        requireSecurity(segments.size >= 2) { "Invalid share path" }
        val rootName = segments[0]
        requireSecurity(rootName in ALLOWED_ROOTS) { "Disallowed root" }
        val root = File(ctx.cacheDir, rootName).canonicalFile
        var target = root
        for (segment in segments.drop(1)) target = File(target, segment)
        val resolved = target.canonicalFile
        requireSecurity(resolved.path.startsWith(root.path + File.separator)) { "Path escapes root" }
        return resolved
    }

    private inline fun requireSecurity(condition: Boolean, message: () -> String) {
        if (!condition) throw SecurityException(message())
    }

    companion object {
        private val ALLOWED_ROOTS = setOf("share", "backups")

        /** Content URI for a file inside [Context.getCacheDir]'s `share` or `backups` folder. */
        fun uriFor(context: Context, root: String, fileName: String): Uri {
            require(root in ALLOWED_ROOTS) { "Unsupported share root $root" }
            return Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.files")
                .appendPath(root)
                .appendPath(fileName)
                .build()
        }
    }
}
