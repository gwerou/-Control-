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

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.justl.bluetoothremote.ButtonAction
import com.justl.bluetoothremote.ControlPage
import com.justl.bluetoothremote.DEFAULT_STICK_KEYS
import com.justl.bluetoothremote.HidConstants
import com.justl.bluetoothremote.HidRemoteManager
import com.justl.bluetoothremote.HidReportBuilder
import com.justl.bluetoothremote.ItemKind
import com.justl.bluetoothremote.PageGrid
import com.justl.bluetoothremote.PageItem
import com.justl.bluetoothremote.PageLayout
import com.justl.bluetoothremote.PressMode
import com.justl.bluetoothremote.SettingsStore
import com.justl.bluetoothremote.ui.theme.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 系统状态组件需要展示的连接信息，由 AppRoot 提供，避免层层透传。 */
data class RemoteStatusInfo(val connected: Boolean, val statusText: String, val needsRetry: Boolean, val onRetry: () -> Unit)
val LocalRemoteStatus = compositionLocalOf<RemoteStatusInfo> {
    RemoteStatusInfo(false, "未就绪", false) {}
}

/**
 * 画布整体旋转角度（度）。横屏 = 90°。
 * 用 graphicsLayer 旋转后，pointerInput 的 change.position 会被 Compose 自动换算到局部坐标，
 * 但 MotionEvent.rawX/rawY 与 toRoot 得到的是**物理屏幕坐标**，必须逆旋转回画布逻辑坐标。
 */
val LocalCanvasRotation = compositionLocalOf { 0f }

/**
 * 按键「松手」反馈回调，由 RemoteScreen 注入。
 * 各手势（单击/按住/连发/方向键盘）在抬手处统一调用，与按下的 onTap 配对成真实按键手感。
 */
val LocalKeyRelease = compositionLocalOf<() -> Unit> { {} }

/** 把物理屏幕位移逆旋转回画布逻辑位移（rotation=0 原样返回；90° 时 x/y 互换取反）。 */
internal fun rotateDelta(dx: Float, dy: Float, rotation: Float): Pair<Float, Float> = when (rotation.roundToInt()) {
    90 -> dy to -dx
    -90 -> -dy to dx
    180 -> -dx to -dy
    else -> dx to dy
}

/**
 * 遥控器主页。
 *
 * 竖屏使用**自由布局**：每个元素（按键、方向键盘、触控板、滚动条、音量条）都能拖到任意位置；
 * 横屏改用紧凑三栏布局——把纵向空间让给触控板，避免自由坐标在宽屏上互相压叠。
 */
@Composable
fun RemoteScreen(
    modifier: Modifier = Modifier,
    settings: SettingsStore,
    onKeyboard: () -> Unit,
    onShortcuts: () -> Unit,
    onEdit: () -> Unit,
    onSwitchPage: () -> Unit,
    onDevices: () -> Unit,
    onSettings: () -> Unit,
    airActive: Boolean,
    onAirActiveChange: (Boolean) -> Unit,
    edit: EditSession? = null
) {
    val context = LocalContext.current
    val vibrate by settings.vibrateOnTap.collectAsState()
    val page by settings.activePage.collectAsState()
    // 滚动速度同步到管理器：独立上/下滚按钮、音量映射滚动、滚动条三角共用同一换算入口。
    val globalScrollSpeed by settings.scrollSpeed.collectAsState()
    LaunchedEffect(globalScrollSpeed) { HidRemoteManager.scrollSpeed = globalScrollSpeed }

    // 主屏按键按下/松手两段反馈，统一受「按键振动」开关控制。
    fun tap() = vibrateKeyPress(context, vibrate)
    fun release() = vibrateKeyRelease(context, vibrate)

    val nav = NavActions(
        onShortcuts = onShortcuts,
        onKeyboard = onKeyboard,
        onEdit = onEdit,
        onSwitchPage = onSwitchPage,
        onDevices = onDevices,
        onSettings = onSettings
    )

    CompositionLocalProvider(LocalKeyRelease provides ::release) {
        Box(
            modifier
                .background(BgBase)
                .fillMaxSize()
        ) {
            // 横屏由 AppRoot 把「顶栏 + 画布」整体旋转，这里仍按竖屏 5×10 渲染；
            // 画布内元素位置不动，只有内容按旋转角补偿（触控板见 PortraitCanvas）。
            PortraitCanvas(
                page = page,
                settings = settings,
                nav = nav,
                onTap = ::tap,
                airActive = airActive,
                onAirActiveChange = onAirActiveChange,
                edit = edit
            )
        }
    }
}

/**
 * 按键文字按可用宽度自动缩字号：短标签保持基准大小，像「恢复标签」「任务管理」这种
 * 四字标签会缩到刚好放得下，不再被省略成「恢复…」。
 */
@Composable
private fun keyFontSize(
    text: String,
    base: Float,
    maxWidth: Dp,
    weight: FontWeight = FontWeight.SemiBold
): TextUnit {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // 留 8dp 余量：测量宽度与实际排版宽度差一两个像素就够触发省略号了
    val maxPx = with(density) { (maxWidth - 8.dp).toPx() }.toInt().coerceAtLeast(1)
    return remember(text, base, maxPx, weight) {
        var size = base
        while (size > 8f) {
            val width = measurer.measure(
                text = text,
                style = TextStyle(fontSize = size.sp, fontWeight = weight),
                maxLines = 1
            ).size.width
            if (width <= maxPx) break
            size -= 0.5f
        }
        size.sp
    }
}

/**
 * 一个功能按键。尺寸随容器缩放，图标与文字同步放大，大按钮不会显得空。
 *
 * 版面按「放得下」而不是「固定排行」：先量出可用宽高，再决定图标 / 文字怎么排。
 * - 高度不够上下叠图标 + 文字时，只保留主内容（有键名显键名，否则只显图标），
 *   不再出现文字被圆角裁掉半截的情况；
 * - 扁平键（2×1、3×1）始终横向排，文字单行省略；
 * - 文字宽度超了自动缩字号，缩到下限才省略。
 */
@Composable
internal fun KeyTile(
    action: ButtonAction,
    width: Dp,
    height: Dp = width,
    interactive: Boolean,
    nav: NavActions,
    onTap: () -> Unit
) {
    val icon = actionIcon(action.icon)
    // 按下视觉反馈：按下时高亮底色、亮起边框并轻微缩小，松手立即弹回。
    var pressed by remember { mutableStateOf(false) }
    val pressMod = if (interactive)
        Modifier.actionPress(action, onTap, nav).then(Modifier.pressTrack { pressed = it })
    else Modifier
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "keyPressedScale"
    )
    val bg = if (pressed) Accent.copy(alpha = 0.22f) else BgSurface
    val edge = if (pressed) Accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.06f)
    val shape = RoundedCornerShape(13.dp)

    // 键面文字为主、图标为辅：F5 / Esc / Tab / 空格这类键名才是按钮主体，
    // 图标（如全屏）只做提示，缩小放在文字上方。
    // 注意用 icon 是否为 null 判断：部分功能声明了 icon key 但暂无对应图标（如退格、鼠标键），
    // 这类必须回退成文字，否则会取到 null 图标。
    val face = action.keyFace.ifBlank { if (icon == null) actionGlyph(action) else "" }
    val primary = face.ifBlank { action.label }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg)
            .border(1.dp, edge, shape)
            .then(pressMod)
            // 内边距压到最小：小按钮先把地方让给内容
            .padding(horizontal = 2.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        val w = maxWidth.value
        val h = maxHeight.value
        if (w <= 1f || h <= 1f) return@BoxWithConstraints

        val short = minOf(w, h)
        val iconSize = (short * 0.34f).coerceIn(9f, 34f)
        val baseSize = (short * 0.36f).coerceIn(9f, 28f)
        // 上下叠放所需高度：图标 + 1dp 间距 + 一行文字（行高按 1.4 倍估，留一点余量）
        val stackedNeed = iconSize + 1f + baseSize * 1.4f
        val wide = w > h * 1.6f

        when {
            // 扁平键：图标 + 文字横排，永远单行
            wide -> {
                val fs = keyFontSize(
                    primary,
                    (h * 0.55f).coerceIn(9f, 30f),
                    if (icon != null) (w * 0.72f).dp else w.dp,
                    FontWeight.SemiBold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (icon != null) {
                        Icon(
                            icon, action.label,
                            tint = Accent.copy(alpha = 0.80f),
                            modifier = Modifier.size((h * 0.55f).coerceIn(9f, 22f).dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        primary,
                        color = Accent,
                        fontSize = fs,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 有键名：键名优先。图标注不下就只留文字，最后一行放不下就缩字号
            face.isNotBlank() -> {
                val fs = keyFontSize(face, baseSize, w.dp, FontWeight.SemiBold)
                val withIcon = icon != null && h >= iconSize + 1f + fs.value * 1.4f
                val lines = if (h >= fs.value * 3f) 2 else 1
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (withIcon) {
                        Icon(
                            icon!!, action.label,
                            tint = Accent.copy(alpha = 0.80f),
                            modifier = Modifier.size(iconSize.dp)
                        )
                        Spacer(Modifier.height(1.dp))
                    }
                    Text(
                        face,
                        color = Accent,
                        fontSize = fs,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = lines,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 只有图标的功能（未绑定键名）：够高才在图下加功能名，否则纯图标
            icon != null -> {
                if (h >= stackedNeed) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            icon, action.label,
                            tint = Accent,
                            modifier = Modifier.size(iconSize.dp)
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            action.label,
                            color = Accent,
                            fontSize = keyFontSize(
                                action.label,
                                (h * 0.22f).coerceIn(8.5f, 13f),
                                w.dp,
                                FontWeight.Medium
                            ),
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Icon(
                        icon, action.label,
                        tint = Accent,
                        modifier = Modifier.size(minOf(short * 0.62f, 40f).dp)
                    )
                }
            }

            // 兜底：既没有图标也没有键名时，至少把功能名显示出来
            else -> Text(
                action.label,
                color = Accent,
                fontSize = keyFontSize(action.label, baseSize, w.dp, FontWeight.Medium),
                fontWeight = FontWeight.Medium,
                maxLines = if (h >= baseSize * 2.8f) 2 else 1,
                softWrap = true,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 系统状态组件：绿色圆点（已连接）/ 灰色（未连接）+ 当前页面名，点击可触发重试。 */
@Composable
internal fun StatusTile(
    modifier: Modifier = Modifier,
    pageName: String,
    onTap: () -> Unit
) {
    val status = LocalRemoteStatus.current
    val color = if (status.connected) OnlineGreen else TextTertiary
    Column(
        modifier
            .clip(RoundedCornerShape(13.dp))
            .background(BgSurface)
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(13.dp))
            .tapPress {
                onTap()
                if (status.needsRetry) status.onRetry()
            }
            .padding(horizontal = 3.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.height(2.dp))
        Text(
            pageName,
            color = Accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ==================== 功能分发 ====================

/** 页面导航回调，供功能按钮分发使用。 */
internal class NavActions(
    val onShortcuts: () -> Unit,
    val onKeyboard: () -> Unit,
    val onEdit: () -> Unit,
    val onSwitchPage: () -> Unit,
    val onDevices: () -> Unit,
    val onSettings: () -> Unit
)

/** 执行一个按钮功能。repeatOnly=true 时只重发 HID 动作，不再触发震动与页面动作。 */
internal fun performAction(
    action: ButtonAction,
    onTap: () -> Unit,
    nav: NavActions,
    repeatOnly: Boolean = false
) {
    if (!repeatOnly) onTap()
    when (action) {
        ButtonAction.SHORTCUTS -> if (!repeatOnly) nav.onShortcuts()
        ButtonAction.KEYBOARD -> if (!repeatOnly) nav.onKeyboard()
        else -> sendHidAction(action)
    }
}

/**
 * 发送一个按钮动作对应的 HID 报告（不含震动与页面导航）。
 * 音量键映射等 UI 之外的场景复用同一套动作表，避免两处发送逻辑漂移。
 */
internal fun sendHidAction(action: ButtonAction) {
    // 字母 / 数字 / F 键 / 符号键 / 组合键都把键码挂在动作上，一条逻辑覆盖全部
    if (action.hidKey != 0) {
        HidRemoteManager.sendKeyPress(action.mod, action.hidKey)
        return
    }
    when (action) {
        ButtonAction.ESC -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_ESC)
        ButtonAction.ENTER -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_ENTER)
        ButtonAction.SPACE -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_SPACE)
        ButtonAction.TAB -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_TAB)
        ButtonAction.PAGE_UP -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_PAGE_UP)
        ButtonAction.PAGE_DOWN -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_PAGE_DOWN)
        ButtonAction.BLACK_SCREEN -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_B)
        ButtonAction.BACKSPACE -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_BACKSPACE)
        ButtonAction.DEL -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_DELETE)
        ButtonAction.PLAY_PAUSE -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_PLAY_PAUSE)
        ButtonAction.PREV_TRACK -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_PREV_TRACK)
        ButtonAction.NEXT_TRACK -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_NEXT_TRACK)
        ButtonAction.STOP -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_STOP)
        ButtonAction.VOL_UP -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_UP)
        ButtonAction.MUTE -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_MUTE)
        ButtonAction.VOL_DOWN -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_DOWN)
        // 独立修饰键：hidKey=0，单独发「修饰位 + 空按键」报告
        ButtonAction.MOD_CTRL -> HidRemoteManager.sendKeyPress(HidReportBuilder.MOD_LEFT_CTRL, 0)
        ButtonAction.MOD_SHIFT -> HidRemoteManager.sendKeyPress(HidReportBuilder.MOD_LEFT_SHIFT, 0)
        ButtonAction.MOD_ALT -> HidRemoteManager.sendKeyPress(HidReportBuilder.MOD_LEFT_ALT, 0)
        ButtonAction.MOD_GUI -> HidRemoteManager.sendKeyPress(HidReportBuilder.MOD_LEFT_GUI, 0)
        // 扩充的 Consumer 键
        ButtonAction.FAST_FORWARD -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_FAST_FORWARD)
        ButtonAction.REWIND -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_REWIND)
        ButtonAction.EJECT -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_EJECT)
        ButtonAction.REFRESH -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_REFRESH)
        ButtonAction.SEARCH -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_SEARCH)
        ButtonAction.SLEEP -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_SLEEP)
        ButtonAction.BRIGHT_UP -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_BRIGHTNESS_UP)
        ButtonAction.BRIGHT_DOWN -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_BRIGHTNESS_DOWN)
        ButtonAction.EMAIL -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_EMAIL)
        ButtonAction.CALCULATOR -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_CALCULATOR)
        ButtonAction.BROWSER -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_BROWSER)
        ButtonAction.SWITCH_WIN -> HidRemoteManager.sendKeyPress(HidReportBuilder.MOD_LEFT_ALT, HidReportBuilder.KEY_TAB)
        ButtonAction.DESKTOP -> HidRemoteManager.sendHome()
        ButtonAction.BACK -> HidRemoteManager.sendBack()
        ButtonAction.FORWARD -> HidRemoteManager.sendKeyPress(HidReportBuilder.MOD_LEFT_ALT, HidReportBuilder.KEY_RIGHT_ARROW)
        ButtonAction.START -> HidRemoteManager.sendGuiKey()
        ButtonAction.ANDROID_BACK -> HidRemoteManager.sendAndroidBack()
        ButtonAction.ANDROID_HOME -> HidRemoteManager.sendAndroidHome()
        ButtonAction.ANDROID_TASKS -> HidRemoteManager.sendAndroidTasks()
        // 电源走 Consumer Control 0x30：Android 映射 KEYCODE_POWER。
        // 旧的键盘页 0x66 在 Android 上其实是 KEYCODE_SLEEP，所以电源键没反应。
        ButtonAction.ANDROID_POWER -> HidRemoteManager.sendConsumer(HidConstants.CONSUMER_POWER)
        // 菜单走键盘页 0x65（Android KEYCODE_MENU / Windows 右键菜单键）。
        ButtonAction.ANDROID_MENU -> HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_MENU)
        ButtonAction.LEFT_CLICK, ButtonAction.MIDDLE_CLICK, ButtonAction.RIGHT_CLICK ->
            HidRemoteManager.sendMouseActionClick(action)
        ButtonAction.SCROLL_UP -> HidRemoteManager.sendScroll2(HidRemoteManager.scrollStep(), 0)
        ButtonAction.SCROLL_DOWN -> HidRemoteManager.sendScroll2(-HidRemoteManager.scrollStep(), 0)
        else -> Unit
    }
}

/** 图标 key → Compose 图标；返回 null 表示该按钮以文字图形展示。 */
internal fun actionIcon(key: String): ImageVector? = when (key) {
    "vol_up" -> Icons.Default.Add
    "mute" -> AppIcons.VolumeOff
    "vol_down" -> AppIcons.Remove
    "play_pause" -> AppIcons.PlayPause
    "prev_track" -> AppIcons.FastRewind
    "next_track" -> AppIcons.FastForward
    "fast_forward" -> AppIcons.FastForward
    "rewind" -> AppIcons.FastRewind
    "bright_up" -> AppIcons.BrightnessHigh
    "bright_down" -> AppIcons.BrightnessLow
    "refresh" -> AppIcons.Refresh
    "switch" -> AppIcons.SwitchWindow
    "home" -> Icons.Default.Home
    "back" -> AppIcons.ArrowBack
    "android_back" -> AppIcons.ArrowBack
    "android_home" -> Icons.Default.Home
    "android_tasks" -> AppIcons.Dashboard
    "power" -> AppIcons.Power
    "menu" -> AppIcons.Menu
    "windows" -> AppIcons.Windows
    "keyboard" -> AppIcons.Keyboard
    "shortcuts" -> AppIcons.Shortcuts
    "bluetooth" -> AppIcons.Bluetooth
    "settings" -> Icons.Default.Settings
    "edit" -> Icons.Default.Edit
    "pages" -> AppIcons.GridView
    "page_up" -> AppIcons.KeyboardArrowUp
    "page_down" -> AppIcons.KeyboardArrowDown
    "scroll_up" -> AppIcons.KeyboardArrowUp
    "scroll_down" -> AppIcons.KeyboardArrowDown
    "fullscreen" -> AppIcons.Fullscreen
    "mouse" -> AppIcons.Mouse
    "mouse_left" -> AppIcons.MouseLeft
    "mouse_middle" -> AppIcons.MouseMiddle
    "mouse_right" -> AppIcons.MouseRight
    // ---- 手柄功能键 ----
    "gamepad_view" -> AppIcons.GamepadView
    "gamepad_menu" -> AppIcons.Menu
    "gamepad_guide" -> AppIcons.GamepadGuide
    // ---- 编辑 / 文本 ----
    "copy" -> Icons.Filled.ContentCopy
    "paste" -> Icons.Filled.ContentPaste
    "cut" -> Icons.Filled.ContentCut
    "undo" -> Icons.AutoMirrored.Filled.Undo
    "redo" -> Icons.AutoMirrored.Filled.Redo
    "select_all" -> Icons.Filled.SelectAll
    "save" -> Icons.Filled.Save
    "find" -> Icons.Filled.Search
    "print" -> Icons.Filled.Print
    // ---- 浏览器标签页 ----
    "new_tab" -> Icons.AutoMirrored.Filled.NoteAdd
    "close_tab" -> Icons.Filled.Close
    "reopen_tab" -> Icons.Filled.Restore
    "next_tab" -> Icons.AutoMirrored.Filled.KeyboardTab
    "prev_tab" -> Icons.AutoMirrored.Filled.KeyboardArrowLeft
    // ---- 窗口 / 系统 ----
    "task_mgr" -> Icons.AutoMirrored.Filled.FactCheck
    "close_window" -> Icons.Filled.CancelPresentation
    "folder" -> Icons.Filled.Folder
    "run" -> Icons.Filled.PlayArrow
    "lock" -> Icons.Filled.Lock
    "task_view" -> Icons.Filled.ViewAgenda
    "screenshot" -> Icons.Filled.PhotoCamera
    "security" -> Icons.Filled.Security
    "reverse_tab" -> Icons.Filled.SwapHoriz
    "sleep" -> Icons.Filled.Bedtime
    "eject" -> Icons.Filled.Eject
    "stop" -> Icons.Filled.Stop
    "forward" -> Icons.AutoMirrored.Filled.ArrowForward
    // ---- 文字格式 / 收藏 ----
    "bold" -> Icons.Filled.FormatBold
    "italic" -> Icons.Filled.FormatItalic
    "underline" -> Icons.Filled.FormatUnderlined
    "bookmark" -> Icons.Filled.Star
    // ---- 光标 / 编辑键 ----
    "line_home" -> Icons.Filled.FirstPage
    "line_end" -> Icons.AutoMirrored.Filled.LastPage
    "insert" -> Icons.AutoMirrored.Filled.Input
    "caps_lock" -> Icons.Filled.KeyboardCapslock
    // ---- 媒体 / 工具（原先声明了 key 但没有映射）----
    "email" -> Icons.Filled.Email
    "calculator" -> Icons.Filled.Calculate
    "browser" -> Icons.Filled.Public
    "search" -> Icons.Filled.Search
    "black_screen" -> Icons.Filled.VisibilityOff
    else -> null
}

/** 无图标按钮的文字图形。 */
internal fun actionGlyph(action: ButtonAction): String = when (action) {
    ButtonAction.SCROLL_UP -> "▲"
    ButtonAction.SCROLL_DOWN -> "▼"
    ButtonAction.BLACK_SCREEN -> "B"
    else -> action.label
}

/** 按 action 的按压模式套上对应手势：单击 / 长按连发 / 按住不放。 */
@Composable
internal fun Modifier.actionPress(
    action: ButtonAction,
    onTap: () -> Unit,
    nav: NavActions
): Modifier {
    val onRelease = LocalKeyRelease.current
    return when {
    // 手柄扳机：只按下对应按钮位（LT=bit6 / RT=bit7），按住保持、松手释放。
    // 描述符里 Z / Rx 轴已分配给右摇杆，扳机不再写轴值，避免被主机当成右摇杆移动。
    action.triggerIndex >= 0 -> this.holdPress(
        onDown = {
            onTap()
            HidRemoteManager.gamepadTrigger(action.triggerIndex, 255)
            if (action.padBit >= 0) HidRemoteManager.gamepadButton(action.padBit, true)
        },
        onUp = {
            HidRemoteManager.gamepadTrigger(action.triggerIndex, 0)
            if (action.padBit >= 0) HidRemoteManager.gamepadButton(action.padBit, false)
        },
        onRelease = onRelease
    )
    // 手柄按钮：按下保持 bit，松手释放；轴值由摇杆组件单独发送
    action.padBit >= 0 -> this.holdPress(
        onDown = {
            onTap()
            HidRemoteManager.gamepadButton(action.padBit, true)
        },
        onUp = { HidRemoteManager.gamepadButton(action.padBit, false) },
        onRelease = onRelease
    )
    // 独立鼠标左/右键：都用「按住」语义，短按即一次点击，长按则按住不放，
    // 配合触控板/飞鼠移动即可拖动，松手释放。原先右键走 CLICK 只发单击、长按无反应。
    // 独立鼠标左/中/右键共用统一入口：按下即含飞鼠点击保护，松手释放同一键位。
    HidRemoteManager.mouseBit(action) != 0 -> {
        this.holdPress(
            onDown = {
                onTap()
                HidRemoteManager.sendMouseActionDown(action)
            },
            onUp = { HidRemoteManager.sendMouseActionUp(HidRemoteManager.mouseBit(action)) },
            onRelease = onRelease
        )
    }
    // 独立上/下滚按钮：连发间隔随滚动速度变化（越高越快），与滚动条三角一致。
    action == ButtonAction.SCROLL_UP || action == ButtonAction.SCROLL_DOWN -> {
        val interval = HidRemoteManager.scrollRepeatDelayMs()
        this.repeatPress(
            onFirst = { performAction(action, onTap, nav) },
            onRepeat = { performAction(action, onTap, nav, repeatOnly = true) },
            intervalMs = interval
        )
    }
    else -> when (action.press) {
    // 普通按键：按下立刻振动 + keyDown，松手才 keyUp。长按由主机按键盘重复率自动连发，
    // 和实体键盘一致 —— 旧实现走 clickable，回调只在松手触发一次，长按毫无反应，
    // 振动也跟着延后到松手，正是「弹起才振动」的来源。
    PressMode.CLICK -> {
        val chord = plainKeyChord(action)
        if (chord != null) {
            this.holdKeyPress(chord.first, chord.second, onTap)
        } else {
            // 媒体键 / 页面导航这类没有「按住」语义的动作：按下即触发一次
            this.tapPress { performAction(action, onTap, nav) }
        }
    }
    PressMode.REPEAT -> this.repeatPress(
        onFirst = { performAction(action, onTap, nav) },
        onRepeat = { performAction(action, onTap, nav, repeatOnly = true) }
    )
    PressMode.HOLD -> {
        val code = if (action == ButtonAction.DEL) HidReportBuilder.KEY_DELETE
        else HidReportBuilder.KEY_BACKSPACE
        this.holdPress(
            onDown = {
                onTap()
                HidRemoteManager.sendKeyDown(0, code)
            },
            // 轻点太短时补到最短按住的时长，避免主机把整条按键漏掉
            onUp = { HidRemoteManager.sendKeyUpDelayed(code) },
            onRelease = onRelease
        )
    }
    }
    }
}

/**
 * 消费者控制（音量等）不经过键盘报告，主机不会自动重复，
 * 所以按住时由 App 端定时连发：首按立即执行，340ms 后每 105ms 一次，松手停止。
 */
@Composable
internal fun Modifier.repeatPress(
    onFirst: () -> Unit,
    onRepeat: () -> Unit,
    intervalMs: Long = 105L
): Modifier {
    val scope = rememberCoroutineScope()
    val first by rememberUpdatedState(onFirst)
    val repeat by rememberUpdatedState(onRepeat)
    val interval by rememberUpdatedState(intervalMs)
    val releaseCb by rememberUpdatedState(LocalKeyRelease.current)
    return this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            first()
            val job = scope.launch {
                delay(340)
                while (isActive) {
                    repeat()
                    delay(interval)
                }
            }
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume()
                    if (!ch.pressed) break
                }
            } finally {
                job.cancel()
                releaseCb()
            }
        }
    }
}

/**
 * 普通按键是否就是一个键盘键：是则返回（修饰键, 键码），这类按键才做「按住保持」。
 *
 * 只收单一按键：组合键（Alt+Tab 等）、媒体键、安卓导航、页面导航仍按一次触发，
 * 避免按住 Alt+Tab 把窗口切成一串。
 */
private fun plainKeyChord(action: ButtonAction): Pair<Int, Int>? {
    if (action.hidKey != 0) return action.mod to action.hidKey
    val code = when (action) {
        ButtonAction.ESC -> HidReportBuilder.KEY_ESC
        ButtonAction.TAB -> HidReportBuilder.KEY_TAB
        ButtonAction.ENTER -> HidReportBuilder.KEY_ENTER
        ButtonAction.SPACE -> HidReportBuilder.KEY_SPACE
        ButtonAction.PAGE_UP -> HidReportBuilder.KEY_PAGE_UP
        ButtonAction.PAGE_DOWN -> HidReportBuilder.KEY_PAGE_DOWN
        ButtonAction.BLACK_SCREEN -> HidReportBuilder.KEY_B
        // 电源键走 Consumer 通道（见 performAction），不放进键盘长按路径
        ButtonAction.ANDROID_MENU -> HidReportBuilder.KEY_MENU
        else -> 0
    }
    return if (code == 0) null else 0 to code
}

/**
 * 键盘按键：按下那一刻振动并发 keyDown，松手才 keyUp。
 *
 * 按下与抬起分开发，主机才会按自己的重复率连发 —— 这才是「长按有效」；
 * 同时振动落在按下瞬间，不再等松手。轻点太短时由 [HidRemoteManager.sendKeyUpDelayed]
 * 把抬起补到最短时长，避免主机把整条按键漏掉。
 */
@Composable
private fun Modifier.holdKeyPress(mod: Int, keyCode: Int, onTap: () -> Unit): Modifier {
    val tap by rememberUpdatedState(onTap)
    val releaseCb by rememberUpdatedState(LocalKeyRelease.current)
    return this.pointerInput(keyCode, mod) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            tap()
            HidRemoteManager.sendKeyDown(mod, keyCode)
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume()
                    if (!ch.pressed) break
                }
            } finally {
                HidRemoteManager.sendKeyUpDelayed(keyCode)
                releaseCb()
            }
        }
    }
}

/**
 * 一次性动作（媒体键 / 页面导航）：按下即触发并振动，松手不再重复。
 * 与 [holdKeyPress] 一样把反馈提前到按下，避免「松手才振动」的滞后手感。
 */
@Composable
private fun Modifier.tapPress(onDown: () -> Unit): Modifier {
    val downCb by rememberUpdatedState(onDown)
    val releaseCb by rememberUpdatedState(LocalKeyRelease.current)
    return this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            downCb()
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume()
                    if (!ch.pressed) break
                }
            } finally {
                releaseCb()
            }
        }
    }
}

/**
 * 按住重复：按下即发 keyDown 并保持，由主机按键盘重复率连续触发，松手 keyUp。
 * 用于退格/删除这类"长按要连续删除"的键。
 */
internal fun Modifier.holdPress(
    onDown: () -> Unit,
    onUp: () -> Unit,
    onRelease: () -> Unit = {}
): Modifier =
    this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            onDown()
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume()
                    if (!ch.pressed) break
                }
            } finally {
                onUp()
                onRelease()
            }
        }
    }

/**
 * 只跟踪「按下/松手」状态、不消费事件，用于按键的视觉反馈。
 * 与 actionPress 串联时互不干扰：在 Initial 阶段监听，先于手势处理拿到事件。
 */
private fun Modifier.pressTrack(onChange: (Boolean) -> Unit): Modifier =
    this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onChange(true)
            try {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                }
            } finally {
                onChange(false)
            }
        }
    }

// ==================== 方向键盘（键盘方向键 + 中心确认） ====================

@Composable
internal fun DpadSection(
    size: Dp,
    interactive: Boolean,
    onTap: () -> Unit
) {
    val px = with(LocalDensity.current) { size.toPx() }
    val releaseHaptic by rememberUpdatedState(LocalKeyRelease.current)
    // 当前按下方位：0 无 / 1 上 / 2 下 / 3 左 / 4 右 / 5 中心
    var pressed by remember { mutableIntStateOf(0) }

    /** 把触点映射到方位：中心圆内算 OK，其余按角度落在四个 90° 象限里。 */
    fun hitTest(pos: Offset): Int {
        val d = pos - Offset(px / 2f, px / 2f)
        val r = d.getDistance()
        if (r > px * 0.5f) return 0
        if (r < px * 0.175f) return 5
        val deg = Math.toDegrees(atan2(d.y.toDouble(), d.x.toDouble()))
        return when {
            deg >= -45.0 && deg < 45.0 -> 4      // 右
            deg >= 45.0 && deg < 135.0 -> 2      // 下
            deg >= 135.0 || deg < -135.0 -> 3    // 左
            else -> 1                            // 上
        }
    }

    fun codeOf(dir: Int): Int = when (dir) {
        1 -> HidReportBuilder.KEY_UP_ARROW
        2 -> HidReportBuilder.KEY_DOWN_ARROW
        3 -> HidReportBuilder.KEY_LEFT_ARROW
        4 -> HidReportBuilder.KEY_RIGHT_ARROW
        else -> HidReportBuilder.KEY_ENTER
    }

    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .fillMaxSize()
                .then(
                    if (!interactive) Modifier else Modifier.pointerInput(px) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            // 按住即 keyDown 并保持：主机按键盘重复率自动连发，
                            // 播放器的"长按方向键倍速播放"必须依赖按键持续按下。
                            var held = 0
                            fun hold(dir: Int) {
                                if (dir == 5) {
                                    // 中心 OK 保持单击语义，避免长按连续触发确认
                                    if (held != 0) {
                                        HidRemoteManager.sendKeyUp(codeOf(held))
                                        held = 0
                                    }
                                    pressed = 5
                                    onTap()
                                    HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_ENTER)
                                    return
                                }
                                if (dir == held) return
                                if (held != 0) HidRemoteManager.sendKeyUp(codeOf(held))
                                held = dir
                                pressed = dir
                                if (dir != 0) {
                                    onTap()
                                    HidRemoteManager.sendKeyDown(0, codeOf(dir))
                                }
                            }

                            hold(hitTest(down.position))
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    ch.consume()
                                    if (!ch.pressed) break
                                    hold(hitTest(ch.position))
                                }
                            } finally {
                                if (held != 0) HidRemoteManager.sendKeyUp(codeOf(held))
                                pressed = 0
                                releaseHaptic()
                            }
                        }
                    }
                )
        ) {
            val radius = this.size.minDimension / 2f
            val c = center
            // 底盘
            drawCircle(brush = DpadGradient, radius = radius * 0.98f, center = c)
            drawCircle(
                color = Color.White.copy(alpha = 0.07f),
                radius = radius * 0.98f,
                center = c,
                style = Stroke(1.dp.toPx())
            )
            // 四个方向键各占 90° 扇形，平分整个圆盘（中心圆留给 OK）
            val inner = radius * 0.36f
            val outer = radius * 0.965f
            val mids = listOf(1 to -90f, 2 to 90f, 3 to 180f, 4 to 0f)
            mids.forEach { (dir, mid) ->
                val path = Path().apply {
                    arcTo(Rect(c, outer), mid - 41f, 82f, true)
                    arcTo(Rect(c, inner), mid + 41f, -82f, false)
                    close()
                }
                drawPath(
                    path,
                    if (pressed == dir) Accent.copy(alpha = 0.5f) else BgSurface2
                )
                drawPath(path, Color.White.copy(alpha = 0.06f), style = Stroke(1.dp.toPx()))
            }
        }

        // 方位箭头
        val iconSize = size * 0.17f
        val off = size * 0.33f
        val arrowTint = Accent.copy(alpha = 0.92f)
        Icon(AppIcons.KeyboardArrowUp, null, tint = arrowTint,
            modifier = Modifier.size(iconSize).offset(y = -off))
        Icon(AppIcons.KeyboardArrowDown, null, tint = arrowTint,
            modifier = Modifier.size(iconSize).offset(y = off))
        Icon(AppIcons.KeyboardArrowLeft, null, tint = arrowTint,
            modifier = Modifier.size(iconSize).offset(x = -off))
        Icon(AppIcons.KeyboardArrowRight, null, tint = arrowTint,
            modifier = Modifier.size(iconSize).offset(x = off))

        // 中心确认键
        Box(
            Modifier
                .size(size * 0.35f)
                .clip(CircleShape)
                .background(AccentGradient)
                .then(
                    if (!interactive) Modifier else Modifier.tapPress {
                        onTap()
                        HidRemoteManager.sendKeyPress(0, HidReportBuilder.KEY_ENTER)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "OK",
                color = Color(0xFF0B0E14), fontSize = 18.sp, fontWeight = FontWeight.Bold
            )
        }
    }
}

// ==================== 十字键盘（十字四键，Hat） ====================

/**
 * 十字键盘：整体是一块连通的十字键帽（不是四个分开的方块），四个方向仍然是
 * 独立的触摸区域。按下即发 Gamepad API 标准 D-pad 按钮位（12 上 / 13 下 / 14 左 / 15 右），
 * 松手释放对应按钮；手指在四块区域间滑动会即时切换方向，不会残留上一个方向。
 * 中心留空，不触发任何按键（不同于键盘方向键盘的中心回车）。
 */
@Composable
internal fun HatDpadSection(size: Dp, interactive: Boolean, onTap: () -> Unit) {
    val px = with(LocalDensity.current) { size.toPx() }
    val releaseHaptic by rememberUpdatedState(LocalKeyRelease.current)
    // 当前按下方位：0 无 / 1 上 / 2 下 / 3 左 / 4 右
    var pressed by remember { mutableIntStateOf(0) }

    /** 以对角线切分四块区域，中心小圆留空。 */
    fun hitTest(pos: Offset): Int {
        val d = pos - Offset(px / 2f, px / 2f)
        if (d.getDistance() < px * 0.10f) return 0
        return if (abs(d.x) > abs(d.y)) {
            if (d.x > 0) 4 else 3
        } else {
            if (d.y > 0) 2 else 1
        }
    }

    /** 方位 → Gamepad API D-pad 按钮位：12 上、13 下、14 左、15 右；0 = 无方向。 */
    fun buttonOf(dir: Int): Int = when (dir) {
        1 -> 12  // 上
        2 -> 13  // 下
        3 -> 14  // 左
        4 -> 15  // 右
        else -> -1
    }

    // 键帽外形：竖臂 ∪ 横臂 = 一块完整的十字，四臂在中心自然连通。
    val armW = px * 0.38f
    val crossPath = remember(px) { buildCrossPath(px, armW) }
    val armPaths = remember(px) { (1..4).map { buildCrossArmPath(px, armW, crossPath, it) } }

    Box(
        Modifier
            .size(size)
            .then(
                if (!interactive) Modifier else Modifier.pointerInput(px) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        var held = 0
                        // 十字键在标准映射里是普通按钮位 12-15（不是 Hat/POV）。
                        // 切换方向时先松开旧方向再按下新方向，松手时释放当前方向，避免卡键。
                        fun hold(dir: Int) {
                            if (dir == held) return
                            val oldBit = buttonOf(held)
                            if (oldBit >= 0) HidRemoteManager.gamepadButton(oldBit, false)
                            held = dir
                            pressed = dir
                            val newBit = buttonOf(dir)
                            if (newBit >= 0) {
                                onTap()
                                HidRemoteManager.gamepadButton(newBit, true)
                            }
                        }
                        hold(hitTest(down.position))
                        try {
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                ch.consume()
                                if (!ch.pressed) break
                                hold(hitTest(ch.position))
                            }
                        } finally {
                            val bit = buttonOf(held)
                            if (bit >= 0) HidRemoteManager.gamepadButton(bit, false)
                            held = 0
                            pressed = 0
                            releaseHaptic()
                        }
                    }
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawPath(crossPath, BgSurface2)
            drawPath(crossPath, Color.White.copy(alpha = 0.12f), style = Stroke(1.dp.toPx()))
            // 按下的那一条臂点亮（与键帽取交集，边缘完全贴合）
            if (pressed in 1..4) drawPath(armPaths[pressed - 1], Accent.copy(alpha = 0.55f))
            // 中心轴心：视觉上把四条臂收在一起，触控上对应中心死区
            val centerR = armW * 0.24f
            drawCircle(BgSurface, centerR, center)
            drawCircle(
                Color.White.copy(alpha = 0.10f), centerR, center,
                style = Stroke(1.dp.toPx())
            )
        }

        // 四向箭头落在各臂中心
        val iconSize = size * 0.17f
        val off = size * 0.30f
        val tint = Accent.copy(alpha = 0.92f)
        Icon(AppIcons.KeyboardArrowUp, null,
            tint = if (pressed == 1) Color.White else tint,
            modifier = Modifier.size(iconSize).offset(y = -off))
        Icon(AppIcons.KeyboardArrowDown, null,
            tint = if (pressed == 2) Color.White else tint,
            modifier = Modifier.size(iconSize).offset(y = off))
        Icon(AppIcons.KeyboardArrowLeft, null,
            tint = if (pressed == 3) Color.White else tint,
            modifier = Modifier.size(iconSize).offset(x = -off))
        Icon(AppIcons.KeyboardArrowRight, null,
            tint = if (pressed == 4) Color.White else tint,
            modifier = Modifier.size(iconSize).offset(x = off))
    }
}

/** 连通十字键帽的外形：竖臂 ∪ 横臂，转角带圆角。 */
private fun buildCrossPath(s: Float, armW: Float): Path {
    val h = armW / 2f
    val c = s / 2f
    val r = CornerRadius(armW * 0.22f)
    val vertical = Path().apply { addRoundRect(RoundRect(c - h, 0f, c + h, s, r)) }
    val horizontal = Path().apply { addRoundRect(RoundRect(0f, c - h, s, c + h, r)) }
    return Path().apply { op(vertical, horizontal, PathOperation.Union) }
}

/** 某个方向的单条臂：与十字外形取交集，点亮区域边缘与键帽严丝合缝。 */
private fun buildCrossArmPath(s: Float, armW: Float, cross: Path, dir: Int): Path {
    val h = armW / 2f
    val c = s / 2f
    val rect = when (dir) {
        1 -> Rect(c - h, 0f, c + h, c)      // 上
        2 -> Rect(c - h, c, c + h, s)      // 下
        3 -> Rect(0f, c - h, c, c + h)     // 左
        else -> Rect(c, c - h, s, c + h)   // 右
    }
    val arm = Path().apply { addRect(rect) }
    return Path().apply { op(arm, cross, PathOperation.Intersect) }
}

// ==================== 摇杆（八向，对角双键） ====================

/**
 * 摇杆组件：复用方向键盘的「按下即 keyDown 保持、主机键盘重复率连发、松手 keyUp」逻辑，
 * 但做成真正可推拉的摇杆头——手指推到哪个方位，就持续按住对应方向键；
 * 对角方位同时按住两个方向键（如右上 = 上 + 右）；回到中心死区立即松开。
 * 键盘报告有 6 个 key slot，足以容纳双键，无需改 HID 描述符。
 */
/**
 * 摇杆组件入口，按组件类型分发：
 * - JOYSTICK / JOYSTICK_R：手柄左 / 右摇杆，发 Report 4 的 X/Y 或 Rx/Ry；
 * - STICK_DIR：八向按键摇杆，四个方向各发一个键盘按键（默认 W/A/S/D）。
 */
@Composable
internal fun JoystickSection(
    size: Dp,
    interactive: Boolean,
    onTap: () -> Unit,
    kind: ItemKind = ItemKind.JOYSTICK,
    stickKeys: List<Int> = DEFAULT_STICK_KEYS,
    vibrateEnabled: Boolean = false
) {
    when (kind) {
        ItemKind.JOYSTICK -> GamepadStickSection(size, interactive, right = false, vibrateEnabled)
        ItemKind.JOYSTICK_R -> GamepadStickSection(size, interactive, right = true, vibrateEnabled)
        else -> DirectionStickSection(size, interactive, onTap, stickKeys, vibrateEnabled)
    }
}

@Composable
private fun DirectionStickSection(
    size: Dp,
    interactive: Boolean,
    onTap: () -> Unit,
    keys: List<Int> = DEFAULT_STICK_KEYS,
    vibrateEnabled: Boolean = false
) {
    val px = with(LocalDensity.current) { size.toPx() }
    val context = LocalContext.current
    // 摇杆头相对中心的偏移（像素），用于视觉跟手
    var knob by remember { mutableStateOf(Offset.Zero) }
    // 当前按下的方向键集合，避免重复发送
    var heldKeys by remember { mutableStateOf(emptyList<Int>()) }
    // 八向档位振动：记录「上次已振动过的正方向扇区」。只有摇到正方向（角度接近 45° 倍数）才振，
    // 离开正方位窗口就清空，允许再次摇回同一方向时重振。-1 表示当前未处于任何正方向。
    var lastDetentSector by remember { mutableIntStateOf(-1) }
    // 方向吸附锁定：记住当前锁定的方向扇区（-1 表示未锁定/在死区）。
    // 换向需越过比常规 22.5° 更宽的吸附边界才切换，形成"摇到一档就吸住、多滑一点才跳下一档"的手感。
    var lockedSector by remember { mutableIntStateOf(-1) }

    val maxTravel = px * 0.30f          // 摇杆头最大推程
    val deadZone = px * 0.14f           // 中心死区：推程小于它就松开

    /** 四向对应的键码：上 / 左 / 下 / 右，由详情页配置，默认 W/A/S/D。 */
    val safeKeys = if (keys.size == 4) keys else DEFAULT_STICK_KEYS
    val keyUp = safeKeys[0]
    val keyLeft = safeKeys[1]
    val keyDown = safeKeys[2]
    val keyRight = safeKeys[3]

    /**
     * 是否「正对」某个八向：偏离最近 45° 倍数不超过 [tolDeg] 度才算摇到正方向。
     * 命中返回扇区索引 0..7，否则返回 -1。用于把档位振动放在"摇正"时，而不是刚跨边界时。
     */
    fun detentFor(d: Offset, tolDeg: Double = 12.0): Int {
        if (d.getDistance() < deadZone) return -1
        val deg = Math.toDegrees(atan2(d.y.toDouble(), d.x.toDouble()))  // -180..180
        val nearest = Math.round(deg / 45.0) * 45.0
        if (Math.abs(deg - nearest) > tolDeg) return -1
        return (((nearest.toInt() + 360) % 360) / 45)
    }

    /**
     * 带吸附的方向判定：返回锁定后的扇区索引。
     * 已在某方向时，角度偏离该方向中心不超过 [stickDeg] 度就继续吸住；超过才切到新方向。
     * [stickDeg] 比常规 22.5° 边界多留一点（默认 30°），所以要多滑一段才换向。
     */
    fun stickySector(d: Offset, stickDeg: Double = 30.0): Int {
        if (d.getDistance() < deadZone) return -1
        val deg = Math.toDegrees(atan2(d.y.toDouble(), d.x.toDouble()))  // -180..180
        if (lockedSector < 0) {
            // 尚未锁定：按最近 45° 档直接起步
            return (((Math.round(deg / 45.0) * 45 + 360) % 360) / 45).toInt()
        }
        // 已锁定：算当前角度与锁定方向中心的最小角差
        val lockDeg = lockedSector * 45.0
        var diff = deg - lockDeg
        while (diff > 180.0) diff -= 360.0
        while (diff < -180.0) diff += 360.0
        return if (Math.abs(diff) <= stickDeg) lockedSector
        else (((Math.round(deg / 45.0) * 45 + 360) % 360) / 45).toInt()
    }

    /** 扇区 → 方向键集合：八向，对角两键。sector<0 表示无方向。 */
    fun keysForSector(sector: Int): List<Int> {
        if (sector < 0) return emptyList()
        return when (sector * 45) {
            0 -> listOf(keyRight)
            45 -> listOf(keyRight, keyDown)
            90 -> listOf(keyDown)
            135 -> listOf(keyLeft, keyDown)
            180 -> listOf(keyLeft)
            225 -> listOf(keyLeft, keyUp)
            270 -> listOf(keyUp)
            315 -> listOf(keyRight, keyUp)
            else -> emptyList()
        }
    }

    fun clampKnob(d: Offset): Offset {
        val r = d.getDistance()
        return if (r <= maxTravel) d else d * (maxTravel / r)
    }

    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .fillMaxSize()
                .then(
                    if (!interactive) Modifier else Modifier.pointerInput(px) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            onTap()
                            val center = Offset(px / 2f, px / 2f)
                            // 每次按下重置正方向基准与吸附锁定，避免跨手势残留。
                            lastDetentSector = -1
                            lockedSector = -1
                            fun update(pos: Offset) {
                                val d = clampKnob(pos - center)
                                knob = d
                                // 先按吸附规则算当前方向（换向需多滑一段越过吸附边界）。
                                val sector = stickySector(d)
                                lockedSector = sector
                                // 八向切换振动，且只在「摇正」时振：真正对正某方向（偏离 <12°）才给一记过档顿挫，
                                // 不是刚蹭到边界就响。离开正方位后清空，允许摇回同向再振。
                                if (vibrateEnabled) {
                                    val detent = detentFor(d)
                                    if (detent >= 0 && detent != lastDetentSector) {
                                        vibrateDetent(context, true)
                                        lastDetentSector = detent
                                    } else if (detent < 0) {
                                        lastDetentSector = -1
                                    }
                                }
                                val keys = keysForSector(sector)
                                if (keys != heldKeys) {
                                    // 只释放离开的方向、只按下新增的方向：
                                    // 从「上」滑到「右上」时上键保持按住，主机侧不会抖动
                                    val old = heldKeys.toSet()
                                    val next = keys.toSet()
                                    (old - next).forEach { HidRemoteManager.sendKeyUp(it) }
                                    val added = (next - old)
                                    if (added.isNotEmpty()) {
                                        HidRemoteManager.sendKeyDownMulti(*added.toIntArray())
                                    }
                                    heldKeys = keys
                                }
                            }
                            update(down.position)
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    ch.consume()
                                    if (!ch.pressed) break
                                    update(ch.position)
                                }
                            } finally {
                                heldKeys.forEach { HidRemoteManager.sendKeyUp(it) }
                                heldKeys = emptyList()
                                knob = Offset.Zero
                                lastDetentSector = -1
                                lockedSector = -1
                            }
                        }
                    }
                )
        ) {
            val radius = this.size.minDimension / 2f
            val c = center
            // 底盘：外圈 + 内圈
            drawCircle(brush = DpadGradient, radius = radius * 0.98f, center = c)
            drawCircle(
                color = Color.White.copy(alpha = 0.07f),
                radius = radius * 0.98f,
                center = c,
                style = Stroke(1.dp.toPx())
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.05f),
                radius = radius * 0.58f,
                center = c,
                style = Stroke(1.dp.toPx())
            )
            // 八向刻度点
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0).toFloat()
                val p = Offset(
                    c.x + cos(a) * radius * 0.80f,
                    c.y + sin(a) * radius * 0.80f
                )
                drawCircle(color = Accent.copy(alpha = 0.35f), radius = 2.dp.toPx(), center = p)
            }
        }

        // 四向键名：在四个方向直接标出绑定的按键（默认 W / A / S / D）
        run {
            val labelSize = (size.value * 0.15f).sp
            val off = size * 0.33f
            val tint = Accent.copy(alpha = 0.95f)
            Text(stickKeyLabel(safeKeys[0]), color = tint, fontSize = labelSize,
                fontWeight = FontWeight.Bold, modifier = Modifier.offset(y = -off))
            Text(stickKeyLabel(safeKeys[2]), color = tint, fontSize = labelSize,
                fontWeight = FontWeight.Bold, modifier = Modifier.offset(y = off))
            Text(stickKeyLabel(safeKeys[1]), color = tint, fontSize = labelSize,
                fontWeight = FontWeight.Bold, modifier = Modifier.offset(x = -off))
            Text(stickKeyLabel(safeKeys[3]), color = tint, fontSize = labelSize,
                fontWeight = FontWeight.Bold, modifier = Modifier.offset(x = off))
        }

        // 摇杆头：跟随手指偏移，带高亮
        Box(
            Modifier
                .size(size * 0.34f)
                .offset { IntOffset(knob.x.roundToInt(), knob.y.roundToInt()) }
                .clip(CircleShape)
                .background(AccentGradient)
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(size * 0.12f)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.35f))
            )
        }
    }
}

// ==================== 游戏手柄摇杆 ====================

/**
 * 游戏手柄摇杆：左右两个，分别发 HID Report 4 的 X/Y 与 Z/Rx 轴（0..255，中心 128）。
 * 组件中心用 L / R 区分，松手回中。扳机不画在组件里——要 LT / RT 从按键库单独添加。
 * 触摸范围按正方形绘制，组件被拉宽时仍居中，不会被压成椭圆。
 */
@Composable
private fun GamepadStickSection(
    size: Dp, interactive: Boolean, right: Boolean, vibrateEnabled: Boolean
) {
    GamepadStickPad(size, interactive, right, vibrateEnabled)
}

/** 手柄摇杆：推动时持续发轴值，松手回中（128,128）。[right] = true 发右摇杆 Rx/Ry。 */
@Composable
private fun GamepadStickPad(
    size: Dp, interactive: Boolean, right: Boolean, vibrateEnabled: Boolean
) {
    val px = with(LocalDensity.current) { size.toPx() }
    val context = LocalContext.current
    var knob by remember { mutableStateOf(Offset.Zero) }
    var lastVibeAt by remember { mutableLongStateOf(0L) }
    // 记录上次振动时的位置：改用「累计位移」触发，慢速推动也能有段落触感。
    var lastVibePos by remember { mutableStateOf(Offset.Zero) }
    val maxTravel = px * 0.30f
    // 死区只到推程的 18%：之前 40% 太大，摇杆稍微靠近中心就被硬切成 128，
    // 从死区边界(约 179)瞬间跳回中位(128)，表现为「一靠近中间就跳零」。
    val deadZone = maxTravel * 0.18f
    // 每推动约 12% 行程触发一记柔和脉冲：慢速移动靠累积位移也能触发，
    // 快速移动则靠节流控制密度 —— 不再被瞬时速度门槛卡住。
    val vibeStep = maxTravel * 0.12f

    fun emit(d: Offset) {
        val r = d.getDistance()
        if (r < deadZone) {
            HidRemoteManager.gamepadStick(!right, 128, 128)
            return
        }
        // 把 [deadZone, maxTravel] 重映射到 [0, 1]：死区边界从 0 平滑起步，
        // 消除「死区外第一帧就跳到较大值、一进死区又跳回 128」的突变。
        val norm = ((r - deadZone) / (maxTravel - deadZone)).coerceIn(0f, 1f)
        // 1.5 次方响应曲线降低灵敏度：中心附近更平缓（中段约降三成），
        // 满推时 norm=1 仍能到极限值 —— 不会像压低满幅那样让油门踩不到底。
        val curved = norm * sqrt(norm)
        val scale = curved / r         // 方向单位向量 × curved
        val nx = (d.x * scale).coerceIn(-1f, 1f)
        val ny = (d.y * scale).coerceIn(-1f, 1f)
        HidRemoteManager.gamepadStick(
            !right,
            (128 + nx * 127).roundToInt().coerceIn(0, 255),
            // HID 的 Y 轴向下为正：屏幕往上推（d.y < 0）要发更小的值
            (128 + ny * 127).roundToInt().coerceIn(0, 255)
        )
    }

    fun clampKnob(d: Offset): Offset {
        val r = d.getDistance()
        return if (r <= maxTravel) d else d * (maxTravel / r)
    }

    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .fillMaxSize()
                .then(
                    if (!interactive) Modifier else Modifier.pointerInput(px) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            val center = Offset(px / 2f, px / 2f)
                            // 摇杆按下的点击反馈归入「摇杆振动」开关，用柔和渐变波形。
                            vibrateSoft(context, vibrateEnabled, 16, 12)
                            // 每次按下重置触感基准，避免跨手势累积位移。
                            lastVibeAt = 0L
                            lastVibePos = down.position
                            fun update(pos: Offset) {
                                val nowMs = SystemClock.uptimeMillis()
                                if (vibrateEnabled) {
                                    val travel = (pos - center).getDistance()
                                    val movedSinceVibe = (pos - lastVibePos).getDistance()
                                    // 按累计位移触发：只要推力走出一小段就振一下，慢推也有段落感；
                                    // 位移越大振幅略强，节流 45ms 控制密度，保持柔和。
                                    if (travel >= deadZone && movedSinceVibe >= vibeStep && nowMs - lastVibeAt >= 45L) {
                                        val amplitude = (8f + (movedSinceVibe / maxTravel) * 6f).toInt().coerceIn(8, 14)
                                        vibrateSoft(context, true, 16, amplitude)
                                        lastVibeAt = nowMs
                                        lastVibePos = pos
                                    }
                                }
                                val d = clampKnob(pos - center)
                                knob = d
                                emit(d)
                            }
                            update(down.position)
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    ch.consume()
                                    if (!ch.pressed) break
                                    update(ch.position)
                                }
                            } finally {
                                knob = Offset.Zero
                                HidRemoteManager.gamepadStick(!right, 128, 128)
                            }
                        }
                    }
                )
        ) {
            val radius = this.size.minDimension / 2f
            val c = center
            drawCircle(brush = DpadGradient, radius = radius * 0.98f, center = c)
            drawCircle(
                color = Color.White.copy(alpha = 0.07f),
                radius = radius * 0.98f,
                center = c,
                style = Stroke(1.dp.toPx())
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.05f),
                radius = radius * 0.58f,
                center = c,
                style = Stroke(1.dp.toPx())
            )
        }

        Box(
            Modifier
                .size(size * 0.34f)
                .offset { IntOffset(knob.x.roundToInt(), knob.y.roundToInt()) }
                .clip(CircleShape)
                .background(AccentGradient)
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            // 中心用 L / R 区分左右摇杆，避免两个组件长得一模一样
            Text(
                if (right) "R" else "L",
                color = Color(0xFF0B0E14),
                fontSize = (size.value * 0.16f).sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// ==================== 音量条 ====================

@Composable
internal fun VolumeBar(
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    interactive: Boolean,
    vertical: Boolean = false
) {
    val container = modifier
        .clip(RoundedCornerShape(16.dp))
        .background(BgSurface)
        .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(16.dp))
        // 内边距只留 1dp：竖排时容器只有一格宽，padding 稍大就会把按钮压窄，
        // 和横排（三格宽）算出来的按钮对不上。
        .padding(1.dp)

    // 两种形态都「铺满容器」：横排每个按钮占 1/3 宽 × 满高，竖排占满宽 × 1/3 高。
    // 因为容器本身就是 3 格 × 1 格 / 1 格 × 3 格，所以按钮恰好各占一格，
    // 面积一致；容器被放大时按钮跟着变大，不会出现固定小尺寸。
    if (vertical) {
        // 竖排：音量加 / 静音 / 音量减 从上到下
        Column(
            container.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            VolBtn(
                Icons.Default.Add, "音量+", interactive, Modifier.weight(1f).fillMaxWidth(),
                repeatable = true,
                onRepeat = { HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_UP) }
            ) {
                onTap(); HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_UP)
            }
            VolBtn(
                AppIcons.VolumeOff, "静音", interactive, Modifier.weight(1f).fillMaxWidth()
            ) {
                onTap(); HidRemoteManager.sendConsumer(HidConstants.CONSUMER_MUTE)
            }
            VolBtn(
                AppIcons.Remove, "音量−", interactive, Modifier.weight(1f).fillMaxWidth(),
                repeatable = true,
                onRepeat = { HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_DOWN) }
            ) {
                onTap(); HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_DOWN)
            }
        }
        return
    }

    // 横排：音量− / 静音 / 音量+，等宽且铺满高度
    Row(
        container.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        VolBtn(
            AppIcons.Remove, "音量−", interactive, Modifier.weight(1f).fillMaxHeight(),
            repeatable = true,
            onRepeat = { HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_DOWN) }
        ) {
            onTap(); HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_DOWN)
        }
        VolBtn(
            AppIcons.VolumeOff, "静音", interactive, Modifier.weight(1f).fillMaxHeight()
        ) {
            onTap(); HidRemoteManager.sendConsumer(HidConstants.CONSUMER_MUTE)
        }
        VolBtn(
            Icons.Default.Add, "音量+", interactive, Modifier.weight(1f).fillMaxHeight(),
            repeatable = true,
            onRepeat = { HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_UP) }
        ) {
            onTap(); HidRemoteManager.sendConsumer(HidConstants.CONSUMER_VOLUME_UP)
        }
    }
}

@Composable
internal fun VolBtn(
    icon: ImageVector,
    desc: String,
    interactive: Boolean,
    modifier: Modifier = Modifier,
    repeatable: Boolean = false,
    onRepeat: () -> Unit = {},
    onClick: () -> Unit
) {
    val actionModifier = when {
        !interactive -> Modifier
        repeatable -> Modifier.repeatPress(onFirst = onClick, onRepeat = onRepeat)
        // 一次性按钮也走「按下即触发」，振动跟手，不再等松手
        else -> Modifier.tapPress(onClick)
    }
    Box(
        modifier
            .clip(RoundedCornerShape(11.dp))
            .background(BgSurface2)
            .then(actionModifier),
        contentAlignment = Alignment.Center
    ) { Icon(icon, desc, tint = TextPrimary, modifier = Modifier.size(20.dp)) }
}

