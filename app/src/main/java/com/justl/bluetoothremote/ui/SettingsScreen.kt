/*
 * Copyright 2026 Just L
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.justl.bluetoothremote.ui

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.justl.bluetoothremote.BuildConfig
import com.justl.bluetoothremote.ButtonAction
import com.justl.bluetoothremote.R
import com.justl.bluetoothremote.SettingsStore
import com.justl.bluetoothremote.UpdateChecker
import com.justl.bluetoothremote.ui.theme.*
import kotlinx.coroutines.launch

/** 精简设置：只保留影响手感的核心项。 */
@Composable
fun SettingsScreen(settings: SettingsStore) {
    val pointerSpeed by settings.pointerSpeed.collectAsState()
    val inertia by settings.pointerInertia.collectAsState()
    val scrollSpeed by settings.scrollSpeed.collectAsState()
    val scrollHaptic by settings.scrollHaptic.collectAsState()
    val naturalScroll by settings.naturalScroll.collectAsState()
    val vibrate by settings.vibrateOnTap.collectAsState()
    val airSens by settings.airMouseSensitivity.collectAsState()
    val airMouse by settings.airMouse.collectAsState()
    val invX by settings.airMouseInvertX.collectAsState()
    val invY by settings.airMouseInvertY.collectAsState()
    val stickVibrate by settings.stickVibrate.collectAsState()
    val volMapEnabled by settings.volumeKeyMapEnabled.collectAsState()
    val volUpActionId by settings.volumeUpAction.collectAsState()
    val volDownActionId by settings.volumeDownAction.collectAsState()
    val reconnect by settings.reconnectOnStart.collectAsState()
    val rotation by settings.allowRotation.collectAsState()
    val fullscreen by settings.startFullscreen.collectAsState()
    val keepAwake by settings.keepAwake.collectAsState()
    val burnSafe by settings.burnSafe.collectAsState()

    var showReset by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showDonate by remember { mutableStateOf(false) }

    val context = LocalContext.current

    // 音量键映射：null 表示未打开；up/down 表示正在为哪个键选择功能
    var pickVolumeKey by remember { mutableStateOf<String?>(null) }
    var showCustomPicker by remember { mutableStateOf(false) }
    // 自定义选择器打开时 pickVolumeKey 已清空，单独记住写回目标（true=音量加）
    var customTargetUp by remember { mutableStateOf(true) }

    if (showAbout) AboutDialog(onDismiss = { showAbout = false })
    if (showDonate) DonateDialog(onDismiss = { showDonate = false })
    // 六项快捷映射；自定义走完整功能键库
    val volumeQuickActions = remember {
        listOf(
            ButtonAction.VOL_UP, ButtonAction.VOL_DOWN,
            ButtonAction.ARROW_UP, ButtonAction.ARROW_DOWN,
            ButtonAction.LEFT_CLICK, ButtonAction.RIGHT_CLICK
        )
    }
    fun currentVolAction(id: String): ButtonAction? = ButtonAction.fromId(id)

    pickVolumeKey?.let { which ->
        val currentId = if (which == "up") volUpActionId else volDownActionId
        VolumeActionPicker(
            title = if (which == "up") "音量加键 → 映射功能" else "音量减键 → 映射功能",
            currentId = currentId,
            quickActions = volumeQuickActions,
            onPick = { id ->
                if (which == "up") settings.setVolumeUpAction(id) else settings.setVolumeDownAction(id)
                pickVolumeKey = null
            },
            onCustom = {
                customTargetUp = which == "up"
                pickVolumeKey = null
                showCustomPicker = true
            },
            onDismiss = { pickVolumeKey = null }
        )
    }
    if (showCustomPicker) {
        ActionPickerOverlay(
            title = "自定义音量键映射",
            current = ButtonAction.fromId(if (customTargetUp) volUpActionId else volDownActionId),
            showWidgets = false,
            onPickAction = { id ->
                // showCustomPicker 打开时 pickVolumeKey 已清空，用独立目标记录
                if (customTargetUp) settings.setVolumeUpAction(id) else settings.setVolumeDownAction(id)
                showCustomPicker = false
            },
            onPickWidget = {},
            onDismiss = { showCustomPicker = false }
        )
    }

    if (showReset) {
        AlertDialog(
            onDismissRequest = { showReset = false },
            title = { Text("恢复默认设置？", color = TextPrimary) },
            text = {
                Column {
                    Text(
                        "此操作会清除所有自定义页面与布局，不可撤销：",
                        color = DangerRed, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "• 自建页面全部删除，内置页面还原为初始模板\n" +
                        "• 每个按键与组件的位置、大小恢复到默认布局\n" +
                        "• 所有速度、灵敏度与开关回到初始状态",
                        color = TextSecondary, fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("已配对设备不会删除。", color = TextTertiary, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { settings.resetAll(); showReset = false }) {
                    Text("清除并恢复", color = DangerRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showReset = false }) { Text("取消", color = TextSecondary) }
            },
            containerColor = BgSurface
        )
    }

    // 横屏（宽 > 高）：7 个 Section 分左右两栏并排，减少纵向滚动、提高屏幕利用率；
    // 竖屏保持原来的单列。两列内容完全相同，只是排布不同。
    // 注意：根布局必须是 Column（线性排列）。之前用 BoxWithConstraints 当根时，
    // 竖屏分支里每个 Section 都成了 Box 的直接子项，全部叠在左上角导致内容重叠错乱。
    val twoColumns = LocalConfiguration.current.run { screenWidthDp > screenHeightDp }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp)
    ) {

        @Composable
        fun TouchpadSection() = Section("触控板") {
            SliderSetting(
                title = "指针速度",
                valueText = "${pointerSpeed.toInt()}%",
                value = pointerSpeed,
                range = 40f..100f
            ) { settings.setPointerSpeed(it) }
            DividerLine()
            SwitchSetting(
                "指针惯性",
                "松手后光标按滑动速度继续滑行并逐渐减速，快速横移更顺滑",
                inertia
            ) { settings.setPointerInertia(it) }
            DividerLine()
            SliderSetting(
                title = "滚动速度",
                valueText = "${scrollSpeed.toInt()}%",
                value = scrollSpeed,
                range = 40f..100f
            ) { settings.setScrollSpeed(it) }
            DividerLine()
            SwitchSetting(
                "滚动振动",
                "滚动条每滚过一格给一次轻微触感，快速滑动时更密集",
                scrollHaptic
            ) { settings.setScrollHaptic(it) }
            DividerLine()
            SwitchSetting(
                "自然滚动",
                "开启：内容跟随手指方向；关闭：传统鼠标滚轮方向",
                naturalScroll
            ) { settings.setNaturalScroll(it) }
        }

        @Composable
        fun VolumeSection() = Section("音量键映射") {
            SwitchSetting(
                "启用音量键映射",
                "开启后手机音量键改为遥控目标设备，长按可连发；手机系统音量不受影响",
                volMapEnabled
            ) { settings.setVolumeKeyMapEnabled(it) }
            if (volMapEnabled) {
                DividerLine()
                VolumeKeyRow(
                    title = "音量加键",
                    action = currentVolAction(volUpActionId),
                    fallbackId = volUpActionId
                ) { pickVolumeKey = "up" }
                DividerLine()
                VolumeKeyRow(
                    title = "音量减键",
                    action = currentVolAction(volDownActionId),
                    fallbackId = volDownActionId
                ) { pickVolumeKey = "down" }
                DividerLine()
                Text(
                    "映射打开时，音量键不会改变手机音量。关闭后恢复为系统音量键。",
                    color = TextTertiary, fontSize = 11.sp, lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }

        @Composable
        fun AirMouseSection() = Section("飞鼠（陀螺仪指向）") {
            SwitchSetting("启用飞鼠", "遥控器页触控板右上角会出现「飞鼠」开关", airMouse) {
                settings.setAirMouse(it)
            }
            DividerLine()
            Text(
                "开启后转动手机：手机头部指向哪个方向，光标就往哪个方向移动。",
                color = TextTertiary, fontSize = 11.sp, lineHeight = 16.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            )
            SliderSetting(
                title = "飞鼠灵敏度",
                valueText = "${airSens.toInt()}%",
                value = airSens,
                range = 10f..100f
            ) { settings.setAirMouseSensitivity(it) }
            DividerLine()
            SwitchSetting("左右反转", "光标左右方向与手感相反时打开", invX) {
                settings.setAirMouseInvertX(it)
            }
            DividerLine()
            SwitchSetting("上下反转", "光标上下方向与手感相反时打开", invY) {
                settings.setAirMouseInvertY(it)
            }
        }

        @Composable
        fun KeyboardSection() = Section("振动") {
            SwitchSetting(
                "按键振动",
                "按下虚拟按键、遥控按键、触控板点击时的触觉反馈；关闭后所有按键振动都会停止",
                vibrate
            ) { settings.setVibrateOnTap(it) }
            DividerLine()
            SwitchSetting(
                "摇杆振动",
                "推动左右摇杆时的柔和触感，渐入渐出、微微振动；与按键振动互不影响",
                stickVibrate
            ) { settings.setStickVibrate(it) }
        }

        @Composable
        fun GeneralSection() = Section("通用") {
            SwitchSetting("启动自动重连", "打开 App 时自动连接上次的设备", reconnect) {
                settings.setReconnectOnStart(it)
            }
            DividerLine()
            SwitchSetting("允许屏幕旋转", "关闭则始终竖屏", rotation) {
                settings.setAllowRotation(it)
            }
            DividerLine()
            SwitchSetting("启动全屏", "隐藏状态栏，获得更大操作区域", fullscreen) {
                settings.setStartFullscreen(it)
            }
            DividerLine()
            SwitchSetting("防止熄屏", "遥控时屏幕保持常亮，不再自动熄灭（会增加耗电）", keepAwake) {
                settings.setKeepAwake(it)
            }
            DividerLine()
            SwitchSetting("防烧屏", "把所有亮色元素调暗为低亮度配色，减少 OLED 长时间显示留下的残影；关闭即恢复原配色", burnSafe) {
                settings.setBurnSafe(it)
            }
        }

        @Composable
        fun DonateSection() = Section("赞赏") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { showDonate = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("赞赏支持", color = TextPrimary, fontSize = 14.sp)
                    Spacer(Modifier.height(2.dp))
                    Text("微信 / 支付宝扫码，请作者喝杯咖啡", color = TextTertiary, fontSize = 11.sp)
                }
                Text("›", color = TextTertiary, fontSize = 20.sp)
            }
        }

        @Composable
        fun OtherSection() = Section("其他") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { showReset = true }
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("恢复默认设置", color = DangerRed, fontSize = 14.sp)
            }
            DividerLine()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { showAbout = true }
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("关于掌控", color = TextPrimary, fontSize = 14.sp)
                    Spacer(Modifier.height(2.dp))
                    Text("开发者 Just L · 版本 ${BuildConfig.VERSION_NAME}", color = TextTertiary, fontSize = 11.sp)
                }
                Text("›", color = TextTertiary, fontSize = 20.sp)
            }
        }

        @Composable
        fun Footer() {
            Text(
                "掌控 · 蓝牙 HID 遥控\n无需电脑端安装任何软件，配对即用",
                color = TextTertiary, fontSize = 11.sp, lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp)
            )
            Spacer(Modifier.height(10.dp))
        }

        if (twoColumns) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    TouchpadSection(); VolumeSection(); AirMouseSection()
                }
                Column(Modifier.weight(1f)) {
                    KeyboardSection(); GeneralSection(); DonateSection(); OtherSection(); Footer()
                }
            }
        } else {
            TouchpadSection(); VolumeSection(); AirMouseSection()
            KeyboardSection(); GeneralSection(); DonateSection(); OtherSection(); Footer()
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(
            title, color = TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(BgSurface)
                .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(18.dp))
        ) { content() }
    }
}

@Composable
private fun DividerLine() {
    HorizontalDivider(color = BgSurface2, modifier = Modifier.padding(start = 16.dp))
}

@Composable
private fun SliderSetting(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = TextPrimary, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            Text(valueText, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Accent,
                activeTrackColor = Accent,
                inactiveTrackColor = BgElevated
            )
        )
    }
}

@Composable
private fun SwitchSetting(
    title: String,
    desc: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 14.sp)
            if (desc != null) {
                Spacer(Modifier.height(2.dp))
                Text(desc, color = TextTertiary, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0B0E14),
                checkedTrackColor = Accent,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = BgElevated
            )
        )
    }
}

// ==================== 音量键映射 ====================

/** 音量映射里把鼠标键显示成具体名称，避免「左键/右键」产生歧义。 */
private fun volumeActionDisplay(action: ButtonAction): String = when (action) {
    ButtonAction.LEFT_CLICK -> "鼠标左键"
    ButtonAction.RIGHT_CLICK -> "鼠标右键"
    ButtonAction.MIDDLE_CLICK -> "鼠标中键"
    else -> action.label
}

@Composable
private fun VolumeKeyRow(
    title: String,
    action: ButtonAction?,
    fallbackId: String,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 14.sp)
            Spacer(Modifier.height(2.dp))
            Text("当前：${action?.let(::volumeActionDisplay) ?: fallbackId}", color = TextTertiary, fontSize = 11.sp)
        }
        Text("›", color = TextTertiary, fontSize = 20.sp)
    }
}

@Composable
private fun VolumeActionPicker(
    title: String,
    currentId: String,
    quickActions: List<ButtonAction>,
    onPick: (String) -> Unit,
    onCustom: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BgSurface,
        shape = RoundedCornerShape(20.dp),
        title = { Text(title, color = TextPrimary, fontSize = 16.sp) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                quickActions.forEach { action ->
                    val selected = action.id == currentId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Accent.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { onPick(action.id) }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            volumeActionDisplay(action),
                            color = if (selected) Accent else TextPrimary,
                            fontSize = 14.sp
                        )
                        if (selected) {
                            Spacer(Modifier.weight(1f))
                            Text("✓", color = Accent, fontSize = 14.sp)
                        }
                    }
                }
                DividerLine()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onCustom)
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("自定义…（从功能键库选择）", color = Accent, fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = TextSecondary) }
        }
    )
}

// ==================== 赞赏 ====================

/**
 * 把赞赏码图片保存到系统相册。
 * Android 10+ 用 MediaStore 的 RELATIVE_PATH 写入 Pictures，无需存储权限；
 * Android 9 走旧 MediaStore 路径，需要 WRITE_EXTERNAL_STORAGE（调用方先申请）。
 */
private fun saveQrToGallery(context: Context): Boolean {
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "掌控-赞赏码-${System.currentTimeMillis()}.webp")
            put(MediaStore.Images.Media.MIME_TYPE, "image/webp")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/掌控")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        val ok = context.contentResolver.openOutputStream(uri)?.use { out ->
            @Suppress("ResourceType") // 同一图片还需供 painterResource 使用，不能移到 raw
            context.resources.openRawResource(R.drawable.donate_qr).use { it.copyTo(out) }
            true
        } ?: false
        if (!ok) {
            context.contentResolver.delete(uri, null, null)
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        }
        true
    } catch (e: Exception) {
        Log.w("Donate", "保存赞赏码失败", e)
        false
    }
}

/**
 * 赞赏码：微信赞赏 / 支付宝付款合在一张图里，直接整图展示。
 * 图片本身带白底与说明文字，深色主题下加圆角裁切即可。
 * 点击图片保存到相册；Android 9 先申请存储权限。
 */
@Composable
private fun DonateDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Toast.makeText(
            context,
            if (granted && saveQrToGallery(context)) "已保存到相册" else "保存失败，请检查存储权限",
            Toast.LENGTH_SHORT
        ).show()
    }
    fun requestSave() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            Toast.makeText(
                context,
                if (saveQrToGallery(context)) "已保存到相册" else "保存失败，请重试",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BgSurface,
        shape = RoundedCornerShape(24.dp),
        text = {
            // 横屏可用高度小：限制二维码尺寸并让内容可滚动，避免图片撑满宽度后被上下裁切。
            val landscape = LocalConfiguration.current.run { screenWidthDp > screenHeightDp }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("赞赏支持", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(5.dp))
                Text(
                    "如果「掌控」帮到了你，欢迎请作者喝杯咖啡",
                    color = TextSecondary, fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Image(
                    painter = painterResource(R.drawable.donate_qr),
                    contentDescription = "微信赞赏与支付宝收款码，点击保存到相册",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (landscape) Modifier.widthIn(max = 200.dp) else Modifier)
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .clickable { requestSave() }
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "点击图片保存到相册",
                    color = Accent, fontSize = 11.sp, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "微信赞赏 · 支付宝付款\n打开对应 App 扫一扫即可",
                    color = TextTertiary, fontSize = 11.sp, lineHeight = 17.sp,
                    textAlign = TextAlign.Center
                )
            }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = Accent) }
        }
    )
}

// ==================== 关于 ====================

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateChecker.Result?>(null) }

    fun openUrl(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BgSurface,
        shape = RoundedCornerShape(24.dp),
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(6.dp))
                Image(
                    painter = painterResource(R.drawable.avatar_developer),
                    contentDescription = "Just L 头像",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .border(2.dp, Accent.copy(alpha = 0.55f), CircleShape)
                )
                Spacer(Modifier.height(12.dp))
                Text("Just L", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(3.dp))
                Text("开发者", color = Accent, fontSize = 10.sp, letterSpacing = 3.sp)
                Spacer(Modifier.height(18.dp))
                Text("掌控", color = TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(3.dp))
                Text("蓝牙 HID 遥控 · v${BuildConfig.VERSION_NAME}", color = TextTertiary, fontSize = 11.sp)
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AboutActionButton(
                        label = "GitHub 仓库",
                        icon = AppIcons.OpenInNew,
                        modifier = Modifier.weight(1f)
                    ) { openUrl(UpdateChecker.REPO_URL) }
                    AboutActionButton(
                        label = if (checking) "检查中…" else "检查更新",
                        icon = AppIcons.Refresh,
                        loading = checking,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (!checking) {
                            checking = true
                            result = null
                            scope.launch {
                                result = UpdateChecker.check(BuildConfig.VERSION_NAME)
                                checking = false
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when (val r = result) {
                        null -> Text(
                            "当前 v${BuildConfig.VERSION_NAME}",
                            color = TextTertiary, fontSize = 10.sp
                        )
                        is UpdateChecker.Result.UpToDate -> Text(
                            "已是最新版本 v${BuildConfig.VERSION_NAME}",
                            color = TextTertiary, fontSize = 11.sp
                        )
                        is UpdateChecker.Result.Available -> Row(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { openUrl(r.release.apkUrl ?: r.release.pageUrl) }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "发现新版本 v${r.release.version}",
                                color = Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("立即下载", color = Accent, fontSize = 11.sp)
                        }
                        is UpdateChecker.Result.Failed -> Text(
                            "检查失败：${r.message}",
                            color = TextTertiary, fontSize = 10.sp,
                            textAlign = TextAlign.Center, maxLines = 2
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "把手机变成电脑与电视的蓝牙遥控器。\n无需在电脑端安装任何软件，通过标准蓝牙 HID 协议配对即用。",
                    color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                AboutFeature("方向键盘", "上下左右 + 中心确认，轻松掌控电视与演示")
                AboutFeature("触控板", "指针、单击、拖动、双指滚动，右侧滚动条可调宽度")
                AboutFeature("飞鼠", "转动手机即可指向，灵敏度与方向可校准")
                AboutFeature("键盘", "全键盘悬浮窗，支持文字直输与功能键")
                AboutFeature("快捷键", "F1–F12 与常用组合键一键直达")
                Spacer(Modifier.height(16.dp))
                Text("© 2026 Just L · 保留所有权利", color = TextTertiary, fontSize = 10.sp)
                Spacer(Modifier.height(6.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = Accent) }
        }
    )
}

@Composable
private fun AboutFeature(title: String, desc: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(4.dp)
                .background(Accent, CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(desc, color = TextTertiary, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

/** 关于页的操作按钮：外链 / 检查更新，样式与整体暗色主题一致。 */
@Composable
private fun AboutActionButton(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Accent.copy(alpha = 0.10f))
            .border(1.dp, Accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .clickable(enabled = !loading, onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                color = Accent,
                strokeWidth = 1.5.dp
            )
        } else {
            Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(7.dp))
        Text(label, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
