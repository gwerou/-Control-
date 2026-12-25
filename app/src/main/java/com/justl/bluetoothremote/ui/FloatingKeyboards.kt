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
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.collect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.justl.bluetoothremote.HidRemoteManager
import com.justl.bluetoothremote.HidReportBuilder
import com.justl.bluetoothremote.SettingsStore
import com.justl.bluetoothremote.ui.theme.*

/** 取系统默认 Vibrator（兼容 S 前后）。 */
private fun defaultVibrator(context: Context): Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
} else {
    @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
}

/**
 * 触感反馈通道：把振动标记为「辅助提示音」用途，绕过默认通知/来电通道的强度限制，
 * 马达按 UI 触感 Curve 输出，短脉冲更干脆、不被系统压低成"绵"。
 */
private val hapticAttrs: AudioAttributes by lazy {
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
}

/** 统一走触感通道输出短振（该重载在 API 33 标记弃用但仍为兼容路径，统一在此抑制提示）。 */
@Suppress("DEPRECATION")
private fun vibrateEffect(vib: Vibrator, effect: VibrationEffect) {
    vib.vibrate(effect, hapticAttrs)
}

/**
 * 真实按键「按下」：用系统预定义的 CLICK 效果（马达厂商调校过的"咔哒"，最干脆），
 * 走触感反馈通道。系统没有预定义时回退到极短满幅波形。
 */
internal fun vibrateKeyPress(context: Context, enabled: Boolean) {
    if (!enabled) return
    val vib = defaultVibrator(context) ?: return
    // minSdk 28：Q 以下直接用满幅短波形，无需再判 O
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        vibrateEffect(vib, VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
    } else {
        vibrateEffect(
            vib,
            VibrationEffect.createWaveform(longArrayOf(0, 1, 2), intArrayOf(0, 255, 255), -1)
        )
    }
}

/**
 * 真实按键「松手」：用预定义 TICK 效果（比 CLICK 更轻一档的"嗒"），
 * 同样走触感通道；系统无预定义时回退极短满幅波形。
 */
internal fun vibrateKeyRelease(context: Context, enabled: Boolean) {
    if (!enabled) return
    val vib = defaultVibrator(context) ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        vibrateEffect(vib, VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    } else {
        vibrateEffect(
            vib,
            VibrationEffect.createWaveform(longArrayOf(0, 1, 2), intArrayOf(0, 255, 245), -1)
        )
    }
}

/**
 * 摇杆八向「过档」振动：明显强于按键的一记顿挫。
 * 1ms 冲满 255、保持 210、9ms 收尾（共 14ms）——够长够响，跨 45° 扇区时清晰可感。
 */
internal fun vibrateDetent(context: Context, enabled: Boolean) {
    if (!enabled) return
    val vib = defaultVibrator(context) ?: return
    vibrateEffect(
        vib,
        VibrationEffect.createWaveform(longArrayOf(0, 1, 4, 9), intArrayOf(0, 255, 210, 0), -1)
    )
}

/**
 * 柔和震动：专用于摇杆触感。用「渐入→保持→渐出」的波形，起振与收尾都是缓慢过渡，
 * 避免 createOneShot 瞬间阶跃带来的「清脆咔哒」感，听感/手感更低沉绵软。
 * [amplitude] 取值 1..254，越大略强；[ms] 为整体时长（默认 16ms）。
 */
internal fun vibrateSoft(context: Context, enabled: Boolean, ms: Long = 16, amplitude: Int = 12) {
    if (!enabled) return
    val vib = defaultVibrator(context) ?: return
    val a = amplitude.coerceIn(1, 254)
    // 0→a→a→0：起振/收尾各占 1/4 时长做线性过渡，中段保持，整体柔和无尖峰。
    val quarter = (ms / 4).coerceAtLeast(1L)
    val timings = longArrayOf(0, quarter, ms - 2 * quarter, quarter)
    val amplitudes = intArrayOf(0, a, a, 0)
    vib.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
}

/**
 * 单击类按键的点击：按下瞬间振动、松手才触发点击（发键）。
 *
 * Compose 的 clickable 回调在 ACTION_UP 才执行，若把振动写进回调就变成"松手振动"，
 * 手感滞后。这里改用 interactionSource 监听 PressInteraction.Press（按下那一刻）振动，
 * 点击回调仍照常发键，按下与松手各司其职。
 */
@Composable
private fun Modifier.pressVibrateClickable(
    context: Context,
    enabled: Boolean,
    onClick: () -> Unit,
    onPressedChange: ((Boolean) -> Unit)? = null
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressedCb by rememberUpdatedState(onPressedChange)
    LaunchedEffect(source, enabled) {
        source.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    vibrateKeyPress(context, enabled)
                    pressedCb?.invoke(true)
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    vibrateKeyRelease(context, enabled)
                    pressedCb?.invoke(false)
                }
            }
        }
    }
    return clickable(
        interactionSource = source,
        indication = LocalIndication.current,
        onClick = onClick
    )
}

/**
 * 悬浮面板外壳：不再用 Dialog（其窗口高度由系统按内容撑开，横屏必然顶出屏幕），
 * 改为普通布局里的全屏覆盖层，面板高度直接由可用区域约束，底部永远在屏幕内。
 */
@Composable
private fun PanelScaffold(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val landscape = cfg.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    Box(Modifier.fillMaxSize()) {
        // 遮罩铺满整个窗口（含状态栏区域），点击空白处收起
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable { onDismiss() }
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.BottomCenter
        ) {
            val hPad = if (landscape) 10.dp else 0.dp
            // 竖屏底边距 28dp、横屏 22dp：竖屏上一版 50dp 抬得过高，下移约 3mm 回到拇指自然区
            val bottomGap = if (landscape) 22.dp else 28.dp
            val panelMaxHeight = (maxHeight - bottomGap).coerceAtLeast(150.dp)
            val panelMaxWidth = if (landscape)
                minOf(maxWidth - hPad * 2, 660.dp).coerceAtLeast(240.dp)
            else maxWidth

            Surface(
                color = BgSurface,
                shape = RoundedCornerShape(if (landscape) 20.dp else 26.dp),
                modifier = Modifier
                    .padding(start = hPad, end = hPad, bottom = bottomGap)
                    .widthIn(max = panelMaxWidth)
                    .fillMaxWidth()
                    .heightIn(max = panelMaxHeight)
            ) {
                Column(Modifier.fillMaxWidth()) {
                    // 抓手 + 标题
                    Box(
                        Modifier.fillMaxWidth().padding(top = if (landscape) 6.dp else 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .width(38.dp).height(4.dp)
                                .background(BgElevated, RoundedCornerShape(2.dp))
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(
                            start = 20.dp, end = 12.dp,
                            top = if (landscape) 4.dp else 10.dp,
                            bottom = if (landscape) 2.dp else 4.dp
                        ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            title, color = TextPrimary,
                            fontSize = if (landscape) 15.sp else 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "收起",
                            color = Accent, fontSize = 14.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onDismiss() }
                                .padding(horizontal = 12.dp, vertical = if (landscape) 4.dp else 6.dp)
                        )
                    }
                    // weight(fill=false)：内容不足时按内容高度收缩，超出时在面板内部滚动
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = if (landscape) 10.dp else 12.dp)
                            .padding(top = 4.dp, bottom = if (landscape) 10.dp else 16.dp),
                        verticalArrangement = Arrangement.spacedBy(if (landscape) 5.dp else 7.dp),
                        content = content
                    )
                }
            }
        }
    }
}

// ==================== 全键盘悬浮窗 ====================

@Composable
fun FloatingKeyboardPanel(settings: SettingsStore, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val keyVibrate by settings.vibrateOnTap.collectAsState()

    var stickyMod by remember { mutableIntStateOf(0) }
    var shiftOn by remember { mutableStateOf(false) }

    // 横屏可用高度小，按键压扁并缩小间距，保证一屏能看全键盘
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val compactKeys = cfg.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val keyH = if (compactKeys) 36.dp else 46.dp
    val arrowH = if (compactKeys) 32.dp else 44.dp
    val modH = if (compactKeys) 32.dp else 38.dp
    val rowGap = if (compactKeys) 4.dp else 6.dp

    fun press(mod: Int, code: Int) {
        // 振动已由 pressVibrateClickable 在按下瞬间触发，这里只负责发键
        HidRemoteManager.sendKeyPress(mod, code)
    }

    /**
     * 按住类按键：按下只发 keyDown 并保持，由主机侧自动重复，松手才 keyUp。
     * 播放器的"长按方向键倍速播放"依赖按键持续按下的语义，
     * 反复 down/up 会被当成连续快进，不会进入倍速。
     */
    fun pressDown(mod: Int, code: Int) {
        vibrateKeyPress(context, keyVibrate)
        HidRemoteManager.sendKeyDown(mod, code)
    }

    PanelScaffold(title = "键盘", onDismiss = onDismiss) {
        // 修饰键
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ModKey("Ctrl", stickyMod and HidReportBuilder.MOD_LEFT_CTRL != 0, Modifier.weight(1f), modH, context, keyVibrate) {
                stickyMod = stickyMod xor HidReportBuilder.MOD_LEFT_CTRL
            }
            ModKey("Shift", shiftOn, Modifier.weight(1f), modH, context, keyVibrate) { shiftOn = !shiftOn }
            ModKey("Alt", stickyMod and HidReportBuilder.MOD_LEFT_ALT != 0, Modifier.weight(1f), modH, context, keyVibrate) {
                stickyMod = stickyMod xor HidReportBuilder.MOD_LEFT_ALT
            }
            ModKey("Win", stickyMod and HidReportBuilder.MOD_LEFT_GUI != 0, Modifier.weight(1f), modH, context, keyVibrate) {
                stickyMod = stickyMod xor HidReportBuilder.MOD_LEFT_GUI
            }
        }

        // 按键区（整体随面板滚动，兼容横屏与小屏）
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            val rows = listOf(
                listOf("1","2","3","4","5","6","7","8","9","0"),
                listOf("q","w","e","r","t","y","u","i","o","p"),
                listOf("a","s","d","f","g","h","j","k","l",";"),
                listOf("z","x","c","v","b","n","m",",",".","/")
            )
            val codeOf = remember {
                mapOf(
                    "1" to HidReportBuilder.KEY_1,"2" to HidReportBuilder.KEY_2,"3" to HidReportBuilder.KEY_3,
                    "4" to HidReportBuilder.KEY_4,"5" to HidReportBuilder.KEY_5,"6" to HidReportBuilder.KEY_6,
                    "7" to HidReportBuilder.KEY_7,"8" to HidReportBuilder.KEY_8,"9" to HidReportBuilder.KEY_9,
                    "0" to HidReportBuilder.KEY_0,"q" to HidReportBuilder.KEY_Q,"w" to HidReportBuilder.KEY_W,
                    "e" to HidReportBuilder.KEY_E,"r" to HidReportBuilder.KEY_R,"t" to HidReportBuilder.KEY_T,
                    "y" to HidReportBuilder.KEY_Y,"u" to HidReportBuilder.KEY_U,"i" to HidReportBuilder.KEY_I,
                    "o" to HidReportBuilder.KEY_O,"p" to HidReportBuilder.KEY_P,"a" to HidReportBuilder.KEY_A,
                    "s" to HidReportBuilder.KEY_S,"d" to HidReportBuilder.KEY_D,"f" to HidReportBuilder.KEY_F,
                    "g" to HidReportBuilder.KEY_G,"h" to HidReportBuilder.KEY_H,"j" to HidReportBuilder.KEY_J,
                    "k" to HidReportBuilder.KEY_K,"l" to HidReportBuilder.KEY_L,"z" to HidReportBuilder.KEY_Z,
                    "x" to HidReportBuilder.KEY_X,"c" to HidReportBuilder.KEY_C,"v" to HidReportBuilder.KEY_V,
                    "b" to HidReportBuilder.KEY_B,"n" to HidReportBuilder.KEY_N,"m" to HidReportBuilder.KEY_M,
                    "," to HidReportBuilder.KEY_COMMA,"." to HidReportBuilder.KEY_DOT,"/" to HidReportBuilder.KEY_SLASH,
                    ";" to HidReportBuilder.KEY_SEMICOLON
                )
            }
            // WASD 与方向键一样按"按住"处理：连续移动、游戏/播放器长按操作才有效
            val holdKeys = remember { setOf("w", "a", "s", "d") }
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    row.forEach { ch ->
                        val label = if (shiftOn) ch.uppercase() else ch
                        val mod = stickyMod or if (shiftOn) HidReportBuilder.MOD_LEFT_SHIFT else 0
                        val code = codeOf[ch]
                        if (code != null && ch in holdKeys) {
                            HoldKeyCap(
                                label = label,
                                modifier = Modifier.weight(1f),
                                height = keyH,
                                keyVibrate = keyVibrate,
                                onDown = { pressDown(mod, code) },
                                onUp = { code?.let { HidRemoteManager.sendKeyUp(it) } }
                            )
                        } else {
                            KeyCap(label, Modifier.weight(1f), keyH, context, keyVibrate) {
                                code?.let { press(mod, it) }
                            }
                        }
                    }
                }
            }
            // 功能键两行
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                KeyCap("Esc", Modifier.weight(1.2f), keyH, context, keyVibrate) { press(0, HidReportBuilder.KEY_ESC) }
                KeyCap("Tab", Modifier.weight(1f), keyH, context, keyVibrate) { press(stickyMod, HidReportBuilder.KEY_TAB) }
                HoldKeyCap("Space", Modifier.weight(3.6f), keyH,
                    keyVibrate = keyVibrate,
                    onDown = { pressDown(stickyMod, HidReportBuilder.KEY_SPACE) },
                    onUp = { HidRemoteManager.sendKeyUp(HidReportBuilder.KEY_SPACE) })
                HoldKeyCap("⌫", Modifier.weight(1.2f), keyH,
                    keyVibrate = keyVibrate,
                    onDown = { pressDown(stickyMod, HidReportBuilder.KEY_BACKSPACE) },
                    onUp = { HidRemoteManager.sendKeyUp(HidReportBuilder.KEY_BACKSPACE) })
                KeyCap("Enter", Modifier.weight(1.4f), keyH, context, keyVibrate) { press(stickyMod, HidReportBuilder.KEY_ENTER) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                HoldKeyCap("←", Modifier.weight(1f), arrowH,
                    keyVibrate = keyVibrate,
                    onDown = { pressDown(0, HidReportBuilder.KEY_LEFT_ARROW) },
                    onUp = { HidRemoteManager.sendKeyUp(HidReportBuilder.KEY_LEFT_ARROW) })
                HoldKeyCap("↑", Modifier.weight(1f), arrowH,
                    keyVibrate = keyVibrate,
                    onDown = { pressDown(0, HidReportBuilder.KEY_UP_ARROW) },
                    onUp = { HidRemoteManager.sendKeyUp(HidReportBuilder.KEY_UP_ARROW) })
                HoldKeyCap("↓", Modifier.weight(1f), arrowH,
                    keyVibrate = keyVibrate,
                    onDown = { pressDown(0, HidReportBuilder.KEY_DOWN_ARROW) },
                    onUp = { HidRemoteManager.sendKeyUp(HidReportBuilder.KEY_DOWN_ARROW) })
                HoldKeyCap("→", Modifier.weight(1f), arrowH,
                    keyVibrate = keyVibrate,
                    onDown = { pressDown(0, HidReportBuilder.KEY_RIGHT_ARROW) },
                    onUp = { HidRemoteManager.sendKeyUp(HidReportBuilder.KEY_RIGHT_ARROW) })
                HoldKeyCap("Del", Modifier.weight(1.2f), arrowH,
                    keyVibrate = keyVibrate,
                    onDown = { pressDown(0, HidReportBuilder.KEY_DELETE) },
                    onUp = { HidRemoteManager.sendKeyUp(HidReportBuilder.KEY_DELETE) })
            }
        }
    }
}

// ==================== 通用按键 ====================

/**
 * 按住类按键：按下发 keyDown 并保持，松手发 keyUp。
 * 由主机按系统键盘重复率自动重复，长按方向键触发播放器倍速、长按 WASD 连续移动都正常。
 */
@Composable
private fun HoldKeyCap(
    label: String,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 44.dp,
    keyVibrate: Boolean = true,
    onDown: () -> Unit,
    onUp: () -> Unit
) {
    val downCb by rememberUpdatedState(onDown)
    val upCb by rememberUpdatedState(onUp)
    val keyVibrateState by rememberUpdatedState(keyVibrate)
    val hcContext = LocalContext.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) Accent.copy(alpha = 0.32f) else BgSurface2)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    pressed = true
                    downCb()
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            ch.consume()
                            if (!ch.pressed) break
                        }
                    } finally {
                        // 抬手、面板关闭、手势被打断都保证释放，避免电脑端卡键
                        pressed = false
                        upCb()
                        vibrateKeyRelease(hcContext, keyVibrateState)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = if (pressed) Accent else TextPrimary, fontSize = 15.sp,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun KeyCap(
    label: String,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 46.dp,
    context: Context,
    keyVibrate: Boolean,
    onClick: () -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(height)
            .graphicsLayer {
                scaleX = if (pressed) 0.93f else 1f
                scaleY = if (pressed) 0.93f else 1f
            }
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) Accent.copy(alpha = 0.30f) else BgSurface2)
            .pressVibrateClickable(context, keyVibrate, onClick, { pressed = it }),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = TextPrimary, fontSize = 15.sp,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun ModKey(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 38.dp,
    context: Context,
    keyVibrate: Boolean,
    onClick: () -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(height)
            .graphicsLayer {
                scaleX = if (pressed) 0.93f else 1f
                scaleY = if (pressed) 0.93f else 1f
            }
            .clip(RoundedCornerShape(height / 2))
            .background(
                when {
                    pressed && active -> Accent.copy(alpha = 0.75f)
                    pressed -> Accent.copy(alpha = 0.30f)
                    active -> Accent
                    else -> BgSurface2
                }
            )
            .pressVibrateClickable(context, keyVibrate, onClick, { pressed = it }),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (active) Color(0xFF0B0E14) else TextSecondary,
            fontSize = 12.sp, fontWeight = FontWeight.Medium
        )
    }
}

// ==================== 快捷键悬浮窗 ====================

private data class ShortcutDef(
    val label: String,
    val combo: String,
    val modifier: Int,
    val key: Int,
    /** 语义动作：让「返回/桌面」在安卓模式下改发系统键，null 表示普通组合键 */
    val semantic: String? = null
)

@Composable
fun FloatingShortcutPanel(settings: SettingsStore, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val keyVibrate by settings.vibrateOnTap.collectAsState()

    fun press(mod: Int, code: Int) {
        // 振动已由 pressVibrateClickable 在按下瞬间触发，这里只负责发键
        HidRemoteManager.sendKeyPress(mod, code)
    }

    // 横屏高度紧张：功能键更矮，组合键改为 6 列排列，减少行数与滚动
    val compactF = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val fKeyH = if (compactF) 34.dp else 44.dp
    val cols = if (compactF) 6 else 3
    val gridGap = if (compactF) 4.dp else 6.dp

    val shortcuts = remember {
        listOf(
            ShortcutDef("复制", "Ctrl+C", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_C),
            ShortcutDef("粘贴", "Ctrl+V", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_V),
            ShortcutDef("剪切", "Ctrl+X", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_X),
            ShortcutDef("撤销", "Ctrl+Z", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_Z),
            ShortcutDef("重做", "Ctrl+Y", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_Y),
            ShortcutDef("全选", "Ctrl+A", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_A),
            ShortcutDef("保存", "Ctrl+S", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_S),
            ShortcutDef("查找", "Ctrl+F", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_F),
            ShortcutDef("打印", "Ctrl+P", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_P),
            ShortcutDef("关闭标签", "Ctrl+W", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_W),
            ShortcutDef("刷新页面", "Ctrl+R", HidReportBuilder.MOD_LEFT_CTRL, HidReportBuilder.KEY_R),
            ShortcutDef("切换窗口", "Alt+Tab", HidReportBuilder.MOD_LEFT_ALT, HidReportBuilder.KEY_TAB),
            ShortcutDef("关闭窗口", "Alt+F4", HidReportBuilder.MOD_LEFT_ALT, HidReportBuilder.KEY_F4),
            ShortcutDef("后退", "Alt+←", HidReportBuilder.MOD_LEFT_ALT, HidReportBuilder.KEY_LEFT_ARROW, semantic = "back"),
            ShortcutDef("前进", "Alt+→", HidReportBuilder.MOD_LEFT_ALT, HidReportBuilder.KEY_RIGHT_ARROW),
            ShortcutDef("任务管理器", "Ctrl+Shift+Esc",
                HidReportBuilder.MOD_LEFT_CTRL or HidReportBuilder.MOD_LEFT_SHIFT, HidReportBuilder.KEY_ESC),
            ShortcutDef("显示桌面", "Win+D", HidReportBuilder.MOD_LEFT_GUI, HidReportBuilder.KEY_D, semantic = "home"),
            ShortcutDef("资源管理", "Win+E", HidReportBuilder.MOD_LEFT_GUI, HidReportBuilder.KEY_E),
            ShortcutDef("锁定电脑", "Win+L", HidReportBuilder.MOD_LEFT_GUI, HidReportBuilder.KEY_L),
            ShortcutDef("任务视图", "Win+Tab", HidReportBuilder.MOD_LEFT_GUI, HidReportBuilder.KEY_TAB),
            ShortcutDef("开始菜单", "Win", HidReportBuilder.MOD_LEFT_GUI, 0)
        )
    }

    PanelScaffold(title = "快捷键", onDismiss = onDismiss) {
        Text("功能键", color = TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        val fKeys = listOf(
            HidReportBuilder.KEY_F1, HidReportBuilder.KEY_F2, HidReportBuilder.KEY_F3,
            HidReportBuilder.KEY_F4, HidReportBuilder.KEY_F5, HidReportBuilder.KEY_F6,
            HidReportBuilder.KEY_F7, HidReportBuilder.KEY_F8, HidReportBuilder.KEY_F9,
            HidReportBuilder.KEY_F10, HidReportBuilder.KEY_F11, HidReportBuilder.KEY_F12
        )
        fKeys.chunked(6).forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEachIndexed { col, code ->
                    KeyCap("F${rowIndex * 6 + col + 1}", Modifier.weight(1f), fKeyH, context, keyVibrate) {
                        press(0, code)
                    }
                }
            }
        }

        Spacer(Modifier.height(if (compactF) 2.dp else 4.dp))
        Text("常用快捷键", color = TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        shortcuts.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gridGap)) {
                row.forEach { sc ->
                    ShortcutKey(sc.label, sc.combo, Modifier.weight(1f), compactF, context, keyVibrate) {
                        when (sc.semantic) {
                            // 振动已由 pressVibrateClickable 在按下瞬间触发，这里只负责发键
                            "back" -> HidRemoteManager.sendBack()
                            "home" -> HidRemoteManager.sendHome()
                            else -> if (sc.key == 0) {
                                HidRemoteManager.sendGuiKey()
                            } else {
                                press(sc.modifier, sc.key)
                            }
                        }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ShortcutKey(
    label: String,
    combo: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    context: Context,
    keyVibrate: Boolean,
    onClick: () -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Column(
        modifier
            .height(if (compact) 42.dp else 52.dp)
            .graphicsLayer {
                scaleX = if (pressed) 0.93f else 1f
                scaleY = if (pressed) 0.93f else 1f
            }
            .clip(RoundedCornerShape(if (compact) 10.dp else 12.dp))
            .background(if (pressed) Accent.copy(alpha = 0.30f) else BgSurface2)
            .pressVibrateClickable(context, keyVibrate, onClick, { pressed = it })
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            label, color = TextPrimary,
            fontSize = if (compact) 12.sp else 13.sp,
            fontWeight = FontWeight.Medium, maxLines = 1
        )
        Spacer(Modifier.height(if (compact) 1.dp else 2.dp))
        Text(
            combo, color = TextTertiary,
            fontSize = if (compact) 9.sp else 10.sp,
            maxLines = 1
        )
    }
}
