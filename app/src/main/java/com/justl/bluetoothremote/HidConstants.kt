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

/**
 * HID 报告描述符（采用主流兼容方案）：
 *  - Report ID 1 : 键盘 (8 bytes)
 *  - Report ID 2 : 鼠标 (5 bytes: buttons, X, Y, wheel, pan-horizontal)
 *  - Report ID 3 : 消费者控制/媒体键 (2 bytes)
 *  - Report ID 4 : 游戏手柄 (8 bytes: X/Y/Z/Rx 四轴 + 1 字节保留填充 + 24 按钮位)
 *
 * 键盘与鼠标的布局与 Android 开源 HID 实现一致，Windows / Mac / Linux / Android TV 兼容性最好。
 */
object HidConstants {
    const val REPORT_ID_KEYBOARD = 1
    const val REPORT_ID_MOUSE = 2
    const val REPORT_ID_CONSUMER = 3
    const val REPORT_ID_GAMEPAD = 4
    /** 兼容档位（对齐 #2 参考项目）的 Report ID 顺序：媒体=2、鼠标=3 */
    const val COMPAT_REPORT_ID_CONSUMER = 2
    const val COMPAT_REPORT_ID_MOUSE = 3

    // 手柄按钮数：与下方描述符 Button 1..24（Usage Maximum 0x18）保持一致。
    // 发送层与描述符共用此常量，避免扩按钮时一处改、一处静默丢键。
    const val GAMEPAD_BUTTON_COUNT = 24

    val HID_DESCRIPTOR: ByteArray = intArrayOf(
        // ---------- Keyboard (Report ID 1) ----------
        0x05, 0x01,                 // Usage Page (Generic Desktop)
        0x09, 0x06,                 // Usage (Keyboard)
        0xA1, 0x01,                 // Collection (Application)
        0x85, 0x01,                 //   Report ID (1)
        0x05, 0x07,                 //   Usage Page (Keyboard)
        0x19, 0xE0,                 //   Usage Minimum (Left Control)
        0x29, 0xE7,                 //   Usage Maximum (Right GUI)
        0x15, 0x00,                 //   Logical Minimum (0)
        0x25, 0x01,                 //   Logical Maximum (1)
        0x75, 0x01,                 //   Report Size (1)
        0x95, 0x08,                 //   Report Count (8)
        0x81, 0x02,                 //   Input (Data,Var,Abs) - modifier
        0x75, 0x08,                 //   Report Size (8)
        0x95, 0x01,                 //   Report Count (1)
        0x81, 0x03,                 //   Input (Const) - reserved
        0x95, 0x06,                 //   Report Count (6)
        0x75, 0x08,                 //   Report Size (8)
        0x15, 0x00,                 //   Logical Minimum (0)
        0x25, 0x65,                 //   Logical Maximum (101)
        0x05, 0x07,                 //   Usage Page (Keyboard)
        0x19, 0x00,                 //   Usage Minimum (0)
        0x29, 0x65,                 //   Usage Maximum (101)
        0x81, 0x00,                 //   Input (Data,Array) - 6 key slots
        0xC0,                       // End Collection

        // ---------- Mouse (Report ID 2) ----------
        0x05, 0x01,                 // Usage Page (Generic Desktop)
        0x09, 0x02,                 // Usage (Mouse)
        0xA1, 0x01,                 // Collection (Application)
        0x85, 0x02,                 //   Report ID (2)
        0x09, 0x01,                 //   Usage (Pointer)
        0xA1, 0x00,                 //   Collection (Physical)
        0x05, 0x09,                 //     Usage Page (Button)
        0x19, 0x01,                 //     Usage Minimum (1)
        0x29, 0x03,                 //     Usage Maximum (3)
        0x15, 0x00,                 //     Logical Minimum (0)
        0x25, 0x01,                 //     Logical Maximum (1)
        0x75, 0x01,                 //     Report Size (1)
        0x95, 0x03,                 //     Report Count (3)
        0x81, 0x02,                 //     Input (Data,Var,Abs) - 3 buttons
        0x75, 0x05,                 //     Report Size (5)
        0x95, 0x01,                 //     Report Count (1)
        0x81, 0x03,                 //     Input (Const) - padding
        0x05, 0x01,                 //     Usage Page (Generic Desktop)
        0x09, 0x30,                 //     Usage (X)
        0x09, 0x31,                 //     Usage (Y)
        0x15, 0x81,                 //     Logical Minimum (-127)
        0x25, 0x7F,                 //     Logical Maximum (127)
        0x75, 0x08,                 //     Report Size (8)
        0x95, 0x02,                 //     Report Count (2)
        0x81, 0x06,                 //     Input (Data,Var,Rel) - X, Y
        0x09, 0x38,                 //     Usage (Wheel)
        0x15, 0x81,                 //     Logical Minimum (-127)
        0x25, 0x7F,                 //     Logical Maximum (127)
        0x75, 0x08,                 //     Report Size (8)
        0x95, 0x01,                 //     Report Count (1)
        0x81, 0x06,                 //     Input (Data,Var,Rel) - wheel (vertical scroll)
        0x05, 0x0C,                 //     Usage Page (Consumer)
        0x0A, 0x38, 0x02,           //     Usage (AC Pan) - horizontal scroll
        0x15, 0x81,                 //     Logical Minimum (-127)
        0x25, 0x7F,                 //     Logical Maximum (127)
        0x75, 0x08,                 //     Report Size (8)
        0x95, 0x01,                 //     Report Count (1)
        0x81, 0x06,                 //     Input (Data,Var,Rel) - pan (horizontal scroll)
        0xC0,                       //   End Collection
        0xC0,                       // End Collection

        // ---------- Consumer Control (Report ID 3) ----------
        0x05, 0x0C,                 // Usage Page (Consumer)
        0x09, 0x01,                 // Usage (Consumer Control)
        0xA1, 0x01,                 // Collection (Application)
        0x85, 0x03,                 //   Report ID (3)
        0x75, 0x10,                 //   Report Size (16)
        0x95, 0x01,                 //   Report Count (1)
        0x15, 0x00,                 //   Logical Minimum (0)
        0x26, 0xFF, 0x03,           //   Logical Maximum (1023)
        0x19, 0x00,                 //   Usage Minimum (0)
        0x2A, 0xFF, 0x03,           //   Usage Maximum (1023)
        0x81, 0x00,                 //   Input (Data,Array)
        0xC0,                       // End Collection

        // ---------- Game Pad (Report ID 4) ----------
        // 8 字节报告。四轴 X/Y/Z/Rx —— 标准 4 轴手柄布局，右摇杆走 Z/Rx。
        // 关键（v1.11.22 踩坑）：Windows DirectInput 用 DIJOYSTATE 的固定字段顺序
        // 读轴（lX,lY,lZ,lRx,lRy,lRz → axes[0..5]），浏览器 Gamepad API 标准映射
        // 把 axes[2](lZ) 当右摇杆水平、axes[3](lRx) 当右摇杆垂直。
        //   - 若用 Rx/Ry（v1.11.22）：右X落进 lRx=axes[3]（被当成垂直→左右变上下），
        //     右Y落进 lRy=axes[4]（标准映射不读→上下失效）。
        //   - 改用 Z/Rx：右X→lZ=axes[2]（水平），右Y→lRx=axes[3]（垂直），正确。
        // 字节布局：
        //   [0] X 左摇杆X   [1] Y 左摇杆Y   [2] Z 右摇杆X   [3] Rx 右摇杆Y
        //   [4] Const 保留字节（无 Hat：D-pad 走按钮位，Hat 声明会被主机当成幽灵轴）
        //   [5] 按钮 1-8    [6] 按钮 9-16    [7] 按钮 17-24（低位在前）
        // Windows / 浏览器 Gamepad API 标准映射按 HID Button 编号映射：
        //   HID Button 1-8   → buttons[0..7]  = A B X Y LB RB LT RT
        //   HID Button 9-12  → buttons[8..11] = View Menu LS RS
        //   HID Button 13-16 → buttons[12..15]= D-pad 上/下/左/右
        //   HID Button 17    → buttons[16]    = Guide
        // D-pad 四向走普通按钮位；描述符不声明 Hat switch —— 标准映射不读 Hat 当 D-pad，
        // 反而会把它暴露成一个幽灵轴（居中值 15 被读成 +1）。保留 1 字节 Const 占位，
        // 使报告仍是 8 字节、[5..7] 按钮位位置不变，主机映射完全不受影响。
        0x05, 0x01,                 // Usage Page (Generic Desktop)
        0x09, 0x05,                 // Usage (Game Pad)
        0xA1, 0x01,                 // Collection (Application)
        0x85, 0x04,                 //   Report ID (4)
        // ---- 四轴 X/Y/Z/Rx [0..3]，各 8 位（标准 DirectInput 4 轴布局）----
        0x05, 0x01,                 //   Usage Page (Generic Desktop)
        0x09, 0x30,                 //   Usage (X)  - 左摇杆 X  (axes[0])
        0x09, 0x31,                 //   Usage (Y)  - 左摇杆 Y  (axes[1])
        0x09, 0x32,                 //   Usage (Z)  - 右摇杆 X  (lZ→axes[2] 水平)
        0x09, 0x33,                 //   Usage (Rx) - 右摇杆 Y  (lRx→axes[3] 垂直)
        0x15, 0x00,                 //   Logical Minimum (0)
        0x26, 0xFF, 0x00,           //   Logical Maximum (255)
        0x75, 0x08,                 //   Report Size (8)
        0x95, 0x04,                 //   Report Count (4)
        0x81, 0x02,                 //   Input (Data,Var,Abs) - [0..3]
        // ---- [4] 保留字节：1 字节 Const 填充（无 Hat）----
        0x75, 0x08,                 //   Report Size (8)
        0x95, 0x01,                 //   Report Count (1)
        0x81, 0x03,                 //   Input (Const) - 保持报告 8 字节，按钮位不移位
        // ---- 按钮 1-8 [5] ----
        0x05, 0x09,                 //   Usage Page (Button)
        0x19, 0x01,                 //   Usage Minimum (Button 1)
        0x29, 0x08,                 //   Usage Maximum (Button 8)
        0x15, 0x00,                 //   Logical Minimum (0)
        0x25, 0x01,                 //   Logical Maximum (1)
        0x75, 0x01,                 //   Report Size (1)
        0x95, 0x08,                 //   Report Count (8)
        0x81, 0x02,                 //   Input - [5] 按钮 1-8
        // ---- 按钮 9-24 [6..7]：连续 16 位，不再塞进 Hat 高低半字节 ----
        0x05, 0x09,                 //   Usage Page (Button)
        0x19, 0x09,                 //   Usage Minimum (Button 9)
        0x29, 0x18,                 //   Usage Maximum (Button 24)
        0x15, 0x00,                 //   Logical Minimum (0)
        0x25, 0x01,                 //   Logical Maximum (1)
        0x75, 0x01,                 //   Report Size (1)
        0x95, 0x10,                 //   Report Count (16)
        0x81, 0x02,                 //   Input - [6..7] 按钮 9-24
        0xC0                        // End Collection
    ).map { it.toByte() }.toByteArray()

    /**
     * 兼容模式描述符：字节级对齐 #2 参考项目 Atharok/BtRemote 的标准键鼠媒体 3 集合：
     * Report ID 2 = Consumer Control (16 位数组) / 1 = Keyboard / 3 = Mouse (3 键 + X/Y/Wheel)。
     * 与完整模式的 Report ID 顺序不同（完整模式 2=鼠标、3=媒体），发送层在兼容档位会自动重映射。
     * 不含手柄集合，兼容档位下手柄模式不可用。
     */
    val COMPAT_HID_DESCRIPTOR: ByteArray = intArrayOf(
        // ---------- Consumer Control (Report ID 2) ----------
        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x02,
        0x19, 0x00, 0x2A, 0xFF, 0x03, 0x75, 0x10, 0x95, 0x01,
        0x15, 0x00, 0x26, 0xFF, 0x03, 0x81, 0x00, 0xC0,
        // ---------- Keyboard (Report ID 1) ----------
        0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
        0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00,
        0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
        0x75, 0x08, 0x95, 0x01, 0x15, 0x00, 0x26, 0xFF, 0x00,
        0x05, 0x07, 0x19, 0x00, 0x29, 0xFF, 0x81, 0x00, 0xC0,
        // ---------- Mouse (Report ID 3) ----------
        0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, 0x03,
        0x09, 0x01, 0xA1, 0x00, 0x05, 0x09, 0x19, 0x01,
        0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01,
        0x95, 0x03, 0x81, 0x02, 0x75, 0x05, 0x95, 0x01,
        0x81, 0x01, 0x05, 0x01, 0x09, 0x30, 0x09, 0x31,
        0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08,
        0x95, 0x03, 0x81, 0x06, 0xC0, 0xC0
    ).map { it.toByte() }.toByteArray()

    // ---- Consumer Control Usage IDs ----
    const val CONSUMER_VOLUME_UP = 0xE9
    const val CONSUMER_VOLUME_DOWN = 0xEA
    const val CONSUMER_MUTE = 0xE2
    const val CONSUMER_PLAY_PAUSE = 0xCD
    const val CONSUMER_NEXT_TRACK = 0xB5
    const val CONSUMER_PREV_TRACK = 0xB6
    const val CONSUMER_STOP = 0xB7
    const val CONSUMER_HOME = 0x223
    const val CONSUMER_BACK = 0x224
    /** 安卓「最近任务 / 多任务」键：安卓 TV/盒子普遍把 0x225 映射为 KEYCODE_APP_SWITCH。 */
    const val CONSUMER_FORWARD = 0x225
    const val CONSUMER_SNAPSHOT = 0xE12
    // ---- 扩充的 Consumer Control Usage IDs ----
    const val CONSUMER_FAST_FORWARD = 0xB3
    const val CONSUMER_REWIND = 0xB4
    const val CONSUMER_EJECT = 0xB8
    const val CONSUMER_REFRESH = 0x197
    const val CONSUMER_SEARCH = 0x221
    const val CONSUMER_SLEEP = 0xCF
    // Consumer Control 页 Power：Android 映射 KEYCODE_POWER、Windows 为电源/睡眠。
    // 注意键盘页 0x66 在 Android 上其实是 KEYCODE_SLEEP（不是电源），故电源键走这里。
    const val CONSUMER_POWER = 0x30
    const val CONSUMER_BRIGHTNESS_UP = 0x6F
    const val CONSUMER_BRIGHTNESS_DOWN = 0x70
    const val CONSUMER_EMAIL = 0x18A
    const val CONSUMER_CALCULATOR = 0x192
    const val CONSUMER_BROWSER = 0x194
}
