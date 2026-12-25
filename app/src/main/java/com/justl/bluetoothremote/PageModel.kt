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

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 页面模型：自由画布 + 5×10 网格。
 *
 * 每个页面由一组 [PageItem] 组成，位置与尺寸都用**归一化坐标**（0..1）描述，
 * 但会吸附到 [PageGrid] 定义的网格上：横向 5 格、竖向 9 格。
 * 这样横竖屏、不同分辨率共用同一份布局，编辑时按键又能自动对齐。
 */

/**
 * 底层布局网格：横向 5 格、竖向 9 格。
 * 触控板默认占 4×4 格，滚动条默认 1×3 格，普通按键 1×1 格。
 */
object PageGrid {
    const val COLS = 5
    const val ROWS = 10
    const val CELL_W = 1f / COLS   // 0.2
    const val CELL_H = 1f / ROWS   // 0.1

    /** 第 col 列（跨 spanX 格）的中心横坐标。 */
    fun cx(col: Int, spanX: Int = 1): Float = (col + spanX / 2f) * CELL_W

    /** 第 row 行（跨 spanY 格）的中心纵坐标。 */
    fun cy(row: Int, spanY: Int = 1): Float = (row + spanY / 2f) * CELL_H
}

/** 功能选择面板的一组按键：cols 控制每行列数，compact 用小键帽（字母 / 数字 / F 键）。 */
data class PickerGroup(
    val title: String,
    val actions: List<ButtonAction>,
    val cols: Int = 3,
    val compact: Boolean = false
)

/** 按压行为，决定渲染层用哪种手势修饰符。 */
enum class PressMode { CLICK, REPEAT, HOLD }

/**
 * 一个可绑定到按键的功能。id 为持久化用的稳定标识，不要随意改动。
 * icon 为图标 key，由 UI 层映射到具体 ImageVector；空串表示以文字图形显示。
 */
enum class ButtonAction(
    val id: String,
    val label: String,
    val hint: String,
    val icon: String,
    val press: PressMode,
    /** 键面文字：有值时按键以它为主显示（如 F5 键主显 F5），图标只做辅助。 */
    val keyFace: String = "",
    /** 非 0 时直接按这个 HID 键码发送，字母 / 数字 / F 键共用同一条发送逻辑。 */
    val hidKey: Int = 0,
    /** 组合键的修饰键位（Ctrl / Shift / Alt / Win），与 hidKey 一起发送。 */
    val mod: Int = 0,
    /** 手柄按钮索引 0..10（-1 = 非手柄键）：按下发 Report 4 的对应 bit。 */
    val padBit: Int = -1,
    /** 手柄扳机索引：0 = LT（按钮位 6），1 = RT（按钮位 7），-1 = 非扳机。 */
    val triggerIndex: Int = -1
) {
    // ---- 功能键 F1–F12 ----
    F1("f1", "F1", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F1),
    F2("f2", "F2", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F2),
    F3("f3", "F3", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F3),
    F4("f4", "F4", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F4),
    F5("f5", "F5", "刷新 · 全屏", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F5),
    F6("f6", "F6", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F6),
    F7("f7", "F7", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F7),
    F8("f8", "F8", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F8),
    F9("f9", "F9", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F9),
    F10("f10", "F10", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F10),
    F11("f11", "F11", "全屏", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F11),
    F12("f12", "F12", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F12),

    // ---- 编辑键 ----
    ESC("esc", "Esc", "退出", "", PressMode.CLICK),
    TAB("tab", "Tab", "切换焦点", "", PressMode.CLICK),
    ENTER("enter", "Enter", "确认", "", PressMode.CLICK),
    SPACE("space", "空格", "翻页", "", PressMode.CLICK),
    BACKSPACE("backspace", "⌫", "退格", "", PressMode.HOLD),
    DEL("del", "Del", "删除", "", PressMode.HOLD),

    // ---- 演示 / 翻页 ----
    PAGE_UP("page_up", "PgUp", "上一页", "page_up", PressMode.CLICK),
    PAGE_DOWN("page_down", "PgDn", "下一页", "page_down", PressMode.CLICK),
    BLACK_SCREEN("black", "黑屏", "", "black_screen", PressMode.CLICK, keyFace = "B"),

    // ---- 媒体 ----
    PLAY_PAUSE("play_pause", "播放", "", "play_pause", PressMode.CLICK),
    PREV_TRACK("prev_track", "上一曲", "", "prev_track", PressMode.CLICK),
    NEXT_TRACK("next_track", "下一曲", "", "next_track", PressMode.CLICK),

    // ---- 音量 ----
    VOL_UP("vol_up", "音量+", "", "vol_up", PressMode.REPEAT),
    MUTE("mute", "静音", "", "mute", PressMode.CLICK),
    VOL_DOWN("vol_down", "音量−", "", "vol_down", PressMode.REPEAT),

    // ---- 窗口 / 系统 ----
    SWITCH_WIN("switch_win", "切换窗口", "Alt+Tab", "switch", PressMode.CLICK),
    DESKTOP("desktop", "桌面", "Win+D", "home", PressMode.CLICK),
    BACK("back", "后退", "Alt+←", "back", PressMode.CLICK),
    START("start", "开始", "", "windows", PressMode.CLICK),

    // ---- 安卓系统键（直接发 Consumer，不依赖任何模式开关） ----
    ANDROID_BACK("android_back", "安卓返回", "", "android_back", PressMode.CLICK),
    ANDROID_HOME("android_home", "安卓主页", "", "android_home", PressMode.CLICK),
    ANDROID_TASKS("android_tasks", "安卓任务", "", "android_tasks", PressMode.CLICK),
    ANDROID_POWER("android_power", "电源", "锁屏 / 睡眠", "power", PressMode.CLICK),
    ANDROID_MENU("android_menu", "菜单", "选项菜单", "menu", PressMode.CLICK),

    // ---- 游戏手柄按钮（HID Report 4，按住保持、松手释放）----
    // 位序对齐 Windows / 浏览器 Gamepad API 标准映射（按 HID Button 编号，不是字节位置）：
    //   buttons[0..11] = A B X Y LB RB LT RT View Menu LS RS
    //   buttons[12..15] = D-pad 上/下/左/右（十字键改用普通按钮位，Hat/POV 在标准映射里不认）
    //   buttons[16] = Guide
    // 之前 Guide 在位 12 → 被主机识别成「D-pad 上」；十字键走 Hat switch → 标准映射不读。
    // 位 0..11 保持不变（用户实测这几个都正常），仅把 Guide 移到 16。
    PAD_A("pad_a", "手柄 A", "", "", PressMode.HOLD, keyFace = "A", padBit = 0),
    PAD_B("pad_b", "手柄 B", "", "", PressMode.HOLD, keyFace = "B", padBit = 1),
    PAD_X("pad_x", "手柄 X", "", "", PressMode.HOLD, keyFace = "X", padBit = 2),
    PAD_Y("pad_y", "手柄 Y", "", "", PressMode.HOLD, keyFace = "Y", padBit = 3),
    PAD_LB("pad_lb", "手柄 LB", "", "", PressMode.HOLD, keyFace = "LB", padBit = 4),
    PAD_RB("pad_rb", "手柄 RB", "", "", PressMode.HOLD, keyFace = "RB", padBit = 5),
    PAD_SELECT("pad_select", "手柄 视图键", "View / Back", "gamepad_view", PressMode.HOLD, keyFace = "VIEW", padBit = 8),
    PAD_START("pad_start", "手柄 菜单键", "Menu / Start", "gamepad_menu", PressMode.HOLD, keyFace = "MENU", padBit = 9),
    PAD_LS("pad_ls", "手柄 LS", "左摇杆按下", "", PressMode.HOLD, keyFace = "LS", padBit = 10),
    PAD_RS("pad_rs", "手柄 RS", "右摇杆按下", "", PressMode.HOLD, keyFace = "RS", padBit = 11),
    PAD_GUIDE("pad_guide", "手柄 Guide", "Xbox / 主页键", "gamepad_guide", PressMode.HOLD, keyFace = "G", padBit = 16),
    // 扳机：只走按钮位（描述符 Z / Rx 轴已分配给右摇杆，扳机写轴会被当成右摇杆移动）
    PAD_LT("pad_lt", "手柄 LT", "左扳机", "", PressMode.HOLD, keyFace = "LT", padBit = 6, triggerIndex = 0),
    PAD_RT("pad_rt", "手柄 RT", "右扳机", "", PressMode.HOLD, keyFace = "RT", padBit = 7, triggerIndex = 1),

    // ---- 鼠标：同一套鼠标外形，左 / 中 / 右键各自高亮对应位置 ----
    LEFT_CLICK("left_click", "左键", "", "mouse_left", PressMode.CLICK),
    MIDDLE_CLICK("middle_click", "中键", "", "mouse_middle", PressMode.CLICK),
    RIGHT_CLICK("right_click", "右键", "", "mouse_right", PressMode.CLICK),
    SCROLL_UP("scroll_up", "上滚", "", "scroll_up", PressMode.REPEAT),
    SCROLL_DOWN("scroll_down", "下滚", "", "scroll_down", PressMode.REPEAT),

    // ---- 面板 ----
    SHORTCUTS("shortcuts", "快捷键", "", "shortcuts", PressMode.CLICK),
    KEYBOARD("keyboard", "键盘", "", "keyboard", PressMode.CLICK),

    // ---- 字母键 ----
    LETTER_A("key_a", "A", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_A),
    LETTER_B("key_b", "B", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_B),
    LETTER_C("key_c", "C", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_C),
    LETTER_D("key_d", "D", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_D),
    LETTER_E("key_e", "E", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_E),
    LETTER_F("key_f", "F", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_F),
    LETTER_G("key_g", "G", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_G),
    LETTER_H("key_h", "H", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_H),
    LETTER_I("key_i", "I", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_I),
    LETTER_J("key_j", "J", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_J),
    LETTER_K("key_k", "K", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_K),
    LETTER_L("key_l", "L", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_L),
    LETTER_M("key_m", "M", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_M),
    LETTER_N("key_n", "N", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_N),
    LETTER_O("key_o", "O", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_O),
    LETTER_P("key_p", "P", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_P),
    LETTER_Q("key_q", "Q", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_Q),
    LETTER_R("key_r", "R", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_R),
    LETTER_S("key_s", "S", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_S),
    LETTER_T("key_t", "T", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_T),
    LETTER_U("key_u", "U", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_U),
    LETTER_V("key_v", "V", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_V),
    LETTER_W("key_w", "W", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_W),
    LETTER_X("key_x", "X", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_X),
    LETTER_Y("key_y", "Y", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_Y),
    LETTER_Z("key_z", "Z", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_Z),

    // ---- 数字键 ----
    DIGIT_1("num_1", "1", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_1),
    DIGIT_2("num_2", "2", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_2),
    DIGIT_3("num_3", "3", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_3),
    DIGIT_4("num_4", "4", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_4),
    DIGIT_5("num_5", "5", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_5),
    DIGIT_6("num_6", "6", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_6),
    DIGIT_7("num_7", "7", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_7),
    DIGIT_8("num_8", "8", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_8),
    DIGIT_9("num_9", "9", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_9),
    DIGIT_0("num_0", "0", "", "", PressMode.CLICK, hidKey = HidReportBuilder.KEY_0),

    // ---- 符号键 ----
    MINUS("sym_minus", "减号", "", "", PressMode.CLICK, keyFace = "-", hidKey = HidReportBuilder.KEY_MINUS),
    EQUAL("sym_equal", "等号", "", "", PressMode.CLICK, keyFace = "=", hidKey = HidReportBuilder.KEY_EQUAL),
    LBRACKET("sym_lbracket", "左方括号", "", "", PressMode.CLICK, keyFace = "[", hidKey = HidReportBuilder.KEY_LEFT_BRACKET),
    RBRACKET("sym_rbracket", "右方括号", "", "", PressMode.CLICK, keyFace = "]", hidKey = HidReportBuilder.KEY_RIGHT_BRACKET),
    BACKSLASH("sym_backslash", "反斜杠", "", "", PressMode.CLICK, keyFace = "\\", hidKey = HidReportBuilder.KEY_BACKSLASH),
    SEMICOLON("sym_semicolon", "分号", "", "", PressMode.CLICK, keyFace = ";", hidKey = HidReportBuilder.KEY_SEMICOLON),
    QUOTE("sym_quote", "单引号", "", "", PressMode.CLICK, keyFace = "'", hidKey = HidReportBuilder.KEY_QUOTE),
    BACKTICK("sym_backtick", "反引号", "", "", PressMode.CLICK, keyFace = "`", hidKey = HidReportBuilder.KEY_BACKTICK),
    COMMA("sym_comma", "逗号", "", "", PressMode.CLICK, keyFace = ",", hidKey = HidReportBuilder.KEY_COMMA),
    DOT("sym_dot", "句点", "", "", PressMode.CLICK, keyFace = ".", hidKey = HidReportBuilder.KEY_DOT),
    SLASH("sym_slash", "斜杠", "", "", PressMode.CLICK, keyFace = "/", hidKey = HidReportBuilder.KEY_SLASH),

    // ---- 编辑 / 导航 ----
    INSERT("insert", "插入", "", "insert", PressMode.CLICK, keyFace = "Ins", hidKey = HidReportBuilder.KEY_INSERT),
    HOME_KEY("home", "回到行首", "", "line_home", PressMode.CLICK, keyFace = "Home", hidKey = HidReportBuilder.KEY_HOME),
    END_KEY("end", "跳到行尾", "", "line_end", PressMode.CLICK, keyFace = "End", hidKey = HidReportBuilder.KEY_END),
    ARROW_UP("arrow_up", "方向上", "", "", PressMode.CLICK, keyFace = "↑", hidKey = HidReportBuilder.KEY_UP_ARROW),
    ARROW_DOWN("arrow_down", "方向下", "", "", PressMode.CLICK, keyFace = "↓", hidKey = HidReportBuilder.KEY_DOWN_ARROW),
    ARROW_LEFT("arrow_left", "方向左", "", "", PressMode.CLICK, keyFace = "←", hidKey = HidReportBuilder.KEY_LEFT_ARROW),
    ARROW_RIGHT("arrow_right", "方向右", "", "", PressMode.CLICK, keyFace = "→", hidKey = HidReportBuilder.KEY_RIGHT_ARROW),
    CAPS_LOCK("caps", "大写锁定", "", "caps_lock", PressMode.CLICK, keyFace = "Caps", hidKey = HidReportBuilder.KEY_CAPS_LOCK),
    PRINT_SCREEN("print_screen", "截屏", "", "print", PressMode.CLICK, keyFace = "PrtSc", hidKey = HidReportBuilder.KEY_PRINT_SCREEN),

    // ---- 常用组合键：hidKey + mod 一次发完 ----
    COPY("copy", "复制", "Ctrl+C", "copy", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_C, mod = HidReportBuilder.MOD_LEFT_CTRL),
    PASTE("paste", "粘贴", "Ctrl+V", "paste", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_V, mod = HidReportBuilder.MOD_LEFT_CTRL),
    CUT("cut", "剪切", "Ctrl+X", "cut", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_X, mod = HidReportBuilder.MOD_LEFT_CTRL),
    UNDO("undo", "撤销", "Ctrl+Z", "undo", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_Z, mod = HidReportBuilder.MOD_LEFT_CTRL),
    REDO("redo", "重做", "Ctrl+Y", "redo", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_Y, mod = HidReportBuilder.MOD_LEFT_CTRL),
    SELECT_ALL("select_all", "全选", "Ctrl+A", "select_all", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_A, mod = HidReportBuilder.MOD_LEFT_CTRL),
    SAVE("save", "保存", "Ctrl+S", "save", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_S, mod = HidReportBuilder.MOD_LEFT_CTRL),
    FIND("find", "查找", "Ctrl+F", "find", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_F, mod = HidReportBuilder.MOD_LEFT_CTRL),
    NEW_TAB("new_tab", "新标签", "Ctrl+T", "new_tab", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_T, mod = HidReportBuilder.MOD_LEFT_CTRL),
    CLOSE_TAB("close_tab", "关标签", "Ctrl+W", "close_tab", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_W, mod = HidReportBuilder.MOD_LEFT_CTRL),
    REOPEN_TAB("reopen_tab", "恢复标签", "Ctrl+Shift+T", "reopen_tab", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_T,
        mod = HidReportBuilder.MOD_LEFT_CTRL or HidReportBuilder.MOD_LEFT_SHIFT),
    TASK_MGR("task_mgr", "任务管理", "Ctrl+Shift+Esc", "task_mgr", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_ESC,
        mod = HidReportBuilder.MOD_LEFT_CTRL or HidReportBuilder.MOD_LEFT_SHIFT),
    ALT_F4("alt_f4", "关窗口", "Alt+F4", "close_window", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_F4, mod = HidReportBuilder.MOD_LEFT_ALT),
    WIN_E("win_e", "文件管理", "Win+E", "folder", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_E, mod = HidReportBuilder.MOD_LEFT_GUI),
    WIN_R("win_r", "运行", "Win+R", "run", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_R, mod = HidReportBuilder.MOD_LEFT_GUI),
    LOCK_PC("lock", "锁屏", "Win+L", "lock", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_L, mod = HidReportBuilder.MOD_LEFT_GUI),

    // ---- 组合键补充：浏览器/编辑器高频操作 ----
    NEXT_TAB("next_tab", "下标签", "Ctrl+Tab", "next_tab", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_TAB, mod = HidReportBuilder.MOD_LEFT_CTRL),
    PREV_TAB("prev_tab", "上标签", "Ctrl+Shift+Tab", "prev_tab", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_TAB,
        mod = HidReportBuilder.MOD_LEFT_CTRL or HidReportBuilder.MOD_LEFT_SHIFT),
    BOLD("bold", "加粗", "Ctrl+B", "bold", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_B, mod = HidReportBuilder.MOD_LEFT_CTRL),
    ITALIC("italic", "斜体", "Ctrl+I", "italic", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_I, mod = HidReportBuilder.MOD_LEFT_CTRL),
    UNDERLINE("underline", "下划线", "Ctrl+U", "underline", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_U, mod = HidReportBuilder.MOD_LEFT_CTRL),
    BOOKMARK("bookmark", "收藏", "Ctrl+D", "bookmark", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_D, mod = HidReportBuilder.MOD_LEFT_CTRL),
    TASK_VIEW("task_view", "任务视图", "Win+Tab", "task_view", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_TAB, mod = HidReportBuilder.MOD_LEFT_GUI),
    WIN_SETTINGS("win_settings", "系统设置", "Win+I", "settings", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_I, mod = HidReportBuilder.MOD_LEFT_GUI),
    WIN_SCREENSHOT("win_shot", "截图", "Win+Shift+S", "screenshot", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_S,
        mod = HidReportBuilder.MOD_LEFT_GUI or HidReportBuilder.MOD_LEFT_SHIFT),
    CTRL_ALT_DEL("ctrl_alt_del", "安全选项", "Ctrl+Alt+Del", "security", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_DELETE,
        mod = HidReportBuilder.MOD_LEFT_CTRL or HidReportBuilder.MOD_LEFT_ALT),
    ALT_SPACE("alt_space", "窗口菜单", "Alt+Space", "menu", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_SPACE, mod = HidReportBuilder.MOD_LEFT_ALT),
    SHIFT_TAB("shift_tab", "反切焦点", "Shift+Tab", "reverse_tab", PressMode.CLICK,
        hidKey = HidReportBuilder.KEY_TAB, mod = HidReportBuilder.MOD_LEFT_SHIFT),

    // ---- 独立修饰键：单击发送「修饰键 + 无按键」报告，供游戏/快捷键组合前导使用 ----
    MOD_CTRL("mod_ctrl", "Ctrl", "左 Ctrl", "", PressMode.CLICK,
        hidKey = 0, mod = HidReportBuilder.MOD_LEFT_CTRL),
    MOD_SHIFT("mod_shift", "Shift", "左 Shift", "", PressMode.CLICK,
        hidKey = 0, mod = HidReportBuilder.MOD_LEFT_SHIFT),
    MOD_ALT("mod_alt", "Alt", "左 Alt", "", PressMode.CLICK,
        hidKey = 0, mod = HidReportBuilder.MOD_LEFT_ALT),
    MOD_GUI("mod_gui", "Win", "左 Win", "", PressMode.CLICK,
        hidKey = 0, mod = HidReportBuilder.MOD_LEFT_GUI),

    // ---- 数字小键盘 ----
    NUM_LOCK("num_lock", "Num", "数字锁定", "", PressMode.CLICK, keyFace = "Num",
        hidKey = HidReportBuilder.KEY_NUM_LOCK),
    KP_1("kp_1", "1", "", "", PressMode.CLICK, keyFace = "1", hidKey = HidReportBuilder.KEY_KP_1),
    KP_2("kp_2", "2", "", "", PressMode.CLICK, keyFace = "2", hidKey = HidReportBuilder.KEY_KP_2),
    KP_3("kp_3", "3", "", "", PressMode.CLICK, keyFace = "3", hidKey = HidReportBuilder.KEY_KP_3),
    KP_4("kp_4", "4", "", "", PressMode.CLICK, keyFace = "4", hidKey = HidReportBuilder.KEY_KP_4),
    KP_5("kp_5", "5", "", "", PressMode.CLICK, keyFace = "5", hidKey = HidReportBuilder.KEY_KP_5),
    KP_6("kp_6", "6", "", "", PressMode.CLICK, keyFace = "6", hidKey = HidReportBuilder.KEY_KP_6),
    KP_7("kp_7", "7", "", "", PressMode.CLICK, keyFace = "7", hidKey = HidReportBuilder.KEY_KP_7),
    KP_8("kp_8", "8", "", "", PressMode.CLICK, keyFace = "8", hidKey = HidReportBuilder.KEY_KP_8),
    KP_9("kp_9", "9", "", "", PressMode.CLICK, keyFace = "9", hidKey = HidReportBuilder.KEY_KP_9),
    KP_0("kp_0", "0", "", "", PressMode.CLICK, keyFace = "0", hidKey = HidReportBuilder.KEY_KP_0),
    KP_DOT("kp_dot", "·", "小数点", "", PressMode.CLICK, keyFace = ".", hidKey = HidReportBuilder.KEY_KP_DOT),
    KP_ADD("kp_add", "+", "", "", PressMode.CLICK, keyFace = "+", hidKey = HidReportBuilder.KEY_KP_ADD),
    KP_SUB("kp_sub", "−", "", "", PressMode.CLICK, keyFace = "−", hidKey = HidReportBuilder.KEY_KP_SUB),
    KP_MUL("kp_mul", "×", "", "", PressMode.CLICK, keyFace = "×", hidKey = HidReportBuilder.KEY_KP_MUL),
    KP_DIV("kp_div", "÷", "", "", PressMode.CLICK, keyFace = "÷", hidKey = HidReportBuilder.KEY_KP_DIV),
    KP_ENTER("kp_enter", "↵", "小键盘回车", "", PressMode.CLICK, keyFace = "↵",
        hidKey = HidReportBuilder.KEY_KP_ENTER),

    // ---- Consumer 补充：快进快退 / 亮度 / 应用快捷 ----
    FAST_FORWARD("fast_forward", "快进", "", "fast_forward", PressMode.CLICK),
    REWIND("rewind", "快退", "", "rewind", PressMode.CLICK),
    BRIGHT_UP("bright_up", "亮度+", "", "bright_up", PressMode.REPEAT),
    BRIGHT_DOWN("bright_down", "亮度−", "", "bright_down", PressMode.REPEAT),
    EMAIL("email", "邮件", "", "email", PressMode.CLICK),
    CALCULATOR("calculator", "计算器", "", "calculator", PressMode.CLICK),
    BROWSER("browser", "浏览器", "", "browser", PressMode.CLICK),
    SEARCH("search", "搜索", "", "search", PressMode.CLICK),
    SLEEP("sleep", "睡眠", "", "sleep", PressMode.CLICK, keyFace = "☾"),
    REFRESH("consumer_refresh", "刷新", "", "refresh", PressMode.CLICK),
    EJECT("eject", "弹出", "", "eject", PressMode.CLICK, keyFace = "⏏"),

    // ---- 媒体 / 导航补充 ----
    STOP("stop", "停止", "", "stop", PressMode.CLICK, keyFace = "■"),
    FORWARD("forward", "前进", "Alt+→", "forward", PressMode.CLICK, keyFace = "→");

    companion object {
        fun fromId(id: String?): ButtonAction? = entries.find { it.id == id }
            ?: if (id == "fullscreen") F5 else null   // 旧版「全屏」动作并入 F5

        /** 功能选择面板的分组，顺序即展示顺序；cols / compact 控制紧凑键盘区。 */
        val PICKER_GROUPS: List<PickerGroup> = listOf(
            PickerGroup(
                "常用",
                listOf(
                    ESC, ENTER, TAB, SPACE, BACKSPACE, DEL,
                    PLAY_PAUSE, VOL_UP, VOL_DOWN, MUTE,
                    LEFT_CLICK, RIGHT_CLICK, F5, F11, PAGE_UP, PAGE_DOWN, SWITCH_WIN, DESKTOP
                ),
                cols = 3
            ),
            // 字母 / 数字 / 符号合并到「键盘区」，一次进入按小节查找，不用在多个分类间切换
            PickerGroup(
                "键盘区",
                listOf(
                    LETTER_A, LETTER_B, LETTER_C, LETTER_D, LETTER_E, LETTER_F, LETTER_G, LETTER_H,
                    LETTER_I, LETTER_J, LETTER_K, LETTER_L, LETTER_M, LETTER_N, LETTER_O, LETTER_P,
                    LETTER_Q, LETTER_R, LETTER_S, LETTER_T, LETTER_U, LETTER_V, LETTER_W, LETTER_X,
                    LETTER_Y, LETTER_Z,
                    DIGIT_1, DIGIT_2, DIGIT_3, DIGIT_4, DIGIT_5, DIGIT_6, DIGIT_7, DIGIT_8, DIGIT_9, DIGIT_0,
                    MINUS, EQUAL, LBRACKET, RBRACKET, BACKSLASH, SEMICOLON, QUOTE, BACKTICK, COMMA, DOT, SLASH
                ),
                cols = 6, compact = true
            ),
            PickerGroup("功能键", listOf(F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12), cols = 4, compact = true),
            PickerGroup(
                "快捷键",
                listOf(
                    COPY, PASTE, CUT, UNDO, REDO, SELECT_ALL,
                    SAVE, FIND, NEW_TAB, CLOSE_TAB, REOPEN_TAB, NEXT_TAB, PREV_TAB,
                    BOLD, ITALIC, UNDERLINE, BOOKMARK,
                    TASK_MGR, TASK_VIEW, ALT_F4, WIN_E, WIN_R, WIN_SETTINGS, WIN_SCREENSHOT,
                    CTRL_ALT_DEL, ALT_SPACE, SHIFT_TAB, LOCK_PC
                ),
                cols = 3
            ),
            PickerGroup(
                "修饰/小键盘",
                listOf(
                    MOD_CTRL, MOD_SHIFT, MOD_ALT, MOD_GUI,
                    NUM_LOCK,
                    KP_7, KP_8, KP_9, KP_ADD,
                    KP_4, KP_5, KP_6, KP_SUB,
                    KP_1, KP_2, KP_3, KP_MUL,
                    KP_0, KP_DOT, KP_ENTER, KP_DIV
                ),
                cols = 4, compact = true
            ),
            PickerGroup(
                "编辑 / 导航",
                listOf(
                    ENTER, TAB, SPACE, BACKSPACE, DEL,
                    INSERT, HOME_KEY, END_KEY,
                    ARROW_UP, ARROW_DOWN, ARROW_LEFT, ARROW_RIGHT,
                    CAPS_LOCK, PAGE_UP, PAGE_DOWN
                ),
                cols = 4
            ),
            PickerGroup(
                "系统 / 导航",
                listOf(START, BACK, FORWARD, DESKTOP, SWITCH_WIN, PRINT_SCREEN),
                cols = 4
            ),
            PickerGroup(
                "鼠标",
                listOf(LEFT_CLICK, MIDDLE_CLICK, RIGHT_CLICK, SCROLL_UP, SCROLL_DOWN),
                cols = 3
            ),
            PickerGroup(
                "媒体 / 音量",
                listOf(
                    PLAY_PAUSE, PREV_TRACK, NEXT_TRACK, STOP,
                    REWIND, FAST_FORWARD, EJECT,
                    VOL_UP, MUTE, VOL_DOWN,
                    BRIGHT_UP, BRIGHT_DOWN
                ),
                cols = 3
            ),
            PickerGroup(
                "应用快捷",
                listOf(EMAIL, CALCULATOR, BROWSER, SEARCH, REFRESH, SLEEP),
                cols = 3
            ),
            PickerGroup("演示", listOf(ESC, PAGE_UP, PAGE_DOWN, BLACK_SCREEN, F5, F11), cols = 3),
            PickerGroup(
                "安卓键",
                listOf(ANDROID_BACK, ANDROID_HOME, ANDROID_TASKS, ANDROID_POWER, ANDROID_MENU),
                cols = 3
            ),
            PickerGroup(
                "手柄键",
                listOf(
                    PAD_A, PAD_B, PAD_X, PAD_Y,
                    PAD_LB, PAD_RB, PAD_LT, PAD_RT,
                    PAD_LS, PAD_RS, PAD_SELECT, PAD_START,
                    PAD_GUIDE
                ),
                cols = 4
            ),
            PickerGroup("面板", listOf(SHORTCUTS, KEYBOARD), cols = 3)
        )
    }
}

/** 页面上的元素类型。方向键盘 / 触控板 / 滚动条 / 音量条都是和按键平级的组件。 */
enum class ItemKind(val key: String, val label: String) {
    KEY("key", "按键"),
    /** 方向键盘：四向扇形盘 + 中心回车，发键盘方向键。 */
    DPAD("dpad", "方向键盘"),
    /** 十字键盘：十字排列的四个独立键帽，发 HID Report 4 的 D-pad 按钮位 12..15（Gamepad API 标准映射）。 */
    DPAD_HAT("dpad_hat", "十字键盘"),
    /** 手柄左摇杆：发 HID Report 4 的 X/Y 轴，组件中心标 L。 */
    JOYSTICK("joystick", "左摇杆"),
    /** 手柄右摇杆：发 HID Report 4 的 Z/Rx 轴，组件中心标 R。 */
    JOYSTICK_R("joystick_r", "右摇杆"),
    /** 按键摇杆：八向，四个方向各绑一个键盘按键，默认 W/A/S/D。 */
    STICK_DIR("stick_dir", "按键摇杆"),
    TOUCHPAD("touchpad", "触控板"),
    SCROLL("scroll", "滚动条"),
    VOLUME("volume", "音量条"),
    /** 系统状态组件：连接状态圆点 + 当前页面名，固定必备、不可删除。 */
    STATUS("status", "状态"),

    /**
     * 自由画布：不是画布里的组件，而是**整页**的形态。
     * 添加后整页铺满、脱离 5×10 网格，内部按钮按相对坐标自由摆放；
     * 画布本身不可移动 / 缩放、没有详情页，只通过顶栏「＋」往里加按钮。
     */
    FULLCANVAS("fullcanvas", "自由画布");

    /** 摇杆类组件（左右手柄摇杆 + 按键摇杆）。 */
    val isStick: Boolean
        get() = this == JOYSTICK || this == JOYSTICK_R || this == STICK_DIR

    /** 两种方向键盘（键盘 / 手柄）。 */
    val isDpad: Boolean get() = this == DPAD || this == DPAD_HAT

    /** 方向键盘与所有摇杆强制等比（2×2、3×3…）；按键可以自由宽高，如 2×1、1×2、3×2。 */
    val uniform: Boolean get() = isDpad || isStick

    companion object {
        /**
         * 网格画布新建时占用的格数：一律按该组件的最小形态落地，
         * 方向键盘 / 摇杆 / 触控板 2×2，其余 1×1。用户添加后再拖右下角放大。
         * 触控板新建时默认不带滚动条，滚动条由详情页开关开启。
         */
        fun defaultCells(kind: ItemKind): Pair<Float, Float> = when (kind) {
            KEY, STATUS -> 1f to 1f
            FULLCANVAS -> PageGrid.COLS.toFloat() to PageGrid.ROWS.toFloat()
            DPAD, DPAD_HAT, JOYSTICK, JOYSTICK_R, STICK_DIR -> 2f to 2f
            TOUCHPAD -> 2f to 2f
            SCROLL -> 1f to 3f
            VOLUME -> 1f to 3f
        }

        /** 旧版的 stick_wasd 统一并入按键摇杆（默认键就是 WASD）。 */
        fun fromKey(k: String?): ItemKind {
            if (k == "stick_wasd") return STICK_DIR
            return entries.find { it.key == k } ?: KEY
        }
    }
}

/**
 * 按键摇杆四个方向的默认键（HID keyboard usage）：上 W、左 A、下 S、右 D。
 * 顺序固定为 上 / 左 / 下 / 右，详情页按同一顺序编辑。
 */
val DEFAULT_STICK_KEYS: List<Int> = listOf(
    HidReportBuilder.KEY_W,
    HidReportBuilder.KEY_A,
    HidReportBuilder.KEY_S,
    HidReportBuilder.KEY_D
)

/** 旧版「方向键摇杆」的四向键：升级后保持原本的方向键，不强行改成 WASD。 */
private val LEGACY_STICK_KEYS: List<Int> = listOf(
    HidReportBuilder.KEY_UP_ARROW,
    HidReportBuilder.KEY_LEFT_ARROW,
    HidReportBuilder.KEY_DOWN_ARROW,
    HidReportBuilder.KEY_RIGHT_ARROW
)

/** 解析 "26,4,22,7" 形式的四向键，缺失或非法时回落到默认 WASD。 */
fun parseStickKeys(raw: String?): List<Int> {
    if (raw.isNullOrBlank()) return DEFAULT_STICK_KEYS
    val parts = raw.split(',').mapNotNull { it.trim().toIntOrNull() }
    if (parts.size != 4 || parts.any { it <= 0 || it > 255 }) return DEFAULT_STICK_KEYS
    return parts
}

/** 历史遗留必备组件 id 前缀（旧版顶栏下沉到画布的按钮），加载时统一清理。 */
const val PINNED_ID_PREFIX = "sys_"

/** 判断一个元素是否为旧版遗留的必备组件（状态栏 / sys_ 前缀）。 */
fun isPinnedItem(item: PageItem): Boolean =
    item.id.startsWith(PINNED_ID_PREFIX) || item.kind == ItemKind.STATUS

/**
 * 页面上的一个元素。
 *
 * @param cx 中心点横坐标，0..1（相对可用宽度），对齐到 1/5 网格
 * @param cy 中心点纵坐标，0..1（相对可用高度），对齐到 1/10 网格
 * @param w  宽度，0..1，通常是 0.2 的整数倍
 * @param h  高度，0..1，通常是 1/10 的整数倍
 */
/**
 * 画布页（自由画布）里的一个子按钮。
 *
 * 坐标与尺寸都是**相对父画布的百分比**（0..1），不吸附网格：
 * 这样画布整体缩放、横竖屏旋转时，内部布局按比例跟随，不依赖屏幕尺寸。
 *
 * @param x 中心点横坐标，0..1
 * @param y 中心点纵坐标，0..1
 * @param w 宽度占比，0..1
 * @param h 高度占比，0..1
 */
data class CanvasChild(
    /** 按键类组件（kind == KEY）绑定的功能；方向键盘 / 触控板等组件为 null。 */
    val action: ButtonAction? = null,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    /** 子项类型：KEY 或任意组件（方向键盘 / 摇杆 / 触控板 / 滚动条 / 音量条）。 */
    val kind: ItemKind = ItemKind.KEY,
    /** 摇杆模式：0 = 方向键，1 = 游戏手柄。其他类型忽略。 */
    val mode: Int = 0,
    /** 按键摇杆的四向键（上/左/下/右，HID usage）。其他类型忽略。 */
    val stickKeys: List<Int> = DEFAULT_STICK_KEYS,
    /** 触控板内部：左侧触控板占总宽度的比例，右侧为滚动条。其他类型忽略。 */
    val split: Float = 0.8f,
    /** 触控板是否显示右侧滚动条。默认关闭；打开时滚动条作为右侧区域附加，不改组件尺寸。其他类型忽略。 */
    val showScroll: Boolean = false
) {
    /** 子项在页面上的显示名。 */
    val label: String get() = action?.label ?: kind.label

    fun toJson(): JSONObject = JSONObject().apply {
        action?.let { put("a", it.id) }
        put("x", x.toDouble())
        put("y", y.toDouble())
        put("w", w.toDouble())
        put("h", h.toDouble())
        if (kind != ItemKind.KEY) put("k", kind.key)
        if (mode != 0) put("m", mode)
        if (kind == ItemKind.STICK_DIR) put("sk", stickKeys.joinToString(","))
        if (kind == ItemKind.TOUCHPAD) {
            put("s", split.toDouble())
            put("ss", showScroll)
        }
    }

    companion object {
        /**
         * 自由画布的「格」单位：把背景点阵的点连成线，四个点围成的方格 = 1 格，
         * 横向相邻两点的间距就是 1 格。自由画布 2×2 共 4 格的面积 = 网格画布 1 格，
         * 即线性上一格网格 = [CELLS_PER_GRID] 个自由格。
         * 画布相当于 10 格宽 × 20 格高；在 1:2 画布上，N×N 格就是正方形。
         * 点距写死为画布宽 / 10（= 网格格 / 2），与网格模式同一套换算，方便统一调整组件比例。
         * 由此：触控板 4 自由格 = 网格 2 格，开滚动条 5 格 = 网格 2.5 格，滚动条 1 格 = 网格 0.5 格。
         */
        private const val CELLS_PER_GRID = 2f
        private fun gridSize(w: Float, h: Float): Pair<Float, Float> =
            (w * PageGrid.CELL_W / CELLS_PER_GRID) to (h * PageGrid.CELL_H / CELLS_PER_GRID)

        /**
         * 新建时的尺寸（占画布宽 / 高的比例）：普通按键 1.5×1.5 格，
         * 其余组件仍用最小形态落地，添加后由用户拖右下角放大。
         *
         * 按键不能直接取 [minSize]：1×1 格的一格按键在手机屏上偏小、按不准，
         * 落地给到 1.5 格（= 网格 0.75×0.75），要更小仍可手动缩到 1 格。
         */
        fun defaultSize(kind: ItemKind, showScroll: Boolean = false): Pair<Float, Float> =
            if (kind == ItemKind.KEY) gridSize(1.5f, 1.5f) else minSize(kind, showScroll)

        /**
         * 缩放时的最小尺寸（相对画布的宽 / 高），以自由画布背景点阵的「格」为单位：
         * 普通按键 1×1 格；方向键盘 / 十字键盘 / 摇杆是 3×3 格正方形（= 网格 1.5×1.5）。
         * 触控板本体关闭滚动条 4×4 格；打开滚动条后整体下限 5×5 格
         * （本体 4 格 + 右侧滚动条 1 格）。门槛（自由 > 5 格 / 网格 > 2.5 格）≥ 下限，
         * 所以打开时无需改尺寸，打开后不允许再缩回去。
         */
        fun minSize(kind: ItemKind, showScroll: Boolean = false): Pair<Float, Float> = when (kind) {
            ItemKind.KEY -> gridSize(1f, 1f)        // 普通按键：1×1 格（= 网格 0.5×0.5）
            ItemKind.DPAD, ItemKind.DPAD_HAT, ItemKind.JOYSTICK, ItemKind.JOYSTICK_R,
            ItemKind.STICK_DIR -> gridSize(3f, 3f)
            // 触控板：本体 4×4 格；打开滚动条后整体 5×5 格
            ItemKind.TOUCHPAD -> if (showScroll) gridSize(5f, 5f) else gridSize(4f, 4f)
            ItemKind.SCROLL -> 0.07f to 0.24f
            ItemKind.VOLUME -> 0.11f to 0.20f
            ItemKind.STATUS -> 0.18f to 0.06f
            ItemKind.FULLCANVAS -> 0.3f to 0.2f
        }

        /**
         * 是否允许开启滚动条：网格画布宽度需 > 2.5 格，自由画布需 > 5 格（本体 4 + 滚动条 1）。
         *
         * 宽度要取「当前屏幕方向上的那一维」：竖屏屏幕宽度对应逻辑宽 w、一格 = CELL_W；
         * 横屏时整块画布旋转 90°，屏幕宽度对应逻辑高 h、一格 = CELL_H。
         * 旧实现只看 w，横屏下宽度明明够了却判定为开不了，正是此处所致。
         */
        fun canShowScroll(w: Float, h: Float, freeform: Boolean, landscape: Boolean): Boolean {
            val cell = if (landscape) PageGrid.CELL_H else PageGrid.CELL_W
            val spanW = if (landscape) h else w
            val total = if (freeform) spanW * CELLS_PER_GRID / cell else spanW / cell
            val threshold = if (freeform) 5f else 2.5f
            return total > threshold + 1e-4f
        }

        /**
         * 触控板占「内容层实际宽度」的比例区间 —— 网格画布 / 自由画布、横屏 / 竖屏共用唯一实现。
         *
         * [contentWidthPx] 是内容层在屏幕上的实际宽度像素，[unitPx] 是一个单位的像素宽
         * （网格 = 一格边长，自由画布 = 画布宽 / 10 的点阵间距）。用「实际像素 ÷ 单位像素」得到
         * 内容层宽度方向跨越的单位数 span，再据此约束：
         *  - 网格：触控板 ≥ 2 格、滚动条 ≥ 0.5 格
         *  - 自由画布：触控板 ≥ 4 格、滚动条 ≥ 1 格
         *
         * 关键：横屏时外框整块旋转、内容层交换宽高，内容宽对应的是「逻辑高」而不是逻辑宽。
         * 早期版本用组件逻辑宽比例换算跨度，横屏下跨度算错，minRatio/maxRatio 形同虚设，
         * 分隔条能把触控板压成窄条、滚动条拉得过宽。改用实际像素后横竖屏自动一致，
         * 且滚动条最小宽度精确等于 minScroll 个单位。
         */
        fun padRatioRange(contentWidthPx: Float, unitPx: Float, freeform: Boolean): Pair<Float, Float> {
            val span = (contentWidthPx / unitPx.coerceAtLeast(1f)).coerceAtLeast(0.5f)
            val minPad = if (freeform) 4f else 2f
            val minScroll = if (freeform) 1f else 0.5f
            // 滚动条固定占 minScroll 个单位 → 触控板占比的上限（硬约束）。
            // 用真实 span，不再 coerce 到 minPad+minScroll，否则空间不足时比例是按放不下的
            // 假尺寸算的，滚动条会被算成不是 minScroll 个单位（比 1 格宽 / 窄）。
            val maxR = (1f - minScroll / span).coerceIn(0.05f, 0.98f)
            // 触控板至少 minPad 个单位 → 占比下限。空间不足时下限让位给上限，
            // 优先保证滚动条精确等于 minScroll，触控板吃下剩余。
            val minR = (minPad / span).coerceIn(0.05f, maxR)
            return minR to maxR
        }

        /**
         * 让滚动条恰好占最小宽度时的触控板比例：滚动条固定 0.5 格 / 1 格，
         * 触控板吃掉剩余。打开滚动条时用这个值重置 split，保证「自动分出滚动条的最小宽度」。
         * 数据层只有逻辑宽比例，用它与格 / 点换算；渲染层会再按实际像素 clamp 到
         * [padRatioRange] 的区间，横竖屏下最终宽度仍精确等于最小单位。
         */
        fun splitForMinScroll(totalW: Float, freeform: Boolean): Float {
            val total = if (freeform) totalW * CELLS_PER_GRID / PageGrid.CELL_W
            else totalW / PageGrid.CELL_W
            val minScroll = if (freeform) 1f else 0.5f
            val t = total.coerceAtLeast(minScroll * 2f)
            return ((t - minScroll) / t).coerceIn(0.05f, 0.98f)
        }

        fun fromJson(o: JSONObject): CanvasChild? {
            val rawKind = o.optString("k", ItemKind.KEY.key)
            var kind = ItemKind.fromKey(rawKind)
            var mode = o.optInt("m", 0).coerceIn(0, 1)
            val stickKeys = when {
                rawKind == "stick_wasd" -> DEFAULT_STICK_KEYS
                kind == ItemKind.STICK_DIR && o.optString("sk").isBlank() -> LEGACY_STICK_KEYS
                else -> parseStickKeys(o.optString("sk"))
            }
            // 旧版方向键盘用 mode 区分键盘 / 手柄，新版拆成两个独立组件
            if (kind == ItemKind.DPAD && mode == 1) { kind = ItemKind.DPAD_HAT; mode = 0 }
            val action = ButtonAction.fromId(o.optString("a", ""))
            if (kind == ItemKind.KEY && action == null) return null
            val showScroll = o.optBoolean("ss", false)
            val (minW, minH) = minSize(kind, showScroll)
            val w = o.optDouble("w", 0.3).toFloat().coerceIn(minW, 1f)
            val h = o.optDouble("h", 0.3).toFloat().coerceIn(minH, 1f)
            val x = o.optDouble("x", 0.5).toFloat().coerceIn(w / 2f, 1f - w / 2f)
            val y = o.optDouble("y", 0.5).toFloat().coerceIn(h / 2f, 1f - h / 2f)
            val split = o.optDouble("s", 0.8).toFloat().coerceIn(0.2f, 0.92f)
            return CanvasChild(action, x, y, w, h, kind, mode, stickKeys, split, showScroll)
        }
    }
}

data class PageItem(
    val id: String,
    val kind: ItemKind,
    val action: ButtonAction? = null,
    val cx: Float,
    val cy: Float,
    val w: Float,
    val h: Float,
    /** 触控板内部的比例：左侧触控板占总宽度的百分比，右侧为滚动条。其他类型忽略。 */
    val split: Float = 0.8f,
    /** 摇杆模式：0 = 方向键摇杆，1 = 游戏手柄（左摇杆轴）。其他类型忽略。 */
    val mode: Int = 0,
    /** 按键摇杆的四向键（上/左/下/右，HID usage）。其他类型忽略。 */
    val stickKeys: List<Int> = DEFAULT_STICK_KEYS,
    /** 触控板是否显示右侧滚动条。默认关闭；打开时滚动条作为右侧区域附加，不改组件尺寸。其他类型忽略。 */
    val showScroll: Boolean = false
) {
    fun moved(nx: Float, ny: Float) = copy(cx = nx, cy = ny)
    fun withAction(a: ButtonAction) = copy(action = a)

    fun toJson(): JSONObject = JSONObject().apply {
        put("i", id)
        put("k", kind.key)
        if (action != null) put("a", action.id)
        put("x", cx.toDouble())
        put("y", cy.toDouble())
        put("w", w.toDouble())
        put("h", h.toDouble())
        if (kind == ItemKind.TOUCHPAD) {
            put("s", split.toDouble())
            put("ss", showScroll)
        }
        if (kind.isStick && mode != 0) put("m", mode)
        if (kind == ItemKind.STICK_DIR) put("sk", stickKeys.joinToString(","))
    }

    companion object {
        fun fromJson(o: JSONObject): PageItem? {
            val id = o.optString("i", "")
            if (id.isBlank()) return null
            val rawKind = o.optString("k", "key")
            var kind = ItemKind.fromKey(rawKind)
            var mode = o.optInt("m", 0).coerceIn(0, 1)
            val stickKeys = when {
                rawKind == "stick_wasd" -> DEFAULT_STICK_KEYS
                kind == ItemKind.STICK_DIR && o.optString("sk").isBlank() -> LEGACY_STICK_KEYS
                else -> parseStickKeys(o.optString("sk"))
            }
            // 旧版方向键盘用 mode 区分键盘 / 手柄，新版拆成两个独立组件
            if (kind == ItemKind.DPAD && mode == 1) { kind = ItemKind.DPAD_HAT; mode = 0 }
            val action = ButtonAction.fromId(o.optString("a", ""))
            if (kind == ItemKind.KEY && action == null) return null
            val wRaw = o.optDouble("w", PageGrid.CELL_W.toDouble()).toFloat().coerceIn(0.06f, 1f)
            val rawH = o.optDouble("h", 0.0).toFloat()
            // 旧版本没有给正方形元素存高度，按类型补一个默认格数
            val hRaw = if (rawH > 0.02f) rawH else when (kind) {
                ItemKind.KEY -> PageGrid.CELL_H
                ItemKind.DPAD, ItemKind.DPAD_HAT, ItemKind.JOYSTICK, ItemKind.JOYSTICK_R,
                ItemKind.STICK_DIR -> PageGrid.CELL_H * 3
                ItemKind.SCROLL -> PageGrid.CELL_H * 3
                ItemKind.VOLUME -> PageGrid.CELL_H * 4
                ItemKind.TOUCHPAD -> PageGrid.CELL_H * 4
                ItemKind.STATUS -> PageGrid.CELL_H
                ItemKind.FULLCANVAS -> PageGrid.CELL_H * 9
            }
            var w = wRaw
            var h = hRaw.coerceIn(0.04f, 1f)
            val showScroll = o.optBoolean("ss", false)
            // 兼容旧存档：带滚动条的触控板下限是 2.5×2.5 格（本体 2 + 滚动条 0.5），
            // 老数据可能只有 2 格，补到下限，否则滚动条没有空间。
            if (kind == ItemKind.TOUCHPAD && showScroll) {
                w = w.coerceAtLeast(2.5f * PageGrid.CELL_W)
                h = h.coerceAtLeast(2.5f * PageGrid.CELL_H)
            }
            var cx = o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f)
            var cy = o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)

            // 方向键盘：把历史上被写成 1×3 / 2×3 的竖条纠正回正方形。
            // w 是画布宽占比、h 是画布高占比，两者量纲不同，必须先换算成格数再对齐。
            // 取较小边：纠正时只可能比原占位更小，绝不会压到旁边的按键。
            if (kind.uniform) {
                val cols = (w / PageGrid.CELL_W).roundToInt().coerceAtLeast(2)
                val rows = (h / PageGrid.CELL_H).roundToInt().coerceAtLeast(2)
                val side = minOf(cols, rows).coerceAtMost(PageGrid.COLS)
                w = side * PageGrid.CELL_W
                h = side * PageGrid.CELL_H
                val halfW = w / 2f
                val halfH = h / 2f
                cx = cx.coerceIn(halfW, (1f - halfW).coerceAtLeast(halfW))
                cy = cy.coerceIn(halfH, (1f - halfH).coerceAtLeast(halfH))
            }

            // 非等比元素也要把中心夹到「半个尺寸」以内，否则老存档里越界的元素
            // 会有一半挂在屏幕外，拖动热区都点不到。
            val halfW = (w / 2f).coerceAtMost(0.5f)
            val halfH = (h / 2f).coerceAtMost(0.5f)
            cx = cx.coerceIn(halfW, (1f - halfW).coerceAtLeast(halfW))
            cy = cy.coerceIn(halfH, (1f - halfH).coerceAtLeast(halfH))

            return PageItem(
                id = id,
                kind = kind,
                action = action,
                cx = cx,
                cy = cy,
                w = w,
                h = h,
                split = o.optDouble("s", 0.8).toFloat().coerceIn(0.2f, 0.92f),
                showScroll = showScroll,
                mode = mode,
                stickKeys = stickKeys
            )
        }
    }
}

/**
 * 元素占位判定：编辑时不允许把元素放到已被占用的区域。
 *
 * 坐标都是归一化值（0..1）。比较留一点容差——刚好贴边不算重叠，
 * 否则网格吸附后的相邻元素（左边缘 0.2、宽 0.2）会被误判成压在一起。
 */
object PageLayout {
    private const val EPS = 0.001f

    /** 拖动松手时的落点状态：空位可放 / 可与压住的元素互换 / 放不下。 */
    enum class DropState { FREE, SWAP, BLOCKED }

    /** 两个矩形是否真正相交（贴边不算）。 */
    fun overlaps(
        ax: Float, ay: Float, aw: Float, ah: Float,
        bx: Float, by: Float, bw: Float, bh: Float
    ): Boolean =
        ax + aw / 2f > bx - bw / 2f + EPS &&
            bx + bw / 2f > ax - aw / 2f + EPS &&
            ay + ah / 2f > by - bh / 2f + EPS &&
            by + bh / 2f > ay - ah / 2f + EPS

    /** 目标矩形是否压到了别的元素（忽略 [ignoreId] 自己）。 */
    fun isOccupied(
        items: List<PageItem>,
        ignoreId: String?,
        cx: Float, cy: Float, w: Float, h: Float
    ): Boolean = items.any {
        it.id != ignoreId && overlaps(cx, cy, w, h, it.cx, it.cy, it.w, it.h)
    }

    /**
     * 固定左上角向右下放大时，允许的最大宽高（归一化）。
     *
     * 只统计"右边 / 下边"会挡路的元素：纵向有交集才限制宽度，横向有交集才限制高度。
     * 传入的 [w]/[h] 是这次想放到的尺寸，用来判断横向 / 纵向是否真的会碰上。
     */
    fun growLimit(
        items: List<PageItem>,
        ignoreId: String,
        left: Float,
        top: Float,
        w: Float,
        h: Float
    ): Pair<Float, Float> {
        var maxW = 1f - left
        var maxH = 1f - top
        items.forEach {
            if (it.id == ignoreId) return@forEach
            val l = it.cx - it.w / 2f
            val r = it.cx + it.w / 2f
            val t = it.cy - it.h / 2f
            val b = it.cy + it.h / 2f
            if (l > left + EPS && t < top + h - EPS && b > top + EPS) {
                maxW = minOf(maxW, l - left)
            }
            if (t > top + EPS && l < left + w - EPS && r > left + EPS) {
                maxH = minOf(maxH, t - top)
            }
        }
        return maxW.coerceAtLeast(0f) to maxH.coerceAtLeast(0f)
    }

    /**
     * 固定左上角、按格子等比向右下放大时，最大能放到几格（正方形）。
     *
     * 与 [growLimit] 的关键区别：这里算的是「沿对角线扫过去第一次碰到邻居」的墙，
     * 结果只跟左上角和邻居位置有关，**不随每帧目标尺寸变化**。
     * 旧实现把每帧目标宽高带进 growLimit，目标越大覆盖到的邻居越多、算出的上限越小，
     * 于是拖到某一格后继续往外拖，预览反而缩回去。
     */
    fun uniformGrowLimit(
        items: List<PageItem>,
        ignoreId: String,
        left: Float,
        top: Float,
        cellW: Float,
        cellH: Float
    ): Int {
        // 画布右 / 下边界
        var cap = minOf(
            ((1f - left) / cellW + 0.001f).toInt(),
            ((1f - top) / cellH + 0.001f).toInt()
        ).coerceAtLeast(1)

        items.forEach {
            if (it.id == ignoreId) return@forEach
            val l = it.cx - it.w / 2f
            val r = it.cx + it.w / 2f
            val t = it.cy - it.h / 2f
            val b = it.cy + it.h / 2f
            // 完全在左上方向，向右下扩张永远碰不到
            if (r <= left + EPS || b <= top + EPS) return@forEach

            // 第几格开始压上：横纵分别算，取先到的那个
            val reach = maxOf((l - left) / cellW, (t - top) / cellH)
            cap = if (reach <= 0f) 0 else minOf(cap, floor(reach + 0.001f).toInt())
        }
        return cap.coerceAtLeast(0)
    }

    /** 网格矩形：左上角列 / 行 + 宽高格数。 */
    private class CellBox(val col: Int, val row: Int, val cols: Int, val rows: Int) {
        val left get() = col * PageGrid.CELL_W
        val top get() = row * PageGrid.CELL_H
        val w get() = cols * PageGrid.CELL_W
        val h get() = rows * PageGrid.CELL_H
        val cx get() = left + w / 2f
        val cy get() = top + h / 2f
    }

    /** 把元素换算成整格矩形；尺寸或位置不贴合格线（历史脏数据）时返回 null。 */
    private fun cellBox(cx: Float, cy: Float, w: Float, h: Float): CellBox? {
        val fw = w / PageGrid.CELL_W
        val fh = h / PageGrid.CELL_H
        val cols = fw.roundToInt()
        val rows = fh.roundToInt()
        if (cols < 1 || rows < 1) return null
        if (abs(fw - cols) > 0.06f || abs(fh - rows) > 0.06f) return null
        val fl = (cx - w / 2f) / PageGrid.CELL_W
        val ft = (cy - h / 2f) / PageGrid.CELL_H
        val col = fl.roundToInt()
        val row = ft.roundToInt()
        if (abs(fl - col) > 0.06f || abs(ft - row) > 0.06f) return null
        return CellBox(col, row, cols, rows)
    }

    /**
     * 整片区域互换 / 滑动换位：把拖动元素 A 与落点区域 R 内的元素整体交换。
     *
     * 两种情形：
     * 1) S 与 R 完全不重叠：A 与 R 内元素整片互换（R 允许有空格，不要求填满）；
     * 2) S 与 R 部分重叠（如 5×4 触控板上移一行、重叠 3 行）：滑动换位——
     *    R 比 S 多出来的那一条边上的元素，整体搬到 S 比 R 多出来的那条空边上
     *    （例：触控板正上方的一排 5×1 按键，搬到触控板下移后空出的底行）。
     *
     * 全部满足才返回方案：
     * - A 的源区域 S 与落点区域 R 格数完全相同（宽、高都一致）；
     * - 压在 R 上的元素必须对齐网格、完整落在 R 内、彼此不重叠；R 允许有空格；
     * - 若有元素跨出 R 边界或压在重叠带上，整片不换位；
     * - S 里除 A 外没有别的元素。
     *
     * 返回「元素 id → 新中心点」；换不了返回 null，调用方保持原布局。
     */
    fun regionSwapPlan(
        items: List<PageItem>,
        movingId: String,
        cx: Float,
        cy: Float
    ): Map<String, Pair<Float, Float>>? {
        val a = items.firstOrNull { it.id == movingId } ?: return null
        val src = cellBox(a.cx, a.cy, a.w, a.h) ?: return null
        val dst = cellBox(cx, cy, a.w, a.h) ?: return null
        // 只交换"同样大小的整片区域"
        if (src.cols != dst.cols || src.rows != dst.rows) return null

        val others = items.filter { it.id != movingId }
        // 源区域必须只有 A 自己，目标区元素才能整体搬进来
        if (others.any {
                overlaps(it.cx, it.cy, it.w, it.h, src.cx, src.cy, src.w, src.h)
            }
        ) return null

        val dCol = dst.col - src.col
        val dRow = dst.row - src.row
        if (dCol == 0 && dRow == 0) return null

        val srcDstOverlap = overlaps(src.cx, src.cy, src.w, src.h, dst.cx, dst.cy, dst.w, dst.h)
        val moves = LinkedHashMap<String, Pair<Float, Float>>()
        moves[movingId] = dst.cx to dst.cy

        if (!srcDstOverlap) {
            // ---- 完全不重叠：整片互换（目标区元素整体平移到源区）----
            val cells = IntArray(dst.cols * dst.rows)
            val covered = ArrayList<PageItem>()
            for (e in others) {
                if (!overlaps(e.cx, e.cy, e.w, e.h, dst.cx, dst.cy, dst.w, dst.h)) continue
                val b = cellBox(e.cx, e.cy, e.w, e.h) ?: return null
                if (b.col < dst.col || b.row < dst.row ||
                    b.col + b.cols > dst.col + dst.cols ||
                    b.row + b.rows > dst.row + dst.rows
                ) return null
                covered += e
                for (r in 0 until b.rows) {
                    for (c in 0 until b.cols) {
                        cells[(b.row - dst.row + r) * dst.cols + (b.col - dst.col + c)]++
                    }
                }
            }
            // 允许空格，但不允许重叠（>1 表示数据异常）；covered 为空交给 FREE 分支
            if (covered.isEmpty() || cells.any { it > 1 }) return null
            val dc = (src.col - dst.col) * PageGrid.CELL_W
            val dr = (src.row - dst.row) * PageGrid.CELL_H
            covered.forEach { moves[it.id] = (it.cx + dc) to (it.cy + dr) }
            return moves
        }

        // ---- 部分重叠：滑动换位 ----
        // 例：5×4 触控板上移一行，源区 row4..7 / 目标区 row3..6 重叠 3 行。
        // 目标区顶部新覆盖的那一排按钮，整体搬到源区底部空出来的那一排。
        for (e in others) {
            if (!overlaps(e.cx, e.cy, e.w, e.h, dst.cx, dst.cy, dst.w, dst.h)) continue
            val b = cellBox(e.cx, e.cy, e.w, e.h) ?: return null
            // 必须完整落在目标区内，压到边界就整片不换
            if (b.col < dst.col || b.row < dst.row ||
                b.col + b.cols > dst.col + dst.cols ||
                b.row + b.rows > dst.row + dst.rows
            ) return null
            // 同时压到源区（重叠带）= 那块始终被 A 占着，换不了
            if (overlaps(e.cx, e.cy, e.w, e.h, src.cx, src.cy, src.w, src.h)) return null

            // 环绕映射：目标区相对源区多出来的边 → 源区相对目标区多出来的边
            var nc = b.col
            var nr = b.row
            if (dCol < 0 && b.col < src.col) nc = b.col + src.cols
            else if (dCol > 0 && b.col >= src.col + src.cols) nc = b.col - src.cols
            if (dRow < 0 && b.row < src.row) nr = b.row + src.rows
            else if (dRow > 0 && b.row >= src.row + src.rows) nr = b.row - src.rows

            // 搬过去后必须完整落在源区空出带内，且不再压到目标区
            if (nc < src.col || nr < src.row ||
                nc + b.cols > src.col + src.cols ||
                nr + b.rows > src.row + src.rows
            ) return null
            val ecx = (nc + b.cols / 2f) * PageGrid.CELL_W
            val ecy = (nr + b.rows / 2f) * PageGrid.CELL_H
            if (overlaps(ecx, ecy, b.cols * PageGrid.CELL_W, b.rows * PageGrid.CELL_H,
                    dst.cx, dst.cy, dst.w, dst.h)
            ) return null
            moves[e.id] = ecx to ecy
        }
        return moves
    }

    /** 落点区域可整体互换时，返回会被换走的元素 id（用于高亮）；否则 null。 */
    fun swapRegionIds(
        items: List<PageItem>,
        movingId: String,
        cx: Float,
        cy: Float
    ): Set<String>? = regionSwapPlan(items, movingId, cx, cy)
        ?.keys
        ?.filter { it != movingId }
        ?.toSet()

    /** 拖动落点判定：空位 / 可与整片区域互换 / 完全放不下。UI 描边与松手提交共用这一套规则。 */
    fun dropState(
        items: List<PageItem>,
        movingId: String,
        cx: Float, cy: Float, w: Float, h: Float
    ): DropState {
        if (!isOccupied(items, movingId, cx, cy, w, h)) return DropState.FREE
        return if (regionSwapPlan(items, movingId, cx, cy) != null) DropState.SWAP
        else DropState.BLOCKED
    }
}

/**
 * 一个遥控页面：预设类型 + 自由摆放的元素列表。
 *
 * 内置四个模板：电脑 / 电视 / 触控 / 演示，另可基于任意页新建自定义页。
 * 所有模板都按 5×10 网格排布：普通按键 1×1，方向键盘 3×3，触控板 4×4～5×4（右侧自带滚动条）。
 */
data class ControlPage(
    val id: String,
    val name: String,
    val preset: Preset,
    val items: List<PageItem>,
    /**
     * 自由画布：整页脱离 5×10 网格，铺满整个遥控器区域，
     * 内容全部来自 [freeChildren]，[items] 不再参与渲染。
     */
    val freeform: Boolean = false,
    /** 自由画布里的按钮 / 组件，坐标是相对整页的百分比（0..1）。 */
    val freeChildren: List<CanvasChild> = emptyList()
) {
    enum class Preset(val key: String, val label: String) {
        PC("pc", "电脑"),
        TV("tv", "电视"),
        TOUCHPAD("touchpad", "触控"),
        PRESENTER("presenter", "演示"),
        MEDIA("media", "媒体"),
        OFFICE("office", "办公"),
        GAME("game", "游戏"),
        CUSTOM("custom", "自定义");

        companion object {
            fun fromKey(key: String?): Preset = entries.find { it.key == key } ?: CUSTOM
        }
    }

    fun withItems(list: List<PageItem>) = copy(items = list)
    fun withFreeChildren(list: List<CanvasChild>) = copy(freeChildren = list)

    fun serialize(): String = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("preset", preset.key)
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        put("items", arr)
        if (freeform) put("ff", true)
        if (freeChildren.isNotEmpty()) {
            put("fc", JSONArray().apply { freeChildren.forEach { put(it.toJson()) } })
        }
    }.toString()

    companion object {
        /**
         * 顶栏（编辑 / 设备 / 设置 / 状态+页面切换）已经是独立于网格的固定组件，
         * 不再作为 [PageItem] 落进画布。保留此函数返回空表，供旧存档迁移识别使用。
         */
        fun pinnedItems(): List<PageItem> = emptyList()

        private class Builder {
            val list = mutableListOf<PageItem>()

            private fun add(
                kind: ItemKind,
                action: ButtonAction?,
                col: Int,
                row: Int,
                spanX: Int,
                spanY: Int,
                split: Float = 0.8f
            ) {
                list += PageItem(
                    id = "${kind.key}_${list.size}",
                    kind = kind,
                    action = action,
                    cx = PageGrid.cx(col.coerceIn(0, PageGrid.COLS - 1), spanX.coerceAtMost(PageGrid.COLS - col)),
                    cy = PageGrid.cy(row.coerceIn(0, PageGrid.ROWS - 1), spanY.coerceAtMost(PageGrid.ROWS - row)),
                    w = spanX.coerceAtMost(PageGrid.COLS - col) * PageGrid.CELL_W,
                    h = spanY.coerceAtMost(PageGrid.ROWS - row) * PageGrid.CELL_H,
                    split = split
                )
            }

            fun key(a: ButtonAction, col: Int, row: Int, spanX: Int = 1, spanY: Int = 1) =
                add(ItemKind.KEY, a, col, row, spanX, spanY)

            fun dpad(col: Int, row: Int, span: Int) = add(ItemKind.DPAD, null, col, row, span, span)

            fun joystick(col: Int, row: Int, span: Int) =
                add(ItemKind.JOYSTICK, null, col, row, span, span)

            /** 触控板：右侧自带滚动条，[split] 是触控板占整个组件宽度的比例。 */
            fun pad(col: Int, row: Int, spanX: Int, spanY: Int, split: Float = 0.8f) =
                add(ItemKind.TOUCHPAD, null, col, row, spanX, spanY, split)

            fun volume(col: Int, row: Int, spanY: Int = 4) =
                add(ItemKind.VOLUME, null, col, row, 1, spanY)

            /** 必备组件：编辑 / 页面 / 设备 / 设置 / 状态，固定在末行。 */
            fun pinned() { list += pinnedItems() }
        }

        private inline fun page(id: String, name: String, preset: Preset, block: Builder.() -> Unit) =
            ControlPage(id, name, preset, Builder().apply(block).list)

        // ==================== 内置模板（5 列 × 10 行） ====================

        /**
         * 电脑：第 1 行 5 键；左侧 音量+ / 静音 / 音量− / 开始，右侧 切换窗口 / 桌面 / 后退，
         * 中间 3×3 方向键盘；第 5 行 快捷键 / 键盘 / 左键 / 右键；底部 5×4 触控板（右侧自带滚动条）。
         */
        val PC: ControlPage = page("preset_pc", "电脑", Preset.PC) {
            key(ButtonAction.ESC, 0, 0)
            key(ButtonAction.F11, 1, 0)
            key(ButtonAction.F5, 2, 0)
            key(ButtonAction.TAB, 3, 0)
            key(ButtonAction.BACKSPACE, 4, 0)

            key(ButtonAction.VOL_UP, 0, 1)
            key(ButtonAction.MUTE, 0, 2)
            key(ButtonAction.VOL_DOWN, 0, 3)
            key(ButtonAction.START, 0, 4)
            dpad(1, 1, 3)
            key(ButtonAction.SWITCH_WIN, 4, 1)
            key(ButtonAction.DESKTOP, 4, 2)
            key(ButtonAction.BACK, 4, 3)

            key(ButtonAction.SHORTCUTS, 1, 4)
            key(ButtonAction.KEYBOARD, 2, 4)
            key(ButtonAction.LEFT_CLICK, 3, 4)
            key(ButtonAction.RIGHT_CLICK, 4, 4)

            pad(0, 5, 5, 5)
            pinned()
        }

        /** 电视：上方媒体键，中间音量 + 方向键盘 + 安卓三键，底部 5×4 触控板（含滚动条）。 */
        /**
         * 电视：按实体遥控器的分区排布，整块内容**整体下移一排**（第 1 行留空，
         * 避免顶部按键贴住状态栏）——
         * 第 2 行 电源 / 菜单，右上角 键盘；第 3–5 行 左列音量、中间 3×3 方向键盘、右列安卓导航；
         * 第 6 行 媒体控制（快退 / 上一曲 / 播放暂停 / 下一曲 / 快进）；第 7–10 行 5×4 触控板
         * （比原先的 5×6 小一圈，兼顾遥控器手感与鼠标操作，底部留出系统手势区）。
         */
        val TV: ControlPage = page("preset_tv", "电视", Preset.TV) {
            // 电源 / 菜单：实体遥控器最上排的两个键
            key(ButtonAction.ANDROID_POWER, 0, 1)
            key(ButtonAction.ANDROID_MENU, 1, 1)
            key(ButtonAction.KEYBOARD, 4, 1)

            // 左列音量、中间方向键盘、右列安卓三键
            key(ButtonAction.VOL_UP, 0, 2)
            key(ButtonAction.MUTE, 0, 3)
            key(ButtonAction.VOL_DOWN, 0, 4)
            dpad(1, 2, 3)
            // 右列安卓三键：从上往下 = 任务 / 主页 / 返回
            key(ButtonAction.ANDROID_TASKS, 4, 2)
            key(ButtonAction.ANDROID_HOME, 4, 3)
            key(ButtonAction.ANDROID_BACK, 4, 4)

            // 媒体控制行：快退 / 上一曲 / 播放暂停 / 下一曲 / 快进，五键铺满一行
            key(ButtonAction.REWIND, 0, 5)
            key(ButtonAction.PREV_TRACK, 1, 5)
            key(ButtonAction.PLAY_PAUSE, 2, 5)
            key(ButtonAction.NEXT_TRACK, 3, 5)
            key(ButtonAction.FAST_FORWARD, 4, 5)

            // 触控板 5×4：占据最后四行，底部留出系统手势区
            pad(0, 6, 5, 4)
            pinned()
        }

        /** 触控：5×8 大触控板（含滚动条），底栏左中右鼠标键 + 面板入口。 */
        val TOUCHPAD: ControlPage = page("preset_touchpad", "触控", Preset.TOUCHPAD) {
            pad(0, 0, 5, 9)
            key(ButtonAction.LEFT_CLICK, 0, 9)
            key(ButtonAction.MIDDLE_CLICK, 1, 9)
            key(ButtonAction.RIGHT_CLICK, 2, 9)
            key(ButtonAction.SHORTCUTS, 3, 9)
            key(ButtonAction.KEYBOARD, 4, 9)
            pinned()
        }

        /**
         * 演示：第 1–2 行 2×2 大号上/下一页 + 中间竖条黑屏；3–6 行整宽 5×4 触控板（激光笔，
         * 右侧自带滚动条）；底部三行放放映相关键与音量三键、鼠标键，全部 1×1，不再用音量条。
         */
        val PRESENTER: ControlPage = page("preset_presenter", "演示", Preset.PRESENTER) {
            key(ButtonAction.PAGE_UP, 0, 0, 2, 2)
            key(ButtonAction.BLACK_SCREEN, 2, 0, 1, 2)
            key(ButtonAction.PAGE_DOWN, 3, 0, 2, 2)

            pad(0, 2, 5, 5)

            key(ButtonAction.F5, 0, 7)
            key(ButtonAction.ESC, 1, 7)
            key(ButtonAction.SWITCH_WIN, 2, 7)
            key(ButtonAction.VOL_UP, 3, 7)
            key(ButtonAction.VOL_DOWN, 4, 7)

            key(ButtonAction.MUTE, 0, 8)
            key(ButtonAction.SHORTCUTS, 1, 8)
            key(ButtonAction.KEYBOARD, 2, 8)
            key(ButtonAction.BACK, 3, 8)
            key(ButtonAction.DESKTOP, 4, 8)

            key(ButtonAction.LEFT_CLICK, 1, 9)
            key(ButtonAction.MIDDLE_CLICK, 2, 9)
            key(ButtonAction.RIGHT_CLICK, 3, 9)
            pinned()
        }

        /** 媒体：宽播放键 + 上一曲/下一曲 + 快退快进 + 音量行，下面方向键盘与左右导航，底部大触控板。 */
        val MEDIA: ControlPage = page("preset_media", "媒体", Preset.MEDIA) {
            key(ButtonAction.PREV_TRACK, 0, 0)
            key(ButtonAction.PLAY_PAUSE, 1, 0, 3, 1)
            key(ButtonAction.NEXT_TRACK, 4, 0)

            key(ButtonAction.REWIND, 0, 1)
            key(ButtonAction.VOL_UP, 1, 1)
            key(ButtonAction.MUTE, 2, 1)
            key(ButtonAction.VOL_DOWN, 3, 1)
            key(ButtonAction.FAST_FORWARD, 4, 1)

            key(ButtonAction.F11, 0, 2)
            key(ButtonAction.BRIGHT_UP, 0, 3)
            key(ButtonAction.BRIGHT_DOWN, 0, 4)
            dpad(1, 2, 3)
            key(ButtonAction.BACK, 4, 2)
            key(ButtonAction.DESKTOP, 4, 3)
            key(ButtonAction.SWITCH_WIN, 4, 4)

            pad(0, 5, 5, 5)
            pinned()
        }

        /** 办公：常用组合键三行（标签 / 剪贴 / 系统），中间 5×5 大触控板，底栏鼠标键与面板入口。 */
        val OFFICE: ControlPage = page("preset_office", "办公", Preset.OFFICE) {
            key(ButtonAction.NEW_TAB, 0, 0)
            key(ButtonAction.CLOSE_TAB, 1, 0)
            key(ButtonAction.REOPEN_TAB, 2, 0)
            key(ButtonAction.FIND, 3, 0)
            key(ButtonAction.REFRESH, 4, 0)

            key(ButtonAction.COPY, 0, 1)
            key(ButtonAction.PASTE, 1, 1)
            key(ButtonAction.CUT, 2, 1)
            key(ButtonAction.UNDO, 3, 1)
            key(ButtonAction.REDO, 4, 1)

            key(ButtonAction.SELECT_ALL, 0, 2)
            key(ButtonAction.SAVE, 1, 2)
            key(ButtonAction.TASK_MGR, 2, 2)
            key(ButtonAction.ALT_F4, 3, 2)
            key(ButtonAction.LOCK_PC, 4, 2)

            pad(0, 3, 5, 6)

            key(ButtonAction.SHORTCUTS, 0, 9)
            key(ButtonAction.KEYBOARD, 1, 9)
            key(ButtonAction.LEFT_CLICK, 2, 9)
            key(ButtonAction.MIDDLE_CLICK, 3, 9)
            key(ButtonAction.RIGHT_CLICK, 4, 9)
            pinned()
        }

        /**
         * 游戏：**自由画布**，按真实手柄的排布重构——
         * 左上 LT / LB、右上 RT / RB 肩键；左摇杆 + 下方十字键；右侧 ABXY + 下方右摇杆；
         * 中间 Select / Start；底部三行电脑辅助键（Esc/Tab/空格/回车、音量、鼠标键、系统键）。
         */
        /**
         * 游戏：**横屏为主的手柄布局**（自由画布）。
         *
         * 坐标按**横屏视角**排布（X 沿长边、Y 沿短边），[hKey] / [hComp] 负责转成
         * 竖屏中心坐标；竖屏自动转 90°，变成「左列辅助键 + 中间三摇杆 + 右侧按键」。
         * 四周都留了安全边距，横竖屏都不会被裁。
         */
        val GAME: ControlPage = ControlPage(
            id = "preset_game",
            name = "游戏",
            preset = Preset.GAME,
            items = pinnedItems(),
            freeform = true,
            freeChildren = listOf(
                // ================= 以下全部按「横屏视角」书写 =================
                // X 沿屏幕长边（左右），Y 沿短边（上下）；写进数据时由 hKey / hComp
                // 转成竖屏中心坐标。横屏是游戏页的主用法，先在横屏里排正，
                // 竖屏自动转成「左列辅助键 + 中间三摇杆 + 右侧按键」。
                //
                // ---- 肩键：左上 LT / LB，右上 RB / RT ----
                hKey(ButtonAction.PAD_LT, 0.100f, 0.160f, 0.065f, 0.14f),
                hKey(ButtonAction.PAD_LB, 0.190f, 0.160f, 0.065f, 0.14f),
                hKey(ButtonAction.PAD_RB, 0.820f, 0.150f, 0.065f, 0.14f),
                hKey(ButtonAction.PAD_RT, 0.910f, 0.150f, 0.065f, 0.14f),
                // ---- 顶部正中：视图 / Guide / 菜单，三颗等距、整体居中 ----
                // 默认偏小，本版整体放大：横屏宽 0.042→0.055、高 0.11→0.14，
                // 中心距 0.062→0.075 保持原有间隙（约 22px），三键更好认、更好按。
                hKey(ButtonAction.PAD_SELECT, 0.425f, 0.135f, 0.055f, 0.14f),
                hKey(ButtonAction.PAD_GUIDE, 0.500f, 0.135f, 0.055f, 0.14f),
                hKey(ButtonAction.PAD_START, 0.575f, 0.135f, 0.055f, 0.14f),
                // ---- 中间一排：左摇杆 / 十字键盘 / 右摇杆，等距同高 ----
                hComp(ItemKind.JOYSTICK, 0.135f, 0.645f, 0.155f, 0.34f),
                hComp(ItemKind.DPAD_HAT, 0.335f, 0.645f, 0.155f, 0.34f),
                hComp(ItemKind.JOYSTICK_R, 0.645f, 0.645f, 0.155f, 0.34f),
                // ---- ABXY 菱形：Y 上、X 左、B 右、A 下 ----
                hKey(ButtonAction.PAD_Y, 0.845f, 0.350f, 0.055f, 0.115f),
                hKey(ButtonAction.PAD_X, 0.775f, 0.500f, 0.055f, 0.115f),
                hKey(ButtonAction.PAD_B, 0.925f, 0.500f, 0.055f, 0.115f),
                hKey(ButtonAction.PAD_A, 0.845f, 0.650f, 0.055f, 0.115f),
                // ---- 底部一排辅助键：10 个等宽等高、间距一致，左右各留 7% 边距 ----
                // X 从 0.1025 起、步长 0.0906，最右一个右边缘 0.950；Y 中心 0.905，
                // 底边 0.9725，不压系统手势条。
                hKey(ButtonAction.PAD_LS, 0.1025f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.SPACE, 0.1931f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.TAB, 0.2837f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.ENTER, 0.3743f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.ESC, 0.4649f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.VOL_UP, 0.5555f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.VOL_DOWN, 0.6461f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.MUTE, 0.7367f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.KEYBOARD, 0.8273f, 0.905f, 0.065f, 0.135f),
                hKey(ButtonAction.PAD_RS, 0.9179f, 0.905f, 0.065f, 0.135f)
            )
        )

        /**
         * 横屏视角 → 竖屏中心坐标（按键）。
         *
         * 整页在竖屏里被旋转 90°：**竖屏 cx = 1 − 横屏 Y，cy = 横屏 X，宽高对调**。
         * [CanvasChild.x] / [CanvasChild.y] 是元素**中心**而不是左上角，
         * 写成左上角会让左侧 / 顶部整块溢出屏幕。
         */
        private fun hKey(a: ButtonAction, x: Float, y: Float, w: Float, h: Float) =
            CanvasChild(a, x = 1f - y, y = x, w = h, h = w, kind = ItemKind.KEY, mode = 0)

        /** 同上，用于摇杆 / 十字键盘这类没有功能键的组件。 */
        private fun hComp(kind: ItemKind, x: Float, y: Float, w: Float, h: Float) =
            CanvasChild(null, x = 1f - y, y = x, w = h, h = w, kind = kind, mode = 0)

        val BUILT_IN = listOf(PC, TV, TOUCHPAD, PRESENTER, MEDIA, OFFICE, GAME)

        fun builtInFor(preset: Preset): ControlPage? = when (preset) {
            Preset.PC -> PC
            Preset.TV -> TV
            Preset.TOUCHPAD -> TOUCHPAD
            Preset.PRESENTER -> PRESENTER
            Preset.MEDIA -> MEDIA
            Preset.OFFICE -> OFFICE
            Preset.GAME -> GAME
            Preset.CUSTOM -> null
        }

        /** 从某页派生一个自定义页（复制元素，重新分配 id 避免与源页冲突）。 */
        /** 新建空白页：不预置任何元素，按键和组件全部由用户自己添加。 */
        fun blank(id: String, name: String): ControlPage = ControlPage(
            id = id,
            name = name,
            preset = Preset.CUSTOM,
            items = pinnedItems()
        )

        // ==================== 反序列化（含旧版迁移） ====================

        /**
         * 触控板与滚动条已经合并成一个组件。旧数据里如果两者同时存在，
         * 把紧贴右侧的滚动条并进触控板，并按原宽度比例设置内部分隔位置。
         */
        private fun mergeScrollIntoPad(items: List<PageItem>): List<PageItem> {
            val pad = items.firstOrNull { it.kind == ItemKind.TOUCHPAD } ?: return items
            val scroll = items.firstOrNull { it.kind == ItemKind.SCROLL } ?: return items
            val padLeft = pad.cx - pad.w / 2f
            val padRight = pad.cx + pad.w / 2f
            val scrollLeft = scroll.cx - scroll.w / 2f
            val scrollRight = scroll.cx + scroll.w / 2f
            val adjacent = kotlin.math.abs(padRight - scrollLeft) <= PageGrid.CELL_W * 0.75f &&
                kotlin.math.abs(scroll.cy - pad.cy) < (pad.h + scroll.h) / 2f
            val merged = if (adjacent) {
                val right = scrollRight.coerceAtLeast(padRight).coerceAtMost(1f)
                val avail = (1f - padLeft).coerceAtLeast(PageGrid.CELL_W)
                val minW = minOf(PageGrid.CELL_W * 3f, avail)
                val newW = (right - padLeft).coerceIn(minW, avail)
                pad.copy(
                    cx = padLeft + newW / 2f,
                    w = newW,
                    split = (pad.w / newW).coerceIn(0.3f, 0.9f),
                    showScroll = true   // 老布局本来带独立滚动条，合并后要把滚动条显示出来
                )
            } else pad
            return items
                .filterNot { it.kind == ItemKind.SCROLL }
                .map { if (it.id == pad.id) merged else it }
        }

        fun fromSerialized(raw: String?): ControlPage? {
            if (raw.isNullOrBlank()) return null
            return try {
                val o = JSONObject(raw)
                val id = o.optString("id", "")
                if (id.isBlank()) return null
                // 飞鼠模板已下线：旧版本保存过的独立飞鼠页直接丢弃
                if (id == "preset_fly" || o.optString("preset", "") == "fly") return null
                val itemsArr = o.optJSONArray("items")
                if (itemsArr == null) {
                    // 更早版本是固定网格的 layout 字符串，做一次近似迁移
                    val migrated = migrateLegacy(o) ?: return null
                    return migrated.copy(
                        id = id,
                        name = o.optString("name", migrated.name),
                        items = mergeScrollIntoPad(migrated.items)
                    )
                }
                val items = (0 until itemsArr.length()).mapNotNull { i ->
                    (itemsArr.opt(i) as? JSONObject)?.let { PageItem.fromJson(it) }
                }
                // 空 items 数组是合法的空白自定义页；只有“有元素但全部解析失败”才视为损坏
                if (itemsArr.length() > 0 && items.isEmpty()) return null
                ControlPage(
                    id = id,
                    name = o.optString("name", "自定义"),
                    preset = Preset.fromKey(o.optString("preset", "custom")),
                    items = mergeScrollIntoPad(items),
                    freeform = o.optBoolean("ff", false),
                    freeChildren = o.optJSONArray("fc")?.let { arr ->
                        buildList {
                            for (i in 0 until arr.length()) {
                                arr.optJSONObject(i)?.let { CanvasChild.fromJson(it) }?.let { add(it) }
                            }
                        }
                    } ?: emptyList()
                )
            } catch (e: Exception) {
                null
            }
        }

        /**
         * 旧版（v1.0.44 及以前）把主页拆成 TOP/LEFT/RIGHT/BOTTOM 四个固定区域，
         * 每区容量 5/3/3/5，用 `|` 和 `,` 连接。这里把它换算成 5×10 网格坐标。
         */
        private fun migrateLegacy(o: JSONObject): ControlPage? {
            val layoutRaw = o.optString("layout", "")
            if (layoutRaw.isBlank()) return null
            val zones = layoutRaw.split("|")
            if (zones.size != 4) return null
            val b = Builder()

            fun ids(zoneIdx: Int): List<String?> =
                zones[zoneIdx].split(",").map { if (it.isBlank() || it == "_") null else it }

            if (o.optBoolean("showTop", true)) {
                ids(0).take(5).forEachIndexed { i, id ->
                    ButtonAction.fromId(id)?.let { b.key(it, i, 0) }
                }
            }
            if (o.optBoolean("showSides", true)) {
                ids(1).take(3).forEachIndexed { i, id ->
                    ButtonAction.fromId(id)?.let { b.key(it, 0, 1 + i) }
                }
                ids(2).take(3).forEachIndexed { i, id ->
                    ButtonAction.fromId(id)?.let { b.key(it, 4, 1 + i) }
                }
            }
            if (o.optBoolean("showDpad", true)) b.dpad(1, 1, 3)
            if (o.optBoolean("showTouchpad", true)) {
                b.pad(0, 4, 5, 4)
            }
            if (o.optBoolean("showBottom", true)) {
                val kept = ids(3).mapNotNull { ButtonAction.fromId(it) }
                val cols = when (kept.size) {
                    1 -> listOf(2)
                    2 -> listOf(1, 3)
                    else -> listOf(1, 2, 3)
                }
                kept.take(cols.size).forEachIndexed { i, a -> b.key(a, cols[i], 8) }
            }
            if (b.list.isEmpty()) return null
            // 保留原来的预设类型，否则「电脑」会被误判为自定义页，升级时还会重复补一份新模板
            return ControlPage("", "自定义", Preset.fromKey(o.optString("preset", "custom")), b.list)
        }
    }
}
