package com.nikhil.ipadview

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class ToggleTileService : TileService() {

    override fun onStartListening() {
        AdbBridge.init(applicationContext)
        render(null)
        AdbBridge.whenReady(fail = { render(null) }) {
            DisplayController.read { render(it) }
        }
    }

    override fun onClick() {
        AdbBridge.init(applicationContext)
        AdbBridge.whenReady(fail = { openApp() }) { toggle() }
    }

    private fun toggle() {
        val prefs = Prefs(this)
        DisplayController.read { info ->
            if (info == null) {
                render(null)
            } else if (info.overridden) {
                DisplayController.disable { render(it) }
            } else {
                val (a, b) = prefs.ratio()
                DisplayController.enable(a, b, prefs.scale) { render(it) }
            }
        }
    }

    private fun render(info: DisplayController.Info?) {
        val tile = qsTile ?: return
        tile.label = "iPad View"
        val on = info?.overridden == true
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                info == null -> "Open app"
                on -> "ON"
                else -> "OFF"
            }
        }
        tile.updateTile()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
