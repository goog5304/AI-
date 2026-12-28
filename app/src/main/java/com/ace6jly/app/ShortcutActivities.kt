package com.ace6jly.app

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast

abstract class BaseCamToggleActivity(
    private val camLabel: String,
    private val serviceClass: Class<*>
) : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isRunning = CameraHelper.isServiceRunning(this, serviceClass)
        val intent = Intent(this, serviceClass)

        if (isRunning) {
            stopService(intent)
            Toast.makeText(applicationContext, "已停止${camLabel}录制并保存", Toast.LENGTH_SHORT).show()
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            Toast.makeText(applicationContext, "已开启${camLabel}独立后台录制", Toast.LENGTH_SHORT).show()
        }
        finish()
        overridePendingTransition(0, 0)
    }
}

class QianActivity : BaseCamToggleActivity("前置", QianService::class.java)
class HouActivity : BaseCamToggleActivity("后置", HouService::class.java)

class StopActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        stopService(Intent(this, QianService::class.java))
        stopService(Intent(this, HouService::class.java))
        Toast.makeText(applicationContext, "已停止所有录制并保存文件", Toast.LENGTH_SHORT).show()
        finish()
        overridePendingTransition(0, 0)
    }
}
