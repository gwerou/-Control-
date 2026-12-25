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

package com.justl.bluetoothremote.ui.theme

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * 主题调色板。
 * 所有 UI 通过顶层颜色 token（Accent / TextPrimary 等）间接读取当前调色板，
 * 防烧屏开关切换时只需替换 [_palette]，读取过这些 token 的 Composable 会随重组刷新，
 * 调用方无需任何改动。
 */
private data class Palette(
    val bgBase: Color,
    val bgSurface: Color,
    val bgSurface2: Color,
    val bgElevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val onlineGreen: Color,
    val dangerRed: Color,
    val accent: Color,
    val accentDeep: Color,
    val accentAlt: Color,
    val dpadTop: Color,
    val dpadBottom: Color
)

// ===== 深空配色：低饱和深底 + 电光蓝强调，层次分明 =====
private val NormalPalette = Palette(
    bgBase = Color(0xFF000000),
    bgSurface = Color(0xFF10141C),
    bgSurface2 = Color(0xFF171C27),
    bgElevated = Color(0xFF222938),
    textPrimary = Color(0xFFEDF1FA),
    textSecondary = Color(0xFF8B94A9),
    textTertiary = Color(0xFF5A6275),
    onlineGreen = Color(0xFF3DDC97),
    dangerRed = Color(0xFFFF6B6B),
    accent = Color(0xFF6D8BFF),
    accentDeep = Color(0xFF4A6AE8),
    accentAlt = Color(0xFF9B7BFF),
    dpadTop = Color(0xFF232B3D),
    dpadBottom = Color(0xFF141924)
)

/**
 * 防烧屏配色：OLED 残影来自长时间静止的高亮像素。
 * 背景与暗色元素本来就不烧屏，全部保持原值不变（避免整体变暗的"遮罩感"）；
 * 只把真正的高亮元素——近白文字、电光蓝/紫强调、亮绿亮红——换成低亮度色。
 */
private val BurnSafePalette = Palette(
    bgBase = Color(0xFF000000),
    bgSurface = Color(0xFF10141C),
    bgSurface2 = Color(0xFF171C27),
    bgElevated = Color(0xFF222938),
    textPrimary = Color(0xFF6B7280),
    textSecondary = Color(0xFF4E5566),
    textTertiary = Color(0xFF3A404E),
    onlineGreen = Color(0xFF245A42),
    dangerRed = Color(0xFF7A3838),
    accent = Color(0xFF35477D),
    accentDeep = Color(0xFF26335C),
    accentAlt = Color(0xFF4A3D6B),
    dpadTop = Color(0xFF232B3D),
    dpadBottom = Color(0xFF141924)
)

private val _palette = mutableStateOf(NormalPalette)
private val current: Palette get() = _palette.value

/** 由 MainActivity 根据设置调用：true=防烧屏（亮色压暗），false=恢复原配色。 */
fun setBurnSafe(enabled: Boolean) {
    _palette.value = if (enabled) BurnSafePalette else NormalPalette
}

// ===== 对外颜色 token：保持原名，读取当前调色板 =====
val BgBase: Color get() = current.bgBase
val BgSurface: Color get() = current.bgSurface
val BgSurface2: Color get() = current.bgSurface2
val BgElevated: Color get() = current.bgElevated

val TextPrimary: Color get() = current.textPrimary
val TextSecondary: Color get() = current.textSecondary
val TextTertiary: Color get() = current.textTertiary

val OnlineGreen: Color get() = current.onlineGreen
val DangerRed: Color get() = current.dangerRed

val Accent: Color get() = current.accent
val AccentDeep: Color get() = current.accentDeep
val AccentAlt: Color get() = current.accentAlt

val AccentGradient: Brush get() = Brush.linearGradient(listOf(Accent, AccentAlt))
val DpadGradient: Brush get() = Brush.verticalGradient(listOf(current.dpadTop, current.dpadBottom))
