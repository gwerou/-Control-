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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.justl.bluetoothremote.ButtonAction
import com.justl.bluetoothremote.ControlPage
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

// ==================== 触控板 + 滚动条 ====================

@Composable
internal fun TouchpadPanel(
    modifier: Modifier = Modifier,
    settings: SettingsStore,
    onTap: () -> Unit,
    airActive: Boolean,
    onAirActiveChange: (Boolean) -> Unit,
    interactive: Boolean
) {
    val pointerSpeed by settings.pointerSpeed.collectAsState()
    val pointerInertia by settings.pointerInertia.collectAsState()
    val airMouse by settings.airMouse.collectAsState()
    val airSens by settings.airMouseSensitivity.collectAsState()
    val invX by settings.airMouseInvertX.collectAsState()
    val invY by settings.airMouseInvertY.collectAsState()
    // 双指滚动复用滚动条的设置：速度 / 自然滚动 / 触感振动，行为保持一致
    val scrollSpeed by settings.scrollSpeed.collectAsState()
    val naturalScroll by settings.naturalScroll.collectAsState()
    val scrollHaptic by settings.scrollHaptic.collectAsState()
    // 长按拖动时的段落触感跟随「按键振动」总开关
    val tapVibrate by settings.vibrateOnTap.collectAsState()

    // 长按后是否进入拖动由两条来源共同决定：
    // 手指在触控板上滑动，或陀螺仪产生了大范围净位移。手持微抖不算。
    val airHold = remember { AirHoldState() }

    AirMouseEffect(
        active = airActive,
        sensitivity = airSens,
        invertX = invX,
        invertY = invY,
        airHold = airHold
    )

    // 触控板不再内嵌滚动条：滚动条是独立的 1×3 格组件，可单独摆放
    Box(modifier) {
        TouchSurface(
            modifier = Modifier.fillMaxSize(),
            pointerSpeed = pointerSpeed,
            inertiaEnabled = pointerInertia,
            airMouseActive = airActive,
            airHold = airHold,
            interactive = interactive,
            scrollSpeed = scrollSpeed,
            naturalScroll = naturalScroll,
            scrollHaptic = scrollHaptic,
            tapVibrate = tapVibrate,
            hint = if (airActive) "转动手机 → 光标跟随移动"
            else if (interactive) "滑动移动光标\n轻点左键 · 长按拖动\n松手右键 · 双指滚动"
            else "轻点左键 · 长按拖动\n松手右键 · 双指滚动",
            onTap = onTap
        )
        if (!interactive) {
            // 编辑态只压一层很淡的遮罩，名称收成左上角小标签，
            // 不能盖在中间，否则会和触控板自己的手势提示叠字。
            Box(
                Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.10f))
            )
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(BgSurface.copy(alpha = 0.92f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text("触控板", color = TextTertiary, fontSize = 9.sp)
            }
        }
        // 飞鼠快捷开关：只有开启飞鼠设置时才出现
        if (airMouse && interactive) {
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (airActive) Accent.copy(alpha = 0.85f) else BgSurface.copy(alpha = 0.9f))
                    .clickable { onAirActiveChange(!airActive) }
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    AppIcons.Mouse, null,
                    tint = if (airActive) Color(0xFF0B0E14) else TextTertiary,
                    modifier = Modifier.size(11.dp)
                )
                Spacer(Modifier.width(3.dp))
                // 文案固定为「飞鼠」，开关只改配色，按钮尺寸不会跳
                Text(
                    "飞鼠",
                    color = if (airActive) Color(0xFF0B0E14) else TextTertiary,
                    fontSize = 9.sp
                )
            }
        }
    }
}

/**
 * 长按后「是否已进入拖动」的跨线程状态。
 *
 * 手指滑动由 UI 线程判定，陀螺仪大范围移动由传感器线程判定，两边共用
 * dragging 防止重复按键；armed 表示长按已触发、正在等待判断是否拖动。
 */
internal class AirHoldState {
    /** 长按已触发、等待拖动判定（飞鼠下由传感器据此冻结光标并判大范围转动）。 */
    @Volatile var armed = false
    @Volatile var dragging = false
    /** 当前拖动按住的鼠标键（0 表示未按下）。单击长按 = 左键。 */
    @Volatile var dragButton = 0

    /** 统一释放本次拖动按住的键并复位，避免各处释放错键或残留。 */
    fun releaseButton() {
        val b = dragButton
        dragButton = 0
        dragging = false
        armed = false
        if (b != 0) HidRemoteManager.sendMouseButton(b, false)
    }
}

@Composable
internal fun TouchSurface(
    modifier: Modifier,
    pointerSpeed: Float,
    inertiaEnabled: Boolean,
    airMouseActive: Boolean,
    airHold: AirHoldState,
    interactive: Boolean,
    scrollSpeed: Float,
    naturalScroll: Boolean,
    scrollHaptic: Boolean,
    tapVibrate: Boolean,
    hint: String,
    onTap: () -> Unit
) {
    val context = LocalContext.current
    val scrollGate = remember { longArrayOf(0L) }
    val hapticOn by rememberUpdatedState(scrollHaptic)
    val dragVibrate by rememberUpdatedState(tapVibrate)
    // 长按拖动段落触感：累计位移（满一步振一次，不用时间节流，做到划多少振多少、停下即停）。
    val dragVibeDist = remember { floatArrayOf(0f) }
    // 复用全局「松手」振动回调（与按键同一套），让触控板松手那一下也增强。
    val releaseHaptic by rememberUpdatedState(LocalKeyRelease.current)
    // 长按触发后的视觉反馈（与按键按下态同一套：高亮 + 亮边），松手/取消即熄灭。
    var holdVisual by remember { mutableStateOf(false) }
    // 双指滚动：与滚动条同一套换算（速度 40~100% → 系数，方向取自然滚动），
    // 累计像素不足 1 格时留在 carry，跨帧累加，松手不丢零头。
    val scrollSign = if (naturalScroll) 1f else -1f
    val density = LocalDensity.current.density.coerceAtLeast(1f)
    val scrollDragScale = 0.30f * (scrollSpeed / 100f) / density
    // 惯性滑行任务：新手势按下时立即终止
    var flingJob by remember { mutableStateOf<Job?>(null) }
    // 拖动收尾时按键的释放被推迟到滑行结束，这里记录"还欠一次松开"的键（0=无）
    var flingPendingReleaseButton by remember { mutableIntStateOf(0) }
    val gestureScope = rememberCoroutineScope()

    /**
     * 惯性滑行：按松手瞬间的速度继续移动光标，每 16ms 衰减一次。
     * releaseButton != 0 时（拖动结束）滑行期间保持该键按下，等惯性走完再松开；
     * 传实际按下的键（单击长按=左键），保证释放的键与按下的键一致。
     */
    fun startFling(vxIn: Float, vyIn: Float, releaseButton: Int) {
        var vx = vxIn.coerceIn(-46f, 46f)
        var vy = vyIn.coerceIn(-46f, 46f)
        flingJob?.cancel()
        val stopSpeed = 1.6f
        if (abs(vx) < stopSpeed && abs(vy) < stopSpeed) {
            if (releaseButton != 0) HidRemoteManager.sendMouseButton(releaseButton, false)
            return
        }
        // 记住滑行结束要释放的键，供新手势打断 / 组件销毁时兜底释放
        flingPendingReleaseButton = releaseButton
        flingJob = gestureScope.launch {
            try {
                var accX = 0f
                var accY = 0f
                while (abs(vx) >= stopSpeed || abs(vy) >= stopSpeed) {
                    delay(16)
                    accX += vx
                    accY += vy
                    val ix = accX.toInt()
                    val iy = accY.toInt()
                    accX -= ix
                    accY -= iy
                    if (ix != 0 || iy != 0) {
                        HidRemoteManager.sendMouseMove(
                            HidReportBuilder.applySpeed(ix.toFloat(), pointerSpeed),
                            HidReportBuilder.applySpeed(iy.toFloat(), pointerSpeed)
                        )
                    }
                    // 衰减系数越大滑得越远；0.83 比上一版 0.86 收得更快，滑行距离约短 18%
                    vx *= 0.83f
                    vy *= 0.83f
                    if (abs(vx) < 1f) vx = 0f
                    if (abs(vy) < 1f) vy = 0f
                }
            } finally {
                if (flingPendingReleaseButton != 0) {
                    HidRemoteManager.sendMouseButton(flingPendingReleaseButton, false)
                    flingPendingReleaseButton = 0
                }
            }
        }
    }

    // 飞鼠关闭 / 组件销毁时，若还按着拖动键立即释放
    LaunchedEffect(airMouseActive) {
        if (!airMouseActive) {
            airHold.armed = false
            HidRemoteManager.clearAirClickGuard()
            airHold.releaseButton()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            airHold.armed = false
            HidRemoteManager.clearAirClickGuard()
            airHold.releaseButton()
            if (flingPendingReleaseButton != 0) {
                HidRemoteManager.sendMouseButton(flingPendingReleaseButton, false)
                flingPendingReleaseButton = 0
            }
        }
    }

    val edgeColor = if (holdVisual) Accent.copy(alpha = 0.70f) else Color.White.copy(alpha = 0.05f)
    // 横屏时画布整体旋转，触控板内是物理屏幕方向 → 局部位移换算回屏幕方向，光标才不会横向跑成纵向
    val localRotation = LocalCanvasRotation.current
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(BgSurface, BgSurface2)))
            // 长按触发后叠一层主题色微光，配合亮边做出「按下」的视觉反馈
            .background(if (holdVisual) Accent.copy(alpha = 0.12f) else Color.Transparent)
            .border(1.dp, edgeColor, RoundedCornerShape(16.dp))
            .then(
                if (!interactive) Modifier else Modifier.pointerInput(pointerSpeed, airMouseActive, inertiaEnabled, localRotation) {
                    var carryX = 0f
                    var carryY = 0f
                    // 长按容差用「离按下点的净位移」，不能累计路径：
                    // 手指按住不动时的细微抖动会一点点累加，几秒就超过阈值，
                    // 长按因此偶发失效。飞鼠时手只是搭在触控板上，更容易滑，
                    // 容差再放宽到 20dp，轻微移动不再取消长按。
                    val moveSlop = (if (airMouseActive) 20.dp else 10.dp).toPx()
                    // 点击容差：净位移小于它的松手才算「轻点」。
                    // 比 moveSlop 更严，避免小距离滑动（光标已动）松手误触发单击。
                    val clickSlop = 5.dp.toPx()
                    // 长按「静止」容差：定时器到点时净位移须小于它才算按住没动。
                    // 普通触控板滑动即移动光标——哪怕只滑了 5~9dp（不到 moveSlop），
                    // 光标其实已在动；若此时触发长按就与滑动意图冲突（滑动仍弹长按）。
                    // 故普通模式用与点击一致的 clickSlop；飞鼠靠传感器移动光标、
                    // 手指只是搭着，微滑不算滑动意图，沿用较宽的 moveSlop。
                    val holdStillSlop = if (airMouseActive) moveSlop else clickSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val downPos = down.position
                        // 每个新手势都从零累计位移：否则上一次残留的小数像素会在本次
                        // 第一帧一次性发出，导致拖动起点偏移、快慢不一。
                        carryX = 0f
                        carryY = 0f
                        // 新手势立刻接管，终止上一段惯性滑行
                        flingJob?.cancel()
                        flingJob = null
                        airHold.armed = false
                        // 兜底：上一手势若因竞态残留了按住的拖动键，先释放
                        airHold.releaseButton()
                        if (flingPendingReleaseButton != 0) {
                            HidRemoteManager.sendMouseButton(flingPendingReleaseButton, false)
                            flingPendingReleaseButton = 0
                        }
                        // 飞鼠：按下瞬间开启点击保护窗口（320ms，统一入口维护）。
                        // 过滤手指点按屏幕时机身冲击带来的传感器抖动；更重要的是让光标
                        // 停在原点，双击第二下、长按松手的右键都落在同一位置。
                        // 长按触发待拖时会清零此窗口，改为「抖动抵消 + 大范围拖动」，
                        // 因此长按拖动不会被引擎冻结、依然灵敏。
                        if (airMouseActive) {
                            HidRemoteManager.guardAirClick()
                        }
                        // 手势语义（简化版）：
                        //  - 短按松手 = 左键单击；双击就是系统层面的两次单击，不再有拖动语义。
                        //  - 单击长按 = 振动 + 左键待拖；滑动即左键拖动，不动松手即左键单击。
                        //  - 多指轻点 = 中键；多指滑动 = 滚动。
                        var moved = false
                        // 本手势最大净位移：收尾时判定是否「轻点」。滑动光标但不构成拖动
                        // 的小距离手势，靠它与 clickSlop 拦住误点击。
                        var endDist = 0f
                        var maxPointers = 1
                        var armed = false
                        var dragging = false
                        // 判定「进入长按拖动」的那一帧：arm 已清掉，但这一帧位移也须冻结，
                        // 否则快速滑动时单帧位移很大，按键按下瞬间光标已跳出原点。
                        var dragJustStarted = false
                        var velX = 0f
                        var velY = 0f
                        var lastT = System.currentTimeMillis()
                        // 双指滚动状态：carry 累计像素零头，scrolled 标记本次手势是否真的滚过
                        // （用于收尾时区分「双指轻点 = 中键」与「双指滑动 = 滚动」，两者不共存）。
                        var scrCarryX = 0f
                        var scrCarryY = 0f
                        var scrolled = false

                        // 两个来源（手指滑动 / 陀螺仪大范围移动）共用 dragging 标志，
                        // 谁先到谁按下，避免重复按下。
                        fun beginDrag(button: Int) {
                            dragging = true
                            // 进入拖动就终止长按待拖状态：传感器不再冻结光标。
                            airHold.armed = false
                            // 重置拖动段落触感基准，从拖动起点重新累计位移。
                            dragVibeDist[0] = 0f
                            if (!airHold.dragging) {
                                airHold.dragging = true
                                airHold.dragButton = button
                                HidRemoteManager.sendMouseButton(button, true)
                            }
                        }

                        // 长按定时器：到点振动 + 进入左键待拖。
                        // 单击长按即可触发，不再区分单击/双击第二下。
                        var longJob: Job? = gestureScope.launch {
                            delay(320)
                            // 用「最大净位移」判定是否静止，而不是 moved（10dp 阈值）：
                            // 光标每帧 1px 位移就会发出，滑了 5~9dp 时用户已在滑动，
                            // 但 dist 没到 moveSlop、moved 仍 false，旧写法会误触发长按。
                            if (endDist < holdStillSlop && maxPointers == 1) {
                                armed = true
                                // 长按触发：与按下按键同样的视觉反馈（高亮 + 亮边）
                                holdVisual = true
                                if (airMouseActive) {
                                    airHold.armed = true
                                    // 长按改为「抖动抵消 + 大范围拖动」模式：
                                    // 清掉单击的保护窗口，避免长按拖动被冻结卡住。
                                    // 光标靠 pending 分支继续留在原点、只抵消小抖动。
                                    HidRemoteManager.clearAirClickGuard()
                                }
                                onTap()  // 振动反馈
                            }
                        }

                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.changes.all { !it.pressed }) break
                            maxPointers = maxOf(maxPointers, ev.changes.count { it.pressed })
                            if (maxPointers > 1) {
                                longJob?.cancel()
                                armed = false
                                holdVisual = false
                                airHold.armed = false
                                airHold.releaseButton()
                                // 飞鼠下多指 = 滚动意图，不是点击：解除点击保护，
                                // 传感器/触控板滑动恢复正常灵敏度，不受 10% 单击保护限制。
                                if (airMouseActive) HidRemoteManager.clearAirClickGuard()
                            }

                            if (maxPointers == 1) {
                                val c = ev.changes.firstOrNull { it.pressed } ?: break
                                val (dx, dy) = rotateDelta(
                                    c.position.x - c.previousPosition.x,
                                    c.position.y - c.previousPosition.y,
                                    -localRotation
                                )
                                c.consume()
                                val dist = (c.position - downPos).getDistance()
                                endDist = maxOf(endDist, dist)
                                if (dist > moveSlop) moved = true
                                // 飞鼠下单指明确滑动 = 移动/拖动意图，不是点击：立即解除
                                // 点击保护，传感器/触控板恢复 100% 灵敏度。仅点击（含双击、
                                // 长按落原点）才保留 320ms 保护，滑动不再被 10% 限制。
                                if (airMouseActive && moved && !airHold.dragging) {
                                    HidRemoteManager.clearAirClickGuard()
                                }
                                val now = System.currentTimeMillis()
                                val dtMs = (now - lastT).coerceIn(4L, 48L)
                                lastT = now
                                velX = velX * 0.55f + (dx / dtMs * 16f) * 0.45f
                                velY = velY * 0.55f + (dy / dtMs * 16f) * 0.45f
                                // 长按后判断「是否真的滑动」用与长按一致的容差，
                                // 手指按住时的细微挪动不会被误判成拖动。
                                if (!dragging && armed && dist > moveSlop) {
                                    // 单击长按后明确滑动 → 左键拖动，判定帧冻结保证从原点起拖。
                                    longJob?.cancel()
                                    armed = false
                                    dragJustStarted = true
                                    beginDrag(HidReportBuilder.MOUSE_LEFT)
                                }
                                // 完全冻结来源（长按拖动从原点起）：
                                //  1) 长按已触发、尚未判定拖动 —— 光标留在原点；
                                //  2) 判定长按拖动的那一帧 —— 该帧位移可能很大，丢弃以保证原点。
                                val hardFreeze = (armed && !dragging) || dragJustStarted
                                // 飞鼠点击保护窗口内：手指微滑灵敏度降到 10%（不是锁死），
                                // 配合传感器让双击第二下、右键近似落在原点。
                                val inClickGuard = airMouseActive && !airHold.dragging &&
                                    HidRemoteManager.isAirClickGuarded()
                                if (hardFreeze) {
                                    // 完全冻结，不累加也不发送
                                } else {
                                    val gain = if (inClickGuard) 0.10f else 1f
                                    carryX += dx * gain
                                    carryY += dy * gain
                                    val mx = carryX.toInt()
                                    val my = carryY.toInt()
                                    carryX -= mx
                                    carryY -= my
                                    if (mx != 0 || my != 0) {
                                        HidRemoteManager.sendMouseMove(
                                            HidReportBuilder.applySpeed(mx.toFloat(), pointerSpeed),
                                            HidReportBuilder.applySpeed(my.toFloat(), pointerSpeed)
                                        )
                                    }
                                    // 长按拖动段落触感：像滚动条「划多少振多少」——每累计拖动满约 6dp
                                    // 就柔和振一记，不用时间节流（节流会在停手后把欠账补振，导致停不下来）。
                                    // 手指不动时本帧位移≈0、累加不到步长，自然就不振了，做到"即停"。
                                    if (dragVibrate && dragging) {
                                        dragVibeDist[0] += sqrt(dx * dx + dy * dy)
                                        val stepPx = 6.dp.toPx()
                                        if (dragVibeDist[0] >= stepPx) {
                                            // 一帧跨多步只振一记，扣掉已消费的整数倍、保留余数，不积欠账
                                            dragVibeDist[0] %= stepPx
                                            vibrateSoft(context, true, 14, 16)
                                        }
                                    }
                                }
                                dragJustStarted = false
                            } else {
                                // 双指 / 多指：取所有按下手指的平均位移作为滚动量。
                                // 两指同向滑动时平均位移即手指位移，不会因指数目翻倍而滚两倍。
                                var sumDx = 0f
                                var sumDy = 0f
                                var cnt = 0
                                ev.changes.forEach { c ->
                                    if (c.pressed) {
                                        val (dx, dy) = rotateDelta(
                                            c.position.x - c.previousPosition.x,
                                            c.position.y - c.previousPosition.y,
                                            -localRotation
                                        )
                                        sumDx += dx
                                        sumDy += dy
                                        cnt++
                                    }
                                    c.consume()
                                }
                                if (cnt > 0) {
                                    val dx = sumDx / cnt
                                    val dy = sumDy / cnt
                                    // 与滚动条一致的换算：像素 → 格数，不足 1 格留到下一帧
                                    scrCarryY += dy * scrollDragScale * scrollSign
                                    scrCarryX -= dx * scrollDragScale * scrollSign
                                    val v = scrCarryY.toInt()
                                    val h = scrCarryX.toInt()
                                    scrCarryY -= v
                                    scrCarryX -= h
                                    if (v != 0 || h != 0) {
                                        scrolled = true
                                        HidRemoteManager.sendScroll2(v, h)
                                        val now = System.nanoTime() / 1_000_000L
                                        if (hapticOn && now - scrollGate[0] >= 22L) {
                                            scrollGate[0] = now
                                            scrollTick(context, true, abs(dy).coerceAtLeast(abs(dx)))
                                        }
                                    }
                                }
                            }
                        }

                        longJob?.cancel()
                        // 松手（或手势被打断）：熄灭长按视觉，与振动/按键同步收尾
                        holdVisual = false
                        // 陀螺仪大范围移动也会置 dragging，两个来源统一处理
                        val airDragged = airHold.dragging
                        val dragBtn = airHold.dragButton
                        airHold.armed = false
                        airHold.dragging = false
                        airHold.dragButton = 0
                        when {
                            dragging || airDragged -> {
                                // 拖动过：松手释放左键（取消拖动），不另发单击
                                if (inertiaEnabled && dragging && !airMouseActive) {
                                    startFling(velX, velY, dragBtn)
                                } else if (dragBtn != 0) {
                                    HidRemoteManager.sendMouseButton(dragBtn, false)
                                }
                            }
                            armed -> {
                                // 单击长按、没滑动就松手：松手振动（增强）+ 右键单击
                                releaseHaptic()
                                HidRemoteManager.sendMouseClick(HidReportBuilder.MOUSE_RIGHT)
                            }
                            maxPointers >= 2 && !moved && !scrolled -> {
                                // 双指轻点且没滚动过 = 中键；双指滑动滚动后松手不再误发中键
                                HidRemoteManager.sendMouseClick(HidReportBuilder.MOUSE_MIDDLE)
                            }
                            !moved && endDist < clickSlop -> {
                                // 净位移在点击容差内的短按松手 = 一次左键单击；双击交给系统识别。
                                // 原来的兜底「endDist < moveSlop*2.4」会在光标已明显移动后仍补发
                                // 点击，造成触控板小距离滑动误触，这里收紧到 clickSlop。
                                HidRemoteManager.sendMouseClick(HidReportBuilder.MOUSE_LEFT)
                            }
                            // 其余（拖过 / 滑过）都不补发点击：滑动就是移动/拖动/滚动意图。
                        }

                        if (inertiaEnabled && moved && maxPointers == 1 &&
                            !dragging && !airDragged && !armed
                        ) {
                            startFling(velX, velY, releaseButton = 0)
                        }
                    }
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (airMouseActive) "转动手机 → 光标跟随\n长按到振动 → 待拖\n不动松手 → 右键单击\n滑动 / 大幅转动 → 左键拖动" else hint,
            color = TextTertiary, fontSize = 11.sp, lineHeight = 17.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
    }
}

/**
 * 滚动条"表冠"振动：极短的低幅脉冲，速度越快幅度略高，
 * 慢速时更轻、快速滑动时段落感更实，模拟机械表冠的逐格回馈。
 */
internal fun scrollTick(context: Context, enabled: Boolean, speedPx: Float) {
    if (!enabled) return
    val vib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
    if (vib == null || !vib.hasVibrator()) return
    val boost = (speedPx / 40f).coerceIn(0f, 1f)
    val amp = ((0.30f + 0.22f * boost) * 255f).toInt().coerceIn(1, 255)
    val effect = if (vib.hasAmplitudeControl()) {
        VibrationEffect.createOneShot(5L, amp)
    } else {
        VibrationEffect.createOneShot(5L, VibrationEffect.DEFAULT_AMPLITUDE)
    }
    vib.vibrate(effect)
}

/** 滚动条：中间上下滑动滚页面、左右滑动横向平移；上下三角支持长按连续滚动。 */
@Composable
internal fun ScrollStrip(
    modifier: Modifier,
    scrollSpeed: Float,
    naturalScroll: Boolean,
    hapticEnabled: Boolean,
    interactive: Boolean
) {
    val context = LocalContext.current
    val gate = remember { longArrayOf(0L) }
    val hapticOn by rememberUpdatedState(hapticEnabled)
    val scrollSign = if (naturalScroll) 1f else -1f
    // 点击式滚动格数统一由 HidRemoteManager 换算（速度 40%→1 格、100%→3 格）。
    // 旧写法 (scrollSpeed/100f).roundToInt() 因速度范围 40~100 恒等于 1，调节无效。
    val step = HidRemoteManager.scrollStep()
    val density = LocalDensity.current.density.coerceAtLeast(1f)
    val dragScale = 0.30f * (scrollSpeed / 100f) / density
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.verticalGradient(listOf(BgSurface2, BgSurface)))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RepeatScrollArrow("▲", 1, step, hapticEnabled, interactive, Modifier.fillMaxWidth())
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(
                    if (!interactive) Modifier else Modifier.pointerInput(scrollSpeed, naturalScroll) {
                        var carryX = 0f
                        var carryY = 0f
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.all { !it.pressed }) break
                                val c = ev.changes.firstOrNull { it.pressed } ?: break
                                val dx = c.position.x - c.previousPosition.x
                                val dy = c.position.y - c.previousPosition.y
                                c.consume()
                                carryY += dy * dragScale * scrollSign
                                carryX -= dx * dragScale * scrollSign
                                val v = carryY.toInt()
                                val h = carryX.toInt()
                                carryY -= v
                                carryX -= h
                                if (v != 0 || h != 0) {
                                    HidRemoteManager.sendScroll2(v, h)
                                    val now = System.nanoTime() / 1_000_000L
                                    if (hapticOn && now - gate[0] >= 22L) {
                                        gate[0] = now
                                        scrollTick(context, true, abs(dy).coerceAtLeast(abs(dx)))
                                    }
                                }
                            }
                        }
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "滚\n动", color = TextTertiary, fontSize = 10.sp,
                lineHeight = 13.sp, textAlign = TextAlign.Center
            )
        }
        RepeatScrollArrow("▼", -1, step, hapticEnabled, interactive, Modifier.fillMaxWidth())
    }
}

/** 滚动条三角：点一下滚一格，按住 360ms 后每 85ms 连续滚。 */
@Composable
internal fun RepeatScrollArrow(
    label: String,
    direction: Int,
    step: Int,
    hapticEnabled: Boolean,
    interactive: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(pressed, hapticEnabled) {
        if (!pressed) return@LaunchedEffect
        // 连发间隔由滚动速度统一换算：速度越高越频繁（越快），振动随每次连发触发，
        // 频率自然随速度变化；振动强度也随速度提升。
        val interval = HidRemoteManager.scrollRepeatDelayMs()
        val hapticPx = 8f + (HidRemoteManager.scrollSpeed - 40f) / 60f * 16f
        HidRemoteManager.sendScroll2(direction * step, 0)
        scrollTick(context, hapticEnabled, hapticPx)
        delay(360)
        while (true) {
            HidRemoteManager.sendScroll2(direction * step, 0)
            scrollTick(context, hapticEnabled, hapticPx)
            delay(interval)
        }
    }
    Box(
        modifier
            .height(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) Accent.copy(alpha = 0.20f) else Color.Transparent)
            .then(
                if (!interactive) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        pressed = true
                        waitForUpOrCancellation()
                        pressed = false
                    }
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (pressed) Accent else TextTertiary,
            fontSize = 11.sp, fontWeight = FontWeight.Medium
        )
    }
}

/**
 * 单个组件的内容渲染 —— 竖屏网格 / 自由画布 / 横屏共用。
 *
 * 三处原本各自维护一份 `when(kind)` 分发，导致行为漂移（最典型：触控板分隔条只在网格画布有）。
 * 现在非触控板组件全部收敛到这里；触控板因为三处的比例换算与持久化各不相同，
 * 通过 [touchpad] lambda 注入内容，但 lambda 内部都应调用共用的 [TouchpadGroup]。
 *
 * [w]/[h] 是组件实际内容尺寸；[airActive]/[onAirActiveChange] 只被触控板用到。
 */
@Composable
internal fun ItemContent(
    kind: ItemKind,
    action: ButtonAction?,
    stickKeys: List<Int>,
    w: Dp,
    h: Dp,
    interactive: Boolean,
    settings: SettingsStore,
    nav: NavActions,
    onTap: () -> Unit,
    touchpad: @Composable () -> Unit = {}
) {
    when (kind) {
        ItemKind.KEY -> action?.let { a ->
            KeyTile(
                action = a, width = w, height = h,
                interactive = interactive, nav = nav, onTap = onTap
            )
        }
        ItemKind.DPAD -> DpadSection(
            size = minOf(w, h), interactive = interactive, onTap = onTap
        )
        ItemKind.DPAD_HAT -> HatDpadSection(
            size = minOf(w, h), interactive = interactive, onTap = onTap
        )
        ItemKind.JOYSTICK, ItemKind.JOYSTICK_R, ItemKind.STICK_DIR -> JoystickSection(
            size = minOf(w, h), interactive = interactive, onTap = onTap,
            kind = kind, stickKeys = stickKeys,
            vibrateEnabled = settings.stickVibrate.collectAsState().value
        )
        ItemKind.TOUCHPAD -> touchpad()
        ItemKind.SCROLL -> {
            val speed by settings.scrollSpeed.collectAsState()
            val natural by settings.naturalScroll.collectAsState()
            val haptic by settings.scrollHaptic.collectAsState()
            ScrollStrip(
                modifier = Modifier.fillMaxSize(), scrollSpeed = speed,
                naturalScroll = natural, hapticEnabled = haptic, interactive = interactive
            )
        }
        ItemKind.VOLUME -> VolumeBar(
            modifier = Modifier.fillMaxSize(), onTap = onTap,
            interactive = interactive, vertical = h > w
        )
        ItemKind.STATUS -> StatusTile(
            modifier = Modifier.fillMaxSize(),
            pageName = settings.activePage.collectAsState().value.name,
            onTap = onTap
        )
        // 自由画布是页面形态，不作为网格 / 画布元素渲染
        ItemKind.FULLCANVAS -> Unit
    }
}

