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

// ==================== 飞鼠：绝对姿态指向 ====================

@Composable
internal fun AirMouseEffect(
    active: Boolean,
    sensitivity: Float,
    invertX: Boolean,
    invertY: Boolean,
    airHold: AirHoldState
) {
    val context = LocalContext.current
    DisposableEffect(active, sensitivity, invertX, invertY) {
        if (!active) return@DisposableEffect onDispose { }
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return@DisposableEffect onDispose { }
        // 用绝对姿态而不是陀螺仪积分：手机头部指向哪，光标就往哪走。
        // GAME_ROTATION_VECTOR 不含磁力计、抗室内干扰，优先；缺失时退回 ROTATION_VECTOR。
        val rv = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: return@DisposableEffect onDispose { }

        val rot = FloatArray(9)
        val pi = 3.1415927f
        val twoPi = 6.2831855f

        var baseAz = 0f
        var baseEl = 0f
        var hasBase = false
        var startAt = 0L

        var smoothTx = 0f
        var smoothTy = 0f
        var lastTx = 0f
        var lastTy = 0f
        var carryX = 0f
        var carryY = 0f
        // 长按触发后的衰减累计位移（仅传感器线程读写）。
        // 每帧先衰减再累加：小抖动来回抵消、且会随时间消失，
        // 只有明确的转动才会在几帧内累积到拖动阈值。
        var accX = 0f
        var accY = 0f
        // 上一次的「待拖状态」：0 无 / 1 长按左键待拖。
        // 状态刚进入时清零累计，状态消失时也清零，避免上一手势残位移带进来。
        var wasPending = 0

        // 灵敏度 80% 时，指向偏离中立位 20° 约对应 700px 位移
        val pxPerRad = (sensitivity / 80f) * 2000f

        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                if (e.values.size < 3) return
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                // 手机头部 = 设备 +y 轴，把它变换到世界坐标
                val vx = rot[1]
                val vy = rot[4]
                val vz = rot[7]
                val az = atan2(vx, vy)              // 水平方位：东为正
                val el = asin(vz.coerceIn(-1f, 1f)) // 仰角：竖直向上为 +90°

                val now = e.timestamp

                // 开启后前 250ms 视为"摆姿势"：持续刷新基准，不输出位移
                if (!hasBase || now - startAt < 250_000_000L) {
                    if (!hasBase) startAt = now
                    baseAz = az
                    baseEl = el
                    hasBase = true
                    return
                }

                var dAz = az - baseAz
                if (dAz > pi) dAz -= twoPi
                if (dAz < -pi) dAz += twoPi
                val dEl = el - baseEl

                // 位置映射：指向偏离中立位多少角度，光标就离开起点多少像素。
                // 与转动快慢、保持时间无关；手停光标即停，指回原处光标回到原点。
                var tx = dAz * pxPerRad
                var ty = -dEl * pxPerRad
                if (invertX) tx = -tx
                if (invertY) ty = -ty

                // 自适应低通：按指向变化幅度动态调跟随强度，大幅降抖动但不牺牲速度。
                //  - 静止 / 机身微抖：偏差小 → alpha 低(≈0.18) → 强平滑，抖动被滤掉；
                //  - 快速大幅移动：偏差大 → alpha 高(≈0.86) → 几乎无延迟跟手，速度不降。
                val devX = tx - smoothTx
                val devY = ty - smoothTy
                val dev = kotlin.math.hypot(devX, devY)
                val alpha = (0.18f + (dev / 80f).coerceIn(0f, 1f) * 0.68f).coerceAtMost(0.86f)
                smoothTx += devX * alpha
                smoothTy += devY * alpha

                var dx = smoothTx - lastTx
                var dy = smoothTy - lastTy
                // 单帧限幅：姿态突变时也不让指针瞬移
                dx = dx.coerceIn(-90f, 90f)
                dy = dy.coerceIn(-90f, 90f)
                // 微动死区：亚像素级残留抖动（肉眼不可见）直接丢弃，不累积也不发送，
                // 避免它在 carry 里攒够 1px 后变成一次可见跳动；不影响正常移动速度。
                if (abs(dx) < 0.35f && abs(dy) < 0.35f) {
                    dx = 0f
                    dy = 0f
                }
                lastTx += dx
                lastTy += dy

                // 三种互斥状态：
                //  pending=1 长按待拖 → 抖动抵消、大范围转动进入左键拖动
                //  guard=1    点击保护窗口 → 灵敏度降到 10%，双击第二下 / 右键仍近似落在原点
                //  否则       正常跟随头部指向
                val pending = if (airHold.armed && !airHold.dragging) 1 else 0
                if (pending != wasPending) {
                    accX = 0f
                    accY = 0f
                }
                wasPending = pending
                if (pending == 0) {
                    accX = 0f
                    accY = 0f
                }
                // 保护窗口由 HidRemoteManager 统一维护（墙钟），所有鼠标键入口共用
                val guard = !airHold.dragging && pending == 0 &&
                    HidRemoteManager.isAirClickGuarded()
                // 保护窗口内灵敏度降到 10%（不是锁死）：点按冲击与手抖被压到几乎不动，
                // 双击第二下、右键仍近似落在原点；窗口外恢复 100%，速度不受影响。
                val gain = if (guard) 0.10f else 1f

                carryX += dx * gain
                carryY += dy * gain
                val ix = carryX.toInt()
                val iy = carryY.toInt()
                carryX -= ix
                carryY -= iy
                if (ix != 0 || iy != 0) {
                    if (pending != 0) {
                        // 长按待拖：抖动抵消、大范围转动进入左键拖动，不锁死。
                        if (!airHold.dragging) {
                            accX = accX * 0.82f + ix
                            accY = accY * 0.82f + iy
                            if (abs(accX) + abs(accY) >= 14f) {
                                // 判定这一帧同样不发送，拖动从原点开始；
                                // 下一帧起恢复发送，光标连续跟随。
                                airHold.armed = false
                                airHold.dragging = true
                                airHold.dragButton = HidReportBuilder.MOUSE_LEFT
                                HidRemoteManager.sendMouseButton(HidReportBuilder.MOUSE_LEFT, true)
                            }
                        }
                    } else {
                        // 正常跟随 / 保护窗口降灵敏度后的位移，统一发送。
                        HidRemoteManager.sendMouseMove(ix, iy)
                    }
                }
            }

            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
        }
        sm.registerListener(listener, rv, SensorManager.SENSOR_DELAY_GAME)
        onDispose {
            sm.unregisterListener(listener)
        }
    }
}
