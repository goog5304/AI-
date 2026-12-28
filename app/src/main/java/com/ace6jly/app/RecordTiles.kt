package com.ace6jly.app

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.annotation.RequiresApi

@RequiresApi(Build.VERSION_CODES.N)
abstract class BaseCamToggleTileService(
    private val camLabel: String,
    private val serviceClass: Class<*>,
    private val activityClass: Class<*>
) : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateState(CameraHelper.isServiceRunning(this, serviceClass))
    }

    override fun onClick() {
        super.onClick()
        val isRunning = CameraHelper.isServiceRunning(this, serviceClass)
        if (isRunning) {
            stopService(Intent(this, serviceClass))
            updateState(false)
            Toast.makeText(applicationContext, "已停止${camLabel}录制并保存", Toast.LENGTH_SHORT).show()
        } else {
            launchTransparentActivity(activityClass, camLabel.hashCode())
            updateState(true)
        }
    }

    private fun updateState(active: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "录制中" else "已停止"
        }
        tile.updateTile()
    }

    private fun launchTransparentActivity(cls: Class<*>, reqCode: Int) {
        val intent = Intent(this, cls).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.N)
class QianTileService : BaseCamToggleTileService("前置", QianService::class.java, QianActivity::class.java)

@RequiresApi(Build.VERSION_CODES.N)
class HouTileService : BaseCamToggleTileService("后置", HouService::class.java, HouActivity::class.java)

@RequiresApi(Build.VERSION_CODES.N)
class StopTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val anyRunning = CameraHelper.isServiceRunning(this, QianService::class.java) ||
                CameraHelper.isServiceRunning(this, HouService::class.java)
        qsTile?.apply {
            state = if (anyRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = if (anyRunning) "点击全停" else "空闲"
            }
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        stopService(Intent(this, QianService::class.java))
        stopService(Intent(this, HouService::class.java))
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "已全停"
            updateTile()
        }
        Toast.makeText(applicationContext, "已停止所有录制并保存", Toast.LENGTH_SHORT).show()
    }
}
