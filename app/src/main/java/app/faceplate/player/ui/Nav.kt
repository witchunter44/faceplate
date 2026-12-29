// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.faceplate.player.library.Track

sealed interface Screen {
    data object Library : Screen
    data class Tracks(val kind: String, val name: String) : Screen
    data class List(val id: Long, val name: String) : Screen
    data object NowPlaying : Screen
    data class Tags(val track: Track) : Screen
    data object Skins : Screen
    data object Draw : Screen
    data class Import(val sheet: ImportSource) : Screen
    data object Corners : Screen
    data class Edit(val id: String) : Screen
    data object Settings : Screen
    data object Sound : Screen
    data object Curve : Screen
    data object About : Screen
    data class Licence(val file: String, val name: String) : Screen
}

/** What is open, above the player: one screen after another, and at most one small window. */
class Nav {
    val stack = mutableStateListOf<Screen>()
    var popup by mutableStateOf<(@Composable () -> Unit)?>(null)
    /** A line of news that goes away by itself. */
    var note by mutableStateOf<String?>(null)

    /** A button that was pressed somewhere else, such as on a widget. */
    var request by mutableStateOf<String?>(null)

    /** A file that is about to be written: the user is asked where to. */
    var saving by mutableStateOf<Saving?>(null)

    /** The open screens as text: a phone short of memory may close Faceplate while, say, the camera is open. */
    fun saved(): ArrayList<String> = stack.mapNotNullTo(ArrayList()) { s ->
        when (s) {
            Screen.Library -> "library"
            Screen.NowPlaying -> "playing"
            Screen.Skins -> "skins"
            Screen.Draw -> "draw"
            Screen.Settings -> "settings"
            Screen.Sound -> "sound"
            Screen.Curve -> "curve"
            Screen.About -> "about"
            is Screen.Tracks -> "tracks\n${s.kind}\n${s.name}"
            is Screen.List -> "list\n${s.id}\n${s.name}"
            is Screen.Import -> "import\n${s.sheet.uri}"
            is Screen.Licence -> "licence\n${s.file}\n${s.name}"
            is Screen.Tags, is Screen.Edit, Screen.Corners -> null
        }
    }

    fun restore(saved: List<String>) {
        stack.clear()
        saved.mapNotNullTo(stack) { line ->
            val w = line.split('\n', limit = 3)
            when (w[0]) {
                "library" -> Screen.Library
                "playing" -> Screen.NowPlaying
                "skins" -> Screen.Skins
                "draw" -> Screen.Draw
                "settings" -> Screen.Settings
                "sound" -> Screen.Sound
                "curve" -> Screen.Curve
                "about" -> Screen.About
                "tracks" -> Screen.Tracks(w[1], w[2])
                "list" -> Screen.List(w[1].toLong(), w[2])
                "import" -> Screen.Import(ImportSource(Uri.parse(w[1])))
                "licence" -> Screen.Licence(w[1], w[2])
                else -> null
            }
        }
    }

    fun open(screen: Screen) {
        popup = null
        if (stack.lastOrNull() != screen) stack += screen
    }

    fun close() { popup = null }

    fun back(): Boolean = when {
        popup != null -> { popup = null; true }
        stack.isNotEmpty() -> { stack.removeAt(stack.lastIndex); true }
        else -> false
    }

    fun home() { popup = null; stack.clear() }
}
