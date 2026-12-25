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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.annotation.SuppressLint
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * 蓝牙 HID 连接保活前台服务。
 *
 * 仅在 HID 已连接 / 正在连接期间运行：
 *  - 前台服务把进程提升为可见优先级，避免退到后台或锁屏后被系统冻结 / 回收而断开 HID；
 *  - 持有 PARTIAL_WAKE_LOCK，避免 CPU 深度休眠导致 HID 报告与蓝牙回调中断；
 *  - 断开连接后立即停止并释放 WakeLock，不长期耗电。
 */
class HidKeepAliveService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val name = intent?.getStringExtra(EXTRA_DEVICE_NAME)
        val notification = buildNotification(name)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForegroundWithType(notification)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // 个别 ROM 在权限/通知受限时抛异常，不能让服务启动导致崩溃
            try { startForeground(NOTIFICATION_ID, notification) } catch (_: Exception) { }
        }
        // 此处绝不能调用 HidRemoteManager.ensureReady()：重连会触发新的连接动作，
        // 与保活服务启动互相叠加。回前台恢复由 MainActivity.onResume() 负责，
        // 服务只管理前台通知与 WakeLock。
        return START_STICKY
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun startForegroundWithType(notification: Notification) {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceRunning = false
        releaseWakeLock()
        super.onDestroy()
    }

    @SuppressLint("WakelockTimeout")
    // 有意不设超时：仅在 HID 连接期间持有，断开时由 onDestroy 明确释放
    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        try {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            android.util.Log.w("HidKeepAlive", "获取 WakeLock 失败", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) { }
        wakeLock = null
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID, "蓝牙遥控保活", NotificationManager.IMPORTANCE_LOW
        ).apply {
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(deviceName: String?): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (deviceName.isNullOrBlank()) "蓝牙遥控已就绪" else "已连接 $deviceName"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText("后台保持 HID 连接，点按打开控制面板")
            .setContentIntent(pending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVibrate(longArrayOf(0))
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "hid_keep_alive"
        private const val NOTIFICATION_ID = 2026
        private const val EXTRA_DEVICE_NAME = "device_name"
        private const val WAKE_LOCK_TAG = "BluetoothRemote:HidKeepAlive"
        /** 避免重复 startForegroundService 导致 onStartCommand 被不断重入。 */
        @Volatile private var serviceRunning = false

        fun start(context: Context, deviceName: String?) {
            if (serviceRunning) return
            try {
                val intent = Intent(context, HidKeepAliveService::class.java)
                    .putExtra(EXTRA_DEVICE_NAME, deviceName)
                serviceRunning = true
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                serviceRunning = false
                android.util.Log.w("HidKeepAlive", "启动保活服务失败", e)
            }
        }

        fun stop(context: Context) {
            serviceRunning = false
            try { context.stopService(Intent(context, HidKeepAliveService::class.java)) }
            catch (_: Exception) { }
        }
    }
}
