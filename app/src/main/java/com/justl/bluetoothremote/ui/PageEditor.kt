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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import com.justl.bluetoothremote.DEFAULT_STICK_KEYS
import com.justl.bluetoothremote.ButtonAction
import com.justl.bluetoothremote.ControlPage
import com.justl.bluetoothremote.ItemKind
import com.justl.bluetoothremote.PageItem
import com.justl.bluetoothremote.PageGrid
import com.justl.bluetoothremote.PickerGroup
import com.justl.bluetoothremote.PressMode
import com.justl.bluetoothremote.SettingsStore
import com.justl.bluetoothremote.ui.theme.*
import kotlin.math.roundToInt

/**
 * 页面面板：切换 / 新建 / 删除页面。
 * 页面以卡片网格平铺，点一下就切过去并收起面板；当前页的操作（恢复默认 / 删除）放在最下方。
 * 布局的编辑（长按拖动、增删按钮）在遥控器界面完成，不在这里。
 */
@Composable
fun PageMenuOverlay(
    settings: SettingsStore,
    onDismiss: () -> Unit
) {
    val pages by settings.pages.collectAsState()
    val activeId by settings.activePageId.collectAsState()
    val page by settings.activePage.collectAsState()
    var showNewDialog by remember { mutableStateOf(false) }

    fun switchTo(id: String) {
        settings.setActivePage(id)
        onDismiss()
    }

    OverlayScaffold(onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            PanelHeader("页面", onDismiss)

            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
            ) {
                // ===== 页面卡片：竖屏 2 列 / 宽屏（横屏）3~4 列，末尾一张「新建」 =====
                val total = pages.size + 1
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cols = when {
                        maxWidth > 720.dp -> 4
                        maxWidth > 520.dp -> 3
                        else -> 2
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (start in 0 until total step cols) {
                            val count = minOf(cols, total - start)
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                for (i in start until start + count) {
                                    val p = pages.getOrNull(i)
                                    if (p == null) {
                                        NewPageCard(Modifier.weight(1f)) { showNewDialog = true }
                                    } else {
                                        PageCard(
                                            page = p,
                                            active = p.id == activeId,
                                            modifier = Modifier.weight(1f)
                                        ) { switchTo(p.id) }
                                    }
                                }
                                repeat(cols - count) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                // ===== 当前页操作 =====
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "当前：${page.name}",
                            color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            pageSummary(page),
                            color = TextTertiary, fontSize = 11.sp
                        )
                    }
                    // 内置页（电脑 / 电视 / 游戏…）永远还原模板；自定义页才是「清空画布」
                    val builtIn = page.preset != ControlPage.Preset.CUSTOM
                    Text(
                        if (builtIn) "恢复默认按键" else "清空画布",
                        color = TextSecondary, fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(BgSurface2)
                            .clickable {
                                if (builtIn) settings.resetPage(page.id)
                                else if (page.freeform) settings.clearFreeChildren()
                                else settings.resetPage(page.id)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                    if (page.preset == ControlPage.Preset.CUSTOM) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "删除", color = DangerRed, fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(BgSurface2)
                                .clickable { settings.deletePage(page.id) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    "点卡片直接切换页面。新建时可选「网格画布」或「自由画布」：" +
                        "后者整页不受 5×10 网格限制，进编辑后点顶栏「＋」自由添加按键和组件，位置、大小随意调。",
                    color = TextTertiary, fontSize = 11.sp, lineHeight = 16.sp
                )
            }
        }

        if (showNewDialog) {
            NewPageDialog(
                onConfirm = { name, fullCanvas ->
                    settings.addPage(name, fullCanvas)
                    showNewDialog = false
                    onDismiss()
                },
                onDismiss = { showNewDialog = false }
            )
        }
    }
}

/** 页面卡片：名称 + 元素统计 + 当前页标记。 */
@Composable
private fun PageCard(
    page: ControlPage,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .height(78.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Accent.copy(alpha = 0.14f) else BgSurface2)
            .border(
                1.dp,
                if (active) Accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.05f),
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                page.name,
                color = if (active) Accent else TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (active) {
                Icon(AppIcons.Check, null, tint = Accent, modifier = Modifier.size(14.dp))
            }
        }
        Text(
            pageSummary(page),
            color = TextTertiary,
            fontSize = 10.sp
        )
    }
}

/** 新建页面入口，与页面卡片同尺寸。 */
@Composable
private fun NewPageCard(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .height(78.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(BgSurface2.copy(alpha = 0.45f))
            .border(1.dp, Accent.copy(alpha = 0.30f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Add, null, tint = Accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(4.dp))
        Text("新建页面", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

// ==================== 功能 / 组件选择 ====================

/**
 * 功能选择面板。
 *
 * 左侧是始终可见的分类栏，右侧只放当前分类的键帽；顶部可以搜索，
 * 键名、功能、组合键都能直接命中，不用记分类也不用横向翻页。
 */
@Composable
fun ActionPickerOverlay(
    title: String,
    current: ButtonAction?,
    showWidgets: Boolean,
    // 添加场景才开批量：多选一批按键后一次性落座
    multiSelectable: Boolean = false,
    onPickAction: (String) -> Unit,
    onPickActions: (List<String>) -> Unit = {},
    onPickWidget: (ItemKind) -> Unit,
    onDismiss: () -> Unit
) {
    var help by remember { mutableStateOf<HelpInfo?>(null) }
    // 添加模式：长按按键 / 组件打开详情页，底部按钮为「添加」；点按一律直接添加
    var detailAction by remember { mutableStateOf<ButtonAction?>(null) }
    var detailKind by remember { mutableStateOf<ItemKind?>(null) }
    val addingMode = current == null
    var query by remember { mutableStateOf("") }
    // 批量添加：多选态 + 已选按键（按点选顺序，同一按键只留一次）
    var multi by remember { mutableStateOf(false) }
    val multiOn = multi && multiSelectable
    val picked = remember { mutableStateListOf<String>() }
    val togglePick: (String) -> Unit = { id -> if (!picked.remove(id)) picked.add(id) }

    val widgetTab = "组件"
    val allTab = "全部"
    // 第一栏固定「全部」，默认选中，一次看到所有按键，不用逐分类翻找
    val tabs = remember(showWidgets, multiOn) {
        buildList {
            add(allTab)
            if (showWidgets && !multiOn) add(widgetTab)
            ButtonAction.PICKER_GROUPS.forEach { add(it.title) }
        }
    }
    var tab by remember(showWidgets) { mutableStateOf(allTab) }

    // 搜索按分类顺序展开（常用在前），同一条目只出现一次
    val allActions = remember {
        buildList {
            ButtonAction.PICKER_GROUPS.forEach { addAll(it.actions) }
            addAll(ButtonAction.entries)
        }.distinct()
    }
    // 所有按键一律点按直接添加 / 选中，不再先弹详情页；多选态下点按改为勾选
    val pickOrDetail: (String) -> Unit = { id -> if (multiOn) togglePick(id) else onPickAction(id) }
    // 添加模式：长按按键打开统一详情页（底部「添加」按钮）；更换/编辑模式长按看说明。
    val longPressAction: (ButtonAction) -> Unit = { a ->
        when {
            multiOn -> togglePick(a.id)
            addingMode -> detailAction = a
            else -> help = actionHelp(a)
        }
    }
    // 组件长按：添加模式打开组件详情页；更换/编辑模式看说明
    val longPressWidget: (ItemKind) -> Unit = { k ->
        if (addingMode) detailKind = k else help = widgetHelp(k, k.label)
    }
    val results = remember(query) {
        val q = query.trim()
        if (q.isEmpty()) emptyList()
        else allActions.filter {
            it.label.contains(q, true) || it.hint.contains(q, true) ||
                it.keyFace.contains(q, true) || it.id.contains(q, true) ||
                it.name.contains(q, true)
        }
    }
    val searching = query.isNotBlank()
    // 当前视图里可勾选的按键（多选态的「全选」按这里来）
    val visibleActions: List<ButtonAction> = when {
        searching -> results
        tab == allTab -> allActions
        tab == widgetTab -> emptyList()
        else -> ButtonAction.PICKER_GROUPS.firstOrNull { it.title == tab }?.actions.orEmpty()
    }
    val allPicked = visibleActions.isNotEmpty() && visibleActions.all { it.id in picked }

    // 置顶：设置页里本弹窗声明在滚动 Column 之前，不加 zIndex 会被后绘制的设置内容盖住。
    Box(Modifier.fillMaxSize().zIndex(50f)) {
        // 横屏：搜索框并入标题行 + 基础列数从 4 提到 7，减少纵向滚动、提高页面利用率。
        // 用设备方向判定（而非宽度阈值）：手机横屏可用宽度常不到 600dp，按宽度判断会漏判。
        val wide = LocalConfiguration.current.run { screenWidthDp > screenHeightDp }
        val baseCols = if (wide) 7 else 4
        OverlayScaffold(onDismiss) {
            Column(Modifier.fillMaxWidth()) {
                PanelHeader(
                    title = title,
                    onDismiss = onDismiss,
                    // 横屏：搜索框挤进标题行，位于「添加按钮」与「批量添加」之间，
                    // 省下一整行高度给按键网格；竖屏保持搜索框独占一行。
                    center = if (wide) { { SearchField(query) { query = it } } } else null,
                    trailing = if (multiSelectable) {
                        {
                            BatchToggle(active = multiOn) {
                                val next = !multiOn
                                multi = next
                                picked.clear()
                                if (next && tab == widgetTab) tab = allTab
                            }
                        }
                    } else null
                )

                // 搜索框：竖屏整行铺满；横屏已移入标题行
                if (!wide) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        SearchField(query) { query = it }
                        Spacer(Modifier.height(8.dp))
                    }
                }

                // 分类：顶部横向标签，一眼看全、左右滑动，不再挤占按键区宽度
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tabs.forEach { name ->
                        CategoryTab(
                            label = name,
                            selected = !searching && name == tab
                        ) {
                            query = ""
                            tab = name
                        }
                    }
                }
                Spacer(Modifier.height(7.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.05f))
                )

                // 按键区：占满整宽，滚动
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    when {
                        searching -> {
                            if (results.isEmpty()) {
                                EmptySearch(query)
                            } else {
                                Text(
                                    "找到 ${results.size} 个按键",
                                    color = TextTertiary,
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.height(7.dp))
                                ActionGrid(
                                    group = PickerGroup("", results, cols = 3),
                                    current = current,
                                    showHint = true,
                                    picked = if (multiOn) picked else null,
                                    baseCols = baseCols,
                                    onPick = pickOrDetail,
                                    onHelp = longPressAction
                                )
                            }
                        }

                        tab == allTab -> {
                            // 「全部」同时展示组件与所有按键，新增组件不必先切到「组件」分类
                            if (showWidgets && !multiOn) {
                                WidgetGrid(
                                    onPick = onPickWidget,
                                    onHelp = longPressWidget
                                )
                                Spacer(Modifier.height(14.dp))
                            }
                            Text(
                                "全部按键 · ${allActions.size} 个",
                                color = TextTertiary,
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.height(7.dp))
                            ActionGrid(
                                group = PickerGroup("", allActions, cols = 3),
                                current = current,
                                picked = if (multiOn) picked else null,
                                baseCols = baseCols,
                                onPick = pickOrDetail,
                                onHelp = longPressAction
                            )
                        }

                        tab == widgetTab -> WidgetGrid(
                            onPick = onPickWidget,
                            onHelp = longPressWidget
                        )

                        else -> {
                            val group = ButtonAction.PICKER_GROUPS.firstOrNull { it.title == tab }
                            if (group != null) {
                                ActionGrid(
                                    group = group,
                                    current = current,
                                    picked = if (multiOn) picked else null,
                                    baseCols = baseCols,
                                    onPick = pickOrDetail,
                                    onHelp = longPressAction
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        when {
                            multiOn -> "点按勾选，可跨分类累积；再点一次取消"
                            addingMode -> "点按直接添加 · 长按查看按钮详情"
                            else -> "点按更换为此功能 · 长按看说明"
                        },
                        color = TextTertiary, fontSize = 11.sp
                    )
                }

                if (multiOn) {
                    BatchBar(
                        count = picked.size,
                        allPicked = allPicked,
                        canSelectAll = visibleActions.isNotEmpty(),
                        onToggleAll = {
                            if (allPicked) {
                                picked.removeAll(visibleActions.map { it.id }.toSet())
                            } else {
                                visibleActions.forEach { if (it.id !in picked) picked.add(it.id) }
                            }
                        },
                        onClear = { picked.clear() },
                        onConfirm = {
                            if (picked.isNotEmpty()) onPickActions(picked.toList())
                        }
                    )
                }
            }
        }

        help?.let { info -> HelpOverlay(info) { help = null } }

        // 添加模式：长按按键 → 与编辑页相同的详情页，底部按钮改为「添加」
        detailAction?.let { act ->
            val tempItem = PageItem(
                id = "pending_${act.id}",
                kind = ItemKind.KEY,
                action = act,
                cx = 0.5f, cy = 0.5f,
                w = PageGrid.CELL_W, h = PageGrid.CELL_H
            )
            ItemDetailOverlay(
                item = tempItem,
                onReplace = {},
                onRemove = {
                    onPickAction(act.id)
                    detailAction = null
                },
                onDismiss = { detailAction = null },
                primaryIsAdd = true
            )
        }

        // 添加模式：长按组件 → 组件详情页，底部「＋ 添加」直接添加
        detailKind?.let { kind ->
            val (cols, rows) = ItemKind.defaultCells(kind)
            val tempItem = PageItem(
                id = "pending_${kind.key}",
                kind = kind,
                action = null,
                cx = 0.5f, cy = 0.5f,
                w = cols * PageGrid.CELL_W, h = rows * PageGrid.CELL_H
            )
            ItemDetailOverlay(
                item = tempItem,
                onReplace = {},
                onRemove = {
                    onPickWidget(kind)
                    detailKind = null
                },
                onDismiss = { detailKind = null },
                primaryIsAdd = true
            )
        }
    }
}

/** 顶部分类标签：选中实心主色，未选中描边，横向滑动一次看全。 */
@Composable
private fun CategoryTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) BgBase else TextSecondary,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Accent else BgSurface2)
            .border(
                1.dp,
                if (selected) Accent else Color.White.copy(alpha = 0.07f),
                RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    )
}

/** 搜索框：输入即时过滤，右侧「✕」一键清空。 */
@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = TextPrimary, fontSize = 13.sp),
        cursorBrush = SolidColor(Accent),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(BgSurface2)
                    .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text("搜索按键 / 组合键", color = TextTertiary, fontSize = 12.sp)
                    }
                    inner()
                }
                if (value.isNotEmpty()) {
                    Text(
                        "✕",
                        color = TextTertiary,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clickable { onValueChange("") }
                            .padding(7.dp)
                    )
                }
            }
        }
    )
}

/** 搜索无结果。 */
@Composable
private fun EmptySearch(query: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("没有找到「$query」", color = TextSecondary, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            "可以试试键名（F5）、功能（复制）或组合键（Ctrl）",
            color = TextTertiary, fontSize = 11.sp, textAlign = TextAlign.Center
        )
    }
}

/** 当前分类的按键网格：标题 + 数量，下面按 cols 平铺。 */
@Composable
private fun ActionGrid(
    group: PickerGroup,
    current: ButtonAction?,
    showHint: Boolean = false,
    picked: List<String>? = null,
    // 横屏弹窗更宽：基础列数增大，减少纵向滚动、提高屏幕利用率
    baseCols: Int = 4,
    onPick: (String) -> Unit,
    onHelp: (ButtonAction) -> Unit
) {
    if (group.title.isNotBlank()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(group.title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            Text("${group.actions.size} 个", color = TextTertiary, fontSize = 10.sp)
        }
        Spacer(Modifier.height(8.dp))
    }

    val gap = if (group.compact) 6.dp else 8.dp
    // 普通分组按可用宽度取列数（竖屏 4、横屏更多）；compact 分组保留自身列数
    val gridCols = if (group.compact) group.cols else baseCols
    // 「键盘区」按 字母 / 数字 / 符号 分小节，合并后仍然好找
    if (group.title == "键盘区") {
        val sections = listOf(
            "字母" to group.actions.filter { it.id.startsWith("key_") },
            "数字" to group.actions.filter { it.id.startsWith("num_") },
            "符号" to group.actions.filter {
                !it.id.startsWith("key_") && !it.id.startsWith("num_")
            }
        )
        sections.forEach { (label, actions) ->
            if (actions.isEmpty()) return@forEach
            Text("— $label —", color = TextTertiary, fontSize = 11.sp,
                modifier = Modifier.padding(vertical = 4.dp))
            actions.chunked(gridCols).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { a ->
                        ActionChip(
                            action = a, active = a == current, compact = group.compact,
                            subtitle = if (showHint) a.hint.ifBlank { a.keyFace } else "",
                            checkIndex = picked?.indexOf(a.id)?.takeIf { it >= 0 }?.plus(1),
                            modifier = Modifier.weight(1f),
                            onLongClick = { onHelp(a) }
                        ) { onPick(a.id) }
                    }
                    if (row.size < gridCols) Spacer(Modifier.weight((gridCols - row.size).toFloat()))
                }
                Spacer(Modifier.height(5.dp))
            }
        }
        return
    }
    group.actions.chunked(gridCols).forEach { row ->
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            row.forEach { a ->
                ActionChip(
                    action = a,
                    active = a == current,
                    compact = group.compact,
                    subtitle = if (showHint) a.hint.ifBlank { a.keyFace } else "",
                    checkIndex = picked?.indexOf(a.id)?.takeIf { it >= 0 }?.plus(1),
                    modifier = Modifier.weight(1f),
                    onLongClick = { onHelp(a) }
                ) { onPick(a.id) }
            }
            if (row.size < gridCols) {
                Spacer(Modifier.weight((gridCols - row.size).toFloat()))
            }
        }
        Spacer(Modifier.height(if (group.compact) 5.dp else 7.dp))
    }
}

/** 组件分类：方向键盘 / 摇杆 / 触控板（音量已改为独立按键，从功能键库添加）。 */
@Composable
private fun WidgetGrid(
    onPick: (ItemKind) -> Unit,
    onHelp: (ItemKind) -> Unit
) {
    Text("组件", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
    // 自由画布是页面类型，不在这里
    val widgets = buildList {
        add(ItemKind.JOYSTICK to "左摇杆")
        add(ItemKind.JOYSTICK_R to "右摇杆")
        add(ItemKind.STICK_DIR to "按键摇杆")
        add(ItemKind.DPAD to "方向键盘")
        add(ItemKind.DPAD_HAT to "十字键盘")
        add(ItemKind.TOUCHPAD to "触控板")
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        widgets.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (kind, label) ->
                    WidgetChip(
                        label, kind, Modifier.weight(1f),
                        onClick = onPick,
                        onLongClick = { onHelp(kind) }
                    )
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text(
        "点按卡片直接添加，长按查看组件详情；同类组件每页只放一个，会自动找空位落座。" +
            "想做整页自由布局，新建页面时选「自由画布」。",
        color = TextTertiary, fontSize = 11.sp, lineHeight = 16.sp
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WidgetChip(
    label: String,
    kind: ItemKind,
    modifier: Modifier,
    onClick: (ItemKind) -> Unit,
    onLongClick: () -> Unit = {}
) {
    Column(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(BgSurface2)
            .border(1.dp, Accent.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = { onClick(kind) },
                onLongClick = onLongClick
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(label, color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text("组件", color = TextTertiary, fontSize = 9.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActionChip(
    action: ButtonAction,
    active: Boolean,
    compact: Boolean = false,
    subtitle: String = "",
    checkIndex: Int? = null,
    modifier: Modifier,
    onLongClick: () -> Unit,
    onClick: () -> Unit
) {
    val icon: ImageVector? = actionIcon(action.icon)
    // 符号键 / 键名键以 keyFace 为主，其余用功能名
    val face = action.keyFace.ifBlank { actionGlyph(action) }
    Box(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(if (compact) 44.dp else 58.dp)
                .clip(RoundedCornerShape(if (compact) 9.dp else 11.dp))
                .background(
                    if (checkIndex != null) Accent.copy(alpha = 0.22f)
                    else if (active) Accent.copy(alpha = 0.16f) else BgSurface2
                )
                .border(
                    if (checkIndex != null) 1.5.dp else 1.dp,
                    if (checkIndex != null || active) Accent else Color.White.copy(alpha = 0.05f),
                    RoundedCornerShape(if (compact) 9.dp else 11.dp)
                )
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick
                )
                .padding(horizontal = 2.dp, vertical = if (compact) 4.dp else 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, null, tint = Accent, modifier = Modifier.size(if (compact) 15.dp else 17.dp))
            }
            Text(
                face,
                color = Accent,
                fontSize = if (compact) 15.sp else 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            // 普通键帽补一行说明：分类里是功能名，搜索结果是组合键 / 键名
            val sub = subtitle.ifBlank { if (action.label != face) action.label else "" }
            if (!compact && sub.isNotBlank() && sub != face) {
                Spacer(Modifier.height(2.dp))
                Text(
                    sub,
                    color = TextSecondary,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        // 多选态：右上角显示点选顺序，一眼看出会添加几个、按什么顺序落座
        if (checkIndex != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) {
                PickBadge(checkIndex)
            }
        }
    }
}

/**
 * 多选序号徽标。
 *
 * 不用 Text 叠在圆上：文字行盒里 ascent / descent 的留白并不对称，短数字会被顶得偏上。
 * 这里手绘圆 + 原生文本，按字形实际外框（getTextBounds）对圆心居中，几位数都一样正。
 */
@Composable
private fun PickBadge(index: Int) {
    val density = LocalDensity.current
    val paint = remember(density) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER
            // 用 dp 而非 sp：徽标是图形元素，跟随系统字体放大会撑出圆圈
            textSize = with(density) { 9.dp.toPx() }
            typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT,
                android.graphics.Typeface.BOLD
            )
        }
    }
    val text = index.toString()
    Canvas(Modifier.size(16.dp)) {
        drawCircle(Accent)
        paint.color = BgBase.toArgb()
        drawIntoCanvas { canvas ->
            val bounds = android.graphics.Rect()
            paint.getTextBounds(text, 0, text.length, bounds)
            // getTextBounds 以基线为原点：让字形外框中心落在圆心上
            canvas.nativeCanvas.drawText(
                text,
                size.width / 2f,
                size.height / 2f - bounds.exactCenterY(),
                paint
            )
        }
    }
}

// ==================== 公共外壳 ====================

/** 长按查看的说明内容。 */
private data class HelpInfo(
    val title: String,
    val subtitle: String,
    val body: String,
    val press: String = ""
)

private fun actionHelp(a: ButtonAction) = HelpInfo(
    title = a.label,
    subtitle = actionGroup(a),
    body = actionDescription(a),
    press = actionPressText(a)
)

private fun widgetHelp(kind: ItemKind, title: String) = HelpInfo(
    title = title,
    subtitle = "组件",
    body = widgetDescription(kind)
)

/** 说明浮层：盖在选择面板上，点空白或「知道了」关闭。 */
@Composable
private fun HelpOverlay(info: HelpInfo, onDismiss: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(10f)
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .padding(horizontal = 26.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(BgSurface)
                .border(1.dp, Accent.copy(alpha = 0.3f), RoundedCornerShape(18.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {}
                .padding(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    info.title,
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(info.subtitle, color = TextTertiary, fontSize = 10.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text(info.body, color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
            if (info.press.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text("触发方式 · ${info.press}", color = TextTertiary, fontSize = 11.sp)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "知道了",
                color = BgBase,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Accent)
                    .clickable(onClick = onDismiss)
                    .padding(vertical = 9.dp)
            )
        }
    }
}

@Composable
private fun OverlayScaffold(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.66f))
                .clickable { onDismiss() }
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.Center
        ) {
            // 横屏弹窗放宽容限：宽度上限放宽到 900dp，配合 ActionGrid 的 7 列布局，
            // 充分利用横屏横向空间，减少纵向滚动。
            Column(
                Modifier
                    .padding(12.dp)
                    .widthIn(max = if (maxWidth > 600.dp) 900.dp else 560.dp)
                    .fillMaxWidth()
                    .heightIn(max = (maxHeight - 24.dp).coerceAtLeast(200.dp))
                    .clip(RoundedCornerShape(20.dp))
                    .background(BgSurface)
                    .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(20.dp))
            ) {
                content()
            }
        }
    }
}

@Composable
private fun PanelHeader(
    title: String,
    onDismiss: () -> Unit,
    // 横屏下把搜索框放进标题行：标题 → center → 批量添加 → 关闭
    center: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (center != null) {
            Spacer(Modifier.width(14.dp))
            Box(Modifier.weight(1f)) { center() }
            Spacer(Modifier.width(10.dp))
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (trailing != null) {
            trailing()
            Spacer(Modifier.width(6.dp))
        }
        Text(
            "关闭", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { onDismiss() }
                .padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

/** 标题栏右侧的「批量添加 / 退出多选」开关。 */
@Composable
private fun BatchToggle(active: Boolean, onClick: () -> Unit) {
    Text(
        if (active) "退出多选" else "批量添加",
        color = if (active) BgBase else Accent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Accent else Accent.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    )
}

/** 多选态底部操作栏：已选数量、全选 / 清空、一次添加。 */
@Composable
private fun BatchBar(
    count: Int,
    allPicked: Boolean,
    canSelectAll: Boolean,
    onToggleAll: () -> Unit,
    onClear: () -> Unit,
    onConfirm: () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.05f))
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "已选 $count 个",
                color = if (count > 0) Accent else TextTertiary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
            if (canSelectAll) {
                Spacer(Modifier.width(6.dp))
                Text(
                    if (allPicked) "取消全选" else "全选",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleAll)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            if (count > 0) {
                Text(
                    "清空",
                    color = TextTertiary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClear)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            DetailButton(
                label = "添加 $count 个",
                color = if (count > 0) Accent else TextTertiary,
                modifier = Modifier.width(104.dp),
                onClick = onConfirm
            )
        }
    }
}

/** 页面摘要：自由画布统计画布里的按钮，网格画布页统计按键与组件。 */
private fun pageSummary(page: ControlPage): String = if (page.freeform) {
    "自由画布 · ${page.freeChildren.size} 个按钮"
} else {
    "${page.items.count { it.kind == ItemKind.KEY }} 键 · " +
        "${page.items.count { it.kind != ItemKind.KEY }} 组件"
}

@Composable
private fun NewPageDialog(
    onConfirm: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    // false = 5×10 网格画布；true = 自由画布（整页自由摆放，不受网格限制）
    var fullCanvas by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BgSurface,
        title = { Text("新建页面", color = TextPrimary) },
        text = {
            Column {
                Text("新建一张空白页，不复制当前页面。", color = TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    // 页面名在顶栏只有一个按钮宽，超过 4 个字会被省略号截断
                    onValueChange = { name = it.take(4) },
                    label = { Text("页面名称（最多 4 个字）", fontSize = 12.sp) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = TextPrimary)
                )
                Spacer(Modifier.height(12.dp))
                Text("页面类型", color = TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageTypeCard(
                        title = "网格画布",
                        desc = "5×10 网格\n自动对齐",
                        selected = !fullCanvas,
                        modifier = Modifier.weight(1f)
                    ) { fullCanvas = false }
                    PageTypeCard(
                        title = "自由画布",
                        desc = "整页自由摆放\n不受网格限制",
                        selected = fullCanvas,
                        modifier = Modifier.weight(1f)
                    ) { fullCanvas = true }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (fullCanvas) "创建后进编辑，点顶栏「＋」添加按钮，可自由拖到任意位置、随意改大小。"
                    else "创建后进编辑，点顶栏「＋」添加按键和组件，自动吸附网格。",
                    color = TextTertiary, fontSize = 11.sp, lineHeight = 15.sp
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onConfirm(name.trim(), fullCanvas) }) {
                Text("创建", color = Accent)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("取消", color = TextSecondary) }
        }
    )
}

/** 新建页面的类型卡片：选中描边高亮。 */
@Composable
private fun PageTypeCard(
    title: String,
    desc: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Accent.copy(alpha = 0.13f) else BgSurface2)
            .border(
                1.dp,
                if (selected) Accent.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.06f),
                RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Text(
            title,
            color = if (selected) Accent else TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(3.dp))
        Text(desc, color = TextTertiary, fontSize = 10.sp, lineHeight = 14.sp)
    }
}

// ==================== 详情说明 ====================

/** 元素详情：这个按钮到底做什么、怎么触发、走哪条 HID 通道。 */
@Composable
internal fun ItemDetailOverlay(
    item: PageItem,
    onReplace: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
    /** 底部主按钮文案：编辑详情=「移除」，添加页=「添加」。 */
    primaryLabel: String = "移除",
    primaryIsAdd: Boolean = false,
    /** 必备组件：不显示更换/移除，只提示不可删除。 */
    pinned: Boolean = false,
    /** 自由画布：页面不受网格约束，底部提示换一种说法。 */
    freeLayout: Boolean = false,
    /** 按键摇杆：编辑四个方向绑定的按键（dir：0 上 / 1 左 / 2 下 / 3 右）。 */
    onEditStickKey: ((Int) -> Unit)? = null,
    /** 触控板：切换右侧滚动条显隐；回调参数是切换后的目标值。非触控板为 null。 */
    onToggleScroll: ((Boolean) -> Unit)? = null
) {
    val action = item.action
    OverlayScaffold(onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            PanelHeader(if (action != null) "按钮详情" else "组件详情", onDismiss)
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val icon = action?.let { actionIcon(it.icon) }
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Accent.copy(alpha = 0.14f))
                            .border(1.dp, Accent.copy(alpha = 0.3f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (icon != null) {
                            Icon(icon, null, tint = Accent, modifier = Modifier.size(22.dp))
                        } else if (action != null) {
                            Text(
                                actionGlyph(action), color = Accent,
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            Icon(AppIcons.Dashboard, null, tint = Accent, modifier = Modifier.size(22.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            action?.label ?: item.kind.label,
                            color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (action != null) actionGroup(action) else "组件",
                            color = TextTertiary, fontSize = 11.sp
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    if (action != null) actionDescription(action) else widgetDescription(item.kind, freeLayout),
                    color = TextSecondary, fontSize = 13.sp, lineHeight = 20.sp
                )

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoChip(
                        if (action != null) actionPressText(action) else "拖动可移动"
                    )
                    InfoChip(
                        if (action != null) actionChannel(action)
                        else if (freeLayout) "${(item.w * 100).roundToInt()}% × ${(item.h * 100).roundToInt()}%"
                        else "${colsOf(item.w)}×${rowsOf(item.h)} 格"
                    )
                }

                if (item.kind == ItemKind.STICK_DIR && onEditStickKey != null) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "四向按键（默认 W / A / S / D）",
                        color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val dirNames = listOf("上", "左", "下", "右")
                        dirNames.forEachIndexed { dir, name ->
                            val code = item.stickKeys.getOrElse(dir) { DEFAULT_STICK_KEYS[dir] }
                            DetailButton(
                                "$name ${stickKeyLabel(code)}",
                                // 不能用 BgSurface2：深灰文字 + 深灰底几乎看不见。
                                // 方向键是可点击的配置项，必须用强调色才读得出来。
                                Accent,
                                Modifier.weight(1f)
                            ) { onEditStickKey(dir) }
                        }
                    }
                }

                // 触控板：右侧滚动条显隐开关。关闭后整块都是触控板。
                if (item.kind == ItemKind.TOUCHPAD && onToggleScroll != null) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(BgSurface2)
                            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                            .clickable { onToggleScroll(!item.showScroll) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("右侧滚动条", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (item.showScroll) "开：右侧滑动滚动页面，拖动分隔线可调宽度"
                                else "关：整块都是触控板，不显示滚动条",
                                color = TextTertiary, fontSize = 11.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = item.showScroll,
                            onCheckedChange = { onToggleScroll(it) }
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                if (pinned) {
                    Text(
                        "必备组件 · 不可删除或替换（编辑 / 页面 / 设备 / 设置 / 状态）",
                        color = TextTertiary, fontSize = 12.sp
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (primaryIsAdd) {
                            // 添加页：单一「添加」按钮，点了就添加该按键并关闭
                            DetailButton("＋ 添加", Accent, Modifier.fillMaxWidth(), onRemove)
                        } else {
                            if (action != null) {
                                DetailButton("更换功能", Accent, Modifier.weight(1f), onReplace)
                            }
                            DetailButton(primaryLabel, DangerRed, Modifier.weight(1f), onRemove)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    when {
                        freeLayout -> "提示：编辑态直接拖动按钮即可换位置，按住右下角小方块可改大小；" +
                            "方向键盘 / 十字键盘 / 摇杆、触控板会保留最小尺寸。" +
                            "轻点按钮可再次打开本说明，点顶栏「＋」继续添加。"
                        else -> "提示：编辑态直接拖动按钮即可换位置（长按也能拿起），拖动右下角标记可改大小——" +
                            "方向键盘 / 十字键盘 / 摇杆等比缩放，普通按键可拉成任意宽高；" +
                            "移动和缩放都会自动对齐网格，轻点元素可再次打开本说明。"
                    },
                    color = TextTertiary, fontSize = 11.sp, lineHeight = 16.sp
                )
            }
        }
    }
}

/** 按键摇杆方向键的显示名：优先用键面文字（W / ↑ / F5），找不到时显示十六进制码。 */
internal fun stickKeyLabel(code: Int): String {
    val a = ButtonAction.entries.firstOrNull { it.hidKey == code && it.mod == 0 }
    val face = a?.keyFace?.ifBlank { a.label } ?: ""
    return face.ifBlank { "0x%02X".format(code) }
}

@Composable
private fun InfoChip(label: String) {
    Text(
        label,
        color = Accent.copy(alpha = 0.9f),
        fontSize = 11.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Accent.copy(alpha = 0.10f))
            .border(1.dp, Accent.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp)
    )
}

@Composable
private fun DetailButton(label: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(42.dp)
            .clip(RoundedCornerShape(12.dp))
            // 底色和边框都比旧版更实一点：详情页里这些按钮是可点的配置项，
            // 之前 12% 底 + 35% 边在深色面板上几乎糊成一片。
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 功能所属分组，用于详情页的副标题。 */
private fun actionGroup(a: ButtonAction): String =
    ButtonAction.PICKER_GROUPS.firstOrNull { it.title != "常用" && it.actions.contains(a) }?.title
        ?: ButtonAction.PICKER_GROUPS.firstOrNull { it.actions.contains(a) }?.title
        ?: "其他"

/** 触发方式。独立左键按钮与常规 CLICK 不同，特判说明。 */
private fun actionPressText(a: ButtonAction): String = when {
    a == ButtonAction.LEFT_CLICK -> "轻点单击 · 长按按住拖动"
    a.press == PressMode.REPEAT -> "按住连续触发"
    a.press == PressMode.HOLD -> "按住保持按下"
    else -> "单击触发一次"
}

/** 发送通道，帮助用户判断会不会被目标设备识别。 */
private fun actionChannel(a: ButtonAction): String {
    if (a.triggerIndex >= 0 || a.padBit >= 0) return "手柄通道"
    return when (a) {
        ButtonAction.ANDROID_BACK, ButtonAction.ANDROID_HOME, ButtonAction.ANDROID_TASKS,
        ButtonAction.VOL_UP, ButtonAction.MUTE, ButtonAction.VOL_DOWN,
        ButtonAction.PLAY_PAUSE, ButtonAction.PREV_TRACK, ButtonAction.NEXT_TRACK,
        ButtonAction.STOP ->
            "消费者控制通道"

        ButtonAction.SHORTCUTS, ButtonAction.KEYBOARD -> "仅本机操作"
        ButtonAction.SWITCH_WIN, ButtonAction.DESKTOP, ButtonAction.BACK,
        ButtonAction.FORWARD, ButtonAction.START ->
            "键盘组合键"
        else -> if (a.mod != 0) "键盘组合键" else "键盘通道"
    }
}

/** 每个功能的实际作用，写清楚"按下去会发生什么"。 */
private fun actionDescription(a: ButtonAction): String = when (a) {
    ButtonAction.ESC -> "发送 Esc 键：退出全屏、关闭弹窗、取消当前操作。"
    ButtonAction.F11 -> "发送 F11：在浏览器和资源管理器中切换全屏显示。"
    ButtonAction.F5 -> "发送 F5：刷新网页，或在 PowerPoint 中开始放映。"
    ButtonAction.TAB -> "发送 Tab：在输入框与可点击控件之间切换焦点。"
    ButtonAction.ENTER -> "发送回车键：确认输入、打开选中项、PPT 下一张。"
    ButtonAction.SPACE -> "发送空格：翻页，或在多数播放器中播放 / 暂停。"
    ButtonAction.BACKSPACE -> "发送退格并保持按住：连续删除光标前一个字符。"
    ButtonAction.DEL -> "发送 Delete 并保持按住：连续删除光标后的内容。"
    ButtonAction.PAGE_UP -> "发送 PageUp：演示文稿回到上一张幻灯片。"
    ButtonAction.PAGE_DOWN -> "发送 PageDown：演示文稿翻到下一张幻灯片。"
    ButtonAction.BLACK_SCREEN -> "发送 B 键：PowerPoint 放映时切换黑屏 / 恢复。"
    ButtonAction.PLAY_PAUSE -> "发送播放 / 暂停媒体键，控制音乐和视频。"
    ButtonAction.PREV_TRACK -> "发送上一曲媒体键。"
    ButtonAction.NEXT_TRACK -> "发送下一曲媒体键。"
    ButtonAction.VOL_UP -> "发送音量加，按住会连续调大。"
    ButtonAction.MUTE -> "发送静音键：切换目标设备的静音状态。"
    ButtonAction.VOL_DOWN -> "发送音量减，按住会连续调小。"
    ButtonAction.SWITCH_WIN -> "发送 Alt+Tab：在打开的应用窗口之间切换。"
    ButtonAction.DESKTOP -> "发送 Win+D：显示桌面，再次按下恢复窗口。"
    ButtonAction.BACK -> "发送 Alt+←：浏览器、资源管理器后退一步。"
    ButtonAction.START -> "发送 Win 键：打开开始菜单。"
    ButtonAction.ANDROID_BACK -> "发送安卓返回键（AC Back）：返回上一级，适合遥控电视、盒子。"
    ButtonAction.ANDROID_HOME -> "发送安卓主页键（AC Home）：直接回到主屏幕。"
    ButtonAction.ANDROID_TASKS -> "发送安卓最近任务（Alt+Tab）：打开后台多任务 / 最近应用列表，适合遥控电视、盒子。"
    ButtonAction.ANDROID_POWER ->
        "发送电源键（Consumer Control 0x30）：Windows 上为电源 / 睡眠；安卓映射为电源键（锁屏 / 唤醒），" +
            "部分系统出于安全会忽略外接设备的电源键。"
    ButtonAction.ANDROID_MENU -> "发送菜单键（HID 0x65）：安卓为 KEYCODE_MENU，Windows 上弹出右键菜单。"
    ButtonAction.LEFT_CLICK -> "发送鼠标左键：轻点一次即单击，用于选中、打开、点击。在触控板或飞鼠上长按到振动后滑动，即为按住左键拖动，可拖放文件、框选内容，松手即取消。"
    ButtonAction.MIDDLE_CLICK -> "发送鼠标中键单击，常用于关闭标签页、打开新窗口。"
    ButtonAction.RIGHT_CLICK -> "发送鼠标右键单击，弹出上下文菜单。在触控板或飞鼠上长按到振动后不动松手，即为右键单击。"
    ButtonAction.SCROLL_UP -> "鼠标滚轮向上滚动，按住会持续滚动。"
    ButtonAction.SCROLL_DOWN -> "鼠标滚轮向下滚动，按住会持续滚动。"
    ButtonAction.SHORTCUTS -> "打开 App 内的快捷键面板，不会向电脑发送任何按键。"
    ButtonAction.KEYBOARD -> "打开 App 内的悬浮键盘，不会向电脑发送任何按键。"
    ButtonAction.STOP -> "发送停止媒体键：停止当前播放。"
    ButtonAction.FORWARD -> "发送 Alt+→：浏览器、资源管理器前进一步。"
    ButtonAction.INSERT -> "发送 Insert：切换插入 / 覆盖输入模式。"
    ButtonAction.HOME_KEY -> "发送 Home：回到行首或列表顶部。"
    ButtonAction.END_KEY -> "发送 End：跳到行尾或列表底部。"
    ButtonAction.ARROW_UP -> "发送 ↑：光标上移一行、列表上移一项。"
    ButtonAction.ARROW_DOWN -> "发送 ↓：光标下移一行、列表下移一项。"
    ButtonAction.ARROW_LEFT -> "发送 ←：光标左移一格。"
    ButtonAction.ARROW_RIGHT -> "发送 →：光标右移一格。"
    ButtonAction.CAPS_LOCK -> "发送 CapsLock：切换大小写锁定。"
    ButtonAction.PRINT_SCREEN -> "发送 PrtSc：截取整个屏幕（部分系统需配合 Win 键）。"
    // 字母 / 数字 / 符号 / F 键 / 组合键共用一条说明，避免给 60 多个键逐个写分支
    else -> when {
        a.triggerIndex >= 0 ->
            "发送手柄${if (a.triggerIndex == 0) "左" else "右"}扳机：按下按钮位 ${a.padBit + 1}，" +
                "按住保持、松手释放（不写轴值，避免被当成右摇杆垂直移动）。"
        a.padBit >= 0 ->
            "发送手柄按钮 ${a.keyFace}（HID Report 4 按钮 ${a.padBit + 1}），按住保持、松手释放。"
        a.hidKey != 0 && a.mod != 0 -> "发送组合键 ${a.hint}：${a.label}。"
        a.hidKey != 0 -> "发送 ${a.keyFace.ifBlank { a.label }} 键。"
        else -> a.label
    }
}

private fun widgetDescription(kind: ItemKind, freeLayout: Boolean = false): String = when (kind) {
    ItemKind.DPAD -> "方向键盘：四向扇形盘 + 中心确认键，发键盘方向键，中心键相当于回车。" +
        "适合菜单、演示、老游戏。要游戏手柄的十字键，请改用「十字键盘」。"
    ItemKind.DPAD_HAT -> "十字键盘：整块连通的十字键帽（四条臂在中心相连），四个方向仍是独立触摸区，" +
        "发标准手柄报告（Report 4）的 D-pad 按钮（上/下/左/右 = 按钮位 12/13/14/15），游戏里识别为十字键。" +
        "按下即按住、松手释放，可在四块区域间滑动切换方向；中心留空，不触发按键。"
    ItemKind.JOYSTICK ->
        "左摇杆：推动时发标准手柄报告的 X/Y 轴（0..255，中心 128），松手回中。" +
            "组件中心标 L；适合移动、视角等需要模拟量的操作。"
    ItemKind.JOYSTICK_R ->
        "右摇杆：推动时发标准手柄报告的 Z/Rx 轴（0..255，中心 128），松手回中。" +
            "组件中心标 R；和左摇杆互不影响，可同时放在一页里。"
    ItemKind.STICK_DIR ->
        "按键摇杆：八向，四个方向各绑定一个键盘按键，默认 上 W / 左 A / 下 S / 右 D。" +
            "推动摇杆头即持续按住对应方向（对角同时按两个键），松手或回到中心松开。" +
            "点下方四个按钮可以改成任意键盘键，例如方向键、IJKL 或数字键。"
    ItemKind.FULLCANVAS ->
        "自由画布：整页铺满、完全脱离 5×10 网格，画布本身不能拖动和缩放。" +
            "编辑模式下点顶栏「＋」添加按键或组件，添加后拖动摆放、按右下角小方块缩放，" +
            "轻点可更换或删除。触控板、方向键盘等组件保留最小尺寸限制。"
    ItemKind.TOUCHPAD ->
        "触控板：单指滑动移动光标。轻点 = 左键单击（连续点两下即系统识别的双击）；" +
            "单击后按住不放会振动进入待拖状态，此时不动松手 = 右键单击（松手再振动一次），滑动 = 按住左键拖动（可拖放文件、框选内容，松手取消）；" +
            "双指轻点 = 中键；双指滑动 = 滚动页面。" +
            "开启飞鼠后，手指只管点按，光标改由转动手机控制，长按规则相同。" +
            "右侧自带一条滚动条，编辑态拖动中间分隔线可调整两者宽度" +
            (if (freeLayout) "（触控板至少 4 格、滚动条至少 1 格）。" else "（触控板至少 2 格、滚动条至少半格）。") +
            "鼠标左/中/右键是独立按键，可从「＋ → 鼠标」添加，默认模板已摆在触控板下方。"
    ItemKind.SCROLL -> "独立滚动条（旧版组件）：上下滑动发送滚轮信号。新版已并入触控板，一般无需单独添加。"
    ItemKind.VOLUME -> "旧版音量条组件（已停用，升级后自动拆成三个独立按键）。音量加、静音、音量减可从「＋ → 音量」单独添加。"
    ItemKind.STATUS -> "旧版系统状态组件：绿色圆点表示已连接，下方显示当前页面名。新版已并入顶部固定导航栏（点击可切页），无需单独添加。"
    ItemKind.KEY -> "功能按键。"
}
