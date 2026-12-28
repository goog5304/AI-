package com.ace6jly.app

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.camera2.*
import android.media.MediaRecorder
import android.os.*
import android.provider.Settings
import android.util.Range
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

data class CamProfile(
    val resolution: String = "1080P",
    val fps: Int = 60,
    val savePath: String = "/storage/emulated/0/ai",
    val prefix: String = "REC_",
    val suffix: String = ".MP4",
    val segmentMin: Int = 3,
    val maxGb: Int = 20,
    val recordAudio: Boolean = true
)

object ProfileStore {
    fun save(context: Context, camType: String, profile: CamProfile) {
        try {
            val file = File(context.filesDir, "profile_$camType.properties")
            val props = Properties().apply {
                setProperty("resolution", profile.resolution)
                setProperty("fps", profile.fps.toString())
                setProperty("savePath", profile.savePath.trim().ifEmpty { "/storage/emulated/0/ai" })
                setProperty("prefix", profile.prefix)
                setProperty("suffix", profile.suffix)
                setProperty("segmentMin", profile.segmentMin.toString())
                setProperty("maxGb", profile.maxGb.toString())
                setProperty("recordAudio", profile.recordAudio.toString())
            }
            file.outputStream().use { props.store(it, null) }
        } catch (_: Exception) {
        }
    }

    fun load(context: Context, camType: String): CamProfile {
        val defaultPrefix = if (camType == "qian") "Q_" else "H_"
        val defaultProfile = CamProfile(prefix = defaultPrefix)
        return try {
            val file = File(context.filesDir, "profile_$camType.properties")
            if (!file.exists()) return defaultProfile
            val props = Properties()
            file.inputStream().use { props.load(it) }
            CamProfile(
                resolution = props.getProperty("resolution", "1080P"),
                fps = props.getProperty("fps", "60").toIntOrNull() ?: 60,
                savePath = props.getProperty("savePath", "/storage/emulated/0/路上的风景"),
                prefix = props.getProperty("prefix", defaultPrefix),
                suffix = props.getProperty("suffix", ".MP4"),
                segmentMin = props.getProperty("segmentMin", "3").toIntOrNull() ?: 3,
                maxGb = props.getProperty("maxGb", "20").toIntOrNull() ?: 20,
                recordAudio = props.getProperty("recordAudio", "true").toBoolean()
            )
        } catch (_: Exception) {
            defaultProfile
        }
    }
}

object CameraHelper {
    fun findCameraId(context: Context, wantFront: Boolean): String {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            for (id in manager.cameraIdList) {
                val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
                if (wantFront && facing == CameraCharacteristics.LENS_FACING_FRONT) return id
                if (!wantFront && facing == CameraCharacteristics.LENS_FACING_BACK) return id
            }
        } catch (_: Exception) {
        }
        return if (wantFront) "1" else "0"
    }

    @Suppress("DEPRECATION")
    fun isServiceRunning(context: Context, cls: Class<*>): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        for (service in manager.getRunningServices(Int.MAX_VALUE)) {
            if (cls.name == service.service.className) return true
        }
        return false
    }
}

class QianService : BaseRecorderService() {
    override val camType: String = "qian"
    override val camDisplayName: String = "前置"
    override val notifId: Int = 1001
}

class HouService : BaseRecorderService() {
    override val camType: String = "hou"
    override val camDisplayName: String = "后置"
    override val notifId: Int = 1002
}

abstract class BaseRecorderService : Service() {
    abstract val camType: String
    abstract val camDisplayName: String
    abstract val notifId: Int

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var mediaRecorder: MediaRecorder? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var dummyOverlayView: View? = null
    private var isRecording = false

    private var currentTargetExt = ".MP4"
    private var currentRecordingFile: File? = null

    private val segmentRunnable = object : Runnable {
        override fun run() {
            if (isRecording) restartSegment()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP_RECORD") {
            stopEverything()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            startForegroundNotification()
            attachInvisibleOverlay()
            if (!isRecording) {
                startBackgroundThread()
                startRecordingFlow()
            }
        } catch (e: Exception) {
            showToast("${camDisplayName}启动异常: ${e.message}")
            stopSelf()
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val hasCamera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val hasAudio = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        if (!hasCamera) {
            showToast("请先打开主界面授予相机权限")
            stopSelf()
            return
        }

        val channelId = "ai_xingche_channel"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "后台行车记录服务", NotificationManager.IMPORTANCE_LOW)
            manager.createNotificationChannel(channel)
        }
        val pi = PendingIntent.getActivity(
            this, notifId, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("AI行车 · ${camDisplayName}录制中")
            .setContentText("正在独立后台记录 (:${camType}) | 互不干扰")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                var serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (hasAudio) {
                    serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                startForeground(notifId, notification, serviceType)
            } else {
                startForeground(notifId, notification)
            }
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun attachInvisibleOverlay() {
        if (dummyOverlayView != null || !Settings.canDrawOverlays(this)) return
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            val view = View(this)
            val params = WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            wm.addView(view, params)
            dummyOverlayView = view
        } catch (_: Exception) {
        }
    }

    private fun removeInvisibleOverlay() {
        dummyOverlayView?.let {
            try {
                (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)
            } catch (_: Exception) {
            }
            dummyOverlayView = null
        }
    }

    private fun startBackgroundThread() {
        backgroundThread = HandlerThread("CamBgThread_$camType").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
            backgroundThread = null
            backgroundHandler = null
        } catch (_: Exception) {
        }
    }
    private fun getNormalizedExt(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[\\\\/:*?\"<>|]"), "")
        return when {
            cleaned.isEmpty() -> ".MP4"
            cleaned.startsWith(".") -> cleaned
            else -> ".$cleaned"
        }
    }

    private fun createOutputFile(profile: CamProfile): File {
        val ext = getNormalizedExt(profile.suffix)
        val maxBytes = profile.maxGb * 1024L * 1024L * 1024L
        val defaultDir = File("/storage/emulated/0/路上的风景")
        var dir = File(profile.savePath.trim().ifEmpty { defaultDir.absolutePath })
        if (!dir.exists() && !dir.mkdirs()) {
            dir = defaultDir
            if (!dir.exists()) dir.mkdirs()
        }

        cleanOldFilesIfNeeded(dir, ext, maxBytes)

        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val safePrefix = profile.prefix.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        currentTargetExt = ext
        val file = File(dir, "${safePrefix}${timeStamp}.mp4")
        currentRecordingFile = file
        return file
    }

    private fun finalizeFileExtension() {
        val file = currentRecordingFile ?: return
        currentRecordingFile = null
        if (file.exists() && !currentTargetExt.equals(".mp4", ignoreCase = true)) {
            val newName = file.name.removeSuffix(".mp4") + currentTargetExt
            val targetFile = File(file.parentFile, newName)
            try {
                Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "mv \"${file.absolutePath}\" \"${targetFile.absolutePath}\"")
                ).waitFor()
            } catch (_: Exception) {
                file.renameTo(targetFile)
            }
        }
    }

    private fun cleanOldFilesIfNeeded(dir: File, ext: String, maxBytes: Long) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(ext, ignoreCase = true) }
            ?.sortedBy { it.lastModified() }?.toMutableList() ?: return
        var totalSize = files.sumOf { it.length() }
        while (totalSize > maxBytes && files.size > 1) {
            val oldest = files.removeAt(0)
            totalSize -= oldest.length()
            oldest.delete()
        }
    }
    private fun getSupportedVideoSize(cameraId: String, prefer4K: Boolean): Pair<Int, Int> {
        return try {
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val chars = manager.getCameraCharacteristics(cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
            val targetW = if (prefer4K) 3840 else 1920
            val targetH = if (prefer4K) 2160 else 1080

            sizes.find { it.width == targetW && it.height == targetH }?.let { return Pair(it.width, it.height) }
            sizes.find { it.width == 1920 && it.height == 1080 }?.let { return Pair(it.width, it.height) }
            val best16x9 = sizes.filter { it.width <= 1920 && it.width * 9 == it.height * 16 }
                .maxByOrNull { it.width * it.height }
            if (best16x9 != null) Pair(best16x9.width, best16x9.height) else Pair(1280, 720)
        } catch (_: Exception) {
            Pair(1920, 1080)
        }
    }

    private fun buildMediaRecorder(cameraId: String, profile: CamProfile, enableAudio: Boolean): MediaRecorder {
        val is4K = profile.resolution == "4K"
        val fps = profile.fps
        val (width, height) = getSupportedVideoSize(cameraId, is4K)
        val bitRate = when {
            is4K && fps >= 60 -> 60_000_000
            is4K -> 35_000_000
            fps >= 120 -> 30_000_000
            fps >= 60 -> 20_000_000
            else -> 12_000_000
        }

        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        if (enableAudio) {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        }
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        recorder.setOutputFile(createOutputFile(profile).absolutePath)
        recorder.setVideoEncodingBitRate(bitRate)
        recorder.setVideoFrameRate(fps)
        recorder.setVideoSize(width, height)
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        if (enableAudio) {
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioSamplingRate(48000)
            recorder.setAudioEncodingBitRate(128000)
        }
        recorder.prepare()
        return recorder
    }

    private fun setupMediaRecorderWithAudioFallback(cameraId: String, profile: CamProfile): MediaRecorder {
        val hasAudioPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val otherCls = if (camType == "qian") HouService::class.java else QianService::class.java
        val otherRunning = CameraHelper.isServiceRunning(this, otherCls)
        val wantAudio = profile.recordAudio && hasAudioPerm && !otherRunning

        return try {
            buildMediaRecorder(cameraId, profile, wantAudio)
        } catch (_: Exception) {
            buildMediaRecorder(cameraId, profile, false)
        }
    }
    @Suppress("MissingPermission")
    private fun startRecordingFlow() {
        val profile = ProfileStore.load(this, camType)
        val cameraId = CameraHelper.findCameraId(this, camType == "qian")
        val manager = getSystemService(CAMERA_SERVICE) as CameraManager

        try {
            mediaRecorder = setupMediaRecorderWithAudioFallback(cameraId, profile)
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    startCaptureSession(profile)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    showToast("${camDisplayName}打开失败 (错误码: $error)")
                }
            }, backgroundHandler)
        } catch (e: Exception) {
            showToast("${camDisplayName}初始化失败: ${e.message}")
            stopSelf()
        }
    }

    private fun getBestFpsRange(camera: CameraDevice, targetFps: Int): Range<Int>? {
        return try {
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val chars = manager.getCameraCharacteristics(camera.id)
            val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty()
            ranges.filter { it.upper == targetFps }.maxByOrNull { it.lower }
                ?: ranges.filter { it.upper <= targetFps }.maxByOrNull { it.upper * 100 + it.lower }
                ?: ranges.maxByOrNull { it.upper }
        } catch (_: Exception) {
            null
        }
    }

    private fun startCaptureSession(profile: CamProfile) {
        val camera = cameraDevice ?: return
        val recorder = mediaRecorder ?: return
        val surface: Surface = recorder.surface

        try {
            val requestBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                getBestFpsRange(camera, profile.fps)?.let { fpsRange ->
                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                }
            }

            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(requestBuilder.build(), null, backgroundHandler)
                        recorder.start()
                        isRecording = true
                        backgroundHandler?.removeCallbacks(segmentRunnable)
                        backgroundHandler?.postDelayed(segmentRunnable, profile.segmentMin * 60 * 1000L)
                    } catch (e: Exception) {
                        showToast("${camDisplayName}流启动失败: ${e.message}")
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    showToast("${camDisplayName}参数配置失败，请降低分辨率重试")
                }
            }, backgroundHandler)
        } catch (e: Exception) {
            showToast("${camDisplayName}会话异常: ${e.message}")
        }
    }

    private fun restartSegment() {
        try {
            captureSession?.stopRepeating()
            captureSession?.close()
            captureSession = null
            mediaRecorder?.stop()
            mediaRecorder?.reset()
            mediaRecorder?.release()
            mediaRecorder = null
            finalizeFileExtension()
        } catch (_: Exception) {
        }

        val profile = ProfileStore.load(this, camType)
        val cameraId = CameraHelper.findCameraId(this, camType == "qian")
        try {
            mediaRecorder = setupMediaRecorderWithAudioFallback(cameraId, profile)
            startCaptureSession(profile)
        } catch (e: Exception) {
            showToast("${camDisplayName}切片失败: ${e.message}")
        }
    }

    private fun stopEverything() {
        isRecording = false
        backgroundHandler?.removeCallbacks(segmentRunnable)
        try {
            captureSession?.stopRepeating()
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null

        try {
            mediaRecorder?.stop()
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null
        finalizeFileExtension()

        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null

        removeInvisibleOverlay()
        stopBackgroundThread()
    }

    private fun showToast(msg: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }
}
