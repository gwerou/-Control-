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

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * 固定深色主题，简洁专注。调色板随防烧屏开关切换，此处在组合期读取以触发刷新。
 *
 * statusBarColor / navigationBarColor 在 Java 层标记 deprecated（API 35 起），
 * 官方推荐用 WindowInsetsController 控制明暗外观（下方已用），但「透明底色」仍只能靠这两个 setter；
 * 功能不受影响，故在此局部抑制该弃用警告。
 */
@Suppress("DEPRECATION")
@Composable
fun RemoteTheme(content: @Composable () -> Unit) {
    val darkColors = darkColorScheme(
        primary = Accent,
        onPrimary = Color(0xFF0B0E14),
        primaryContainer = AccentDeep,
        onPrimaryContainer = TextPrimary,
        secondary = AccentAlt,
        onSecondary = Color(0xFF0B0E14),
        background = BgBase,
        onBackground = TextPrimary,
        surface = BgSurface,
        onSurface = TextPrimary,
        surfaceVariant = BgSurface2,
        onSurfaceVariant = TextSecondary,
        outline = BgElevated,
        error = DangerRed
    )
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.setBackgroundDrawable(ColorDrawable(Color(0xFF000000).toArgb()))
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }
    MaterialTheme(colorScheme = darkColors, content = content)
}
