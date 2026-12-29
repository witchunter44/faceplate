// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.faceplate.player.BuildConfig
import app.faceplate.player.app
import kotlinx.coroutines.runBlocking
import java.io.FileNotFoundException

/** Gives covers, and nothing else, to the notification, the widget and the car. Read only. */
class CoverProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = uri.lastPathSegment?.toLongOrNull()
        if (mode != "r" || id == null) throw FileNotFoundException()
        val app = context!!.app
        val jpeg = runBlocking { app.db.tracks().byId(id)?.let { app.artwork.jpeg(it) } } ?: throw FileNotFoundException()
        return openPipeHelper(uri, "image/jpeg", null, jpeg) { out, _, _, _, bytes -> runCatching { ParcelFileDescriptor.AutoCloseOutputStream(out).use { it.write(bytes) } } }
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        fun uri(trackId: Long): Uri = Uri.parse("content://${BuildConfig.APPLICATION_ID}.covers/$trackId")
    }
}
