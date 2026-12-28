package com.ace6jly.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DashCamMainScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashCamMainScreen() {
    val context = LocalContext.current
    var editingTarget by remember { mutableStateOf("hou") }
    val initialProfile = remember { ProfileStore.load(context, "hou") }

    var resolution by remember { mutableStateOf(initialProfile.resolution) }
    var fps by remember { mutableIntStateOf(initialProfile.fps) }
    var savePath by remember { mutableStateOf(initialProfile.savePath) }
    var prefix by remember { mutableStateOf(initialProfile.prefix) }
    var suffix by remember { mutableStateOf(initialProfile.suffix) }
    var segmentMin by remember { mutableIntStateOf(initialProfile.segmentMin) }
    var maxGb by remember { mutableIntStateOf(initialProfile.maxGb) }
    var recordAudio by remember { mutableStateOf(initialProfile.recordAudio) }

    var qianRunning by remember { mutableStateOf(false) }
    var houRunning by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            qianRunning = CameraHelper.isServiceRunning(context, QianService::class.java)
            houRunning = CameraHelper.isServiceRunning(context, HouService::class.java)
            delay(800)
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
                context.startActivity(intent)
            } catch (_: Exception) {
            }
        }
        val perms = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permLauncher.launch(perms.toTypedArray())
    }

    fun applyProfileToUi(camType: String) {
        editingTarget = camType
        val p = ProfileStore.load(context, camType)
        resolution = p.resolution
        fps = p.fps
        savePath = p.savePath
        prefix = p.prefix
        suffix = p.suffix
        segmentMin = p.segmentMin
        maxGb = p.maxGb
        recordAudio = p.recordAudio
    }

    fun buildCurrentProfile(): CamProfile {
        return CamProfile(
            resolution = resolution,
            fps = fps,
            savePath = savePath.trim().ifEmpty { "/storage/emulated/0/ai" },
            prefix = prefix,
            suffix = suffix,
            segmentMin = segmentMin,
            maxGb = maxGb,
            recordAudio = recordAudio
        )
    }

    fun checkOverlayPermission(): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            Toast.makeText(context, "请先授予悬浮窗权限以保障后台不断录", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            context.startActivity(intent)
            return false
        }
        return true
    }

    fun toggleCameraService(camType: String) {
        val serviceCls = if (camType == "qian") QianService::class.java else HouService::class.java
        val label = if (camType == "qian") "前置" else "后置"
        val isRunning = CameraHelper.isServiceRunning(context, serviceCls)
        val intent = Intent(context, serviceCls)

        if (isRunning) {
            context.stopService(intent)
            Toast.makeText(context, "已停止${label}录制并保存", Toast.LENGTH_SHORT).show()
        } else {
            if (!checkOverlayPermission()) return
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                Toast.makeText(context, "已开启${label}独立录制", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "${label}拉起失败: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun stopAll() {
        context.stopService(Intent(context, QianService::class.java))
        context.stopService(Intent(context, HouService::class.java))
        Toast.makeText(context, "已停止所有录制并保存文件", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("AI行车 · 双路独立记录仪", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "前后独立进程互不干扰 | 支持同时双开与自定义后缀",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.secondary
        )

        // 顶部 3 个主控大按钮：前 / 后 / 停
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. 独立控制中心（前 / 后可同时开启）", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { toggleCameraService("qian") },
                        modifier = Modifier.weight(1f).height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (qianRunning) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Text(if (qianRunning) "前 (录制中)" else "前", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { toggleCameraService("hou") },
                        modifier = Modifier.weight(1f).height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (houRunning) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Text(if (houRunning) "后 (录制中)" else "后", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { stopAll() },
                        modifier = Modifier.weight(1f).height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("停", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 画质与帧率设置
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("2. 独立参数配置", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = editingTarget == "qian",
                            onClick = { applyProfileToUi("qian") },
                            label = { Text("回显前配置") }
                        )
                        FilterChip(
                            selected = editingTarget == "hou",
                            onClick = { applyProfileToUi("hou") },
                            label = { Text("回显后配置") }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("1080P", "4K").forEach { res ->
                        FilterChip(
                            selected = resolution == res,
                            onClick = { resolution = res },
                            label = { Text(res) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 60, 120).forEach { rate ->
                        FilterChip(
                            selected = fps == rate,
                            onClick = { fps = rate },
                            label = { Text("${rate}帧") }
                        )
                    }
                }
            }
        }

        // 自定义保存路径与后缀
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("3. 自定义保存路径与后缀", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = savePath,
                    onValueChange = { savePath = it },
                    label = { Text("保存文件夹路径（不存在自动创建）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = prefix,
                        onValueChange = { prefix = it },
                        label = { Text("前缀") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = suffix,
                        onValueChange = { suffix = it },
                        label = { Text("后缀 (如 .4k)") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                val previewExt = if (suffix.trim().startsWith(".")) suffix.trim() else ".${suffix.trim().ifEmpty { "MP4" }}"
                Text(
                    "预览: ${savePath.trim()}/${prefix}20261229_013000${previewExt}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // 循环录影与录音
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("4. 循环切片与录音", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 3, 5).forEach { min ->
                        FilterChip(
                            selected = segmentMin == min,
                            onClick = { segmentMin = min },
                            label = { Text("${min}分钟切片") }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10, 20, 50).forEach { gb ->
                        FilterChip(
                            selected = maxGb == gb,
                            onClick = { maxGb = gb },
                            label = { Text("上限${gb}G") }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("录制声音（双开时首路自动录音）", modifier = Modifier.weight(1f))
                    Switch(checked = recordAudio, onCheckedChange = { recordAudio = it })
                }
            }
        }

        // 两个独立保存按钮：前设置保存 / 后设置保存
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    editingTarget = "qian"
                    ProfileStore.save(context, "qian", buildCurrentProfile())
                    Toast.makeText(context, "前置专属参数已保存！", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.weight(1f).height(52.dp)
            ) {
                Text("前设置保存", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = {
                    editingTarget = "hou"
                    ProfileStore.save(context, "hou", buildCurrentProfile())
                    Toast.makeText(context, "后置专属参数已保存！", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.weight(1f).height(52.dp)
            ) {
                Text("后设置保存", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

