package com.example.emergency

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.EviddexApplication

class EmergencyTileService : TileService() {
    private val selected get() = (application as EviddexApplication).emergencySettings.gesture.value == EmergencyGesture.QUICK_SETTINGS

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (selected) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (!selected) return
        if (isLocked) unlockAndRun { launchCapture() } else launchCapture()
    }

    @Suppress("DEPRECATION")
    private fun launchCapture() {
        if (!selected) return
        val launch = Intent(ACTION_CAPTURE).setClassName(this, SHORTCUT_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE))
        } else {
            launchOnOlderAndroid(launch)
        }
    }

    // The PendingIntent overload was added in Android 14. Only earlier systems use the Intent.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun launchOnOlderAndroid(launch: Intent) = startActivityAndCollapse(launch)

    internal companion object {
        const val ACTION_CAPTURE = "com.example.eviddex.START_EMERGENCY_FROM_TILE"
        const val SHORTCUT_ACTIVITY = "com.example.emergency.EmergencyShortcut"
    }
}
