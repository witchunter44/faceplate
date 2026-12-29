// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.faceplate.player.App
import app.faceplate.player.library.PlaylistFiles
import app.faceplate.player.skin.Sheet
import app.faceplate.player.skin.SkinStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.OutputStream

/** [what] is said in words, not in code: it has to outlive the app when the phone closes it while the user picks a folder. */
data class Saving(val what: String, val name: String, val type: String) {
    companion object {
        /** [how]: pixels for one unit of the grid, or the paper. */
        fun template(sheet: Sheet, how: String): Saving {
            val pdf = how.toIntOrNull() == null
            val name = "faceplate-sheet${sheet.number}-${sheet.title.lowercase()}" + if (how == "4") "" else if (how == "1") "-270" else "-$how"
            return if (pdf) Saving("template/$how/${sheet.name}", "$name.pdf", "application/pdf") else Saving("template/$how/${sheet.name}", "$name.png", "image/png")
        }

        fun skin(id: String, name: String) = Saving("skin/$id", "${plain(name)}.faceplate", "application/octet-stream")
        fun playlist(id: Long, name: String) = Saving("playlist/$id", "${plain(name)}.m3u8", "audio/x-mpegurl")
        private fun plain(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }
}

private object Create : ActivityResultContract<Saving, Uri?>() {
    override fun createIntent(context: Context, input: Saving) = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(input.type).putExtra(Intent.EXTRA_TITLE, input.name)
    override fun parseResult(resultCode: Int, intent: Intent?) = intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

/** Asks where a file should go, and writes it there. Lives below all screens, so nothing that happens to them can interrupt it. */
@Composable
fun Saver(app: App, shop: Workshop, nav: Nav) {
    var job by rememberSaveable { mutableStateOf<String?>(null) }
    val ask = rememberLauncherForActivityResult(Create) { uri ->
        val what = job
        job = null
        if (uri != null && what != null) app.scope.launch(Dispatchers.IO) {
            val done = runCatching { app.contentResolver.openOutputStream(uri, "wt")!!.use { write(app, shop, what, it) } }
            // better no file than an empty one
            done.onFailure { runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) } }
            nav.note = if (done.isSuccess) "Saved" else "The file could not be written"
        }
    }
    LaunchedEffect(nav.saving) {
        val next = nav.saving ?: return@LaunchedEffect
        nav.saving = null
        nav.close()
        job = next.what
        runCatching { ask.launch(next) }.onFailure { nav.note = "This phone has no window for choosing a folder" }
    }
}

private suspend fun write(app: App, shop: Workshop, what: String, to: OutputStream) {
    val (kind, id) = what.split('/', limit = 2)
    when (kind) {
        "skin" -> app.skins.export(id, to)
        "playlist" -> to.write(PlaylistFiles.writeM3u(app.db.playlists().tracks(id.toLong()).first()).encodeToByteArray())
        "template" -> {
            val (how, name) = id.split('/')
            val sheet = Sheet.valueOf(name)
            val scale = how.toIntOrNull()
            if (scale != null) to.write(SkinStore.png(shop.template().raster(sheet, scale))) else shop.template().pdf(listOf(sheet), how == "letter", to)
        }
        else -> throw IllegalArgumentException(what)
    }
}
