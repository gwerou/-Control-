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

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.justl.bluetoothremote.ui.AppRoot
import com.justl.bluetoothremote.ui.theme.RemoteTheme
import com.justl.bluetoothremote.ui.theme.setBurnSafe

class MainActivity : ComponentActivity() {

    private lateinit var settings: SettingsStore
    private lateinit var volumeKeyMapper: VolumeKeyMapper

    /** 音量键映射：总开关打开时把物理音量键改派到目标设备，并吞掉事件不改系统音量。 */
    @Suppress("RestrictedApi") // 覆盖 dispatchKeyEvent 是 Activity 的公开扩展点，lint 误报
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::volumeKeyMapper.isInitialized && volumeKeyMapper.handle(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        HidRemoteManager.init(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsStore(applicationContext)
        volumeKeyMapper = VolumeKeyMapper(settings, applicationContext)
        // 先同步设置再初始化：保证冷启动的第一轮自动重连就遵循「启动自动重连」开关
        HidRemoteManager.autoReconnectEnabled = settings.reconnectOnStart.value
        requestBluetoothPermissions()
        HidRemoteManager.init(applicationContext)

        setContent {
            RemoteTheme {
                // 设置页改动即时生效：旋转、全屏、自动重连不再需要退出重进
                val rotation by settings.allowRotation.collectAsState()
                val fullscreen by settings.startFullscreen.collectAsState()
                val autoReconnect by settings.reconnectOnStart.collectAsState()
                val keepAwake by settings.keepAwake.collectAsState()
                val burnSafe by settings.burnSafe.collectAsState()
                val activePagePreset by settings.activePage.collectAsState()
                LaunchedEffect(rotation, fullscreen, keepAwake) { applyWindowSettings() }
                // 切到游戏页自动转横屏并锁定，切走立即恢复系统旋转设置
                LaunchedEffect(activePagePreset.preset) { applyWindowSettings() }
                LaunchedEffect(autoReconnect) {
                    HidRemoteManager.autoReconnectEnabled = autoReconnect
                }
                LaunchedEffect(burnSafe) { setBurnSafe(burnSafe) }
                AppRoot(settings = settings)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 从后台回到前台时自动恢复 HID 服务，避免"未就绪"必须退出重进
        HidRemoteManager.ensureReady()
        applyWindowSettings()
    }

    override fun onPause() {
        // 退到后台前释放音量键可能按住的鼠标/键盘，避免目标设备一直处于按下状态
        if (::volumeKeyMapper.isInitialized) volumeKeyMapper.releaseAll()
        super.onPause()
    }

    override fun onDestroy() {
        if (::volumeKeyMapper.isInitialized) volumeKeyMapper.releaseAll()
        // 关闭应用即收回“可被发现”，别让手机在后台继续被别人搜到
        if (isFinishing) {
            HidRemoteManager.stopDiscoverable()
            HidKeepAliveService.stop(this)
        }
        super.onDestroy()
    }

    private fun applyWindowSettings() {
        // 防止熄屏：遥控过程中保持屏幕常亮；关闭后即时恢复系统默认休眠
        if (settings.keepAwake.value) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        // 游戏页强制锁横屏：SCREEN_ORIENTATION_LANDSCAPE 是硬锁定，
        // 无视系统「自动旋转」开关（用户即使锁了竖屏也会被转过来）；
        // 离开游戏页则按「允许屏幕旋转」设置恢复。
        requestedOrientation = when {
            settings.activePage.value.preset == ControlPage.Preset.GAME ->
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            settings.allowRotation.value ->
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            else ->
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        if (settings.startFullscreen.value) {
            // targetSdk 35 下 FLAG_FULLSCREEN 已失效，用 insets controller 真正隐藏状态栏
            WindowCompat.getInsetsController(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.statusBars())
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            WindowCompat.getInsetsController(window, window.decorView)
                .show(WindowInsetsCompat.Type.statusBars())
        }
    }

    private fun requestBluetoothPermissions() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions += Manifest.permission.BLUETOOTH_CONNECT
            permissions += Manifest.permission.BLUETOOTH_SCAN
        } else {
            permissions += Manifest.permission.BLUETOOTH
            permissions += Manifest.permission.BLUETOOTH_ADMIN
            // Android 9~11 扫描附近蓝牙设备需要「位置信息」权限（Android 12+ 才改为「附近设备」）；
            // 不授予只影响从本机扫描，不影响 HID 注册
            permissions += Manifest.permission.ACCESS_FINE_LOCATION
            permissions += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        // 保活前台服务的常驻通知：Android 13+ 需运行时授权，拒绝也不影响服务本身保活
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions += Manifest.permission.POST_NOTIFICATIONS
        }
        val needed = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) requestPermissions.launch(needed.toTypedArray())
    }
}
