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
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.justl.bluetoothremote.ui.sendHidAction
import com.justl.bluetoothremote.ui.vibrateKeyPress
import com.justl.bluetoothremote.ui.vibrateKeyRelease

/**
 * 音量键映射器：总开关打开后，把手机物理音量加/减键改派到用户指定的 HID 功能，
 * 并由本类消费按键事件，使安卓系统音量不受影响。
 *
 * 长按语义与各功能本身一致：
 * - 鼠标左右键：按下即按住不放，松手释放（支持拖动）；
 * - 键盘类（方向键、字母等带 hidKey）：按下即 keyDown，交给主机自动重复，松手 keyUp；
 * - 消费者控制 / 单击类（音量、媒体、滚动等）：首按立即执行，之后由 App 定时连发。
 */
class VolumeKeyMapper(private val settings: SettingsStore, private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())

    private var repeatRunnable: Runnable? = null
    private var heldMouseButton: Int = 0
    private var heldHidKey: Int = 0

    /** 返回 true 表示已消费该按键事件（系统音量不再变化）。 */
    fun handle(event: KeyEvent): Boolean {
        if (!settings.volumeKeyMapEnabled.value) return false
        val isUp = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val isDown = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!isUp && !isDown) return false

        val actionId = if (isUp) settings.volumeUpAction.value else settings.volumeDownAction.value
        val action = ButtonAction.fromId(actionId) ?: return true // 已失效的映射也吞掉，避免误调系统音量

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // 忽略系统自带的重复 down，连发由本类统一控制，避免双发
                if (event.repeatCount > 0) return true
                onPress(action)
            }
            KeyEvent.ACTION_UP -> onRelease()
            else -> Unit
        }
        return true
    }

    private fun onPress(action: ButtonAction) {
        // 与屏幕按键一致的两段式手感：按下即一记触底振动，松手再一记轻回弹，
        // 统一受「按键振动」开关控制（取消原 420ms 长按才振的逻辑）。
        vibrateKeyPress(context, settings.vibrateOnTap.value)

        // 鼠标键走统一入口（含飞鼠点击保护 / 320ms 原点保护），与其它入口共用同一套逻辑
        if (HidRemoteManager.mouseBit(action) != 0) {
            heldMouseButton = HidRemoteManager.sendMouseActionDown(action)
            return
        }
        if (action.hidKey != 0) {
            heldHidKey = action.hidKey
            HidRemoteManager.sendKeyDown(action.mod, action.hidKey)
            return
        }
        // 消费者控制 / 单击类：立即一次，长按定时连发
        sendHidAction(action)
        val r = object : Runnable {
            override fun run() {
                sendHidAction(action)
                handler.postDelayed(this, REPEAT_MS)
            }
        }
        repeatRunnable = r
        handler.postDelayed(r, FIRST_DELAY_MS)
    }

    private fun onRelease(vibrate: Boolean = true) {
        // 只有确实按住过才给松手反馈，避免开机/被动释放时凭空振一下
        val wasHeld = repeatRunnable != null || heldMouseButton != 0 || heldHidKey != 0
        stopRepeat()
        if (vibrate && wasHeld) vibrateKeyRelease(context, settings.vibrateOnTap.value)
        if (heldMouseButton != 0) {
            HidRemoteManager.sendMouseActionUp(heldMouseButton)
            heldMouseButton = 0
        }
        if (heldHidKey != 0) {
            HidRemoteManager.sendKeyUp(heldHidKey)
            heldHidKey = 0
        }
    }

    private fun stopRepeat() {
        repeatRunnable?.let { handler.removeCallbacks(it) }
        repeatRunnable = null
    }

    /** 退到后台 / 断开连接时兜底释放，避免目标设备一直处于按住状态（被动释放不振手）。 */
    fun releaseAll() = onRelease(vibrate = false)

    companion object {
        private const val FIRST_DELAY_MS = 340L
        private const val REPEAT_MS = 105L
    }
}
