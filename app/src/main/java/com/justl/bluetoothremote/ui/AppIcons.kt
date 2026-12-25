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

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Brightness7
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 图标入口：优先使用 Material 官方图标（material-icons-extended，R8 只保留用到的），
 * 仅 Material 缺失的（Windows 徽标、播放/暂停、切换窗口、鼠标三键）才自绘。
 * 调用方统一写 AppIcons.X，替换图标库时只改这一层。
 */
object AppIcons {

    private fun icon(name: String, pathData: String): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            stroke = null,
            strokeLineWidth = 0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 4f,
            pathFillType = PathFillType.NonZero
        ) {
            parsePathData(pathData, this)
        }
    }.build()

    /**
     * 解析 Material path data。
     * 关键修复：Material 图标使用紧凑写法（如 "M17.71 7.71 L12 2"），命令字母与首个数字
     * 之间没有空格。旧实现按空格切分后得到 "M17.71" 这类 token，匹配不到 "M" 命令，
     * 导致整条路径被忽略——这就是所有自绘图标消失的根因。
     * 这里先把命令字母拆成独立 token，再逐段解析，并支持隐式重复命令。
     */
    private fun parsePathData(data: String, builder: androidx.compose.ui.graphics.vector.PathBuilder) {
        val tokens = data
            .replace(Regex("([A-Za-z])"), " $1 ")   // 命令字母分离：M17.71 -> M 17.71
            .replace(',', ' ')
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return
        var i = 0
        fun num(): Float = tokens[i++].toFloat()
        var cx = 0f; var cy = 0f          // 当前点
        var sx = 0f; var sy = 0f          // 子路径起点
        var cmd = ' '
        fun exec(c: Char) {
            when (c) {
                'M' -> { cx = num(); cy = num(); sx = cx; sy = cy; builder.moveTo(cx, cy) }
                'L' -> { cx = num(); cy = num(); builder.lineTo(cx, cy) }
                'H' -> { cx = num(); builder.lineTo(cx, cy) }
                'V' -> { cy = num(); builder.lineTo(cx, cy) }
                'C' -> {
                    val x1 = num(); val y1 = num(); val x2 = num(); val y2 = num()
                    cx = num(); cy = num(); builder.curveTo(x1, y1, x2, y2, cx, cy)
                }
                'Z', 'z' -> { builder.close(); cx = sx; cy = sy }
            }
        }
        while (i < tokens.size) {
            val t = tokens[i++]
            if (t.length == 1 && t[0].isLetter()) {
                cmd = t[0]
                exec(cmd)
                // 隐式重复命令：M 之后的坐标对视为 L（如 M0 0 10 10）
                if (cmd == 'M') cmd = 'L'
            } else {
                i--                      // 该 token 是上一命令的后续坐标组
                exec(cmd)
            }
        }
    }

    // ---- 以下全部转发 Material 官方图标 ----
    val Bluetooth = Icons.Filled.Bluetooth
    val Brightness7 = Icons.Filled.Brightness7
    val BrightnessHigh = Icons.Filled.Brightness7
    val BrightnessLow = Icons.Filled.BrightnessLow
    val Dashboard = Icons.Filled.Dashboard
    val DeleteOutline = Icons.Filled.DeleteOutline
    val ExpandLess = Icons.Filled.ExpandLess
    val ExpandMore = Icons.Filled.ExpandMore
    /** 闪电：代表"快捷操作"，用于快捷键面板按钮，避免再用 F1 字样造成误导。 */
    val Shortcuts = Icons.Filled.Bolt
    val FastForward = Icons.Filled.FastForward
    val FastRewind = Icons.Filled.FastRewind
    val Fullscreen = Icons.Filled.Fullscreen
    val HelpOutline = Icons.AutoMirrored.Filled.HelpOutline
    val Highlight = Icons.Filled.Highlight
    val Keyboard = Icons.Filled.Keyboard
    val Mouse = Icons.Filled.Mouse
    val OpenWith = Icons.Filled.OpenWith
    val Remove = Icons.Filled.Remove
    val SkipNext = Icons.Filled.SkipNext
    val SkipPrevious = Icons.Filled.SkipPrevious
    /** 页面网格：四等分方块，用于顶栏「切换页面」，与「切换窗口」区分。 */
    val GridView = Icons.Filled.GridView
    val SportsEsports = Icons.Filled.SportsEsports
    val TextFields = Icons.Filled.TextFields
    val VolumeOff = Icons.AutoMirrored.Filled.VolumeOff
    val VolumeUp = Icons.AutoMirrored.Filled.VolumeUp
    val KeyboardArrowUp = Icons.Filled.KeyboardArrowUp
    val KeyboardArrowDown = Icons.Filled.KeyboardArrowDown
    val KeyboardArrowLeft = Icons.AutoMirrored.Filled.KeyboardArrowLeft
    val KeyboardArrowRight = Icons.AutoMirrored.Filled.KeyboardArrowRight
    val ArrowBack = Icons.AutoMirrored.Filled.ArrowBack
    val Check = Icons.Filled.Check
    /** 外链：跳转 GitHub 仓库 / Release 页面。 */
    val OpenInNew = Icons.AutoMirrored.Filled.OpenInNew
    /** 刷新：检查 GitHub 上是否有新版本。 */
    val Refresh = Icons.Filled.Refresh
    /** 电源：圆圈缺口 + 上方竖线，与系统电源键一致。 */
    val Power = Icons.Filled.PowerSettingsNew
    /** 菜单：三条横线。 */
    val Menu = Icons.Filled.Menu
    val Palette = Icons.Filled.Palette

    // ---- 鼠标三键：同一套鼠标外形，高亮区区分左 / 中 / 右（Material 无对应图标） ----
    /** 鼠标外形：上盖半圆 + 下握弧线，线框而非实心，比老版「半边实心」清爽。 */
    private const val MOUSE_BODY =
        "M6 9.5 C6 5.91 8.69 3 12 3 C15.31 3 18 5.91 18 9.5 " +
            "L18 15.6 C18 18.6 15.31 20.9 12 20.9 C8.69 20.9 6 18.6 6 15.6 Z"
    /** 左右键分割：上盖中间竖缝 + 横向分界。 */
    private const val MOUSE_SPLIT = "M12 3.35 L12 9.2 M6.15 9.65 L17.85 9.65"
    /** 左键高亮：上盖左半。 */
    private const val MOUSE_LEFT_FILL = "M12 3 C8.69 3 6 5.91 6 9.5 L6 9.65 L12 9.65 Z"
    /** 右键高亮：上盖右半。 */
    private const val MOUSE_RIGHT_FILL = "M12 3 C15.31 3 18 5.91 18 9.5 L18 9.65 L12 9.65 Z"

    /** 在 Builder 上追加一条描边路径（fill=null），用于画线框图标。 */
    private fun ImageVector.Builder.strokePath(d: String, width: Float = 1.7f, alpha: Float = 1f) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black.copy(alpha = alpha)),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            strokeLineMiter = 4f,
            pathFillType = PathFillType.NonZero
        ) { parsePathData(d, this) }
    }

    /** 在 Builder 上追加一条填充路径，alpha < 1 时作为高亮区，不会糊成黑块。 */
    private fun ImageVector.Builder.fillPath(d: String, alpha: Float = 1f) {
        path(
            fill = SolidColor(Color.Black.copy(alpha = alpha)),
            stroke = null,
            strokeLineWidth = 0f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 4f,
            pathFillType = PathFillType.NonZero
        ) { parsePathData(d, this) }
    }

    private fun layeredIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()

    val MouseLeft = layeredIcon("MouseLeft") {
        fillPath(MOUSE_LEFT_FILL, 0.9f)
        strokePath(MOUSE_BODY)
        strokePath(MOUSE_SPLIT, 1.25f)
    }
    val MouseRight = layeredIcon("MouseRight") {
        fillPath(MOUSE_RIGHT_FILL, 0.9f)
        strokePath(MOUSE_BODY)
        strokePath(MOUSE_SPLIT, 1.25f)
    }
    /** 中键：滚轮条加粗，一眼区别于左右键。 */
    val MouseMiddle = layeredIcon("MouseMiddle") {
        strokePath(MOUSE_BODY)
        strokePath(MOUSE_SPLIT, 1.25f)
        strokePath("M12 4.5 L12 8.1", 2.6f)
    }

    // ---- Material 缺失的自绘图标 ----

    /** 播放 / 暂停：左侧实心三角 + 右侧双竖条，一眼能看出是「⏯」。 */
    val PlayPause = icon("PlayPause",
        "M5 5 L5 19 L13 12 Z M15.6 5 L17.6 5 L17.6 19 L15.6 19 Z M19 5 L21 5 L21 19 L19 19 Z")

    /** Windows 徽标：四象限斜切方块，用于"开始"（Win）键，避免与"桌面"的房子图标混淆。 */
    val Windows = icon(
        "Windows",
        "M3 5.6 L10.5 4.55 L10.5 11.4 L3 11.4 Z " +
            "M11.7 4.4 L21 3 L21 11.4 L11.7 11.4 Z " +
            "M3 12.6 L10.5 12.6 L10.5 19.45 L3 18.4 Z " +
            "M11.7 12.6 L21 12.6 L21 21 L11.7 19.6 Z"
    )

    /** 切换窗口：上下双向箭头，与「切换页面」的四格区分。 */
    val SwitchWindow = icon("SwitchWindow",
        "M7 7 L17 7 L17 4 L21 8 L17 12 L17 9 L7 9 L7 7 Z M17 15 L7 15 L7 12 L3 16 L7 20 L7 17 L17 17 L17 15 Z")

    /** 手柄 View（视图键）：旗杆 + 三角旗，Gamepad 标准 View 按钮图形。 */
    val GamepadView = icon("GamepadView",
        "M5 3 L6.4 3 L6.4 21 L5 21 Z " +
            "M7 4 L18 8.2 L7 12.4 Z")

    /** 手柄 Guide（Xbox / 主页键）：空心圆环 + 中央 X。圆环用贝塞尔近似（解析器不支持 A 弧命令）。 */
    val GamepadGuide = layeredIcon("GamepadGuide") {
        strokePath(
            "M12 3 C16.97 3 21 7.03 21 12 C21 16.97 16.97 21 12 21 " +
                "C7.03 21 3 16.97 3 12 C3 7.03 7.03 3 12 3", 2.1f
        )
        strokePath("M8.2 8.2 L15.8 15.8 M15.8 8.2 L8.2 15.8", 2.1f)
    }
}
