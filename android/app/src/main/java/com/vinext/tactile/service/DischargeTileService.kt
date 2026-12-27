package com.vinext.tactile.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.vinext.tactile.core.ShizukuDisplayBridge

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
        ShizukuDisplayBridge.triggerDischarge(150L) { result ->
            val msg = when (result) {
                is ShizukuDisplayBridge.DischargeResult.HardwarePulse ->
                    "Đã xả tụ phần cứng ${result.durationMs}ms (Shizuku)"
                is ShizukuDisplayBridge.DischargeResult.SoftRollback ->
                    "Đã xả tụ mềm & rollback lõi C11"
            }
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }
}
