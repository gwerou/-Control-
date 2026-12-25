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

package com.justl.bluetoothremote

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 精简设置：只保留真正影响操作手感的项。 */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("remote_settings", Context.MODE_PRIVATE)

    private fun float(key: String, def: Float) = prefs.getFloat(key, def)
    private fun bool(key: String, def: Boolean) = prefs.getBoolean(key, def)

    // ---------- 触控板 ----------
    private val _vibrateOnTap = MutableStateFlow(bool("vibrateOnTap", true))
    val vibrateOnTap: StateFlow<Boolean> = _vibrateOnTap.asStateFlow()

    // 指针速度默认 80%，上限 100%；旧版本存过更高值时读取时一并收敛
    private val _pointerSpeed = MutableStateFlow(float("pointerSpeed", 80f).coerceIn(40f, 100f))
    val pointerSpeed: StateFlow<Float> = _pointerSpeed.asStateFlow()

    /** 指针惯性：松手后光标按滑动速度继续滑行并逐帧衰减（默认开启）。 */
    private val _pointerInertia = MutableStateFlow(bool("pointerInertia", true))
    val pointerInertia: StateFlow<Boolean> = _pointerInertia.asStateFlow()

    // 滚动速度默认 80%，上限同为 100%
    private val _scrollSpeed = MutableStateFlow(float("scrollSpeed", 80f).coerceIn(40f, 100f))
    val scrollSpeed: StateFlow<Float> = _scrollSpeed.asStateFlow()

    /** 自然滚动：内容跟随手指（与手机触摸屏一致）；关闭则为传统鼠标滚轮方向。默认关闭。 */
    private val _naturalScroll = MutableStateFlow(bool("naturalScroll", false))
    val naturalScroll: StateFlow<Boolean> = _naturalScroll.asStateFlow()

    /** 滚动条"表冠"触感：开关式，开启后每滚一格给一次固定轻脉冲。 */
    private val _scrollHaptic = MutableStateFlow(bool("scrollHapticOn", true))
    val scrollHaptic: StateFlow<Boolean> = _scrollHaptic.asStateFlow()

    // ---------- 飞鼠（陀螺仪指向） ----------
    private val _airMouse = MutableStateFlow(bool("airMouse", false))
    val airMouse: StateFlow<Boolean> = _airMouse.asStateFlow()

    /**
     * 飞鼠灵敏度，百分比语义：100% = 旧版的绝对值 180（手感与升级前完全一致）。
     * 旧版本存的是绝对值，这里做一次性换算迁移。
     */
    private val _airMouseSensitivity = MutableStateFlow(
        when {
            prefs.contains("airMouseSensPct") -> prefs.getFloat("airMouseSensPct", 80f)
            // 旧版本存的是 180 基准的原始值，换算成百分比后保留用户习惯
            prefs.contains("airMouseSensitivity") -> prefs.getFloat("airMouseSensitivity", 180f) / 1.8f
            else -> 80f
        }
    )
    val airMouseSensitivity: StateFlow<Float> = _airMouseSensitivity.asStateFlow()

    private val _airMouseInvertX = MutableStateFlow(bool("airMouseInvertX", false))
    val airMouseInvertX: StateFlow<Boolean> = _airMouseInvertX.asStateFlow()

    private val _airMouseInvertY = MutableStateFlow(bool("airMouseInvertY", false))
    val airMouseInvertY: StateFlow<Boolean> = _airMouseInvertY.asStateFlow()

    // ---------- 键盘 ----------
    private val _keyVibrate = MutableStateFlow(bool("keyVibrate", true))
    val keyVibrate: StateFlow<Boolean> = _keyVibrate.asStateFlow()

    // ---------- 摇杆振动（独立于按键振动，默认开启） ----------
    private val _stickVibrate = MutableStateFlow(bool("stickVibrate", true))
    val stickVibrate: StateFlow<Boolean> = _stickVibrate.asStateFlow()

    // ---------- 音量键映射 ----------
    /** 总开关：开启后拦截手机音量键，改为遥控目标设备（不影响手机系统音量）。 */
    private val _volumeKeyMapEnabled = MutableStateFlow(bool("volumeKeyMapEnabled", false))
    val volumeKeyMapEnabled: StateFlow<Boolean> = _volumeKeyMapEnabled.asStateFlow()

    /** 音量加键映射到的功能 id，默认为「目标设备音量加」。 */
    private val _volumeUpAction = MutableStateFlow(
        prefs.getString("volumeUpAction", null) ?: "vol_up"
    )
    val volumeUpAction: StateFlow<String> = _volumeUpAction.asStateFlow()

    /** 音量减键映射到的功能 id，默认为「目标设备音量减」。 */
    private val _volumeDownAction = MutableStateFlow(
        prefs.getString("volumeDownAction", null) ?: "vol_down"
    )
    val volumeDownAction: StateFlow<String> = _volumeDownAction.asStateFlow()

    // ---------- 常规 ----------
    private val _allowRotation = MutableStateFlow(bool("allowRotation", true))
    val allowRotation: StateFlow<Boolean> = _allowRotation.asStateFlow()

    private val _startFullscreen = MutableStateFlow(bool("startFullscreen", true))
    val startFullscreen: StateFlow<Boolean> = _startFullscreen.asStateFlow()

    private val _reconnectOnStart = MutableStateFlow(bool("reconnectOnStart", true))
    val reconnectOnStart: StateFlow<Boolean> = _reconnectOnStart.asStateFlow()

    /** 防止熄屏：遥控时保持屏幕常亮（默认关闭）。 */
    private val _keepAwake = MutableStateFlow(bool("keepAwake", false))
    val keepAwake: StateFlow<Boolean> = _keepAwake.asStateFlow()

    /** 防烧屏：把所有亮色元素压暗为低亮度配色（默认关闭）。 */
    private val _burnSafe = MutableStateFlow(bool("burnSafe", false))
    val burnSafe: StateFlow<Boolean> = _burnSafe.asStateFlow()

    // ---------- 多页面（自由画布） ----------
    private val PAGES_KEY = "control_pages_v2"
    private val ACTIVE_PAGE_KEY = "active_page_id_v2"

    /** 一次性迁移标记：默认模板补鼠标键只在升级后执行一次。 */
    private val MOUSE_KEYS_KEY = "template_mouse_keys_v1"

    /** 一次性迁移标记：电视模板重排只在升级后执行一次。 */
    private val TV_LAYOUT_KEY = "template_tv_layout_v1"

    /** 一次性迁移标记：电视页安卓三键顺序改为 任务/主页/返回。 */
    private val TV_NAV_ORDER_KEY = "template_tv_nav_order_v1"

    /** 一次性迁移标记：电脑模板重排只在升级后执行一次。 */
    private val PC_LAYOUT_KEY = "template_pc_layout_v1"

    /** 一次性迁移标记：演示模板改用独立音量键并重排。 */
    private val PRESENTER_LAYOUT_KEY = "template_presenter_layout_v1"

    /** 一次性迁移标记：游戏模板改成自由画布（手柄排布，脱离网格）。 */
    private val GAME_FREEFORM_KEY = "template_game_freeform_v8"

    /** 一次性迁移标记：摇杆拆成「左摇杆 / 右摇杆 / 方向键摇杆 / WASD 摇杆」独立组件。 */
    private val STICK_KINDS_KEY = "stick_kinds_split_v1"

    /** 一次性迁移标记：旧版音量条组件拆成三个独立按键。 */
    private val VOLUME_TO_KEYS_KEY = "volume_to_keys_v1"

    /**
     * 一次性迁移标记：把早期塞进网格的顶栏按钮（sys_ 前缀）从页面里清掉。
     * 顶栏已改为独立于网格的固定组件，不再占用页面格子。
     */
    private val DETACH_TOPBAR_KEY = "detach_topbar_v1"

    /** 一次性迁移标记：网格由 5×9 升到 5×10，把老存档的 1/9 基准坐标量化到 1/10。 */
    private val GRID_TEN_ROWS_KEY = "grid_rows_10_v1"


    private fun loadPages(): List<ControlPage> {
        val raw = prefs.getString(PAGES_KEY, null)
        if (raw != null) {
            try {
                val arr = org.json.JSONArray(raw)
                val list = (0 until arr.length()).mapNotNull { i ->
                    ControlPage.fromSerialized(arr.optString(i))
                }
                if (list.isNotEmpty()) return withMissingPresets(list)
            } catch (e: Exception) {
                // 坏数据直接回退内置模板
                Log.w("Settings", "页面数据解析失败，回退内置模板", e)
            }
        }
        // 首次升级：尝试把旧版的单页布局迁移成新页面，尽量保留用户排布
        val legacy = prefs.getString("control_pages", null)
        if (legacy != null) {
            try {
                val arr = org.json.JSONArray(legacy)
                val migrated = (0 until arr.length()).mapNotNull { i ->
                    ControlPage.fromSerialized(arr.optString(i))
                }
                if (migrated.isNotEmpty()) return withMissingPresets(migrated)
            } catch (e: Exception) {
                Log.w("Settings", "旧版页面迁移失败", e)
            }
        }
        return ControlPage.BUILT_IN
    }

    /**
     * 老版本只有电脑 / 电视 / 纯触控板三页，升级后补上演示页等新增模板，
     * 否则用户永远看不到新模板。已有的预设不重复添加。
     */
    private fun withMissingPresets(list: List<ControlPage>): List<ControlPage> {
        val have = list.map { it.preset }.toSet()
        val missing = ControlPage.BUILT_IN.filter { it.preset !in have }
        return if (missing.isEmpty()) list else list + missing
    }

    private val _pages = MutableStateFlow(loadPages())
    val pages: StateFlow<List<ControlPage>> = _pages.asStateFlow()

    private val _activePageId = MutableStateFlow(
        prefs.getString(ACTIVE_PAGE_KEY, null)
            ?.takeIf { id -> _pages.value.any { it.id == id } }
            ?: _pages.value.firstOrNull()?.id
            ?: ControlPage.PC.id
    )
    val activePageId: StateFlow<String> = _activePageId.asStateFlow()

    /** 当前页：找不到 id 时回退第一页，保证永远有值。 */
    private val _activePage = MutableStateFlow(
        _pages.value.find { it.id == _activePageId.value } ?: _pages.value.first()
    )
    val activePage: StateFlow<ControlPage> = _activePage.asStateFlow()

    init {
        // 首装没有存档：直接落盘新模板。下面的一次性迁移只针对老存档，
        // 否则会把新模板里的「左摇杆」误当成旧版方向键摇杆。
        val hadSavedPages = prefs.contains(PAGES_KEY)
        if (!hadSavedPages) {
            persistPages()
            // 新装模板已经用新组件，标记迁移已完成，避免下次升级把「左摇杆」误迁成方向键摇杆
            save { putBoolean(STICK_KINDS_KEY, true) }
        }
        // 默认模板补上独立的鼠标左右键（老用户升级后也能看到）
        ensureTemplateMouseKeys()
        // 电视模板重排（仅当这页还是旧模板原样时替换，不覆盖用户改过的布局）
        ensureTvLayout()
        // 电脑模板重排（同上，只在玩家没动过原始模板时替换）
        ensurePcLayout()
        // 演示模板：把遗留的音量条拆成三个按键并重排
        ensurePresenterLayout()
        // 摇杆拆分迁移要在游戏模板重建之前跑：老存档里的 JOYSTICK 按旧 mode 还原成
        // 「方向键摇杆 / 左摇杆」，之后再整页替换成新的游戏模板
        if (hadSavedPages) migrateStickKinds()
        // 游戏模板：改成自由画布，按手柄排布
        ensureGameFreeform()
        // 旧版音量条组件拆成三个独立按键（保留用户已有布局的位置）
        migrateVolumeToKeys()
        // 内置「纯触控板」页更名为「触控」（老存档里存的是旧名）
        migrateTouchpadName()
        // 移除早期塞进网格的顶栏按钮（不再做坐标缩放）
        migrateDetachTopBar()
        // 网格从 5×9 升到 5×10：老存档的坐标按 1/9 存的，这里量化到 1/10，重新落回格子里
        migrateGridTenRows()
        // 电视页安卓三键顺序：任务 / 主页 / 返回（仅标准 TV 模板原样时交换）
        ensureTvNavOrder()
        // 旧版当前页可能指向已下线的飞鼠页，顺手纠正
        if (prefs.getString(ACTIVE_PAGE_KEY, null) != _activePageId.value) {
            save { putString(ACTIVE_PAGE_KEY, _activePageId.value) }
        }
    }

    /**
     * 网格 5×9 → 5×10 的一次性迁移。
     *
     * 老存档里 `cy / h` 都是 1/9 的整数倍（0.111 / 0.222 / 0.333…），直接放到 10 行网格上
     * 会落在半格位置、按钮跨格，看起来"没被格子限制住"。
     *
     * 这里把每个元素拆回「第几行 + 占几行」，再按 1/10 重新算中心点：
     * - 行高按旧基准（9 或 10）四舍五入成整数格，保证高度仍是整数格；
     * - 顶行、左列各自吸附到整数格；
     * - 原来贴着底边的元素（top + rows == 旧行数）迁移后继续贴底，
     *   免得底部触控板和按键悬空一行。
     *
     * 已经是 10 行基准（新装 / 新模板）的元素数值不变，不会二次位移。
     */
    private fun migrateGridTenRows() {
        if (prefs.getBoolean(GRID_TEN_ROWS_KEY, false)) return
        save { putBoolean(GRID_TEN_ROWS_KEY, true) }

        val cw = PageGrid.CELL_W
        val ch = PageGrid.CELL_H
        var changed = false

        val patched = _pages.value.map { page ->
            if (page.freeform) return@map page
            var pageChanged = false
            val items = page.items.map { item ->
                if (isPinnedItem(item)) return@map item
                val quantized = quantizeToGrid(item, cw, ch)
                if (quantized == null) item else {
                    pageChanged = true
                    quantized
                }
            }
            if (pageChanged) {
                changed = true
                page.withItems(items)
            } else page
        }

        if (changed) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    /**
     * 把一个元素量化到 10 行网格；原本就对齐时返回 null（无需改动）。
     *
     * 旧版坐标是 1/9 基准，用 `h * 9` 判断：接近整数说明是老坐标，
     * 否则按 1/10 基准处理。
     */
    private fun quantizeToGrid(item: PageItem, cw: Float, ch: Float): PageItem? {
        val e9 = kotlin.math.abs(item.h * 9f - kotlin.math.round(item.h * 9f))
        val e10 = kotlin.math.abs(item.h * 10f - kotlin.math.round(item.h * 10f))
        val oldRows = if (e9 < 0.06f && e10 > 0.08f) 9 else PageGrid.ROWS

        val rows = kotlin.math.round(item.h * oldRows)
            .toInt().coerceIn(1, PageGrid.ROWS)
        val cols = kotlin.math.round(item.w / cw)
            .toInt().coerceIn(1, PageGrid.COLS)

        var topRow = kotlin.math.round(item.cy * oldRows - rows / 2f).toInt()
        // 原来贴底的保持贴底
        if (topRow + rows >= oldRows) topRow = PageGrid.ROWS - rows
        topRow = topRow.coerceIn(0, PageGrid.ROWS - rows)

        val leftCol = kotlin.math.round((item.cx - item.w / 2f) / cw)
            .toInt().coerceIn(0, PageGrid.COLS - cols)

        val cx = (leftCol + cols / 2f) * cw
        val cy = (topRow + rows / 2f) * ch
        val w = cols * cw
        val h = rows * ch

        val same = kotlin.math.abs(cx - item.cx) < 1e-4f &&
                kotlin.math.abs(cy - item.cy) < 1e-4f &&
                kotlin.math.abs(w - item.w) < 1e-4f &&
                kotlin.math.abs(h - item.h) < 1e-4f
        return if (same) null else item.copy(cx = cx, cy = cy, w = w, h = h)
    }

    private fun persistPages() {
        val arr = org.json.JSONArray()
        _pages.value.forEach { arr.put(it.serialize()) }
        save { putString(PAGES_KEY, arr.toString()) }
    }

    /**
     * 内置「纯触控板」页改名为「触控」。
     * 页名是随存档持久化的，老用户升级后不会自动跟着模板变，这里只在名字还是旧名时改，
     * 改完同步刷新当前页，避免顶栏仍显示旧名。
     */
    private fun migrateTouchpadName() {
        val pages = _pages.value
        if (pages.none { it.preset == ControlPage.Preset.TOUCHPAD && it.name == "纯触控板" }) return
        val patched = pages.map {
            if (it.preset == ControlPage.Preset.TOUCHPAD && it.name == "纯触控板") {
                it.copy(name = "触控")
            } else it
        }
        _pages.value = patched
        persistPages()
        _activePage.value = patched.firstOrNull { it.id == _activePageId.value } ?: patched.first()
    }

    /**
     * 旧版内置模板没有独立的鼠标键：纯触控板页补左 / 中 / 右三键，电脑页补左右键。
     * 只在空网格里补，不挪动用户已有排布；一次性执行，用户自己删掉后不会被加回来。
     */
    private fun ensureTemplateMouseKeys() {
        if (prefs.getBoolean(MOUSE_KEYS_KEY, false)) return
        var changed = false
        val patched = _pages.value.map { page ->
            if (page.items.any { it.action == ButtonAction.LEFT_CLICK }) return@map page
            val items = when (page.preset) {
                ControlPage.Preset.TOUCHPAD -> {
                    // 旧底栏的快捷键 / 键盘在 1、3 格，先右移给左中右腾出连续三格
                    var out = moveBuiltInKey(page.items, ButtonAction.KEYBOARD, 4, 8)
                    out = moveBuiltInKey(out, ButtonAction.SHORTCUTS, 3, 8)
                    out = addBuiltInKey(out, ButtonAction.LEFT_CLICK, 0, 8)
                    out = addBuiltInKey(out, ButtonAction.MIDDLE_CLICK, 1, 8)
                    addBuiltInKey(out, ButtonAction.RIGHT_CLICK, 2, 8)
                }

                ControlPage.Preset.PC -> {
                    val out = addBuiltInKey(page.items, ButtonAction.LEFT_CLICK, 0, 8)
                    addBuiltInKey(out, ButtonAction.RIGHT_CLICK, 4, 8)
                }

                else -> page.items
            }
            if (items !== page.items) changed = true
            page.withItems(items)
        }
        save { putBoolean(MOUSE_KEYS_KEY, true) }
        if (changed) {
            _pages.value = patched
            persistPages()
            // 当前页若被补了键，同步刷新活动页，避免要切一次页才看到
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    /**
     * 电视模板重排：上方媒体键，中间音量 + 方向键盘 + 右侧安卓三键，底部 5×4 触控板。
     * 只有这页还是旧模板原样时才替换，用户自己挪过 / 加过键就不动。
     */
    private fun ensureTvLayout() {
        if (prefs.getBoolean(TV_LAYOUT_KEY, false)) return
        var changed = false
        val patched = _pages.value.map { page ->
            if (page.preset == ControlPage.Preset.TV && looksLikeLegacyTv(page.items)) {
                changed = true
                page.withItems(ControlPage.TV.items)
            } else page
        }
        save { putBoolean(TV_LAYOUT_KEY, true) }
        if (changed) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    /**
     * 电视页安卓三键顺序调整：从上往下改为 任务 / 主页 / 返回。
     * 仅当电视页还是标准模板原样（三键在 4 列 2/3/4 行、旧顺序 主页/返回/任务）时交换，
     * 用户自己挪过的布局不动。
     */
    private fun ensureTvNavOrder() {
        if (prefs.getBoolean(TV_NAV_ORDER_KEY, false)) return
        var changed = false
        val patched = _pages.value.map { page ->
            if (page.preset != ControlPage.Preset.TV || !looksLikeStandardTvNav(page.items)) {
                return@map page
            }
            changed = true
            // 只交换三键坐标：旧 主页(4,2)/返回(4,3)/任务(4,4) → 新 任务(4,2)/主页(4,3)/返回(4,4)
            val remap = mapOf(
                ButtonAction.ANDROID_TASKS to 2,
                ButtonAction.ANDROID_HOME to 3,
                ButtonAction.ANDROID_BACK to 4
            )
            page.withItems(page.items.map { item ->
                val row = remap[item.action] ?: return@map item
                if (item.kind != ItemKind.KEY) return@map item
                item.moved(PageGrid.cx(4), PageGrid.cy(row))
            })
        }
        save { putBoolean(TV_NAV_ORDER_KEY, true) }
        if (changed) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value } ?: patched.first()
        }
    }

    /** 电视页三键是否还是标准模板的旧顺序（主页 4,2 / 返回 4,3 / 任务 4,4）。 */
    private fun looksLikeStandardTvNav(items: List<PageItem>): Boolean {
        fun near(a: Float, b: Float) = abs(a - b) < 0.002f
        fun keyAt(action: ButtonAction, col: Int, row: Int) = items.any {
            it.kind == ItemKind.KEY && it.action == action &&
                near(it.cx, PageGrid.cx(col)) && near(it.cy, PageGrid.cy(row))
        }
        return keyAt(ButtonAction.ANDROID_HOME, 4, 2) &&
            keyAt(ButtonAction.ANDROID_BACK, 4, 3) &&
            keyAt(ButtonAction.ANDROID_TASKS, 4, 4)
    }

    /**
     * 摇杆组件拆分的一次性迁移。
     *
     * 旧版只有一个「摇杆」组件，靠 mode 区分：0 = 方向键摇杆，1 = 手柄左摇杆。
     * 新版拆成四个独立组件（左摇杆 / 右摇杆 / 方向键摇杆 / WASD 摇杆），
     * 这里按旧 mode 还原用户原本的行为：mode 0 → 方向键摇杆，mode 1 → 左摇杆。
     * 右摇杆是新增能力，由用户自己添加。
     */
    private fun migrateStickKinds() {
        if (prefs.getBoolean(STICK_KINDS_KEY, false)) return
        save { putBoolean(STICK_KINDS_KEY, true) }

        val patched = _pages.value.map { page ->
            var pageChanged = false
            val items = page.items.map { item ->
                if (item.kind != ItemKind.JOYSTICK) return@map item
                pageChanged = true
                item.copy(
                    kind = if (item.mode == 0) ItemKind.STICK_DIR else ItemKind.JOYSTICK,
                    mode = 0
                )
            }
            val children = page.freeChildren.map { c ->
                if (c.kind != ItemKind.JOYSTICK) return@map c
                pageChanged = true
                c.copy(
                    kind = if (c.mode == 0) ItemKind.STICK_DIR else ItemKind.JOYSTICK,
                    mode = 0
                )
            }
            if (!pageChanged) page else page.withItems(items).withFreeChildren(children)
        }
        val anyChanged = patched.indices.any { patched[it] !== _pages.value[it] }
        if (anyChanged) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    /**
     * 游戏模板改成「横屏手柄」的自由画布。
     *
     * v1 曾把游戏页换成竖屏比例的自由排布，横屏用起来是错的；v3 换成
     * 「左右摇杆 + 手柄十字键 + 视图/菜单/主页键」的完整布局；v4 重排左侧竖列
     * （贴左边缘、10 个键等距等宽）并改用 Xbox 标准键位；v5 按竖屏参考图重排整页
     * （左列 L3→R3、三摇杆竖排、右侧肩键与 ABXY 菱形）；v6 改为按中心坐标排布并留出四周安全边距；v7 改按横屏视角重排（底部一排辅助键、顶部三键居中、三摇杆等距），竖屏自动旋转；v8 拉开顶部三键间距。
     * 只要是游戏模板页就整页换成新布局（保留页 id 与名称）。只跑一次。
     */
    private fun ensureGameFreeform() {
        if (prefs.getBoolean(GAME_FREEFORM_KEY, false)) return
        var changed = false
        val patched = _pages.value.map { page ->
            if (page.preset == ControlPage.Preset.GAME) {
                changed = true
                ControlPage.GAME.copy(id = page.id, name = page.name)
            } else page
        }
        save { putBoolean(GAME_FREEFORM_KEY, true) }
        if (changed) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    /**
     * 电脑模板重排：左侧 音量+ / 静音 / 音量− / 开始，右侧 切换窗口 / 桌面 / 后退，
     * 方向键盘下面一行补 快捷键 / 键盘 / 左键 / 右键，触控板上移到第 5 行。
     * 只在这页还是旧模板原样时替换，用户自己排过的布局不动。
     */
    private fun ensurePcLayout() {
        if (prefs.getBoolean(PC_LAYOUT_KEY, false)) return
        var changed = false
        val patched = _pages.value.map { page ->
            if (page.preset == ControlPage.Preset.PC && looksLikeLegacyPc(page.items)) {
                changed = true
                page.withItems(ControlPage.PC.items)
            } else page
        }
        save { putBoolean(PC_LAYOUT_KEY, true) }
        if (changed) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    /**
     * 演示模板重排：音量条早该在 [migrateVolumeToKeys] 里拆掉，但演示页是那次迁移之后
     * 才补进存档的，所以一直是旧音量条。只要这页还带 VOLUME 组件，就整页换成新模板。
     */
    private fun ensurePresenterLayout() {
        if (prefs.getBoolean(PRESENTER_LAYOUT_KEY, false)) return
        var changed = false
        val patched = _pages.value.map { page ->
            if (page.preset == ControlPage.Preset.PRESENTER &&
                page.items.any { it.kind == ItemKind.VOLUME }
            ) {
                changed = true
                page.withItems(ControlPage.PRESENTER.items)
            } else page
        }
        save { putBoolean(PRESENTER_LAYOUT_KEY, true) }
        if (changed) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    /** 判断某页是不是旧版电脑模板：底栏 5 键 + 触控板贴第 4 行。 */
    private fun looksLikeLegacyPc(items: List<PageItem>): Boolean {
        if (items.size != 18) return false
        fun near(a: Float, b: Float) = abs(a - b) < 0.002f
        fun keyAt(action: ButtonAction, col: Int, row: Int) = items.any {
            it.kind == ItemKind.KEY && it.action == action &&
                near(it.cx, PageGrid.cx(col)) && near(it.cy, PageGrid.cy(row))
        }
        val bottomRow = listOf(
            Triple(ButtonAction.LEFT_CLICK, 0, 8),
            Triple(ButtonAction.START, 1, 8),
            Triple(ButtonAction.SHORTCUTS, 2, 8),
            Triple(ButtonAction.KEYBOARD, 3, 8),
            Triple(ButtonAction.RIGHT_CLICK, 4, 8)
        )
        if (!bottomRow.all { (a, c, r) -> keyAt(a, c, r) }) return false
        val pad = items.singleOrNull { it.kind == ItemKind.TOUCHPAD } ?: return false
        val dpad = items.singleOrNull { it.kind == ItemKind.DPAD } ?: return false
        return near(pad.cy, PageGrid.cy(4, 4)) && near(dpad.cy, PageGrid.cy(1, 3))
    }

    /** 判断某页是不是旧版电视模板：逐项比对格子坐标，浮点留一点容差。 */
    private fun looksLikeLegacyTv(items: List<PageItem>): Boolean {
        if (items.size != 14) return false
        fun near(a: Float, b: Float) = abs(a - b) < 0.002f
        fun keyAt(action: ButtonAction, col: Int, row: Int) = items.any {
            it.kind == ItemKind.KEY && it.action == action &&
                near(it.cx, PageGrid.cx(col)) && near(it.cy, PageGrid.cy(row))
        }
        val oldKeys = listOf(
            Triple(ButtonAction.ANDROID_BACK, 0, 0),
            Triple(ButtonAction.ANDROID_HOME, 1, 0),
            Triple(ButtonAction.ANDROID_TASKS, 2, 0),
            Triple(ButtonAction.MUTE, 3, 0),
            Triple(ButtonAction.PLAY_PAUSE, 4, 0),
            Triple(ButtonAction.PREV_TRACK, 4, 1),
            Triple(ButtonAction.NEXT_TRACK, 4, 2),
            Triple(ButtonAction.BACK, 4, 3),
            Triple(ButtonAction.START, 1, 8),
            Triple(ButtonAction.SHORTCUTS, 2, 8),
            Triple(ButtonAction.KEYBOARD, 3, 8)
        )
        if (!oldKeys.all { (a, c, r) -> keyAt(a, c, r) }) return false
        val volume = items.singleOrNull { it.kind == ItemKind.VOLUME } ?: return false
        val dpad = items.singleOrNull { it.kind == ItemKind.DPAD } ?: return false
        val pad = items.singleOrNull { it.kind == ItemKind.TOUCHPAD } ?: return false
        return near(volume.cx, PageGrid.cx(0)) && near(volume.cy, PageGrid.cy(1, 3)) &&
            near(dpad.cx, PageGrid.cx(1, 3)) && near(dpad.cy, PageGrid.cy(1, 3)) &&
            near(pad.cy, PageGrid.cy(4, 4))
    }

    /**
     * 旧版音量条（一个组件里含 音量+/静音/音量−）拆成三个独立按键。
     * 竖条(1×3)：从上到下 音量+/静音/音量−；横条(3×1)：从左到右 音量−/静音/音量+。
     * 位置落在原组件占据的格子里，不挪动其它元素；一次性执行并落盘。
     */
    private fun migrateVolumeToKeys() {
        if (prefs.getBoolean(VOLUME_TO_KEYS_KEY, false)) return
        var changed = false
        val patched = _pages.value.map { page ->
            val volumes = page.items.filter { it.kind == ItemKind.VOLUME }
            if (volumes.isEmpty()) return@map page
            changed = true
            var items = page.items.filterNot { it.kind == ItemKind.VOLUME }
            volumes.forEach { vol ->
                val cols = (vol.w / PageGrid.CELL_W).roundToInt().coerceAtLeast(1)
                val rows = (vol.h / PageGrid.CELL_H).roundToInt().coerceAtLeast(1)
                val vertical = rows >= cols
                val left = vol.cx - vol.w / 2f
                val top = vol.cy - vol.h / 2f
                // 竖条顺序：上=音量+ / 中=静音 / 下=音量−；横条顺序：左=音量− / 中=静音 / 右=音量+
                val actions = if (vertical) listOf(
                    ButtonAction.VOL_UP, ButtonAction.MUTE, ButtonAction.VOL_DOWN
                ) else listOf(
                    ButtonAction.VOL_DOWN, ButtonAction.MUTE, ButtonAction.VOL_UP
                )
                actions.forEachIndexed { i, action ->
                    val cx = if (vertical)
                        vol.cx
                    else
                        left + (i + 0.5f) * PageGrid.CELL_W
                    val cy = if (vertical)
                        top + (i + 0.5f) * PageGrid.CELL_H
                    else
                        vol.cy
                    items = items + PageItem(
                        id = "volkey_${action.id}_${page.id}",
                        kind = ItemKind.KEY,
                        action = action,
                        cx = cx, cy = cy,
                        w = PageGrid.CELL_W, h = PageGrid.CELL_H
                    )
                }
            }
            page.withItems(items)
        }
        save { putBoolean(VOLUME_TO_KEYS_KEY, true) }
        if (changed) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    /**
     * 移除所有被塞进网格的顶栏按钮（sys_ 前缀 / STATUS / NAV_* 动作）。
     *
     * 注意：这里**不再**做坐标缩放。网格已经从 5×9 升到 5×10，
     * 早期的「1/10 放大值乘回 10/9」会直接把新网格的坐标改坏，所以整段删掉。
     */
    private fun migrateDetachTopBar() {
        if (prefs.getBoolean(DETACH_TOPBAR_KEY, false)) return
        var changed = false
        val patched = _pages.value.map { page ->
            val items = page.items.filterNot { isPinnedItem(it) }
            if (items.size != page.items.size) changed = true
            page.withItems(items)
        }
        save { putBoolean(DETACH_TOPBAR_KEY, true) }
        if (changed) {
            _pages.value = patched
            persistPages()
            _activePage.value = patched.firstOrNull { it.id == _activePageId.value }
                ?: patched.first()
        }
    }

    private fun addBuiltInKey(
        items: List<PageItem>, action: ButtonAction, col: Int, row: Int
    ): List<PageItem> {
        val id = "mkey_" + action.id
        if (items.any { it.id == id }) return items
        val cx = PageGrid.cx(col)
        val cy = PageGrid.cy(row)
        if (PageLayout.isOccupied(items, null, cx, cy, PageGrid.CELL_W, PageGrid.CELL_H)) return items
        return items + PageItem(
            id = id,
            kind = ItemKind.KEY,
            action = action,
            cx = cx,
            cy = cy,
            w = PageGrid.CELL_W,
            h = PageGrid.CELL_H
        )
    }

    private fun moveBuiltInKey(
        items: List<PageItem>, action: ButtonAction, col: Int, row: Int
    ): List<PageItem> {
        val item = items.firstOrNull { it.kind == ItemKind.KEY && it.action == action } ?: return items
        val cx = PageGrid.cx(col)
        val cy = PageGrid.cy(row)
        if (kotlin.math.abs(item.cx - cx) < 1e-4f && kotlin.math.abs(item.cy - cy) < 1e-4f) return items
        if (PageLayout.isOccupied(items, item.id, cx, cy, item.w, item.h)) return items
        return items.map { if (it.id == item.id) it.moved(cx, cy) else it }
    }

    private fun updatePage(page: ControlPage) {
        val list = _pages.value.map { if (it.id == page.id) page else it }
        _pages.value = list
        if (page.id == _activePageId.value) _activePage.value = page
        persistPages()
    }

    private fun mutateActive(block: (ControlPage) -> ControlPage) {
        updatePage(block(_activePage.value))
    }

    /** 切换当前页面。 */
    fun setActivePage(id: String) {
        if (_pages.value.none { it.id == id }) return
        _activePageId.value = id
        save { putString(ACTIVE_PAGE_KEY, id) }
        _activePage.value = _pages.value.first { it.id == id }
    }

    /** 基于某页新建自定义页，返回新页 id。 */
    /**
     * 新建空白页并切过去：不复制当前布局，画布上没有任何元素。
     * [freeform] = true 时直接建成自由画布，整页脱离 5×10 网格。
     */
    fun addPage(name: String, freeform: Boolean = false): String {
        val id = "custom_" + System.currentTimeMillis()
        val page = ControlPage.blank(id, name.ifBlank { "自定义" })
            .let { if (freeform) it.copy(freeform = true) else it }
        _pages.value = _pages.value + page
        persistPages()
        setActivePage(id)
        return id
    }

    /** 删除自定义页（内置预设不可删）；删完回退第一页。 */
    fun deletePage(id: String) {
        val target = _pages.value.find { it.id == id } ?: return
        if (target.preset != ControlPage.Preset.CUSTOM) return
        if (_pages.value.size <= 1) return
        val list = _pages.value.filterNot { it.id == id }
        _pages.value = list
        persistPages()
        if (_activePageId.value == id) setActivePage(list.first().id)
    }

    /** 恢复某页到预设初始状态（自定义页恢复为空白画布）。 */
    fun resetPage(id: String) {
        val target = _pages.value.find { it.id == id } ?: return
        val preset = ControlPage.builtInFor(target.preset)
        val fresh = preset ?: ControlPage.blank(id, target.name)
        updatePage(fresh.copy(id = id, name = target.name))
    }

    // ---------- 元素编辑 ----------

    /** 移动某个元素到新的归一化中心点（坐标已在 UI 层做过边界收敛）。 */
    fun moveItem(itemId: String, cx: Float, cy: Float) {
        mutateActive { page ->
            page.withItems(page.items.map { if (it.id == itemId) it.moved(cx, cy) else it })
        }
    }

    /** 目标位置是否空着：不和自己、也不和其他元素重叠。 */
    fun canPlace(itemId: String, cx: Float, cy: Float, w: Float, h: Float): Boolean =
        !PageLayout.isOccupied(_activePage.value.items, itemId, cx, cy, w, h)

    /**
     * 整片区域互换：落点框住的一片元素（不论几个）与拖动元素整体交换位置。
     * 只有两边占用格数完全一致、区域被恰好填满时才写回；返回 false 交给调用方弹回原位。
     */
    fun swapWithTarget(itemId: String, cx: Float, cy: Float): Boolean {
        val page = _activePage.value
        val plan = PageLayout.regionSwapPlan(page.items, itemId, cx, cy) ?: return false
        mutateActive { p ->
            p.withItems(p.items.map { item ->
                val to = plan[item.id] ?: return@map item
                item.moved(to.first, to.second)
            })
        }
        return true
    }

    /** 缩放结束：中心点与尺寸一起写回，避免拖动右下角时元素整体跑位。 */
    fun setItemBox(itemId: String, cx: Float, cy: Float, w: Float, h: Float) {
        mutateActive { page ->
            val cur = page.items.firstOrNull { it.id == itemId } ?: return@mutateActive page
            var fw = w.coerceIn(0.06f, 1f)
            var fh = h.coerceIn(0.04f, 1f)
            // 方向键盘这类等比组件强制正方形。
            // 注意必须按「格数」比较：fw 是画布宽占比（1 格 = 0.2），fh 是画布高占比
            // （1 格高 ≈ 0.1），直接 minOf(fw, fh) 会把 3 格高当成比 3 格宽更小，
            // 宽度被压成 1.67 格，方向键盘就永远是竖长条。
            if (cur.kind.uniform) {
                val side = minOf(fw / PageGrid.CELL_W, fh / PageGrid.CELL_H).coerceAtLeast(1f)
                fw = side * PageGrid.CELL_W
                fh = side * PageGrid.CELL_H
            }
            // 缩放手柄固定在元素右下角，整个手势里左上角必须保持不动。
            // 旧实现用传入的 cx/cy（放大后的中心）反推 left/top：退让到更小尺寸时，
            // 元素会整体向右下平移半格，正好压住右/下邻居，于是一路退到 2×2——
            // 表现就是"3×3 再往外拖反而跳回 2×2"。
            var left = (cur.cx - cur.w / 2f).coerceIn(0f, (1f - fw).coerceAtLeast(0f))
            var top = (cur.cy - cur.h / 2f).coerceIn(0f, (1f - fh).coerceAtLeast(0f))

            // 与邻居的重叠数量：只有在"变得更糟"时才拒绝写入。
            // 允许不变或变少，这样历史上已经被压住的元素可以靠缩小自己救回来。
            fun overlapCount(l: Float, t: Float, ww: Float, hh: Float): Int = page.items.count {
                it.id != itemId && PageLayout.overlaps(
                    l + ww / 2f, t + hh / 2f, ww, hh, it.cx, it.cy, it.w, it.h
                )
            }
            val before = overlapCount(cur.cx - cur.w / 2f, cur.cy - cur.h / 2f, cur.w, cur.h)
            if (overlapCount(left, top, fw, fh) > before) {
                // 目标尺寸压住邻居：逐格退让，找"不增加重叠"的最大边长。
                // 旧实现直接放弃写入，预览显示的是放大的尺寸、松手却跳回旧尺寸，
                // 看起来就是"再往外拖一点反而变小"。
                if (!cur.kind.uniform) return@mutateActive page
                val maxSide = minOf(fw / PageGrid.CELL_W, fh / PageGrid.CELL_H)
                    .roundToInt().coerceAtLeast(1)
                // 退让下限 = 当前边长：放大被卡住时只能停在原尺寸，
                // 绝不能为了"让开邻居"把正在放大的元素反而缩小。
                val curSide = minOf(cur.w / PageGrid.CELL_W, cur.h / PageGrid.CELL_H)
                val floorSide = ceil(curSide - 0.01f).toInt().coerceAtLeast(1)
                var fitted = false
                var k = maxSide - 1
                while (k >= floorSide) {
                    val tw = k * PageGrid.CELL_W
                    val th = k * PageGrid.CELL_H
                    if (overlapCount(left, top, tw, th) <= before) {
                        fw = tw
                        fh = th
                        fitted = true
                        break
                    }
                    k--
                }
                if (!fitted) return@mutateActive page
            }

            val updated = cur.copy(
                cx = (left + fw / 2f).coerceIn(0f, 1f),
                cy = (top + fh / 2f).coerceIn(0f, 1f),
                w = fw,
                h = fh
            )
            page.withItems(page.items.map { if (it.id == itemId) updated else it })
        }
    }

    /** 把某个按键换成别的功能。 */
    fun setItemAction(itemId: String, actionId: String) {
        val action = ButtonAction.fromId(actionId) ?: return
        mutateActive { page ->
            page.withItems(page.items.map { if (it.id == itemId) it.withAction(action) else it })
        }
    }

    /** 按键摇杆：设置某个方向（0 上 / 1 左 / 2 下 / 3 右）绑定的键盘按键。 */
    fun setStickKey(itemId: String, dir: Int, keyCode: Int) {
        if (dir !in 0..3 || keyCode <= 0) return
        mutateActive { page ->
            page.withItems(
                page.items.map { item ->
                    if (item.id == itemId && item.kind == ItemKind.STICK_DIR) {
                        val keys = item.stickKeys.toMutableList()
                        if (keys.size != 4) { keys.clear(); keys.addAll(DEFAULT_STICK_KEYS) }
                        keys[dir] = keyCode
                        item.copy(stickKeys = keys)
                    } else item
                }
            )
        }
    }

    /** 自由画布里的按键摇杆：按子项下标设置某个方向的按键。 */
    fun setFreeChildStickKey(index: Int, dir: Int, keyCode: Int) {
        if (dir !in 0..3 || keyCode <= 0) return
        mutateActive { page ->
            if (index !in page.freeChildren.indices) return@mutateActive page
            page.withFreeChildren(
                page.freeChildren.mapIndexed { i, c ->
                    if (i == index && c.kind == ItemKind.STICK_DIR) {
                        val keys = c.stickKeys.toMutableList()
                        if (keys.size != 4) { keys.clear(); keys.addAll(DEFAULT_STICK_KEYS) }
                        keys[dir] = keyCode
                        c.copy(stickKeys = keys)
                    } else c
                }
            )
        }
    }

    /** 移除元素。旧版遗留的状态栏等必备组件不可删除。 */
    fun removeItem(itemId: String) {
        mutateActive { page ->
            val target = page.items.firstOrNull { it.id == itemId }
            if (target == null || isPinnedItem(target)) page
            else page.withItems(page.items.filterNot { it.id == itemId })
        }
    }

    /**
     * 重排当前页按键的先后顺序（横屏按键网格拖动换位后写回）。
     * 只重排 KEY 元素在列表里的槽位，其他组件保持原位；没覆盖到的按键维持原顺序。
     */
    fun reorderKeys(orderedIds: List<String>) {
        mutateActive { page ->
            val byId = page.items.filter { it.kind == ItemKind.KEY }.associateBy { it.id }
            val ordered = orderedIds.mapNotNull { byId[it] }
            if (ordered.size != byId.size || ordered.toSet().size != ordered.size) return@mutateActive page
            var i = 0
            page.withItems(page.items.map { item ->
                if (item.kind == ItemKind.KEY) ordered[i++] else item
            })
        }
    }

    /**
     * 添加一个功能按键：放进第一个空网格，默认 1×1 格。
     * [allowOverflow] = true 时（横屏按键区，自动排列不看坐标），
     * 整页没空位也会找一个冲突最少的格子放下，避免"没有空位"而无法添加。
     */
    fun addAction(actionId: String, allowOverflow: Boolean = false): Boolean {
        val action = ButtonAction.fromId(actionId) ?: return false
        val page = _activePage.value
        // 自由画布没有网格：按键直接作为画布里的自由按钮添加
        if (page.freeform) return appendFreeChild(ItemKind.KEY, action)
        val spot = firstFreeCell(page) ?: if (allowOverflow) leastOccupiedCell(page) else return false
        val (cx, cy) = spot
        val item = PageItem(
            id = "add_${System.currentTimeMillis()}_${page.items.size}",
            kind = ItemKind.KEY,
            action = action,
            cx = cx, cy = cy,
            w = PageGrid.CELL_W,
            h = PageGrid.CELL_H
        )
        mutateActive { it.withItems(it.items + item) }
        return true
    }

    /**
     * 批量添加按键：一次算好所有落点，只写一次存档、只触发一次重组。
     * 网格页按空位顺序逐个落座，空位不够时只添加放得下的部分；
     * 自由画布逐个小按钮铺开。返回实际添加的数量。
     */
    fun addActions(actionIds: List<String>): Int {
        val actions = actionIds.mapNotNull { ButtonAction.fromId(it) }
        if (actions.isEmpty()) return 0
        val page = _activePage.value
        if (page.freeform) {
            var children = page.freeChildren
            actions.forEach { action ->
                val (w, h) = CanvasChild.defaultSize(ItemKind.KEY)
                val (x, y) = findFreeSpot(children, w, h)
                children = children + CanvasChild(action, x, y, w, h, ItemKind.KEY, 0)
            }
            mutateActive { it.withFreeChildren(children) }
            return actions.size
        }
        var items = page.items
        var added = 0
        actions.forEach { action ->
            val (cx, cy) = firstFreeCell(page.copy(items = items)) ?: return@forEach
            items = items + PageItem(
                id = "add_${System.currentTimeMillis()}_${items.size}",
                kind = ItemKind.KEY,
                action = action,
                cx = cx, cy = cy,
                w = PageGrid.CELL_W,
                h = PageGrid.CELL_H
            )
            added++
        }
        if (added > 0) mutateActive { it.withItems(items) }
        return added
    }

    /** 写回自由画布的全部子项（拖动 / 缩放 / 增删后调用）。 */
    fun setFreeChildren(children: List<CanvasChild>) {
        mutateActive { it.withFreeChildren(children) }
    }

    /** 更换自由画布里某个按钮的功能（按画布子项下标定位）。 */
    fun setFreeChildAction(index: Int, actionId: String) {
        val action = ButtonAction.fromId(actionId) ?: return
        mutateActive { page ->
            if (index !in page.freeChildren.indices) return@mutateActive page
            page.withFreeChildren(
                page.freeChildren.mapIndexed { i, c ->
                    if (i == index && c.kind == ItemKind.KEY) c.copy(action = action) else c
                }
            )
        }
    }

    /** 从自由画布上删除一个按钮（按子项下标）。 */
    fun removeFreeChild(index: Int) {
        mutateActive { page ->
            if (index !in page.freeChildren.indices) return@mutateActive page
            page.withFreeChildren(page.freeChildren.filterIndexed { i, _ -> i != index })
        }
    }

    /** 清空自由画布里的所有按钮，页面仍然是自由画布。 */
    fun clearFreeChildren() {
        mutateActive { it.withFreeChildren(emptyList()) }
    }

    /** 往自由画布里添加一个按键或组件，自动落在第一个不重叠的位置。 */
    fun appendFreeChild(kind: ItemKind, action: ButtonAction? = null, mode: Int = 0): Boolean {
        val page = _activePage.value
        if (!page.freeform) return false
        val (w, h) = CanvasChild.defaultSize(kind)
        val (x, y) = findFreeSpot(page.freeChildren, w, h)
        val child = CanvasChild(action, x, y, w, h, kind, mode)
        mutateActive { it.withFreeChildren(it.freeChildren + child) }
        return true
    }

    /**
     * 找第一个放得下 [w]×[h] 的空位：从上往下、从左往右扫描，
     * 和已有子项留一点缝。整页排满时退回中心（允许叠放，由用户自己拖开）。
     */
    private fun findFreeSpot(
        children: List<CanvasChild>,
        w: Float,
        h: Float
    ): Pair<Float, Float> {
        val stepX = 0.02f
        val stepY = 0.02f
        val maxX = 1f - w / 2f
        val maxY = 1f - h / 2f
        var y = h / 2f
        while (y <= maxY + 1e-4f) {
            var x = w / 2f
            while (x <= maxX + 1e-4f) {
                val free = children.none { c ->
                    abs(c.x - x) < (c.w + w) / 2f + 0.004f &&
                        abs(c.y - y) < (c.h + h) / 2f + 0.004f
                }
                if (free) return x to y
                x += stepX
            }
            y += stepY
        }
        return 0.5f to 0.5f
    }

    /** 调整触控板内部的分隔位置：左侧触控板占总宽度的比例。 */
    fun setItemSplit(itemId: String, split: Float) {
        mutateActive { page ->
            page.withItems(
                page.items.map {
                    if (it.id == itemId) it.copy(split = split.coerceIn(0.2f, 0.95f)) else it
                }
            )
        }
    }

    /**
     * 网格画布触控板：是否显示右侧滚动条。组件总尺寸不受滚动条影响（恒为 2×2 起步），
     * 滚动条从组件内部右侧划出 0.5 格。打开时把 split 重置为「滚动条恰好 0.5 格」，
     * 关闭时只切显隐、不改任何尺寸或位置。
     */
    fun setItemShowScroll(itemId: String, showScroll: Boolean, landscape: Boolean = false) {
        mutateActive { page ->
            page.withItems(
                page.items.map {
                    if (it.id == itemId && it.kind == ItemKind.TOUCHPAD && it.showScroll != showScroll) {
                        // 宽度不超过 2.5 格不允许开启（关闭总是允许）；横屏宽度看逻辑高 h
                        if (showScroll && !CanvasChild.canShowScroll(it.w, it.h, false, landscape)) it
                        else {
                            val nsplit = if (showScroll)
                                CanvasChild.splitForMinScroll(it.w, freeform = false) else it.split
                            it.copy(showScroll = showScroll, split = nsplit)
                        }
                    } else it
                }
            )
        }
    }

    /** 自由画布子项：触控板是否显示右侧滚动条。组件总尺寸不变，滚动条从内部右侧划出，打开时重置 split。 */
    fun setFreeChildShowScroll(index: Int, showScroll: Boolean, landscape: Boolean = false) {
        mutateActive { page ->
            if (index !in page.freeChildren.indices) return@mutateActive page
            page.withFreeChildren(
                page.freeChildren.mapIndexed { i, c ->
                    if (i == index && c.kind == ItemKind.TOUCHPAD && c.showScroll != showScroll) {
                        // 宽度不足 5 格不允许开启（关闭总是允许）；横屏宽度看逻辑高 h
                        if (showScroll && !CanvasChild.canShowScroll(c.w, c.h, true, landscape)) c
                        else {
                            val nsplit = if (showScroll)
                                CanvasChild.splitForMinScroll(c.w, freeform = true) else c.split
                            c.copy(showScroll = showScroll, split = nsplit)
                        }
                    } else c
                }
            )
        }
    }

    /**
     * 添加一个组件（方向键盘 / 触控板 / 音量条）。同一页同类组件只保留一个。
     * [allowOverflow] 同 [addAction]：横屏组件区自动布局，不依赖竖屏画布空位。
     */
    fun addWidget(kind: ItemKind, allowOverflow: Boolean = false): Boolean {
        if (kind == ItemKind.KEY) return false
        // 滚动条已并入触控板，不再单独添加
        if (kind == ItemKind.SCROLL) return false
        // 自由画布是整页形态，不是画布里的组件：清空网格元素，整页切成自由摆放。
        // 之前在自由画布里摆过的按钮保留，方便临时切回去再切回来。
        if (kind == ItemKind.FULLCANVAS) {
            mutateActive { it.copy(freeform = true, items = emptyList()) }
            return true
        }
        val page = _activePage.value
        if (page.items.any { it.kind == kind }) return false
        // 一律以最小形态落地，添加后由用户拖右下角放大；触控板默认不带滚动条，本体最小 2×2。
        val (cols, rows) = ItemKind.defaultCells(kind)
        val (col, row) = firstFreeBlock(page, cols, rows)
            ?: if (allowOverflow) 0 to 0 else return false
        val w = cols * PageGrid.CELL_W
        val h = rows * PageGrid.CELL_H
        val item = PageItem(
            id = "widget_${kind.key}_${System.currentTimeMillis()}",
            kind = kind,
            action = null,
            cx = col * PageGrid.CELL_W + w / 2f,
            cy = row * PageGrid.CELL_H + h / 2f,
            w = w,
            h = h
        )
        mutateActive { it.withItems(it.items + item) }
        return true
    }

    /** 第一个没有被任何元素覆盖的格子；整页占满时返回 null。 */
    private fun firstFreeCell(page: ControlPage): Pair<Float, Float>? {
        for (row in 0 until PageGrid.ROWS) {
            for (col in 0 until PageGrid.COLS) {
                val cx = PageGrid.cx(col)
                val cy = PageGrid.cy(row)
                if (!PageLayout.isOccupied(page.items, null, cx, cy, PageGrid.CELL_W, PageGrid.CELL_H)) {
                    return cx to cy
                }
            }
        }
        return null
    }

    /**
     * 页面已满时的兜底落点：挑一个与现有元素重叠最少的格子。
     * 只服务于横屏（按键区按列表自动排列，坐标不影响横屏显示），
     * 尽量让竖屏下的重叠也最小。
     */
    private fun leastOccupiedCell(page: ControlPage): Pair<Float, Float> {
        var bestX = PageGrid.cx(0)
        var bestY = PageGrid.cy(0)
        var bestCount = Int.MAX_VALUE
        for (row in 0 until PageGrid.ROWS) {
            for (col in 0 until PageGrid.COLS) {
                val cx = PageGrid.cx(col)
                val cy = PageGrid.cy(row)
                val count = page.items.count {
                    PageLayout.overlaps(
                        cx, cy, PageGrid.CELL_W, PageGrid.CELL_H,
                        it.cx, it.cy, it.w, it.h
                    )
                }
                if (count == 0) return cx to cy
                if (count < bestCount) {
                    bestCount = count
                    bestX = cx
                    bestY = cy
                }
            }
        }
        return bestX to bestY
    }

    /** 第一块能放下 cols×rows 格（可含 0.5 格）的空白区域；放不下时返回 null。 */
    private fun firstFreeBlock(page: ControlPage, cols: Float, rows: Float): Pair<Int, Int>? {
        val blockW = cols * PageGrid.CELL_W
        val blockH = rows * PageGrid.CELL_H
        // 起始列 / 行必须让整块（含半格）仍落在画布内：col + cols <= COLS
        val maxCol = (PageGrid.COLS - cols).toInt()
        val maxRow = (PageGrid.ROWS - rows).toInt()
        for (row in 0..maxRow) {
            for (col in 0..maxCol) {
                val cx = col * PageGrid.CELL_W + blockW / 2f
                val cy = row * PageGrid.CELL_H + blockH / 2f
                if (!PageLayout.isOccupied(page.items, null, cx, cy, blockW, blockH)) return col to row
            }
        }
        return null
    }

    private fun save(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
    }

    fun setVibrateOnTap(v: Boolean) { _vibrateOnTap.value = v; save { putBoolean("vibrateOnTap", v) } }
    fun setPointerSpeed(v: Float) {
        val fixed = v.coerceIn(40f, 100f)
        _pointerSpeed.value = fixed
        save { putFloat("pointerSpeed", fixed) }
    }
    fun setPointerInertia(v: Boolean) { _pointerInertia.value = v; save { putBoolean("pointerInertia", v) } }
    fun setScrollSpeed(v: Float) {
        val fixed = v.coerceIn(40f, 100f)
        _scrollSpeed.value = fixed
        save { putFloat("scrollSpeed", fixed) }
    }
    fun setNaturalScroll(v: Boolean) { _naturalScroll.value = v; save { putBoolean("naturalScroll", v) } }
    fun setScrollHaptic(v: Boolean) { _scrollHaptic.value = v; save { putBoolean("scrollHapticOn", v) } }
    fun setAirMouse(v: Boolean) { _airMouse.value = v; save { putBoolean("airMouse", v) } }
    fun setAirMouseSensitivity(v: Float) { _airMouseSensitivity.value = v; save { putFloat("airMouseSensPct", v) } }
    fun setAirMouseInvertX(v: Boolean) { _airMouseInvertX.value = v; save { putBoolean("airMouseInvertX", v) } }
    fun setAirMouseInvertY(v: Boolean) { _airMouseInvertY.value = v; save { putBoolean("airMouseInvertY", v) } }
    fun setKeyVibrate(v: Boolean) { _keyVibrate.value = v; save { putBoolean("keyVibrate", v) } }
    fun setStickVibrate(v: Boolean) { _stickVibrate.value = v; save { putBoolean("stickVibrate", v) } }
    fun setVolumeKeyMapEnabled(v: Boolean) {
        _volumeKeyMapEnabled.value = v; save { putBoolean("volumeKeyMapEnabled", v) }
    }
    fun setVolumeUpAction(id: String) {
        _volumeUpAction.value = id; save { putString("volumeUpAction", id) }
    }
    fun setVolumeDownAction(id: String) {
        _volumeDownAction.value = id; save { putString("volumeDownAction", id) }
    }
    fun setAllowRotation(v: Boolean) { _allowRotation.value = v; save { putBoolean("allowRotation", v) } }
    fun setStartFullscreen(v: Boolean) { _startFullscreen.value = v; save { putBoolean("startFullscreen", v) } }
    fun setReconnectOnStart(v: Boolean) { _reconnectOnStart.value = v; save { putBoolean("reconnectOnStart", v) } }
    fun setKeepAwake(v: Boolean) { _keepAwake.value = v; save { putBoolean("keepAwake", v) } }
    fun setBurnSafe(v: Boolean) { _burnSafe.value = v; save { putBoolean("burnSafe", v) } }

    fun resetAll() {
        save {
            putBoolean("vibrateOnTap", true)
            putFloat("pointerSpeed", 80f); putFloat("scrollSpeed", 80f)
            putBoolean("pointerInertia", true)
            putBoolean("naturalScroll", false); putBoolean("scrollHapticOn", true)
            putBoolean("airMouse", false); putFloat("airMouseSensPct", 80f)
            putBoolean("airMouseInvertX", false); putBoolean("airMouseInvertY", false)
            putBoolean("keyVibrate", true)
            putBoolean("stickVibrate", true)
            putBoolean("volumeKeyMapEnabled", false)
            putString("volumeUpAction", "vol_up"); putString("volumeDownAction", "vol_down")
            putBoolean("allowRotation", true); putBoolean("startFullscreen", true)
            putBoolean("reconnectOnStart", true)
            putBoolean("keepAwake", false); putBoolean("burnSafe", false)
            remove(PAGES_KEY)
            remove(ACTIVE_PAGE_KEY)
        }
        _vibrateOnTap.value = true
        _pointerSpeed.value = 80f; _scrollSpeed.value = 80f
        _pointerInertia.value = true
        _naturalScroll.value = false; _scrollHaptic.value = true
        _airMouse.value = false; _airMouseSensitivity.value = 80f
        _airMouseInvertX.value = false; _airMouseInvertY.value = false
        _keyVibrate.value = true
        _stickVibrate.value = true
        _volumeKeyMapEnabled.value = false
        _volumeUpAction.value = "vol_up"; _volumeDownAction.value = "vol_down"
        _allowRotation.value = true; _startFullscreen.value = true
        _reconnectOnStart.value = true
        _keepAwake.value = false; _burnSafe.value = false
        _pages.value = ControlPage.BUILT_IN
        _activePageId.value = ControlPage.PC.id
        _activePage.value = ControlPage.PC
        persistPages()
        save { putString(ACTIVE_PAGE_KEY, ControlPage.PC.id) }
    }
}
