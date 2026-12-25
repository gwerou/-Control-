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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.justl.bluetoothremote.CanvasChild
import com.justl.bluetoothremote.ControlPage
import com.justl.bluetoothremote.ItemKind
import com.justl.bluetoothremote.PageGrid
import com.justl.bluetoothremote.SettingsStore
import com.justl.bluetoothremote.ui.theme.*
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 全屏自由画布。
 *
 * 整页铺满遥控器可用区域（顶栏以下全部），**不套 5×10 网格**：
 * 内部按钮与组件用相对坐标摆放，位置、大小都能自由调整。
 * 画布本身不是画布里的元素，所以没有详情页、没有缩放手柄，也不能被拖动。
 *
 * 编辑态在画布上直接操作：拖动移动、按右下角小方块缩放、轻点打开「更换 / 删除」；
 * 新增按钮由顶栏的「＋」完成。
 */
@Composable
internal fun FreeformCanvas(
    page: ControlPage,
    settings: SettingsStore,
    nav: NavActions,
    onTap: () -> Unit,
    airActive: Boolean,
    onAirActiveChange: (Boolean) -> Unit,
    edit: EditSession?
) {
    val editing = edit != null
    // 拖拽期间只改草稿，松手才写回数据层；外部数据变化（增删、切页）再同步回来
    val draft = remember(page.id) { mutableStateListOf<CanvasChild>() }
    LaunchedEffect(page.freeChildren) {
        if (draft.toList() != page.freeChildren) {
            draft.clear()
            draft.addAll(page.freeChildren)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val areaW = maxWidth
        val areaH = maxHeight
        val areaWPx = with(LocalDensity.current) { areaW.toPx() }.coerceAtLeast(1f)
        val areaHPx = with(LocalDensity.current) { areaH.toPx() }.coerceAtLeast(1f)
        val outer = LocalCanvasRotation.current

        // 编辑态铺一层很淡的点阵，方便判断相对位置；运行态保持纯黑不打扰。
        // 自由画布 1 格 = 画布宽 / 10（网格 1 格 = 自由 2 格线性，画布共 5 网格格 = 10 自由格）。
        if (editing) DotGrid(Modifier.matchParentSize(), areaW / 10f)

        if (draft.isEmpty()) {
            Box(
                Modifier.matchParentSize(),
                contentAlignment = Alignment.Center
            ) {
                // 提示文字跟着画布转正，横屏下不会躺倒
                val rot = -outer
                Box(
                    Modifier
                        .requiredSize(
                            if (rot == 0f) areaW else areaH,
                            if (rot == 0f) areaH else areaW
                        )
                        .graphicsLayer { rotationZ = rot },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "空白画布",
                            color = TextTertiary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (editing) "点顶栏「＋」添加按钮，拖动可自由摆放"
                            else "点顶栏铅笔进入编辑，再点「＋」添加",
                            color = TextTertiary.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        draft.forEachIndexed { index, child ->
            key(index) {
                FreeChild(
                    child = child,
                    areaW = areaW,
                    areaH = areaH,
                    areaWPx = areaWPx,
                    areaHPx = areaHPx,
                    editing = editing,
                    settings = settings,
                    nav = nav,
                    onTap = onTap,
                    airActive = airActive,
                    onAirActiveChange = onAirActiveChange,
                    onChange = { updated ->
                        if (index in draft.indices) {
                            draft[index] = updated
                            settings.setFreeChildren(draft.toList())
                        }
                    },
                    onDetail = { edit?.onDetailFree?.invoke(index) }
                )
            }
        }
    }
}

/** 编辑态的参考点阵：间距 = 自由画布 1 格（[step]），稍亮一些，方便编辑时对齐参考。 */
@Composable
private fun DotGrid(modifier: Modifier, step: Dp) {
    val color = Color.White.copy(alpha = 0.16f)
    Canvas(modifier) {
        val stepPx = step.toPx()
        var y = stepPx / 2f
        while (y < size.height) {
            var x = stepPx / 2f
            while (x < size.width) {
                drawCircle(color = color, radius = 1.6f, center = Offset(x, y))
                x += stepPx
            }
            y += stepPx
        }
    }
}

/**
 * 画布里的一个按钮 / 组件。
 *
 * 外框直接落在画布坐标系里（位置和尺寸都是相对比例），内容反向补偿外层旋转，
 * 横屏下位置与竖屏一一对应、文字与图标保持正立，和其他面板的按键一致。
 */
@Composable
private fun FreeChild(
    child: CanvasChild,
    areaW: Dp,
    areaH: Dp,
    areaWPx: Float,
    areaHPx: Float,
    editing: Boolean,
    settings: SettingsStore,
    nav: NavActions,
    onTap: () -> Unit,
    airActive: Boolean,
    onAirActiveChange: (Boolean) -> Unit,
    onChange: (CanvasChild) -> Unit,
    onDetail: () -> Unit
) {
    val density = LocalDensity.current
    val outer = LocalCanvasRotation.current

    // 显示状态就是「位置 + 尺寸」本身，拖动 / 缩放期间就地更新，松手直接提交。
    // 不用「基准坐标 + 像素偏移」两套值，避免提交后基准还没来得及刷新、松手回跳一帧。
    var curX by remember { mutableFloatStateOf(child.x) }
    var curY by remember { mutableFloatStateOf(child.y) }
    var curW by remember { mutableFloatStateOf(child.w) }
    var curH by remember { mutableFloatStateOf(child.h) }
    var resizing by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }

    // 外部改动（增删、别处修改、切页回来）时同步；自己刚提交的值与 cur 相同，不会重置
    LaunchedEffect(child) {
        if (abs(child.x - curX) > 1e-4f || abs(child.y - curY) > 1e-4f ||
            abs(child.w - curW) > 1e-4f || abs(child.h - curH) > 1e-4f
        ) {
            curX = child.x
            curY = child.y
            curW = child.w
            curH = child.h
        }
    }

    // pointerInput 的 block 只在 key 变化时重建，直接用 child 会捕获旧坐标
    val latestChild by rememberUpdatedState(child)

    val wDp = areaW * curW
    val hDp = areaH * curH
    val leftPx = with(density) { (areaW * (curX - curW / 2f)).toPx() }
    val topPx = with(density) { (areaH * (curY - curH / 2f)).toPx() }
    // 自由画布 1 格的像素宽：网格 1 格 = 自由 2 格线性，画布共 5 网格格 = 10 自由格。
    val cellPx = with(density) { (areaW / 10f).toPx() }.coerceAtLeast(1f)

    // 统一基线：外框跟随画布旋转，内容层 -outer 补偿保持正立。
    // 带滚动条触控板下限是正方形（5×5 格），横屏交换宽高后尺寸不变，滚动条自然在右侧，
    // 不再需要旋转抵消 hack（历史 bug 根源）。编辑/运行态一致。
    val frameRot = 0f
    val innerRot = -outer

    val gesture = if (!editing) Modifier else Modifier.pointerInput(
        child.kind,
        areaWPx,
        areaHPx,
        outer
    ) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            // 基准取「屏幕上当前显示的值」，而不是页面数据：
            // 刚提交完还没重组时数据可能落后一帧，用它算位移会立刻跳一下。
            val baseX = curX
            val baseY = curY
            val baseW = curW
            val baseH = curH
            // 缩放热区取右下角，但不超过按钮的 1/3：小按钮按下去整体都算「拖动」，不会一拖就缩。
            val corner = minOf(20.dp.toPx(), size.width * 0.35f, size.height * 0.35f)
            val resizingThis = down.position.x > size.width - corner &&
                down.position.y > size.height - corner
            // 左上角固定：缩放时向右下扩展
            val left = baseX - baseW / 2f
            val top = baseY - baseH / 2f
            var moved = 0f
            var accX = 0f
            var accY = 0f
            if (resizingThis) resizing = true else dragging = true
            while (true) {
                val ev = awaitPointerEvent()
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) break
                val d = ch.positionChange()
                // 这里的坐标已经是「未旋转的布局坐标」（pointer 会按 graphicsLayer 的变换反算），
                // 画布的 x / y 轴正好对应布局的 x / y，直接用，不能再转一次：
                // 多转 90° 会让横屏下上下拖动变成左右移动。
                val ldx = d.x
                val ldy = d.y
                moved += abs(ldx) + abs(ldy)
                if (resizingThis) {
                    val (minW, minH) = CanvasChild.minSize(latestChild.kind, latestChild.showScroll)
                    accX += ldx / areaWPx
                    accY += ldy / areaHPx
                    val nw = (baseW + accX).coerceIn(minW, (1f - left).coerceAtLeast(minW))
                    val nh = (baseH + accY).coerceIn(minH, (1f - top).coerceAtLeast(minH))
                    curW = nw
                    curH = nh
                    curX = left + nw / 2f
                    curY = top + nh / 2f
                } else {
                    accX += ldx
                    accY += ldy
                    // 边拖边夹在画布内：拖到边缘即停，不会先飞出去再弹回
                    curX = (baseX + accX / areaWPx)
                        .coerceIn(baseW / 2f, 1f - baseW / 2f)
                    curY = (baseY + accY / areaHPx)
                        .coerceIn(baseH / 2f, 1f - baseH / 2f)
                }
                ch.consume()
            }
            val tapped = !resizingThis && moved < 6.dp.toPx()
            resizing = false
            dragging = false
            if (tapped) {
                onDetail()
            } else {
                // 当前显示值就是最终值，直接落库；不会再有第二次位置换算
                onChange(latestChild.copy(x = curX, y = curY, w = curW, h = curH))
            }
        }
    }

    Box(
        Modifier
            .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
            .size(wDp, hDp)
            .zIndex(if (resizing || dragging) 100f else 0f)
            .graphicsLayer { rotationZ = frameRot }
            .then(
                if (editing) {
                    Modifier.border(
                        1.dp,
                        if (resizing) Accent else Accent.copy(alpha = 0.28f),
                        RoundedCornerShape(10.dp)
                    )
                } else Modifier
            )
            .then(gesture),
        contentAlignment = Alignment.Center
    ) {
        // 内容反向补偿外层旋转：外框位置 / 大小不动，图标与文字正立。
        // 所有组件统一走基线：竖屏不交换宽高，横屏 +90° 补偿并交换宽高。
        val contentW = if (innerRot == 0f) wDp else hDp
        val contentH = if (innerRot == 0f) hDp else wDp
        CompositionLocalProvider(LocalCanvasRotation provides outer + frameRot + innerRot) {
            Box(
                Modifier
                    .requiredSize(contentW, contentH)
                    .graphicsLayer { rotationZ = innerRot },
                contentAlignment = Alignment.Center
            ) {
                ChildContent(
                    child = child,
                    w = contentW,
                    h = contentH,
                    unitPx = cellPx,
                    interactive = !editing,
                    settings = settings,
                    nav = nav,
                    onTap = onTap,
                    airActive = airActive,
                    onAirActiveChange = onAirActiveChange,
                    onSplitCommit = { ratio ->
                        onChange(latestChild.copy(split = ratio))
                    }
                )
            }
        }

        // 右下角缩放把手：明确提到最上层，避免被内容层（带 graphicsLayer）盖住
        if (editing) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .zIndex(2f)
                    .padding(2.dp)
                    .size(15.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (resizing) Accent else Accent.copy(alpha = 0.85f))
                    .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(5.dp))
            )
        }
    }
}

/** 子项内容：非触控板组件走共用 [ItemContent]；触控板走共用 [TouchpadGroup]，比例/显隐由本画布持有。 */
@Composable
private fun ChildContent(
    child: CanvasChild,
    w: Dp,
    h: Dp,
    unitPx: Float,
    interactive: Boolean,
    settings: SettingsStore,
    nav: NavActions,
    onTap: () -> Unit,
    airActive: Boolean,
    onAirActiveChange: (Boolean) -> Unit,
    onSplitCommit: (Float) -> Unit
) {
    // 触控板分隔条拖动期间的本地预览值：拖动时逐帧更新、UI 无极跟随，松手才写回数据层。
    // 上一次留空 onPreview 导致拖动中比例不动、只有松手才跳变，看起来像不能连续调节。
    var previewSplit by remember { mutableStateOf<Float?>(null) }
    ItemContent(
        kind = child.kind,
        action = child.action,
        stickKeys = child.stickKeys,
        w = w, h = h,
        interactive = interactive,
        settings = settings,
        nav = nav,
        onTap = onTap,
        touchpad = {
            // 比例约束按「内容层实际宽度像素 ÷ 自由画布 1 格像素」算跨度。
            // 自由画布 1 格 = 画布宽 / 10（网格 1 格 = 自由 2 格）。
            // 横屏内容层交换宽高后，用 child.w（逻辑宽比例）换算会偏，滚动条守不住 1 格、
            // 触控板也守不住 4 格最小宽度；用真实像素算则横竖屏完全一致。
            val density = LocalDensity.current
            val contentWPx = with(density) { w.toPx() }
            val (minRatio, maxRatio) = CanvasChild.padRatioRange(
                contentWPx, unitPx, freeform = true
            )
            val shown = (previewSplit ?: child.split).coerceIn(minRatio, maxRatio)
            TouchpadGroup(
                settings = settings,
                padRatio = shown,
                showScroll = child.showScroll,
                editing = !interactive,
                onTap = onTap,
                airActive = airActive,
                onAirActiveChange = onAirActiveChange,
                minRatio = minRatio, maxRatio = maxRatio,
                onPreview = { previewSplit = it },
                onCommit = { onSplitCommit(it.coerceIn(minRatio, maxRatio)); previewSplit = null },
                onFinish = { previewSplit = null }
            )
        }
    )
}
