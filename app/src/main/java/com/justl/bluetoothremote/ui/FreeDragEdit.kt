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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.justl.bluetoothremote.ButtonAction
import com.justl.bluetoothremote.PageGrid
import com.justl.bluetoothremote.ItemKind
import com.justl.bluetoothremote.PageItem
import com.justl.bluetoothremote.ui.theme.Accent
import com.justl.bluetoothremote.ui.theme.BgSurface
import com.justl.bluetoothremote.ui.theme.TextPrimary
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** 编辑模式：关闭 / 编辑。移除、换功能、详情都走单击后的二级菜单。 */
enum class EditMode { OFF, EDIT }

/** 长按判定时长：比系统默认的 500ms 短一点，编辑时更跟手。 */
internal const val LONG_PRESS_MS = 320L

/** 吸附到最近一条网格线（左 / 上边缘用）。 */
internal fun snapToCellX(v: Float): Float =
    (v / PageGrid.CELL_W).roundToInt() * PageGrid.CELL_W

internal fun snapToCellY(v: Float): Float =
    (v / PageGrid.CELL_H).roundToInt() * PageGrid.CELL_H

/**
 * 布局坐标引用：`onGloballyPositioned` 里更新，手势协程里读取。
 *
 * 不用 State 是刻意的——拖拽 / 缩放时元素每帧都在移动，如果写进 State 会触发重组；
 * 这里只是给手势算"手指在屏幕上的真实位置"，不需要参与重组。
 */
internal class CoordRef {
    var value: LayoutCoordinates? = null
}

/** 局部坐标 → 根坐标。元素自身移动不会影响这个结果。 */
internal fun CoordRef.toRoot(pos: Offset): Offset {
    val c = value
    return if (c != null && c.isAttached) c.localToRoot(pos) else pos
}

/** 宽度折算成格数（至少 1 格）。 */
internal fun colsOf(w: Float): Int =
    (w / PageGrid.CELL_W).roundToInt().coerceAtLeast(1)

/** 高度折算成格数（至少 1 格）。 */
internal fun rowsOf(h: Float): Int =
    (h / PageGrid.CELL_H).roundToInt().coerceAtLeast(1)

/**
 * 拖动 / 缩放状态。
 *
 * 位移用像素偏移 + graphicsLayer 平移，不参与布局测量，拖动时不会整页重排；
 * 缩放因为要实时看到尺寸变化，会走一次布局，但仅限被操作的那一个元素。
 */
@Stable
class DragState {
    var itemId by mutableStateOf<String?>(null)
        internal set
    var dx by mutableFloatStateOf(0f)
        internal set
    var dy by mutableFloatStateOf(0f)
        internal set

    // ---- 缩放 ----
    var resizeId by mutableStateOf<String?>(null)
        internal set
    var rw by mutableFloatStateOf(0f)
        internal set
    var rh by mutableFloatStateOf(0f)
        internal set
    var rcx by mutableFloatStateOf(0f)
        internal set
    var rcy by mutableFloatStateOf(0f)
        internal set

    // ---- 触控板内部分隔线 ----
    var splitId by mutableStateOf<String?>(null)
        internal set
    var splitRatio by mutableFloatStateOf(0.8f)
        internal set

    val active: Boolean get() = itemId != null

    internal fun begin(id: String) {
        itemId = id
        dx = 0f
        dy = 0f
    }

    internal fun update(x: Float, y: Float) {
        dx = x
        dy = y
    }

    internal fun end() {
        itemId = null
        dx = 0f
        dy = 0f
    }

    internal fun beginResize(id: String, w: Float, h: Float, cx: Float, cy: Float) {
        resizeId = id
        rw = w
        rh = h
        rcx = cx
        rcy = cy
    }

    internal fun updateResize(w: Float, h: Float, cx: Float, cy: Float) {
        rw = w
        rh = h
        rcx = cx
        rcy = cy
    }

    internal fun endResize() {
        resizeId = null
    }

    internal fun beginSplit(id: String, ratio: Float) {
        splitId = id
        splitRatio = ratio
    }

    internal fun updateSplit(ratio: Float) {
        splitRatio = ratio
    }

    internal fun endSplit() {
        splitId = null
    }
}

/**
 * 拖动松手后的落位结果：正常落位 / 与压住的元素互换 / 被占用弹回。
 * 三种结果给不同的振动，用户不看屏幕也能分清有没有放成功。
 */
enum class DropResult { PLACED, SWAPPED, BLOCKED }

/**
 * 一次编辑会话的上下文，由 AppRoot 下发。
 * 所有回调都以元素为单位，不再有"格子"概念。
 */
@Stable
class EditSession(
    val mode: EditMode,
    val drag: DragState,
    /** 更换功能（详情面板内） */
    val onReplace: (PageItem) -> Unit,
    /** 移除（详情面板内） */
    val onRemove: (String) -> Unit,
    /** 打开详情说明（元素左上角的 ? 圆按钮） */
    val onDetail: (PageItem) -> Unit,
    /** 自由画布里的按钮要换功能：index 是画布子项下标（这些按钮不在 page.items 里）。 */
    val onReplaceFree: (Int, ButtonAction?) -> Unit = { _, _ -> },
    /** 自由画布里的按钮轻点：打开详情页，index 是画布子项下标。 */
    val onDetailFree: (Int) -> Unit = {},
    /** 松手落位：回调新的归一化中心点（已做边界收敛与网格吸附）。目标格被占用时尝试互换。 */
    val onCommitMove: (PageItem, Float, Float) -> DropResult,
    /** 缩放结束：回调新的中心点与尺寸 */
    val onCommitResize: (PageItem, Float, Float, Float, Float) -> Unit,
    /** 触控板分隔线拖动结束：回调新的触控板宽度占比 */
    val onCommitSplit: (PageItem, Float) -> Unit,
    /** 编辑态下点「＋ 添加」 */
    val onAdd: () -> Unit,
    /** 横屏按键区拖动换位后写回按键顺序（参数是按键 id 的新顺序） */
    val onReorderKeys: (List<String>) -> Unit = {}
)

// ==================== 触觉反馈 ====================

private fun vibratorOf(context: Context): Vibrator? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

/** 「拿起」反馈：两段短脉冲，明确告诉手指按钮已经脱离原位。 */
internal fun editLiftHaptic(context: Context) {
    val vib = vibratorOf(context) ?: return
    if (!vib.hasVibrator()) return
    vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 26, 46, 34), -1))
}

/** 「放下」反馈：一记很轻的确认脉冲。 */
internal fun editDropHaptic(context: Context) {
    val vib = vibratorOf(context) ?: return
    if (!vib.hasVibrator()) return
    vib.vibrate(VibrationEffect.createOneShot(14L, 120))
}

/** 互换成功：两记短脉冲，和普通落位区分开。 */
internal fun editSwapHaptic(context: Context) {
    val vib = vibratorOf(context) ?: return
    if (!vib.hasVibrator()) return
    vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 20, 40, 26), -1))
}

/** 「拒绝」反馈：两声急促短脉冲，提示这个位置已被别的元素占用。 */
internal fun editBlockedHaptic(context: Context) {
    val vib = vibratorOf(context) ?: return
    if (!vib.hasVibrator()) return
    vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 18, 52, 22), -1))
}

/** 「移除」反馈：稍重一点，避免误删后没有感觉。 */
internal fun editRemoveHaptic(context: Context) {
    val vib = vibratorOf(context) ?: return
    if (!vib.hasVibrator()) return
    vib.vibrate(VibrationEffect.createOneShot(36L, 200))
}

// ==================== 拖动 / 缩放手势 ====================

/**
 * 编辑态手势：
 * - 长按 320ms（或按下后直接移动超过 22dp）→ 振动 + 抬起，跟手移动，松手吸附到网格
 * - 未达阈值就松手 → 轻点，弹出二级菜单（更换功能 / 移除 / 详情）
 * - 缩放手柄按下时不参与拖动，避免边拖边缩
 */
@Composable
internal fun Modifier.canvasEdit(
    item: PageItem,
    session: EditSession?,
    canvasW: Float,
    canvasH: Float
): Modifier {
    if (session == null || session.mode == EditMode.OFF) return this
    val context = LocalContext.current
    val drag = session.drag
    val moveThreshold = 22.dp
    // 位置会在拖动结束后更新，但 pointerInput 不会因此重建，
    // 这里用 rememberUpdatedState 保证每次都读到最新的坐标，第二次拖动不会跳回原位。
    val latestItem by rememberUpdatedState(item)
    // 画布整体旋转角（横屏为 -90°）：根坐标得到的是物理屏幕方向，需逆旋转回画布逻辑方向，
    // 否则横屏拖动会转向（右拖变上移、上拖变左移）。
    val rotation = LocalCanvasRotation.current

    val coords = remember { CoordRef() }
    return this
        .onGloballyPositioned { coords.value = it }
        .pointerInput(item.id, rotation) {
        val slop = moveThreshold.toPx()

        // 位移统一换算到根坐标：元素跟着手指移动时，局部坐标会同步变化，
        // 直接相减会把"元素自己挪走的那一段"抵消掉，手感变粘。
        fun rootOf(pos: Offset): Offset = coords.toRoot(pos)
        fun toLocal(p: Offset): Offset {
            val (x, y) = rotateDelta(p.x, p.y, rotation)
            return Offset(x, y)
        }

        awaitEachGesture {
            // requireUnconsumed = true：按在组件内的按钮（如摇杆/画布的详情 ⋯、缩放手柄）时，
            // 事件已被子节点消费，这里不再把它当成一次轻点，避免打开详情的同时又切换模式。
            val down = awaitFirstDown(requireUnconsumed = true)
            down.consume()
            val downRoot = rootOf(down.position)

            var delta = Offset.Zero
            var aborted = false
            // 返回 false = 轻点；true = 已开始拖动；null = 长按计时到点
            val lifted = withTimeoutOrNull(LONG_PRESS_MS) {
                while (true) {
                    // 手指按在右下角缩放手柄 / 内部分隔线上：放弃拖动，交给它们处理
                    if (drag.resizeId != null || drag.splitId != null) {
                        aborted = true
                        return@withTimeoutOrNull false
                    }
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                    if (!ch.pressed) return@withTimeoutOrNull false
                    val moved = toLocal(rootOf(ch.position) - downRoot)
                    if (moved.getDistance() > slop) {
                        delta = moved
                        ch.consume()
                        return@withTimeoutOrNull true
                    }
                    ch.consume()
                }
                @Suppress("UNREACHABLE_CODE")
                false
            }

            if (aborted) return@awaitEachGesture

            if (lifted == false) {
                // 轻点组件本体打开详情页
                session.onDetail(latestItem)
                return@awaitEachGesture
            }

            // 长按到点（null）或提前拖动（true）都进入拖动
            editLiftHaptic(context)
            drag.begin(item.id)
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    delta = toLocal(rootOf(ch.position) - downRoot)
                    drag.update(delta.x, delta.y)
                    ch.consume()
                }
            } finally {
                val moved = delta
                drag.end()
                if (canvasW > 0f && canvasH > 0f && moved.getDistance() > 1f) {
                    val cur = latestItem
                    // 拖动只挪位置：左 / 上边缘吸附到 5×10 网格线，尺寸保持不变
                    val left = snapToCellX(cur.cx - cur.w / 2f + moved.x / canvasW)
                        .coerceIn(0f, 1f - cur.w)
                    val top = snapToCellY(cur.cy - cur.h / 2f + moved.y / canvasH)
                        .coerceIn(0f, 1f - cur.h)
                    // 落位被占用时先尝试与压住的元素互换，两边都放不下才弹回原位
                    when (session.onCommitMove(cur, left + cur.w / 2f, top + cur.h / 2f)) {
                        DropResult.PLACED -> editDropHaptic(context)
                        DropResult.SWAPPED -> editSwapHaptic(context)
                        DropResult.BLOCKED -> editBlockedHaptic(context)
                    }
                }
                // 长按后没有移动也不再弹菜单；功能说明走元素左上角的 ? 圆按钮
            }
        }
    }
}

/** 编辑态描边：细强调色线，明确哪些元素可操作。 */
@Composable
internal fun Modifier.editFrame(
    session: EditSession?,
    corner: Dp = 13.dp
): Modifier {
    if (session == null || session.mode == EditMode.OFF) return this
    val color = Accent.copy(alpha = 0.55f)
    return this.drawBehind {
        drawRoundRect(
            color = color,
            cornerRadius = CornerRadius(corner.toPx(), corner.toPx()),
            style = Stroke(width = 1.5.dp.toPx())
        )
    }
}

// ==================== 编辑态辅助 UI ====================

/**
 * 编辑态底纹：轻微压暗 + 正方形网格线，吃掉空白区的触摸。
 *
 * 网格是 5 列 × 10 行的**正方形**格子，由调用方给出格子边长与左上角，
 * 直接按像素画，保证和按键实际占位完全一致。
 */
@Composable
internal fun EditBackdrop(
    originX: Float,
    originY: Float,
    cellW: Float,
    cellH: Float,
    modifier: Modifier = Modifier,
    cols: Int = PageGrid.COLS,
    rows: Int = PageGrid.ROWS
) {
    Box(
        modifier
            .background(Color.Black.copy(alpha = 0.18f))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
            .drawBehind {
                val line = Color.White.copy(alpha = 0.07f)
                val left = originX
                val top = originY
                val right = originX + cellW * cols
                val bottom = originY + cellH * rows
                for (i in 1 until cols) {
                    val x = left + cellW * i
                    drawLine(line, Offset(x, top), Offset(x, bottom), 1f)
                }
                for (j in 1 until rows) {
                    val y = top + cellH * j
                    drawLine(line, Offset(left, y), Offset(right, y), 1f)
                }
            }
    )
}

/** 拖动中显示在手指附近的提示文字，说明松手会发生什么。 */
@Composable
internal fun DragHintBubble(modifier: Modifier = Modifier, text: String, tone: Color = Accent) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(BgSurface.copy(alpha = 0.94f))
            .border(1.dp, tone.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
    ) {
        Text(
            text, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}
