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

import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.justl.bluetoothremote.SettingsStore
import com.justl.bluetoothremote.ui.theme.*
import kotlin.math.abs
import kotlin.math.roundToInt

// ==================== 触控板 + 滚动条共用组件 ====================

/**
 * 触控板 / 滚动条之间的调节手柄：网格画布与自由画布共用同一套样式与手势逻辑。
 *
 * 必须用 MotionEvent.rawX（屏幕绝对坐标）算位移，不能用 change.position / coords.toRoot：
 * 调用方用 Modifier.offset{} 把分隔条叠在分界处，手柄自身会在拖动过程中移动，
 * 局部坐标与 root 坐标相互抵消，表现就是按下乱跳回原位、拖动不跟手。
 * rawX 只跟手指在屏幕上的绝对位置有关。
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun PadSplitHandle(
    modifier: Modifier = Modifier,
    startRatio: () -> Float,
    widthPx: Float,
    minRatio: Float,
    maxRatio: Float,
    /** 触摸区宽度：宿主叠放使用，默认 22dp。 */
    touchWidth: Dp = 22.dp,
    onStart: () -> Unit = {},
    onPreview: (Float) -> Unit,
    onCommit: (Float) -> Unit,
    onFinish: () -> Unit = {}
) {
    val context = LocalContext.current
    val latestStart by rememberUpdatedState(startRatio)
    val latestPreview by rememberUpdatedState(onPreview)
    val latestCommit by rememberUpdatedState(onCommit)
    val latestFinish by rememberUpdatedState(onFinish)
    val latestOnStart by rememberUpdatedState(onStart)
    val rotation = LocalCanvasRotation.current
    val gesture = remember { SplitGesture() }
    Box(
        modifier
            .width(touchWidth)
            .fillMaxHeight()
            .zIndex(1f),
        contentAlignment = Alignment.Center
    ) {
        // 竖线：纯视觉，全高，不接收事件。按在竖线（手柄以外）不会拖动比例。
        Box(
            Modifier
                .width(2.dp)
                .fillMaxHeight(0.88f)
                .clip(RoundedCornerShape(1.dp))
                .background(Accent.copy(alpha = 0.85f))
        )
        // 手柄：唯一的触摸命中区。只有按住中路这个把手才能拖动，
        // 触控板 / 滚动条区域的按下会穿透给各自组件，不再误触发比例调节。
        Box(
            Modifier
                .width(touchWidth)
                .height(46.dp)
                .pointerInteropFilter { ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            if (widthPx <= 0f) return@pointerInteropFilter false
                            // 直接采用调用方按真实像素算好的约束区间，不再二次截断到硬编码
                            // 0.92 / 0.95：那会把「滚动条精确 1 格」的上限压低，横屏下约束形同虚设。
                            val lo = minRatio.coerceIn(0.05f, 0.98f)
                            val hi = maxRatio.coerceIn(lo, 0.98f)
                            gesture.lo = lo
                            gesture.hi = hi
                            gesture.base = latestStart().coerceIn(lo, hi)
                            gesture.startX = ev.rawX
                            gesture.startY = ev.rawY
                            gesture.moved = 0f
                            gesture.ratio = gesture.base
                            latestOnStart()
                            editLiftHaptic(context)
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val (moved, _) = rotateDelta(
                                ev.rawX - gesture.startX, ev.rawY - gesture.startY, rotation
                            )
                            gesture.moved = moved
                            gesture.ratio = (gesture.base + gesture.moved / widthPx).coerceIn(gesture.lo, gesture.hi)
                            latestPreview(gesture.ratio)
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            if (ev.actionMasked == MotionEvent.ACTION_UP && abs(gesture.moved) > 2f) {
                                latestCommit(gesture.ratio)
                                editDropHaptic(context)
                            }
                            latestFinish()
                            true
                        }
                        else -> true
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(width = 7.dp, height = 34.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Accent)
            )
        }
    }
}

internal class SplitGesture {
    var lo = 0f
    var hi = 1f
    var base = 0f
    var startX = 0f
    var startY = 0f
    var moved = 0f
    var ratio = 0f
}

/**
 * 触控板 + 可选滚动条 + 编辑态分隔条 —— 网格画布与自由画布两处共用的唯一实现。
 *
 * 两个宿主只负责各自的「比例换算与持久化」，视觉与手势全部收敛到这里，避免复制导致行为漂移：
 *  - [padRatio]：当前布局里触控板占内容宽的比例（调用方已完成横竖屏换算 / 预览覆盖），
 *    范围已被夹在 [minRatio]..[maxRatio] 内；
 *  - [showScroll]=false 时整块都是触控板，不画滚动条、不画分隔条；
 *  - [editing]=true 且显示滚动条时叠 [PadSplitHandle]，拖动回调交给调用方换算并落库；
 *  - [gapDp] 触控板与滚动条之间的间隔，分隔条画在间隔正中；
 *  - [dividerTouchWidth] 分隔条触摸宽度。
 */
@Composable
internal fun TouchpadGroup(
    modifier: Modifier = Modifier,
    settings: SettingsStore,
    padRatio: Float,
    showScroll: Boolean,
    editing: Boolean,
    onTap: () -> Unit,
    airActive: Boolean,
    onAirActiveChange: (Boolean) -> Unit,
    minRatio: Float,
    maxRatio: Float,
    gapDp: Dp = 2.dp,
    dividerTouchWidth: Dp = 22.dp,
    onStart: () -> Unit = {},
    onPreview: (Float) -> Unit,
    onCommit: (Float) -> Unit,
    onFinish: () -> Unit = {}
) {
    val scrollSpeed by settings.scrollSpeed.collectAsState()
    val natural by settings.naturalScroll.collectAsState()
    val haptic by settings.scrollHaptic.collectAsState()
    val density = LocalDensity.current
    val gapPx = with(density) { gapDp.toPx() }
    val ratio = padRatio.coerceIn(minRatio, maxRatio)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)
        Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize()) {
                TouchpadPanel(
                    modifier = Modifier
                        .weight(if (showScroll) ratio else 1f)
                        .fillMaxHeight(),
                    settings = settings, onTap = onTap, airActive = airActive,
                    onAirActiveChange = onAirActiveChange, interactive = !editing
                )
                if (showScroll) {
                    Spacer(Modifier.width(gapDp))
                    ScrollStrip(
                        modifier = Modifier.weight(1f - ratio).fillMaxHeight(),
                        scrollSpeed = scrollSpeed, naturalScroll = natural,
                        hapticEnabled = haptic, interactive = !editing
                    )
                }
            }
            // 分隔条叠在分界处：Row 按 weight 分配的是「扣掉间隔后的宽度」，
            // 线落在间隔正中才严格跟手。偏移含描边半宽。
            if (editing && showScroll) {
                val padWidthPx = (widthPx - gapPx).coerceAtLeast(1f) * ratio
                val dividerPx = padWidthPx + gapPx / 2f
                PadSplitHandle(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset {
                            val half = dividerTouchWidth.toPx() / 2f
                            IntOffset((dividerPx - half).roundToInt(), 0)
                        },
                    startRatio = { ratio },
                    widthPx = (widthPx - gapPx).coerceAtLeast(1f),
                    minRatio = minRatio, maxRatio = maxRatio,
                    touchWidth = dividerTouchWidth,
                    onStart = onStart, onPreview = onPreview,
                    onCommit = onCommit, onFinish = onFinish
                )
            }
        }
    }
}
