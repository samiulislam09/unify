package com.unify.clipboard

import android.content.*
import android.database.*
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.unify.protocol.uid
import java.io.FileNotFoundException

/** Only the current clip exists. Android delegates read access when an app pastes. */
class ImageProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "com.unify.clipboard"
        @Volatile private var active: Pair<Uri, ByteArray>? = null

        fun clip(png: ByteArray): ClipData {
            val uri = Uri.parse("content://$AUTHORITY/" + uid() + ".png")
            active = uri to png
            return ClipData("Unify", arrayOf(PNG), ClipData.Item(uri)).markReceived()
        }

        fun clear() {
            active = null
        }
    }

    override fun onCreate() = true

    override fun getType(uri: Uri) = if (uri == active?.first) PNG else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val data =
            active?.takeIf { it.first == uri && mode == "r" }?.second
                ?: throw FileNotFoundException()
        return openPipeHelper(uri, PNG, null, data) { out, _, _, _, bytes ->
            runCatching { ParcelFileDescriptor.AutoCloseOutputStream(out).use { it.write(bytes) } }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        args: Array<out String>?,
        order: String?,
    ): Cursor? {
        val data = active?.takeIf { it.first == uri }?.second ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(cols).apply {
            addRow(
                cols.map {
                    when (it) {
                        OpenableColumns.DISPLAY_NAME -> "Unify.png"
                        OpenableColumns.SIZE -> data.size
                        else -> null
                    }
                }
            )
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        args: Array<out String>?,
    ): Int = 0

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
}
