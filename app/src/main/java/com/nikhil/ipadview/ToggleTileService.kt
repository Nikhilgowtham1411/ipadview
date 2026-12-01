package com.nikhil.ipadview

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class ToggleTileService : TileService() {

    override fun onStartListening() {
        ShizukuBridge.init()
        ShizukuBridge.refresh()
        render(null, false)
        if (ShizukuBridge.status == ShizukuBridge.Status.READY) {
            DisplayController.read { render(it, true) }
        } else {
            ShizukuBridge.whenReady { DisplayController.read { render(it, true) } }
        }
    }

    override fun onClick() {
        ShizukuBridge.init()
        ShizukuBridge.refresh()
        when (ShizukuBridge.status) {
            ShizukuBridge.Status.NOT_RUNNING, ShizukuBridge.Status.NEEDS_PERMISSION -> openApp()
            else -> ShizukuBridge.whenReady { toggle() }
        }
    }

    private fun toggle() {
        val prefs = Prefs(this)
        DisplayController.read { info ->
            if (info == null) {
                render(null, false)
            } else if (info.overridden) {
                DisplayController.disable { render(it, true) }
            } else {
                val (a, b) = prefs.ratio()
                DisplayController.enable(a, b, prefs.scale) { render(it, true) }
            }
        }
    }

    private fun render(info: DisplayController.Info?, ready: Boolean) {
        val tile = qsTile ?: return
        tile.label = "iPad View"
        val on = info?.overridden == true
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                !ready && ShizukuBridge.status != ShizukuBridge.Status.READY -> "Open app"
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
