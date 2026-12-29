// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.room.Room
import app.faceplate.engine.DacState
import app.faceplate.engine.UsbOutput
import app.faceplate.player.library.Artwork
import app.faceplate.player.library.FaceplateDatabase
import app.faceplate.player.library.Scanner
import app.faceplate.player.playback.Playback
import app.faceplate.player.skin.SkinStore
import app.faceplate.player.widget.WidgetHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

/** Holds the few long-lived objects. Everything runs in one process, so screens and the service share them. */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { SettingsStore(this) }
    val db by lazy { Room.databaseBuilder(this, FaceplateDatabase::class.java, "library.db").addMigrations(FaceplateDatabase.LOUDNESS).build() }
    val scanner by lazy { Scanner(this, db, settings) }
    val artwork by lazy { Artwork(this, db) }
    val skins by lazy { SkinStore(this) }

    /** Goes up when the skin in use was changed on disk. */
    val skinVersion = MutableStateFlow(0)

    /** The DAC on the USB port, if there is one. */
    val dac = MutableStateFlow(DacState())

    // both are first touched on the main thread
    val usb by lazy { UsbOutput(this) { dac.value = it } }
    val playback by lazy { Playback(this, db, settings, usb, dac) }
    val widgets by lazy { WidgetHost(this) }

    override fun onCreate() {
        super.onCreate()
        widgets.start()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        widgets.wake()
    }
}

val Context.app: App get() = applicationContext as App
