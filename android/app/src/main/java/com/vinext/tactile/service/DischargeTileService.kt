package com.vinext.tactile.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.core.ZeroShizukuFlushCoordinator

class DischargeTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        (application as ViNextTactileApp).initializeTactile()
        ZeroShizukuFlushCoordinator.execute(applicationContext, manualTrigger = true) { outcome ->
            Toast.makeText(applicationContext, outcome.summary, Toast.LENGTH_SHORT).show()
        }
    }
}
