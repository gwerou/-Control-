package com.justl.bluetoothremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * 蓝牙 HID 连接与报告发送（进程级单例）。
 * 关键修复：实现 onGetReport/onSetReport 响应、专用发送线程、空闲唤醒、
 * 自动重连、发送诊断计数 —— 解决"连上却没反应"的问题。
 */
@SuppressLint("MissingPermission")
object HidRemoteManager {

    sealed interface HidState {
        data object Idle : HidState
        data object Registering : HidState
        data object Registered : HidState
        data class Connected(val deviceName: String) : HidState
        /**
         * compatSuspected 仅用于失败说明文案排序，不参与任何功能判断。
         * registrationFailure / detail 供设备页展示专门的失败板块与尝试记录。
         */
        data class Error(
            val message: String,
            val compatSuspected: Boolean = false,
            val registrationFailure: Boolean = false,
            val detail: String = ""
        ) : HidState
    }

    /** 供设备页展示的机型与系统版本信息（失败排查用）。 */
    fun deviceInfo(): String {
        val model = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() && !it.equals("unknown", true) }
            .joinToString(" ")
        val rom = Build.VERSION.INCREMENTAL.takeIf { it.isNotBlank() } ?: Build.DISPLAY
        return "$model · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            (if (rom.isNotBlank()) " · $rom" else "")
    }

    private var appContext: Context? = null
    // 跨线程读写：主线程 / 蓝牙回调 / 发送线程都会访问，补可见性
    @Volatile private var hidDevice: BluetoothHidDevice? = null
    @Volatile private var connectedDevice: BluetoothDevice? = null
    @Volatile private var userInitiatedDisconnect = false
    var appRegistered = false
        private set
    private var profileProxyConnected = false
    private var pendingDevice: BluetoothDevice? = null
    /** 可被发现剩余秒数（0 = 未开启）；设备页按钮直接订阅它显示倒计时。 */
    private val _discoverRemainingSec = MutableStateFlow(0)
    val discoverRemainingSec: StateFlow<Int> = _discoverRemainingSec.asStateFlow()
    // “让手机可被发现”窗口期内，电脑侧发起的配对视为遥控目标设备
    @Volatile
    private var discoverableUntilMs = 0L
    /** 可被发现的实际截止时间：到点由本进程主动收回，避免个别 ROM 忽略时长参数 */
    @Volatile
    private var discoverEndMs = 0L
    /** 可发现结束后的配对宽限：用户可能还在电脑上确认配对，留一点时间把结果入白名单 */
    private val pairGraceMs = 2 * 60 * 1000L
    /** App 主动发起配对的目标地址：配对成功后自动入白名单并尝试连接 */
    @Volatile private var pendingPairAddress: String? = null
    /** 配对成功后自动连接流程的目标地址：新配对/手动连别的设备会覆盖，防止旧定时任务抢连 */
    @Volatile private var pairConnectAddress: String? = null
    /** 扫描发现的未配对设备；供设备页「从本设备发起连接」弹窗使用 */
    private val _scannedDevices = MutableStateFlow<List<BluetoothDevice>>(emptyList())
    val scannedDevices: StateFlow<List<BluetoothDevice>> = _scannedDevices.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private var scanReceiverRegistered = false
    /** 本次扫描开始时间：防抖，避免重复点「重新扫描」导致频繁 cancel/startDiscovery */
    private var scanStartedAtMs = 0L
    /** 扫描结果地址 → RSSI，用于按信号强弱排序与展示 */
    private val scanRssi = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** 扫描兜底超时：个别 ROM 不发 ACTION_DISCOVERY_FINISHED，避免界面一直显示正在搜索 */
    private val scanTimeoutRunnable = Runnable {
        _scanning.value = false
        val adapter = (appContext?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        try { adapter?.cancelDiscovery() } catch (_: Exception) { }
    }
    /** 正在等待连接的设备地址，供状态栏/设备页展示 */
    private val _connectingAddress = MutableStateFlow<String?>(null)
    val connectingAddress: StateFlow<String?> = _connectingAddress.asStateFlow()
    /** 注册尝试日志：失败时直接展示在设备页，便于定位 */
    private val registerTrace = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var bondReceiverRegistered = false
    private var bluetoothStateReceiverRegistered = false
    @Volatile private var recoveryInProgress = false
    /** 是否允许自动重连（由设置页同步，关闭后不会偷偷连回上次设备） */
    @Volatile var autoReconnectEnabled: Boolean = true
    /** 滚动速度百分比（由设置页同步，40~100）。所有滚动入口共用，避免改一处漏一处。 */
    @Volatile var scrollSpeed: Float = 80f

    /**
     * 点击式滚动（滚动条上下三角、独立上/下滚按钮）每次发送的滚轮格数。
     * 固定 1 格（HID 滚轮标准单位）；速度差异改由连发间隔 [scrollRepeatDelayMs] 表达，
     * 避免格数大时目标系统跳格合并、出现「格数越多反而越慢」的反直觉现象。
     */
    fun scrollStep(): Int = 1

    /**
     * 长按连发间隔：速度越高间隔越短（滚得越快），40%→170ms、100%→45ms。
     * 这是滚动速度设置条真正控制的量，所有连发滚动入口共用，方向单调不反。
     */
    fun scrollRepeatDelayMs(): Long =
        (170L - (scrollSpeed - 40f) / 60f * 125L).toLong().coerceIn(45L, 170L)
    private val bluetoothStateReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_ON) {
                // 蓝牙被重新打开 → 复位并重新注册 HID
                hidDevice = null; connectedDevice = null
                appRegistered = false; profileProxyConnected = false
                appContext?.let { init(it) }
                // 通知设备页重读（白名单里设备照常显示）；系统加载配对列表有延迟，稍后再补刷一次
                bumpDeviceList()
                mainHandler.postDelayed({ bumpDeviceList() }, 1500L)
            } else if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                // 蓝牙关了就不存在“可被发现”，直接清倒计时，避免按钮停在旧秒数
                clearDiscoverState()
                stopDeviceScan()
                appContext?.let { HidKeepAliveService.stop(it) }
                // 让设备页按白名单刷新（此时系统读不到配对，但仍应显示已有设备而非空白）
                bumpDeviceList()
            }
        }
    }
    private val bondReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
            if (device == null) return
            if (state == BluetoothDevice.BOND_BONDED) {
                // 「让手机可被发现」窗口内配对，或由本 App 主动发起配对的设备才进白名单，
                // 避免把耳机等无关设备也加进遥控列表。
                val fromApp = device.address == pendingPairAddress
                if (fromApp || System.currentTimeMillis() < discoverableUntilMs) {
                    rememberRemoteDevice(device)
                    _lastMessage.value = "已添加遥控设备：${safeDeviceName(device)}"
                }
                // 无论是否入白名单都通知设备页重读：系统配对状态变了，列表可能新增/还原
                bumpDeviceList()
                if (fromApp) {
                    pendingPairAddress = null
                    pairConnectAddress = device.address
                    _scannedDevices.value = _scannedDevices.value.filterNot { it.address == device.address }
                    // 配对刚完成时主机侧 SDP 可能还没建好：稍等片刻发起连接，并做有限次观察/重试
                    schedulePairConnect(device, 700L)
                }
            } else if (state == BluetoothDevice.BOND_BONDING) {
                if (device.address == pendingPairAddress) {
                    _lastMessage.value = "正在与 ${safeDeviceName(device)} 配对…"
                }
            } else if (state == BluetoothDevice.BOND_NONE) {
                // 在系统里取消配对：白名单里的地址会被 pairedDevices 顺手剔除，这里通知页面重读
                if (device.address == pendingPairAddress) {
                    pendingPairAddress = null
                    pairConnectAddress = null
                    _lastMessage.value = "配对失败或已取消，请确认对方已取消旧配对后重试"
                }
                bumpDeviceList()
            }
        }
    }

    private val scanReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    if (device == null) return
                    val bondState = try { device.bondState } catch (e: SecurityException) { return }
                    if (bondState != BluetoothDevice.BOND_NONE) return
                    // 忽略扫描到本机自身
                    val selfAddr = try {
                        (appContext?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.address
                    } catch (_: SecurityException) { null }
                    if (selfAddr != null && device.address == selfAddr) return
                    val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    scanRssi[device.address] = rssi
                    val cur = _scannedDevices.value
                    if (cur.any { it.address == device.address }) return
                    // 按信号强度从强到弱排列，方便优先选择近处的目标设备
                    _scannedDevices.value = (cur + device).sortedByDescending {
                        scanRssi[it.address] ?: Int.MIN_VALUE
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    _scanning.value = false
                    mainHandler.removeCallbacks(scanTimeoutRunnable)
                }
            }
        }
    }

    /** 扫描信号强度标签：供设备页展示（强/中/弱） */
    fun scanSignalLabel(address: String): String = when {
        !scanRssi.containsKey(address) -> ""
        (scanRssi[address] ?: -127) >= -60 -> "信号强"
        (scanRssi[address] ?: -127) >= -75 -> "信号中"
        else -> "信号弱"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    // 专用发送线程，避免阻塞主线程 & 保证报告顺序
    private val sendThread = HandlerThread("HID-Send").also { it.start() }
    private val sendHandler = Handler(sendThread.looper)
    // 键盘 / 媒体报告需要「按下 → 等待 → 抬起」的严格顺序，单独一条线程，
    // 让其中的等待不再拖慢鼠标移动与滚动。
    private val keyThread = HandlerThread("HID-Key").also { it.start() }
    private val keyHandler = Handler(keyThread.looper)
    // 手柄单独一条线程：摇杆拖动是高频报告，之前和键盘共用一条队列，
    // 一次拖动就能堆几百条报告排在键盘按键前面 —— 表现就是「整个手柄/键盘卡死」。
    private val padThread = HandlerThread("HID-Pad").also { it.start() }
    private val padHandler = Handler(padThread.looper)

    // 鼠标按键位：飞鼠的传感器线程与 UI 线程会同时按下 / 松开，
    // 用原子读改写，避免两个线程互相覆盖导致某个键「按下去再也松不开」。
    private val buttonsAtomic = java.util.concurrent.atomic.AtomicInteger(0)
    var currentButtons: Int
        get() = buttonsAtomic.get()
        private set(value) { buttonsAtomic.set(value) }

    private val accumDx = AtomicInteger(0)
    private val accumDy = AtomicInteger(0)
    @Volatile
    private var mouseSendScheduled = false
    @Volatile
    private var lastSendTimeMs = 0L
    private val idleThresholdMs = 2000L
    private val mouseIntervalMs = 8L

    private val _state = MutableStateFlow<HidState>(HidState.Idle)
    val state: StateFlow<HidState> = _state.asStateFlow()

    private val _lastMessage = MutableStateFlow("")
    val lastMessage: StateFlow<String> = _lastMessage.asStateFlow()

    /**
     * 设备列表版本号：白名单变化（配对成功 / 忘记设备 / 连接成功）时自增。
     * 设备页把它当刷新信号——配对成功那一刻列表就能出现新设备，
     * 不用退出页面重进。
     */
    private val _deviceListRevision = MutableStateFlow(0)
    val deviceListRevision: StateFlow<Int> = _deviceListRevision.asStateFlow()

    private fun bumpDeviceList() {
        _deviceListRevision.value += 1
    }

    private lateinit var prefs: SharedPreferences
    private val PREF_LAST_DEVICE = "last_device_address"
    private val PREF_REMOTE_DEVICES = "remote_device_addresses"  // 本 App 遥控目标设备白名单
    // 连接失败冷却（地址 → 时间戳）：只短暂拒绝，避免一次失败后自动重连全被挡住
    private val connectFailedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val connectCooldownMs = 2500L
    // profile 连接进行中标记：onCreate 与 onResume 会连续调用 init，重复 getProfileProxy
    // 会导致重复注册、白白多等一两秒，这里做去重
    @Volatile private var initializing = false
    @Volatile private var initStartedAt = 0L
    // registerApp 进行中标记：避免 onResume 与失败重试同时发起两次注册
    @Volatile private var registering = false
    // 状态迁移锁：appRegistered / initializing / registering 成组读写，避免并发重复注册
    private val regLock = Any()

    val isConnected: Boolean get() = connectedDevice != null
    val connectedAddress: String? get() = connectedDevice?.address

    /**
     * 只返回本 App 白名单里的遥控设备；不再暴露手机全部蓝牙设备。
     *
     * 关于「取消配对自动清理」：只有蓝牙已开启、系统能正常读出配对列表时，才把白名单里
     * 确实已解除配对的地址剔除（再逐个用 bondState 二次确认）。蓝牙关闭 / 刚打开尚未加载完 /
     * 系统读取异常时，bondedDevices 会是空集——这绝不能当成「用户取消了配对」，
     * 否则关一次蓝牙白名单就被整批清掉，设备再也连不上。此时保留白名单并按地址还原设备对象。
     */
    val pairedDevices: Set<BluetoothDevice>
        get() {
            if (!::prefs.isInitialized) return emptySet()
            return try {
                val whitelist = prefs.getStringSet(PREF_REMOTE_DEVICES, emptySet()) ?: emptySet()
                if (whitelist.isEmpty()) return emptySet()
                val adapter = (appContext?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                // 从地址还原设备对象（蓝牙未开时 name 读不到，会回退地址显示），不清理白名单
                fun byAddress() = whitelist.mapNotNull { addr ->
                    try { adapter?.getRemoteDevice(addr) } catch (e: Exception) { null }
                }.toSet()
                // 蓝牙关闭 / 适配器不可用：列表照常保留，只是连不上
                if (adapter == null || !adapter.isEnabled) return byAddress()
                val bonded = try { adapter.bondedDevices } catch (e: Exception) { null }
                // 刚打开蓝牙时系统配对列表可能尚未加载，读到空不能当作全部取消配对
                if (bonded.isNullOrEmpty()) return byAddress()
                val bondedAddrs = bonded.map { it.address }.toSet()
                val stale = whitelist.filterNot { it in bondedAddrs }.filter { addr ->
                    // 二次确认：逐个查 bondState，避免系统列表短暂不全时误删
                    try { adapter.getRemoteDevice(addr).bondState == BluetoothDevice.BOND_NONE }
                    catch (e: Exception) { false }
                }
                if (stale.isNotEmpty()) {
                    val kept = whitelist.toMutableSet().apply { removeAll(stale.toSet()) }
                    prefs.edit().putStringSet(PREF_REMOTE_DEVICES, kept).apply()
                    val ca = connectedAddress
                    if (ca != null && stale.contains(ca)) disconnect()
                }
                bonded.filter { it.address in bondedAddrs && it.address in whitelist }.toSet()
            } catch (e: Exception) { emptySet() }
        }

    /** 把一个设备登记为本 App 的遥控目标（连接成功或用户手动添加时调用） */
    fun rememberRemoteDevice(device: BluetoothDevice) {
        if (!::prefs.isInitialized) return
        val set = (prefs.getStringSet(PREF_REMOTE_DEVICES, emptySet()) ?: emptySet()).toMutableSet()
        if (set.add(device.address)) {
            prefs.edit().putStringSet(PREF_REMOTE_DEVICES, set).apply()
            bumpDeviceList()
        }
    }

    /** 读设备名：未授权 / 设备已消失时退回地址，绝不抛异常。 */
    private fun safeDeviceName(device: BluetoothDevice): String =
        try { device.name ?: device.address } catch (_: SecurityException) { device.address }

    /** 仅从本 App 白名单移除，绝不调用系统 removeBond，避免删掉手机的蓝牙配对 */
    fun forgetRemoteDevice(address: String) {
        if (!::prefs.isInitialized) return
        val set = (prefs.getStringSet(PREF_REMOTE_DEVICES, emptySet()) ?: emptySet()).toMutableSet()
        set.remove(address)
        prefs.edit().putStringSet(PREF_REMOTE_DEVICES, set).apply()
        bumpDeviceList()
        if (connectedAddress == address) disconnect()
    }

    /**
     * 页面回到前台时调用：确保 HID 代理与注册仍然有效，失效则自动重建。
     * 解决“动不动就未就绪、必须退出重进”的问题。
     */
    fun ensureReady() {
        val ctx = appContext ?: return
        if (appRegistered && hidDevice != null && profileProxyConnected) {
            // 已就绪，若没连着则尝试自动重连上次设备
            if (connectedDevice == null) autoReconnectLastDevice()
            return
        }
        init(ctx)
    }

    /** 回前台恢复入口（MainActivity.onResume 调用） */
    fun onForeground() = ensureReady()

    fun init(context: Context): Boolean {
        appContext = context.applicationContext
        prefs = context.applicationContext.getSharedPreferences("hid_state", Context.MODE_PRIVATE)
        if (!bluetoothStateReceiverRegistered) {
            try {
                val filter = android.content.IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext!!.registerReceiver(bluetoothStateReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appContext!!.registerReceiver(bluetoothStateReceiver, filter)
                }
                bluetoothStateReceiverRegistered = true
            } catch (e: Exception) {
                android.util.Log.w("HidRemote", "注册蓝牙状态广播失败", e)
            }
        }
        if (!bondReceiverRegistered) {
            try {
                val filter = android.content.IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext!!.registerReceiver(bondReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appContext!!.registerReceiver(bondReceiver, filter)
                }
                bondReceiverRegistered = true
            } catch (e: Exception) {
                android.util.Log.w("HidRemote", "注册配对状态广播失败", e)
            }
        }
        if (!scanReceiverRegistered) {
            try {
                val filter = android.content.IntentFilter().apply {
                    addAction(BluetoothDevice.ACTION_FOUND)
                    addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext!!.registerReceiver(scanReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appContext!!.registerReceiver(scanReceiver, filter)
                }
                scanReceiverRegistered = true
            } catch (e: Exception) {
                android.util.Log.w("HidRemote", "注册蓝牙扫描广播失败", e)
            }
        }
        val adapter = (appContext!!.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: run { _state.value = HidState.Error("本设备不支持蓝牙"); return false }
        if (!adapter.isEnabled) {
            _state.value = HidState.Error("请先打开系统蓝牙")
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(appContext!!, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            _state.value = HidState.Error("缺少蓝牙连接权限，请授权")
            return false
        }
        // 没点“让手机可被发现”时不应被动暴露：部分系统在 HID 服务就绪后会自动置为可被发现
        enforceNotDiscoverable()
        if (profileProxyConnected && hidDevice != null) {
            if (!appRegistered) {
                // 代理已就绪但注册未完成（或失败过）：补一次注册，不要重复请求 profile
                registerHidApp()
                return true
            }
            if (connectedDevice != null) {
                val displayName = runCatching { connectedDevice!!.name }.getOrNull() ?: "已连接设备"
                _state.value = HidState.Connected(displayName)
            } else {
                _state.value = HidState.Registered
                autoReconnectLastDevice()
            }
            return true
        }
        // 已经在建立 profile 连接：直接复用，不要重复请求（重复请求会造成重复 registerApp）
        if (initializing && System.currentTimeMillis() - initStartedAt < 4000L) return true
        initializing = true
        initStartedAt = System.currentTimeMillis()
        _state.value = HidState.Registering
        scheduleRegisterWatchdog()
        val requested = try {
            adapter.getProfileProxy(appContext, serviceListener, BluetoothProfile.HID_DEVICE)
        } catch (e: Exception) { false }
        if (!requested) {
            // 不支持蓝牙 HID 的机型：getProfileProxy 直接被拒。
            // 这里必须立刻给失败看板，不能停在「HID 注册中…」
            initializing = false
            recordTrace("getProfileProxy=false")
            reportRegisterFailure()
        }
        return requested
    }

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (profile == BluetoothProfile.HID_DEVICE && proxy is BluetoothHidDevice) {
                hidDevice = proxy
                profileProxyConnected = true
                initializing = false
                try { registerHidApp() }
                catch (e: SecurityException) { _state.value = HidState.Error("蓝牙权限未就绪，请重试") }
            } else {
                // 系统不支持 BluetoothHidDevice（不支持的机型）：立刻给失败看板，不卡「注册中」
                initializing = false
                recordTrace("onServiceConnected=非HID代理")
                reportRegisterFailure()
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            hidDevice = null
            connectedDevice = null
            appRegistered = false
            profileProxyConnected = false
            initializing = false
            registering = false
            _state.value = HidState.Idle
            scheduleRecovery(1200)
        }
    }

    /**
     * 注册看门狗（仅 UI 兜底，绝不重建代理 / 绝不动注册链路）：
     * 不支持蓝牙 HID 的机型上 getProfileProxy 可能返回 true 却永远不回调，
     * 旧版会一直停在「HID 注册中…」。这里超时后统一切到 .28 的失败看板
     * （原因清单 + 尝试记录），注册一旦成功立即取消，不影响任何正常注册。
     */
    private val registerWatchdog = Runnable {
        if (appRegistered) return@Runnable
        if (_state.value !is HidState.Registering) return@Runnable
        android.util.Log.w("HidRemote", "注册看门狗超时：仍无 profile/注册结果，转失败看板")
        recordTrace("看门狗超时(无注册结果)")
        reportRegisterFailure()
    }

    private fun scheduleRegisterWatchdog() {
        mainHandler.removeCallbacks(registerWatchdog)
        mainHandler.postDelayed(registerWatchdog, 6000L)
    }

    /** 延迟自恢复：profile 被系统临时断开时自动重建，避免卡在“未就绪” */
    private fun scheduleRecovery(delayMs: Long = 1500) {
        if (recoveryInProgress) return
        recoveryInProgress = true
        mainHandler.postDelayed({
            recoveryInProgress = false
            val ctx = appContext ?: return@postDelayed
            val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            if (adapter == null || !adapter.isEnabled) return@postDelayed
            if (!appRegistered || hidDevice == null) init(ctx)
        }, delayMs)
    }

    /**
     * 疑似鸿蒙兼容环境（卓易通 / 出境易容器）。
     * 只用安装来源包名判断：卓易通容器里 Build.MANUFACTURER/BRAND/MODEL 都是通用安卓值，识别不出来，
     * 但安装本应用的来源包名是 com.zhuoyi.appstore.lite（出境易同理），这是可靠信号。
     * 仅用于注册失败时把「兼容环境可能不支持 HID」这条提示排到最前，不参与任何连接/注册逻辑。
     */
    private fun isCompatEnvSuspected(): Boolean {
        val ctx = appContext ?: return false
        val installer = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                ctx.packageManager.getInstallerPackageName(ctx.packageName)
            }
        } catch (e: Exception) {
            null
        }
        val pkg = installer.orEmpty()
        return pkg.contains("zhuoyi", true) || pkg.contains("chujingyi", true) ||
                pkg.contains("harmony", true) || pkg.contains("hongmeng", true)
    }

    private fun registerHidApp() {
        val hid = hidDevice ?: return
        synchronized(regLock) {
            if (registering) return
            registering = true
        }
        // 复合设备同时声明 GAMEPAD 子类：只写 COMBO 时 Windows / Steam 在枚举阶段
        // 把它当纯键鼠，手柄那份报告没人接管（表现为浏览器手柄测试正常、Steam 里
        // 摇杆被当成音量键）。COMBO|GAMEPAD = 0xC0|0x02 = 0xC2，键鼠功能不受影响。
        val sdpSubclass = (BluetoothHidDevice.SUBCLASS1_COMBO.toInt() or
            BluetoothHidDevice.SUBCLASS2_GAMEPAD.toInt()).toByte()
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Control", "Bluetooth Keyboard Mouse Gamepad Remote", "OpenSource",
            sdpSubclass, HidConstants.HID_DESCRIPTOR
        )
        // 直接用数值避免不同 API 版本常量名差异：serviceType=1 (BEST_EFFORT), delayVariation=0
        val qos = BluetoothHidDeviceAppQosSettings(1, 800, 9, 0, 11250, 0)
        val ok = try { hid.registerApp(sdp, null, qos, executor, hidCallback) }
                 catch (e: SecurityException) { false }
        recordTrace("完整模式:registerApp=$ok")
        if (ok == true) {
            // 注册请求成功即放行后续流程，不等系统回调，冷启动可省下几百毫秒
            onRegistered(clearFailures = false)
        } else {
            // 可能被系统判定为重复注册；先注销再重试一次，避免卡死
            _state.value = HidState.Registering
            scheduleRegisterWatchdog()
            mainHandler.postDelayed({
                if (hidDevice !== hid) {
                    // 代理已切换：本次重试作废。仅当没有新注册流程占用时才释放 registering，
                    // 否则会把新流程的注册锁提前打开，造成重复 registerApp
                    if (hidDevice == null) synchronized(regLock) { registering = false }
                    return@postDelayed
                }
                try { hid.unregisterApp() } catch (e: Exception) {
                    android.util.Log.w("HidRemote", "注销 HID 应用失败", e)
                }
                val retry = try { hid.registerApp(sdp, null, qos, executor, hidCallback) }
                             catch (e: SecurityException) { false }
                recordTrace("完整模式:重试registerApp=$retry")
                if (retry == true) {
                    onRegistered(clearFailures = false)
                } else {
                    reportRegisterFailure()
                }
            }, 350)
        }
    }

    private fun recordTrace(line: String) {
        synchronized(registerTrace) {
            registerTrace.add(line)
            while (registerTrace.size > 8) registerTrace.removeAt(0)
        }
    }

    private fun registerTraceText(): String = synchronized(registerTrace) { registerTrace.joinToString(" → ") }

    /** 明确向用户报告 HID 注册失败：状态栏与设备页都会显示，不再停在无声的「准备中」 */
    private fun reportRegisterFailure() {
        mainHandler.removeCallbacks(registerWatchdog)
        synchronized(regLock) {
            appRegistered = false
            initializing = false
            registering = false
        }
        _state.value = HidState.Error(
            "HID 注册失败，点看原因",
            compatSuspected = isCompatEnvSuspected(),
            registrationFailure = true,
            detail = registerTraceText()
        )
        _lastMessage.value = "HID 注册失败"
    }

    /**
     * 注册成功后的统一入口：标记已注册、结束初始化态，并立刻连接待连设备或上次设备。
     * 连接失败冷却在系统确认注册（onAppStatusChanged）时会被清掉，保证回调到达后必定重试一次。
     */
    private fun onRegistered(clearFailures: Boolean) {
        mainHandler.removeCallbacks(registerWatchdog)
        synchronized(regLock) {
            appRegistered = true
            initializing = false
            registering = false
        }
        if (clearFailures) connectFailedAt.clear()
        // 鼠标报告恒为 5 字节（含 AC Pan），与描述符一致
        lastMouseReport = ByteArray(5)
        if (_state.value !is HidState.Connected) _state.value = HidState.Registered
        // HID 注册完成后系统可能顺手把本机设为可被发现：稍等片刻收回，
        // 用户此刻若正在用倒计时则不打扰（enforceNotDiscoverable 内部有判断）
        mainHandler.postDelayed({ enforceNotDiscoverable() }, 1500L)
        mainHandler.post {
            val pending = pendingDevice
            if (pending != null) {
                pendingDevice = null
                connectToDevice(pending, manual = true)
            } else if (connectedDevice == null) {
                autoReconnectLastDevice()
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {

        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            recordTrace("回调 registered=$registered")
            if (registered) {
                // 系统真正就绪：清掉失败冷却，再兜一次连接（幂等，已连则跳过）
                onRegistered(clearFailures = true)
            } else {
                synchronized(regLock) {
                    appRegistered = false
                    initializing = false
                    registering = false
                }
                _state.value = HidState.Idle
                scheduleRecovery(1200)
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _connectingAddress.value = null
                    if (pairConnectAddress == device.address) pairConnectAddress = null
                    connectedDevice = device
                    currentButtons = 0
                    lastSendTimeMs = System.currentTimeMillis()
                    sendFailCount.set(0)
                    connectFailedAt.clear()
                    // 新连接从「全部松开、摇杆居中」开始，避免主机第一次 GET_REPORT
                    // 读到上一条连接遗留的按键 / 摇杆值（表现就是一连上就自己乱动）。
                    lastKeyboardReport = ByteArray(8)
                    lastMouseReport = ByteArray(5)
                    lastGamepadReport = HidReportBuilder.gamepadReport(0)
                    if (::prefs.isInitialized) {
                        prefs.edit().putString(PREF_LAST_DEVICE, device.address).apply()
                    }
                    rememberRemoteDevice(device)
                    _state.value = HidState.Connected(safeDeviceName(device))
                    bumpDeviceList()
                    // 仅在真正连接成功后启动保活前台服务，绝不参与注册/重连，避免自激循环
                    appContext?.let { HidKeepAliveService.start(it, safeDeviceName(device)) }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    _connectingAddress.value = null
                    appContext?.let { HidKeepAliveService.stop(it) }
                    connectedDevice = null
                    currentButtons = 0
                    // 断开即清空上一次连接遗留的「按住」状态，断线期间主机若来查询
                    // 也只能读到全松开 / 摇杆居中，不会重连后继承一个卡住的键。
                    lastKeyboardReport = ByteArray(8)
                    lastMouseReport = ByteArray(5)
                    lastGamepadReport = HidReportBuilder.gamepadReport(0)
                    // 断开时清空所有"按住"状态：重连后不能把上一次的按键/摇杆原样带回去
                    keyHandler.post {
                        heldKeys.clear()
                        heldKeyMods.clear()
                        heldModifier = 0
                        kbResendPending = false
                        kbResendDelayMs = 30L
                    }
                    padHandler.post {
                        gpButtons.set(0)
                        gpLX = 128; gpLY = 128; gpRX = 128; gpRY = 128
                        gpZ = 0; gpRz = 0
                        // 重置"已发送"快照：重连后第一帧一定发一条完整居中状态
                        sentGpButtons = -1
                        sentGpLX = -1; sentGpLY = -1; sentGpRX = -1; sentGpRY = -1
                        sentGpZ = -1; sentGpRz = -1
                        padDirty.set(false)
                    }
                    _state.value = HidState.Registered
                    // 切换设备：旧设备断开后，立刻连上用户新点的设备（无需手动先断开）
                    val target = pendingDevice
                    if (target != null) {
                        pendingDevice = null
                        mainHandler.postDelayed({ connectToDevice(target, manual = true) }, 250)
                    } else if (!userInitiatedDisconnect) {
                        // 主机临时断开（待机/休眠）时自动重连；用户主动断开则跳过
                        mainHandler.postDelayed({ autoReconnectLastDevice() }, 1000)
                    }
                    userInitiatedDisconnect = false
                }
            }
        }

        /** 主机请求报告时须应答，否则主机判定设备异常、忽略输入 —— 关键修复 */
        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            val rid = id.toInt()
            val mouseId = HidConstants.REPORT_ID_MOUSE
            val consumerId = HidConstants.REPORT_ID_CONSUMER
            val reply = when {
                rid == HidConstants.REPORT_ID_KEYBOARD -> lastKeyboardReport
                // 鼠标：5 字节（含 Pan），长度必须与描述符一致
                rid == mouseId -> lastMouseReport
                rid == consumerId -> ByteArray(2)
                // 手柄按实时状态应答，不用发送缓存：合并发送最多晚 16ms，
                // 主机在这中间查询时应该看到最新摇杆/按钮，而不是上一帧。
                rid == HidConstants.REPORT_ID_GAMEPAD -> HidReportBuilder.gamepadReport(
                    buttons = gpButtons.get(),
                    lx = gpLX, ly = gpLY, rx = gpRX, ry = gpRY
                )
                else -> null
            }
            if (reply != null) hidDevice?.replyReport(device, type, id, reply)
            else hidDevice?.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ)
        }

        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            hidDevice?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }

        override fun onInterruptData(device: BluetoothDevice?, reportId: Byte, data: ByteArray?) {}
    }

    /** 可被发现时长（秒）：5 分钟，给平板 / 车机足够时间搜索并完成配对 */
    val discoverableSeconds: Int = 300

    /** 让手机可被发现（主机侧添加设备是推荐的配对方式） */
    fun getDiscoverableIntent(durationSeconds: Int = discoverableSeconds): Intent =
        Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
            .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, durationSeconds)

    /**
     * 系统确认开启可被发现后调用：按实际授予的秒数启动倒计时。
     * 注意不能在这里调 setScanMode，系统对话框已经替我们开好了。
     */
    fun onDiscoverableGranted(grantedSeconds: Int) {
        // 个别 ROM 会忽略时长参数、按自己的上限授予；这里统一压到 60 秒内
        val seconds = grantedSeconds.coerceIn(1, discoverableSeconds)
        val end = System.currentTimeMillis() + seconds * 1000L
        discoverEndMs = end
        // 只有可发现窗口（+ 配对宽限）内配对的设备才自动进白名单
        discoverableUntilMs = end + pairGraceMs
        _discoverRemainingSec.value = seconds
        mainHandler.removeCallbacks(discoverCountdown)
        mainHandler.post(discoverCountdown)
    }

    /** 用户点了“不允许”或系统拒绝：清掉残留状态，按钮回到初始文案 */
    fun onDiscoverableDenied() {
        clearDiscoverState()
    }

    /**
     * 立即关闭可被发现并清空倒计时。
     * App 退出时调用——关掉应用就不再让本机被搜到。
     */
    fun stopDiscoverable() {
        clearDiscoverState()
        setScanModeCompat(BluetoothAdapter.SCAN_MODE_CONNECTABLE)
    }

    private fun clearDiscoverState() {
        discoverEndMs = 0L
        discoverableUntilMs = 0L
        _discoverRemainingSec.value = 0
        mainHandler.removeCallbacks(discoverCountdown)
    }

    /**
     * 把本机收回「仅可连接」。HID 注册后部分系统会自动把本机置为可被发现，
     * 这里在启动与注册完成时收回来，保证「没点按钮就不会被发现」。
     */
    fun enforceNotDiscoverable() {
        if (_discoverRemainingSec.value > 0) return
        setScanModeCompat(BluetoothAdapter.SCAN_MODE_CONNECTABLE)
    }

    /**
     * 设置扫描模式。Android 没有公开关闭可被发现的 API（setScanMode 是 @SystemApi），
     * 这里反射尝试；系统拦截时静默放弃，由 60 秒超时兜底。
     */
    private fun setScanModeCompat(mode: Int) {
        val ctx = appContext ?: return
        try {
            val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
            if (!adapter.isEnabled) return
            BluetoothAdapter::class.java
                .getMethod("setScanMode", Int::class.javaPrimitiveType)
                .invoke(adapter, mode)
        } catch (e: Throwable) {
            android.util.Log.d("HidRemote", "无法直接设置扫描模式（依赖系统超时）: ${e.javaClass.simpleName}")
        }
    }

    /** 每秒刷新按钮倒计时，归零即主动收回可发现（不依赖系统是否遵守时长参数）。 */
    private val discoverCountdown = object : Runnable {
        override fun run() {
            val leftMs = discoverEndMs - System.currentTimeMillis()
            if (leftMs <= 0L) {
                stopDiscoverable()
                return
            }
            // 向上取整：59.2s 显示 60，避免刚开始就跳到 59
            _discoverRemainingSec.value = ((leftMs + 999) / 1000L).toInt()
            mainHandler.postDelayed(this, 500L)
        }
    }

    /**
     * 连接到目标设备。
     * [manual] = true：用户显式操作（点按设备、配对成功后自动连接），不受失败冷却限制；
     * [manual] = false：后台自动重连，遵守冷却避免频繁打扰主机。
     */
    fun connectToDevice(device: BluetoothDevice, manual: Boolean = true) {
        // 用户手动改连别的设备时，放弃上一次配对流程遗留的连接任务
        if (manual && pairConnectAddress != null && pairConnectAddress != device.address) {
            pairConnectAddress = null
        }
        val hid = hidDevice
        if (hid == null || !appRegistered) {
            pendingDevice = device
            if (!profileProxyConnected) appContext?.let { init(it) }
            _lastMessage.value = "HID 服务准备中，请稍候…"
            return
        }
        val connState = try { hid.getConnectionState(device) } catch (e: Exception) { -1 }
        if (connState == BluetoothProfile.STATE_CONNECTED) {
            connectedDevice = device
            _state.value = HidState.Connected(safeDeviceName(device))
            return
        }
        // HID 一次只能连一个主机：已连着别的设备时，先断开旧设备，
        // 记下目标，等 STATE_DISCONNECTED 回调后再连——无需用户手动断开。
        val current = connectedDevice
        if (current != null && current.address != device.address) {
            pendingDevice = device
            userInitiatedDisconnect = true   // 阻止断开后自动重连回旧设备
            try { hid.disconnect(current) } catch (e: Exception) {
                android.util.Log.w("HidRemote", "断开旧设备失败", e)
            }
            _lastMessage.value = "正在切换到 ${safeDeviceName(device)}…"
            return
        }
        val now = System.currentTimeMillis()
        val failAt = connectFailedAt[device.address]
        if (!manual && failAt != null && now - failAt < connectCooldownMs) {
            _lastMessage.value = "请让手机可被发现，然后在电脑/电视的蓝牙设置里添加本手机"
            return
        }
        // 用户主动点击时清掉该设备冷却，确保立即重试一次
        if (manual) connectFailedAt.remove(device.address)
        _connectingAddress.value = device.address
        mainHandler.removeCallbacks(connectUiTimeout)
        mainHandler.postDelayed(connectUiTimeout, 9000L)
        val result = try { hid.connect(device) } catch (e: Exception) { false }
        if (!result) {
            _connectingAddress.value = null
            mainHandler.removeCallbacks(connectUiTimeout)
            connectFailedAt[device.address] = now
            _lastMessage.value = "主动连接被拒绝：请在手机点“让手机可被发现”，再从电脑侧添加设备"
        } else {
            _lastMessage.value = "正在连接 ${safeDeviceName(device)}…"
        }
    }

    /** 仅清理「正在连接」UI 状态，不触发任何重连或代理重建 */
    private val connectUiTimeout = Runnable {
        if (_connectingAddress.value != null) {
            _connectingAddress.value = null
            _lastMessage.value = "连接等待超时：请在电脑/电视侧重新发起添加设备"
        }
    }

    /** 直接按上次地址取设备对象，避免遍历全部已配对设备，冷启动重连更快 */
    private fun autoReconnectLastDevice() {
        // 设置里的「启动自动重连」关掉后，任何自动重连都不执行（用户手点设备仍可连接）
        if (!autoReconnectEnabled) return
        if (!::prefs.isInitialized) return
        if (connectedDevice != null) return
        val lastAddr = prefs.getString(PREF_LAST_DEVICE, null) ?: return
        // 仍须在白名单里：用户「忘记设备」后不再自动连回（与设备页语义一致）
        val whitelist = prefs.getStringSet(PREF_REMOTE_DEVICES, emptySet()) ?: emptySet()
        if (lastAddr !in whitelist) return
        val device = try {
            (appContext?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
                ?.adapter?.getRemoteDevice(lastAddr)
        } catch (e: Exception) { null } ?: return
        val stillBonded = try { device.bondState == BluetoothDevice.BOND_BONDED } catch (e: Exception) { false }
        if (!stillBonded) return
        connectToDevice(device, manual = false)
    }

    fun disconnect() {
        val device = connectedDevice
        if (device == null) {
            // 没连着就点断开：不要留下「用户主动断开」标记，否则下次断线不会自动重连
            userInitiatedDisconnect = false
            return
        }
        userInitiatedDisconnect = true
        _connectingAddress.value = null
        mainHandler.removeCallbacks(connectUiTimeout)
        appContext?.let { HidKeepAliveService.stop(it) }
        hidDevice?.disconnect(device)
    }

    /** 从本设备扫描附近未配对蓝牙设备（设备页「从本设备发起连接」） */
    fun startDeviceScan(): Boolean {
        val ctx = appContext ?: return false
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _lastMessage.value = "请先打开系统蓝牙"
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_SCAN)
                    != PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED)
        ) {
            _lastMessage.value = "缺少蓝牙扫描 / 连接权限，请授权"
            return false
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
        ) {
            _lastMessage.value = "Android 11 及更早扫描附近设备需授予「位置信息」权限"
            return false
        }
        init(ctx)
        val now = System.currentTimeMillis()
        // 扫描中重复点「重新扫描」：1 秒内连点忽略，避免反复 cancel/start 抖掉已发现设备
        if (_scanning.value && now - scanStartedAtMs < 1000L) return true
        return try {
            adapter.cancelDiscovery()
            mainHandler.removeCallbacks(scanTimeoutRunnable)
            _scannedDevices.value = emptyList()
            scanRssi.clear()
            scanStartedAtMs = now
            _scanning.value = true
            val started = adapter.startDiscovery()
            if (!started) {
                _scanning.value = false
            } else {
                // 个别 ROM 不发 ACTION_DISCOVERY_FINISHED，15 秒兜底结束
                mainHandler.postDelayed(scanTimeoutRunnable, 15000L)
            }
            started
        } catch (e: SecurityException) {
            _scanning.value = false
            _lastMessage.value = "缺少蓝牙扫描权限，请授权"
            false
        }
    }

    fun stopDeviceScan() {
        mainHandler.removeCallbacks(scanTimeoutRunnable)
        val adapter = (appContext?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        try { adapter?.cancelDiscovery() } catch (_: Exception) { }
        _scanning.value = false
    }

    /**
     * 由本设备向扫描到的设备发起配对；前提是先取消旧配对。
     * 配对成功后 [bondReceiver] 会自动把设备加入白名单并发起 HID 连接。
     */
    fun pairAndConnect(device: BluetoothDevice): Boolean {
        val ctx = appContext ?: return false
        val bondState = try { device.bondState } catch (_: SecurityException) { return false }
        if (bondState != BluetoothDevice.BOND_NONE) {
            _lastMessage.value = "请先在双方取消旧配对，再从本设备发起连接"
            return false
        }
        init(ctx)
        pendingPairAddress = device.address
        pairConnectAddress = null
        _lastMessage.value = "正在与 ${safeDeviceName(device)} 配对…"
        return try {
            device.createBond()
        } catch (e: SecurityException) {
            pendingPairAddress = null
            _lastMessage.value = "缺少蓝牙连接权限，请授权"
            false
        } catch (e: Exception) {
            pendingPairAddress = null
            _lastMessage.value = "发起配对失败，请重试"
            false
        }
    }

    /**
     * 配对成功后自动连接：主机 SDP 可能还没就绪，先等 700ms 发起；
     * 连接请求发出后只观察不重复发出，失败时最多再试 3 次，避免无意义刷请求。
     */
    private fun schedulePairConnect(
        device: BluetoothDevice,
        delayMs: Long,
        connectTries: Int = 0,
        waits: Int = 0
    ) {
        mainHandler.postDelayed({
            // 目标已变（又配了别的设备 / 用户手动连了别的设备）或已连接：结束本次自动连接
            if (pairConnectAddress != device.address) return@postDelayed
            if (connectedDevice != null) {
                if (connectedDevice?.address == device.address) pairConnectAddress = null
                return@postDelayed
            }
            if (!appRegistered || hidDevice == null) {
                // 注册尚未完成：挂为待连设备，注册成功后由 onRegistered 自动连接
                connectToDevice(device, manual = true)
                return@postDelayed
            }
            when {
                connectingAddress.value == device.address -> {
                    // 请求已发出，等待 STATE_CONNECTED / 超时，不重复 connect
                    if (waits < 6) schedulePairConnect(device, 1500L, connectTries, waits + 1)
                }
                connectTries < 3 -> {
                    connectToDevice(device, manual = true)
                    schedulePairConnect(device, 1500L, connectTries + 1, waits + 1)
                }
                else -> {
                    pairConnectAddress = null
                    _lastMessage.value = "配对成功，但连接超时：请确认电脑/电视端已就绪后重试"
                }
            }
        }, delayMs)
    }

    /** 最近一次读到的本机蓝牙名；蓝牙关闭时 adapter.name 会返回 null，用缓存兜底 */
    @Volatile private var cachedLocalName: String? = null

    /** 本机蓝牙名：被控端搜索配对时看到的就是这个名字 */
    fun localBluetoothName(): String {
        val ctx = appContext ?: return cachedLocalName ?: android.os.Build.MODEL
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val name = try { adapter?.name?.takeIf { it.isNotBlank() } } catch (_: SecurityException) { null }
        if (name != null) cachedLocalName = name
        return name ?: cachedLocalName ?: android.os.Build.MODEL
    }

    /** 手动重试注册（供状态栏点击调用） */
    fun retryRegister() {
        synchronized(regLock) {
            appRegistered = false
            initializing = false
            registering = false
        }
        profileProxyConnected = false
        hidDevice = null
        connectFailedAt.clear()   // 重试时允许再次主动连接，避免一次失败后永久拒绝
        appContext?.let { init(it) }
    }

    // ============ 报告发送（含空闲唤醒） ============
    /** 发送失败诊断：累计失败次数 + 最近一条错误，节流写 StateFlow，避免高频报告触发大量重组。 */
    private val sendFailCount = AtomicInteger(0)
    @Volatile private var lastSendErrorAtMs = 0L
    private val sendFailReportIntervalMs = 1500L

    // 最近一次发出的报告：主机主动 GET_REPORT 时按当前状态应答。
    // 若一律回全 0，主机在按住期间查询会直接判定「已松开」，而 App 侧状态没变、
    // 不会补发，按键就永久卡住了。
    @Volatile private var lastKeyboardReport: ByteArray = ByteArray(8)
    @Volatile private var lastMouseReport: ByteArray = ByteArray(5)
    // 手柄的初始应答必须是「居中」而不是全 0：全 0 在主机看来是两颗摇杆都推到左上极限、
    // 扳机到底。Windows 一连上就会读一次输入报告，于是进游戏角色自己往左上跑/镜头乱转，
    // 看起来就像手柄信号卡死。8 字节：按钮 0、保留字节 0、四轴 128。
    @Volatile private var lastGamepadReport: ByteArray = HidReportBuilder.gamepadReport(0)

    /**
     * 发一条报告，返回是否真的交给系统。
     *
     * 这里绝不做 Thread.sleep 重试：它跑在发送线程上，sleep 会把排在后面的按键、
     * 摇杆报告全部堵住 —— 这正是此前「按一下整个手柄就卡死」的直接原因。
     * 失败交给各调用方做「最新状态延迟补发」，既不阻塞队列，也不丢最终状态。
     */
    private fun rawSend(reportId: Int, report: ByteArray): Boolean {
        val hid = hidDevice ?: return false
        val device = connectedDevice ?: return false
        when (reportId) {
            HidConstants.REPORT_ID_KEYBOARD -> lastKeyboardReport = report
            HidConstants.REPORT_ID_MOUSE -> lastMouseReport = report
            HidConstants.REPORT_ID_GAMEPAD -> lastGamepadReport = report
        }
        return try {
            val ok = hid.sendReport(device, reportId, report)
            if (!ok) {
                val n = sendFailCount.incrementAndGet()
                val now = System.currentTimeMillis()
                if (n == 1 || now - lastSendErrorAtMs >= sendFailReportIntervalMs) {
                    lastSendErrorAtMs = now
                    android.util.Log.w("HidRemote", "sendReport 返回 false（累计 $n 次，reportId=$reportId）")
                }
            }
            ok
        } catch (e: Exception) {
            val n = sendFailCount.incrementAndGet()
            // 只在首次和每隔一段时间记录一次，既不吞掉失败，也不刷屏/频繁重组
            val now = System.currentTimeMillis()
            if (n == 1 || now - lastSendErrorAtMs >= sendFailReportIntervalMs) {
                lastSendErrorAtMs = now
                val detail = "${e.javaClass.simpleName}: ${e.message ?: "无消息"}"
                android.util.Log.w("HidRemote", "sendReport 失败（累计 $n 次，reportId=$reportId）: $detail")
                _lastMessage.value = "报告发送失败（累计 $n 次）：$detail"
            }
            false
        }
    }

    /**
     * 发送鼠标位移：超过单字节范围（±127）的位移拆成多条报告按序发出，
     * 避免高速移动 / 飞鼠大幅转动时被 [HidReportBuilder.mouseReport] 截断丢位移。
     * 无位移时发一条仅含按键状态的报告，保证点击按下/松开不丢。
     */
    /** 生成鼠标报告：两种模式共用 5 字节布局（含 AC Pan）。 */
    private fun mouseReportBytes(buttons: Int, dx: Int, dy: Int, wheel: Int, pan: Int = 0): ByteArray =
        HidReportBuilder.mouseReport(buttons, dx, dy, wheel, pan)

    private fun sendMouseDelta(buttons: Int, dx: Int, dy: Int, wheel: Int = 0, pan: Int = 0) {
        val reports = HidReportBuilder.mouseMoveReports(buttons, dx, dy, wheel, pan)
        if (reports.isEmpty()) {
            rawSend(HidConstants.REPORT_ID_MOUSE, mouseReportBytes(buttons, 0, 0, 0, 0))
            return
        }
        for (r in reports) rawSend(HidConstants.REPORT_ID_MOUSE, r)
    }

    private fun wakeIfIdle() {
        val now = System.currentTimeMillis()
        if (now - lastSendTimeMs > idleThresholdMs) {
            // 用完整 5 字节鼠标报告唤醒，长度必须和描述符一致，否则主机会丢弃
            rawSend(
                HidConstants.REPORT_ID_MOUSE,
                mouseReportBytes(currentButtons, 0, 0, 0)
            )
        }
        lastSendTimeMs = now
    }

    // ---- 鼠标 ----
    fun sendMouseMove(dx: Int, dy: Int) {
        if (connectedDevice == null) return
        accumDx.addAndGet(dx)
        accumDy.addAndGet(dy)
        if (mouseSendScheduled) return
        mouseSendScheduled = true
        sendHandler.postDelayed({
            mouseSendScheduled = false
            val mx = accumDx.getAndSet(0)
            val my = accumDy.getAndSet(0)
            if (mx != 0 || my != 0) {
                wakeIfIdle()
                sendMouseDelta(currentButtons, mx, my)
            }
        }, mouseIntervalMs)
    }

    /** 同时发送垂直 + 水平滚动（方向键盘中心滚轮用）。 */
    fun sendScroll2(v: Int, h: Int) {
        if (v == 0 && h == 0) return
        sendHandler.post {
            wakeIfIdle()
            sendMouseDelta(currentButtons, 0, 0, v, h)
        }
    }

    /**
     * 「后退」键（电脑语义）：Alt+←，浏览器/资源管理器后退。
     * 安卓系统级返回请用 [sendAndroidBack]，由 TV 页的独立按钮触发。
     */
    fun sendBack() {
        sendKeyPress(HidReportBuilder.MOD_LEFT_ALT, HidReportBuilder.KEY_LEFT_ARROW)
    }

    /** 「显示桌面」键（电脑语义）：Win+D。安卓回主屏请用 [sendAndroidHome]。 */
    fun sendHome() {
        sendKeyPress(HidReportBuilder.MOD_LEFT_GUI, HidReportBuilder.KEY_D)
    }

    // ---- 安卓系统键（Consumer Control，独立的 TV 页按钮使用） ----
    /** 安卓返回：Consumer AC Back(0x224)，系统级返回。 */
    fun sendAndroidBack() = sendConsumer(HidConstants.CONSUMER_BACK)

    /** 安卓主页：Consumer AC Home(0x223)，回主屏。 */
    fun sendAndroidHome() = sendConsumer(HidConstants.CONSUMER_HOME)

    /**
     * 安卓最近任务：走 Alt+Tab（键盘通道）。
     * Consumer 0x225 实际是「前进」（CONSUMER_FORWARD 同值），安卓不会据此打开多任务；
     * 而 Alt+Tab 在安卓 TV/盒子上实测可打开后台多任务，故改用它。
     */
    fun sendAndroidTasks() = sendKeyPress(HidReportBuilder.MOD_LEFT_ALT, HidReportBuilder.KEY_TAB)

    /** 单独按一下左 Win / Command 键（Windows 开始菜单、macOS 聚焦）。 */
    fun sendGuiKey() = sendKeyPress(HidReportBuilder.MOD_LEFT_GUI, 0)

    fun sendMouseButton(button: Int, pressed: Boolean) {
        val next = buttonsAtomic.updateAndGet { cur ->
            if (pressed) cur or button else cur and button.inv()
        }
        sendHandler.post {
            wakeIfIdle()
            val dx = accumDx.getAndSet(0)
            val dy = accumDy.getAndSet(0)
            if (dx != 0 || dy != 0) sendMouseDelta(next, dx, dy)
            // 再发一条纯按钮状态：即使上面带位移的报告全部失败（缓冲满），
            // 按下 / 抬起也一定能送到主机，不会出现“鼠标键按下去松不开”。
            sendMouseStateReliable(next)
        }
    }

    /** 纯按钮状态的可靠发送：失败时用同一状态补发几次（必须在 sendHandler 线程）。 */
    private fun sendMouseStateReliable(buttons: Int, attempt: Int = 0) {
        val ok = rawSend(
            HidConstants.REPORT_ID_MOUSE,
            mouseReportBytes(buttons, 0, 0, 0)
        )
        if (!ok && connectedDevice != null && attempt < 6) {
            sendHandler.postDelayed({ sendMouseStateReliable(buttons, attempt + 1) }, 20)
        }
    }

    fun sendMouseClick(button: Int) {
        sendHandler.post {
            wakeIfIdle()
            sendMouseStateReliable(currentButtons or button)
            // 不能 sleep：sendHandler 同时负责光标位移，阻塞 50ms 会让点击时光标明显卡顿
            sendHandler.postDelayed({
                sendMouseStateReliable(currentButtons)
            }, 50)
        }
    }

    // ---- 鼠标键统一入口：所有发鼠标键的地方都走这里，避免多处逻辑漂移 ----

    /** 飞鼠点击保护窗口：任意鼠标键按下后冻结光标一小段时间，保证双击/右键落在原点。 */
    private const val AIR_CLICK_GUARD_MS = 320L
    @Volatile private var airClickGuardUntil = 0L

    /** 鼠标键按下时调用，刷新点击保护窗口。 */
    fun guardAirClick() {
        airClickGuardUntil = System.currentTimeMillis() + AIR_CLICK_GUARD_MS
    }

    /** 清除点击保护（长按转入拖动时调用），让拖动立刻跟手。 */
    fun clearAirClickGuard() {
        airClickGuardUntil = 0L
    }

    /** 传感器 / 触控板查询：当前是否处于点击保护窗口。 */
    fun isAirClickGuarded(now: Long = System.currentTimeMillis()): Boolean = now < airClickGuardUntil

    /** 动作 → 鼠标键位，唯一映射表，所有入口共用。 */
    fun mouseBit(action: ButtonAction): Int = when (action) {
        ButtonAction.LEFT_CLICK -> HidReportBuilder.MOUSE_LEFT
        ButtonAction.MIDDLE_CLICK -> HidReportBuilder.MOUSE_MIDDLE
        ButtonAction.RIGHT_CLICK -> HidReportBuilder.MOUSE_RIGHT
        else -> 0
    }

    /** 右键不双击，无需点击保护；清除保护窗口让飞鼠光标立即恢复全速。左/中键保留保护以对齐双击落点。 */
    private fun prepareAirClickGuard(bit: Int) {
        if (bit == HidReportBuilder.MOUSE_RIGHT) clearAirClickGuard() else guardAirClick()
    }

    /** 发一次鼠标单击：独立中键、音量映射单击、sendHidAction 共用。 */
    fun sendMouseActionClick(action: ButtonAction) {
        val bit = mouseBit(action)
        if (bit == 0) return
        prepareAirClickGuard(bit)
        sendMouseClick(bit)
    }

    /** 按下鼠标键，返回按下的键位供松手时释放。 */
    fun sendMouseActionDown(action: ButtonAction): Int {
        val bit = mouseBit(action)
        if (bit == 0) return 0
        prepareAirClickGuard(bit)
        sendMouseButton(bit, true)
        return bit
    }

    /** 松开鼠标键。 */
    fun sendMouseActionUp(bit: Int) {
        if (bit != 0) sendMouseButton(bit, false)
    }

    // ---- 键盘 ----
    // HID 键盘报告是「绝对状态」：主机只认报告里出现的键。旧实现每次只发当前这一个键，
    // 于是「按住方向键再点别的键」时方向键被挤出报告，主机以为松开；而摇杆内部仍记着
    // 已按下、不会再发，表现就是按键卡死 / 失灵。这里维护一份全局按下集合，任何一次
    // 按下、抬起都基于完整集合重发，多个组件（按键 + 摇杆 + 方向键盘 + 浮键盘）互不干扰。
    private val heldKeys = java.util.TreeSet<Int>()
    /** 轻点的最短按住时长：低于这个时长主机可能整条漏掉，见 [sendKeyUpDelayed]。 */
    private val minKeyHoldMs = 40L
    /** 每个按住键各自的 modifier（组合键长按用），松开时按剩余键重算。 */
    private val heldKeyMods = HashMap<Int, Int>()
    /** 每个键最近一次按下的时刻，用于保证轻点也至少按下 [minKeyHoldMs]。 */
    private val keyDownAt = HashMap<Int, Long>()
    private var heldModifier = 0
    /** 键盘报告补发：一次只排一个，避免失败时堆出一串重复任务。 */
    private var kbResendPending = false
    private var kbResendDelayMs = 30L

    private fun recomputeModifierLocked() {
        var m = 0
        heldKeyMods.values.forEach { m = m or it }
        heldModifier = m
    }

    /** 按当前完整状态发一条键盘报告（必须在 keyHandler 线程调用）。失败自动补发最新状态。 */
    private fun pushKeyboardLocked() {
        val ok = rawSend(
            HidConstants.REPORT_ID_KEYBOARD,
            HidReportBuilder.keyboardReport(heldModifier, *heldKeys.toIntArray())
        )
        if (ok) {
            kbResendPending = false
            kbResendDelayMs = 30L
            return
        }
        // 主机缓冲满时这一条会被丢掉：若丢的是「抬起」，主机就永远认为键还按着。
        // 不阻塞线程，隔一小段用最新状态补发；间隔逐次加倍（封顶 250ms），
        // 主机长期不收也不会高频空转，但状态一旦能发就会立刻补上。
        if (connectedDevice == null || kbResendPending) return
        kbResendPending = true
        val delay = kbResendDelayMs
        kbResendDelayMs = (kbResendDelayMs * 2).coerceAtMost(250L)
        keyHandler.postDelayed({
            kbResendPending = false
            if (connectedDevice != null) pushKeyboardLocked()
        }, delay)
    }

    /** 单击：短暂按下后抬起。不会打断其它正按住的键。 */
    fun sendKeyPress(modifier: Int, keyCode: Int) {
        keyHandler.post {
            wakeIfIdle()
            // 同一个键正被长按（例如方向键）时，只补发一次带组合键的报告，
            // 不能把它从按下集合里摘掉，否则长按的一方会永久失效。
            val alreadyHeld = keyCode != 0 && heldKeys.contains(keyCode)
            if (keyCode != 0) heldKeys.add(keyCode)
            rawSend(
                HidConstants.REPORT_ID_KEYBOARD,
                HidReportBuilder.keyboardReport(heldModifier or modifier, *heldKeys.toIntArray())
            )
            keyHandler.postDelayed({
                if (keyCode != 0 && !alreadyHeld) heldKeys.remove(keyCode)
                pushKeyboardLocked()
            }, 50)
        }
    }

    fun sendKeyDown(modifier: Int, keyCode: Int) {
        keyHandler.post {
            wakeIfIdle()
            if (keyCode == 0) return@post
            heldKeys.add(keyCode)
            keyDownAt[keyCode] = android.os.SystemClock.uptimeMillis()
            heldKeyMods[keyCode] = (heldKeyMods[keyCode] ?: 0) or modifier
            recomputeModifierLocked()
            pushKeyboardLocked()
        }
    }

    /** 摇杆对角方向：同时按住多个方向键（keyboardReport 支持 6 key slot）。 */
    fun sendKeyDownMulti(vararg keyCodes: Int) {
        if (keyCodes.isEmpty()) return
        keyHandler.post {
            wakeIfIdle()
            var added = false
            keyCodes.forEach { if (heldKeys.add(it)) added = true }
            if (added) pushKeyboardLocked()
        }
    }

    /** 只松开指定键，其它正按住的键保持不动。 */
    fun sendKeyUp(keyCode: Int) {
        keyHandler.post {
            wakeIfIdle()
            releaseKeyLocked(keyCode)
        }
    }

    /**
     * 松手松开按键，但保证这一下至少按下 [minHoldMs]。
     *
     * 轻点时「按下」「抬起」可能落在同一个主机轮询周期里，部分主机会把这次按键
     * 整个漏掉（表现为偶尔丢字）。抬起得太早就把抬起延后到满 [minHoldMs]；
     * 若期间又按了同一个键（按下时刻变了），就放弃这次补发，不会把新的按压松开。
     */
    fun sendKeyUpDelayed(keyCode: Int, minHoldMs: Long = minKeyHoldMs) {
        keyHandler.post {
            wakeIfIdle()
            val downAt = keyDownAt[keyCode] ?: return@post
            val remain = minHoldMs - (android.os.SystemClock.uptimeMillis() - downAt)
            if (remain <= 0L) {
                releaseKeyLocked(keyCode)
            } else {
                keyHandler.postDelayed({
                    if (keyDownAt[keyCode] == downAt) releaseKeyLocked(keyCode)
                }, remain)
            }
        }
    }

    /** 从按下集合里摘掉一个键并按剩余键重发（必须在 keyHandler 线程调用）。 */
    private fun releaseKeyLocked(keyCode: Int) {
        keyDownAt.remove(keyCode)
        val removed = heldKeys.remove(keyCode)
        heldKeyMods.remove(keyCode)
        recomputeModifierLocked()
        if (removed) pushKeyboardLocked()
    }

    /** 兜底：松开全部键（切页、退后台、断连）。 */
    fun sendKeyUp() {
        keyHandler.post {
            wakeIfIdle()
            heldKeys.clear()
            heldKeyMods.clear()
            keyDownAt.clear()
            heldModifier = 0
            rawSend(HidConstants.REPORT_ID_KEYBOARD, HidReportBuilder.keyboardRelease())
        }
    }

    // ---- 媒体 ----
    fun sendConsumer(usage: Int) {
        keyHandler.post {
            wakeIfIdle()
            sendConsumerReportLocked(usage)
            // 异步抬起：sleep 会卡住整条键盘发送队列
            keyHandler.postDelayed({ sendConsumerReportLocked(0) }, 50)
        }
    }

    /**
     * 媒体键按下 / 抬起（必须在 keyHandler 线程调用）。
     * 抬起报告丢了主机会一直认为音量键按着，所以失败时补发几次。
     */
    private fun sendConsumerReportLocked(usage: Int, attempt: Int = 0) {
        val ok = rawSend(HidConstants.REPORT_ID_CONSUMER, HidReportBuilder.consumerReport(usage))
        if (!ok && connectedDevice != null && attempt < 6) {
            keyHandler.postDelayed({ sendConsumerReportLocked(usage, attempt + 1) }, 25)
        }
    }

    // ---- 游戏手柄状态：多组件（左右摇杆 / 十字键 / 按钮）共享同一份 ----
    /**
     * 手柄报告合并策略：状态只保留最新一份，每 [GP_FRAME_MS] 最多发一次。
     *
     * 摇杆拖动时每个触摸事件都会调进来（最高 120Hz+）。旧实现每条都直接
     * `sendReport`，一次拖动就能往蓝牙队列里塞几百条 8 字节报告，后面的按钮、
     * 抬起报告全排在队尾甚至被丢掉 —— 表现就是「拖一下摇杆，整个手柄卡死十几秒」。
     * 合并后无论触摸多密集，主机每帧只收一条最新状态，按钮/十字键也最多晚一帧（16ms），
     * 操作上完全无感。
     */
    private val GP_FRAME_MS = 16L
    private val padPushScheduled = AtomicBoolean(false)
    private val padDirty = AtomicBoolean(false)
    private val gpButtons = AtomicInteger(0)
    // D-pad 四向走普通按钮位（Button 13-16），描述符不再声明 Hat switch：
    // Hat 在标准映射里既不被当 D-pad，又暴露成幽灵轴（居中值被读成 +1）。

    @Volatile private var gpLX = 128
    @Volatile private var gpLY = 128
    @Volatile private var gpRX = 128
    @Volatile private var gpRY = 128
    @Volatile private var gpZ = 0
    @Volatile private var gpRz = 0
    // 上一次成功发出的状态：状态没变化就不重复发，手指按住不动时不会空转。
    private var sentGpButtons = -1
    private var sentGpLX = -1
    private var sentGpLY = -1
    private var sentGpRX = -1
    private var sentGpRY = -1
    private var sentGpZ = -1
    private var sentGpRz = -1
    /** 发送失败后的补发间隔：成功后复位，连续失败时逐次加倍封顶 250ms。 */
    private var padRetryDelayMs = 24L

    /**
     * 手柄按钮按下 / 松开。索引按 Gamepad API 标准映射（HID Button 编号 - 1）：
     * 0 A、1 B、2 X、3 Y、4 LB、5 RB、6 LT、7 RT、8 View、9 Menu、10 LS、11 RS、
     * 12 D-pad上、13 D-pad下、14 D-pad左、15 D-pad右、16 Guide。
     * 扳机（LT=6 / RT=7）只走这里的按钮位；[gamepadTrigger] 仅作轴值状态记录，
     * 不写入手柄报告（避免被主机当成右摇杆垂直轴），保持与描述符一致。
     */
    fun gamepadButton(index: Int, pressed: Boolean) {
        if (index !in 0 until HidConstants.GAMEPAD_BUTTON_COUNT) return
        val bit = 1 shl index
        gpButtons.updateAndGet { cur -> if (pressed) cur or bit else cur and bit.inv() }
        sendGamepadNow()
    }

    /** 摇杆位置，0..255，中心 128。[left] = true 左摇杆（X/Y），false 右摇杆（Z/Rx）。 */
    fun gamepadStick(left: Boolean, x: Int, y: Int) {
        val nx = x.coerceIn(0, 255)
        val ny = y.coerceIn(0, 255)
        if (left) {
            if (nx == gpLX && ny == gpLY) return
            gpLX = nx; gpLY = ny
        } else {
            if (nx == gpRX && ny == gpRY) return
            gpRX = nx; gpRY = ny
        }
        scheduleGamepad()
    }

    /**
     * 扳机轴状态记录（0 = LT，1 = RT）。0..255，0 = 松开。
     * 注意：这些值不写入手柄报告 —— LT / RT 的按压只通过 [gamepadButton] 的按钮位 6 / 7 表达，
     * 因为描述符里 Z / Rx 轴已分配给右摇杆；若把扳机也写成轴会被主机当成右摇杆移动。
     * 保留状态仅用于触发一次报告刷新与去重，报告内容由按钮位决定。
     */
    fun gamepadTrigger(index: Int, value: Int) {
        val v = value.coerceIn(0, 255)
        if (index == 0) {
            if (v == gpZ) return
            gpZ = v
        } else {
            if (v == gpRz) return
            gpRz = v
        }
        sendGamepadNow()
    }

    /**
     * 按钮 / 十字键 / 扳机：人手操作频率低，立即发一条，保证点按不会因为合并而丢帧。
     * 不这里去重：即使已有一个摇杆任务在排队，也要再排一个，避免按钮状态被漏掉。
     */
    private fun sendGamepadNow() {
        padDirty.set(true)
        padHandler.post { flushGamepad() }
    }

    /** 摇杆：高频触摸，标记状态后合并到下一帧，保证同一时刻只有一个发送任务。 */
    private fun scheduleGamepad(delayMs: Long = GP_FRAME_MS) {
        padDirty.set(true)
        if (!padPushScheduled.compareAndSet(false, true)) return
        padHandler.postDelayed({ flushGamepad() }, delayMs)
    }

    /**
     * 把当前最新状态发出去（必须在 padHandler 线程执行）。
     * 失败时补发的是「最新」状态而不是旧报告：主机缓冲满时旧报告本来就没意义，
     * 只有最新状态才能让它最终回到正确位置，不会留下一直按住的键。
     */
    private fun flushGamepad() {
        padPushScheduled.set(false)
        if (!padDirty.getAndSet(false)) return
        val b = gpButtons.get()
        val lx = gpLX; val ly = gpLY
        val rx = gpRX; val ry = gpRY
        val z = gpZ; val rz = gpRz
        val same = b == sentGpButtons &&
            lx == sentGpLX && ly == sentGpLY &&
            rx == sentGpRX && ry == sentGpRY &&
            z == sentGpZ && rz == sentGpRz
        if (same) return
        wakeIfIdle()
        val ok = rawSend(
            HidConstants.REPORT_ID_GAMEPAD,
            HidReportBuilder.gamepadReport(
                buttons = b,
                lx = lx, ly = ly, rx = rx, ry = ry
            )
        )
        if (ok) {
            padRetryDelayMs = 24L
            sentGpButtons = b
            sentGpLX = lx; sentGpLY = ly; sentGpRX = rx; sentGpRY = ry
            sentGpZ = z; sentGpRz = rz
        } else if (connectedDevice != null) {
            // 主机缓冲满 / 蓝牙瞬间拥塞：保持待发状态，用最新值再发。
            // 间隔逐次加倍（封顶 250ms）：短时拥塞能快速补上，主机长期不收也不会高频空转。
            padDirty.set(true)
            if (padPushScheduled.compareAndSet(false, true)) {
                val delay = padRetryDelayMs
                padRetryDelayMs = (padRetryDelayMs * 2).coerceAtMost(250L)
                padHandler.postDelayed({ flushGamepad() }, delay)
            }
        }
    }

    /**
     * 兜底释放全部按键与鼠标按钮。
     * 用于拖动锁定中退到后台 / 切页 / 断开连接的场景，避免电脑端一直处于"按住"状态。
     */
    fun releaseAll() {
        currentButtons = 0
        sendHandler.post {
            rawSend(HidConstants.REPORT_ID_MOUSE, mouseReportBytes(0, 0, 0, 0))
        }
        // 键盘 / 媒体 / 手柄的“抬起”走同一条线程，保证与尚未完成的按下保持先后顺序
        keyHandler.post {
            heldKeys.clear()
            heldKeyMods.clear()
            heldModifier = 0
            kbResendPending = false
            kbResendDelayMs = 30L
            rawSend(HidConstants.REPORT_ID_KEYBOARD, HidReportBuilder.keyboardRelease())
            rawSend(HidConstants.REPORT_ID_CONSUMER, HidReportBuilder.consumerReport(0))
        }
        // 手柄在自己的线程复位，并强制发一条居中状态（忽略“与上次相同”的跳过逻辑）
        padHandler.post {
            gpButtons.set(0)
            gpLX = 128; gpLY = 128; gpRX = 128; gpRY = 128; gpZ = 0; gpRz = 0
            sentGpButtons = -1
            padDirty.set(true)
            flushGamepad()
        }
    }
}
