package com.kommu.companion.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

data class ScannedKa2Device(
    val name: String,
    val address: String,
    val rssi: Int,
)

data class SavedKa2Device(
    val name: String,
    val address: String,
)

enum class BleConnectionStatus {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED,
}

data class IncomingBleMessage(
    val channel: Int,
    val msgId: Int,
    val data: Map<String, Any?>,
)

/**
 * Android BLE GATT Client for KA2 Nordic UART Service.
 * Handles scanning, MTU negotiation, chunked writes, and reassembled notifications.
 */
@SuppressLint("MissingPermission")
class Ka2BleManager(private val context: Context) {

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager.adapter

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("kommu_ble_prefs", Context.MODE_PRIVATE)
    private val chunker = BleChunker()
    private val reassembler = BleReassembler()

    private val _status = MutableStateFlow(BleConnectionStatus.DISCONNECTED)
    val status: StateFlow<BleConnectionStatus> = _status.asStateFlow()

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName.asStateFlow()

    private val _scannedDevices = MutableStateFlow<List<ScannedKa2Device>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedKa2Device>> = _scannedDevices.asStateFlow()

    private val _messages = MutableSharedFlow<IncomingBleMessage>(extraBufferCapacity = 64)
    val messages: SharedFlow<IncomingBleMessage> = _messages.asSharedFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _savedDevice = MutableStateFlow<SavedKa2Device?>(null)
    val savedDevice: StateFlow<SavedKa2Device?> = _savedDevice.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var rxChar: BluetoothGattCharacteristic? = null
    private var txChar: BluetoothGattCharacteristic? = null

    private val writeQueue = ArrayDeque<ByteArray>()
    @Volatile
    private var writeInFlight = false
    @Volatile
    private var manualDisconnect = false
    private var reconnectJob: Job? = null
    private val scannedMap = LinkedHashMap<String, ScannedKa2Device>()
    private var scanTimeoutJob: Job? = null
    private var autoConnectFallbackJob: Job? = null
    @Volatile
    private var autoConnectPending = false
    private var autoAttempts = 0
    private var pendingDeviceName: String? = null

    // Bluetooth was off at launch (or turned off mid-session); reconnect as soon as it comes back.
    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> {
                    Log.i("KommuBLE", "Bluetooth turned on; auto-connecting saved KA2")
                    autoAttempts = 0
                    autoConnectLastDevice()
                }
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    Log.i("KommuBLE", "Bluetooth off; dropping connection")
                    reconnectJob?.cancel()
                    autoConnectFallbackJob?.cancel()
                    autoConnectPending = false
                    stopScan()
                    disconnectInternal(isManual = false)
                }
            }
        }
    }

    init {
        loadSavedDevice()
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        ContextCompat.registerReceiver(context, btStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val name = result.scanRecord?.deviceName ?: device.name ?: "KA2 (${device.address.takeLast(5)})"
            val entry = ScannedKa2Device(name = name, address = device.address, rssi = result.rssi)
            synchronized(scannedMap) {
                scannedMap[device.address] = entry
                _scannedDevices.value = scannedMap.values.sortedByDescending { it.rssi }
            }
            // Scan is the fallback discovery path: connect automatically when the saved KA2 shows up.
            val saved = _savedDevice.value
            if (autoConnectPending && saved != null &&
                (device.address == saved.address || (name.isNotBlank() && name == saved.name))
            ) {
                Log.i("KommuBLE", "Found saved KA2 ${device.address} during scan; connecting")
                autoConnectPending = false
                pendingDeviceName = name
                connectInternal(device.address)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _lastError.value = "BLE scan failed (code $errorCode)"
            _status.value = BleConnectionStatus.DISCONNECTED
        }
    }

    fun startScan(fromAuto: Boolean = false) {
        if (!hasBlePermission()) {
            _lastError.value = "Bluetooth permission denied"
            return
        }
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            _lastError.value = "Bluetooth is turned off"
            return
        }
        stopScan()
        manualDisconnect = false
        if (!fromAuto) {
            autoAttempts = 0
            autoConnectPending = _savedDevice.value != null
        }
        synchronized(scannedMap) {
            scannedMap.clear()
            _scannedDevices.value = emptyList()
        }
        _lastError.value = null
        _status.value = BleConnectionStatus.SCANNING

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid.fromString(BleConstants.UART_SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        btAdapter.bluetoothLeScanner?.startScan(listOf(filter), settings, scanCallback)
        scanTimeoutJob = scope.launch {
            delay(12_000)
            scanTimeoutJob = null
            val stillPending = autoConnectPending
            stopScan()
            if (stillPending && !manualDisconnect) {
                autoConnectPending = false
                if (autoAttempts < MAX_AUTO_ATTEMPTS) {
                    scheduleAutoReconnect()
                } else {
                    _lastError.value = "Saved KA2 not found. Make sure it is powered on, then tap Connect."
                }
            }
        }
    }

    fun stopScan() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
        if (_status.value == BleConnectionStatus.SCANNING) {
            _status.value = BleConnectionStatus.DISCONNECTED
        }
    }

    fun connect(address: String) {
        if (!hasBlePermission()) {
            _lastError.value = "Bluetooth permission denied"
            return
        }
        autoAttempts = 0
        autoConnectPending = false
        autoConnectFallbackJob?.cancel()
        reconnectJob?.cancel()
        pendingDeviceName = null
        connectInternal(address)
    }

    private fun connectInternal(address: String) {
        stopScan()
        manualDisconnect = false
        // reconnectJob is deliberately NOT cancelled here: autoConnectLastDevice() calls this from
        // inside that coroutine, so cancelling it aborted the retry loop on its first iteration.
        disconnectInternal(isManual = false)
        val device = adapter?.getRemoteDevice(address) ?: run {
            _lastError.value = "Device not found: $address"
            return
        }
        _lastError.value = null
        _status.value = BleConnectionStatus.CONNECTING
        _connectedDeviceName.value = device.name ?: address
        if (pendingDeviceName == null) pendingDeviceName = _connectedDeviceName.value
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun autoConnectLastDevice() {
        if (!hasBlePermission()) return
        if (_status.value != BleConnectionStatus.DISCONNECTED) return
        val btAdapter = adapter ?: return
        if (!btAdapter.isEnabled) return
        val saved = _savedDevice.value ?: return
        if (autoAttempts >= MAX_AUTO_ATTEMPTS) {
            autoConnectPending = false
            _lastError.value = "Could not reach ${saved.name}. Turn it on, then tap Connect or Scan KA2."
            return
        }
        autoAttempts++
        autoConnectPending = true
        Log.i("KommuBLE", "Auto-connecting to saved KA2: ${saved.address} (attempt $autoAttempts)")
        connectInternal(saved.address)
        // Direct GATT connect can stall on a stale address; fall back to discovering it by scan.
        autoConnectFallbackJob?.cancel()
        autoConnectFallbackJob = scope.launch {
            delay(8_000)
            if (autoConnectPending && _status.value != BleConnectionStatus.CONNECTED) {
                Log.i("KommuBLE", "Direct connect stalled; scanning for saved KA2")
                reconnectJob?.cancel()
                disconnectInternal(isManual = false)
                startScan(fromAuto = true)
            }
        }
    }

    fun disconnect() {
        autoConnectPending = false
        autoAttempts = 0
        autoConnectFallbackJob?.cancel()
        disconnectInternal(isManual = true)
    }

    private fun hasBlePermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun loadSavedDevice() {
        val addr = prefs.getString("last_ka2_address", null) ?: return
        val name = prefs.getString("last_ka2_name", null) ?: addr
        _savedDevice.value = SavedKa2Device(name = name, address = addr)
    }

    /** Re-reads the saved device after a backup restore rewrote kommu_ble_prefs. */
    fun reloadSavedDevice() {
        _savedDevice.value = prefs.getString("last_ka2_address", null)?.let { addr ->
            SavedKa2Device(name = prefs.getString("last_ka2_name", null) ?: addr, address = addr)
        }
    }

    companion object {
        // A KA2 reboot with an update/fsck can take minutes; retries use backoff up to 30 s.
        private const val MAX_AUTO_ATTEMPTS = 12
        private const val WRITE_RETRY_DELAY_MS = 20L
    }

    private fun disconnectInternal(isManual: Boolean) {
        if (isManual) {
            manualDisconnect = true
            reconnectJob?.cancel()
        }
        synchronized(this) {
            writeRetryJob?.cancel()
            writeRetryJob = null
            writeRetryScheduled = false
            writeQueue.clear()
            writeInFlight = false
        }
        reassembler.clear()
        rxChar = null
        txChar = null
        _connectedDeviceName.value = null
        _status.value = BleConnectionStatus.DISCONNECTED
        val oldGatt = gatt ?: return
        gatt = null
        try {
            oldGatt.disconnect()
        } catch (_: Exception) {
        }
        // Android wants a gap between disconnect() and close() or the GATT client handle leaks.
        scope.launch {
            delay(300)
            try {
                oldGatt.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun scheduleAutoReconnect() {
        if (manualDisconnect) return
        if (_savedDevice.value == null) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            var backoffMs = 5_000L
            while (isActive && !manualDisconnect && _status.value == BleConnectionStatus.DISCONNECTED &&
                autoAttempts < MAX_AUTO_ATTEMPTS
            ) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                if (!manualDisconnect && _status.value == BleConnectionStatus.DISCONNECTED) {
                    autoConnectLastDevice()
                }
            }
        }
    }

    fun sendMap(channel: Int, map: Map<String, Any?>): Boolean {
        if (_status.value != BleConnectionStatus.CONNECTED || rxChar == null) return false
        val packed = MsgPackCodec.pack(map)
        if (packed.size > BleConstants.MAX_PAYLOAD_BYTES) {
            Log.e("KommuBLE", "TX dropped: ${packed.size}B exceeds the ${BleConstants.MAX_PAYLOAD_BYTES}B BLE frame limit")
            _lastError.value = "Message too large for BLE (${packed.size} B)"
            return false
        }
        val packets = chunker.chunk(channel, packed)
        Log.d("KommuBLE", "TX ch=$channel msgType=${map["msgType"]} bytes=${packed.size} chunks=${packets.size}")
        enqueue(packets)
        return true
    }

    // Queue + retry state are only touched through the synchronized helpers below.
    @Synchronized
    private fun enqueue(packets: List<ByteArray>) {
        writeQueue.addAll(packets)
        drainWriteQueue()
    }

    @Volatile
    private var writeRetryScheduled = false
    private var writeRetryJob: Job? = null

    @Synchronized
    private fun drainWriteQueue() {
        if (writeInFlight) return
        val next = writeQueue.removeFirstOrNull() ?: return
        val currentGatt = gatt ?: run { writeQueue.addFirst(next); return }
        val currentRx = rxChar ?: run { writeQueue.addFirst(next); return }
        writeInFlight = true
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            currentGatt.writeCharacteristic(
                currentRx,
                next,
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            currentRx.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            @Suppress("DEPRECATION")
            currentRx.value = next
            @Suppress("DEPRECATION")
            currentGatt.writeCharacteristic(currentRx)
        }
        if (ok) return
        // GATT busy (e.g. ERROR_GATT_WRITE_REQUEST_BUSY): put the packet back at the head and retry
        // instead of recursing through (and dropping) the rest of the queue.
        writeInFlight = false
        writeQueue.addFirst(next)
        if (!writeRetryScheduled) {
            writeRetryScheduled = true
            writeRetryJob = scope.launch {
                delay(WRITE_RETRY_DELAY_MS)
                writeRetryScheduled = false
                writeRetryJob = null
                drainWriteQueue()
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                reconnectJob?.cancel()
                autoConnectFallbackJob?.cancel()
                gatt.requestMtu(512)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                disconnectInternal(isManual = false)
                scheduleAutoReconnect()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _lastError.value = "Service discovery failed ($status)"
                disconnect()
                return
            }
            val service = gatt.getService(UUID.fromString(BleConstants.UART_SERVICE_UUID))
            if (service == null) {
                _lastError.value = "KA2 UART service not found"
                disconnect()
                return
            }
            rxChar = service.getCharacteristic(UUID.fromString(BleConstants.RX_CHAR_UUID))
            txChar = service.getCharacteristic(UUID.fromString(BleConstants.TX_CHAR_UUID))
            val tx = txChar
            if (rxChar == null || tx == null) {
                _lastError.value = "KA2 UART characteristics missing"
                disconnect()
                return
            }
            gatt.setCharacteristicNotification(tx, true)
            val cccd = tx.getDescriptor(UUID.fromString(BleConstants.CCCD_UUID))
            if (cccd != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
            } else {
                _status.value = BleConnectionStatus.CONNECTED
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.i("KommuBLE", "Connected & notifications enabled on ${gatt.device.address}")
                val name = pendingDeviceName ?: _connectedDeviceName.value ?: gatt.device.address
                prefs.edit()
                    .putString("last_ka2_address", gatt.device.address)
                    .putString("last_ka2_name", name)
                    .apply()
                _savedDevice.value = SavedKa2Device(name = name, address = gatt.device.address)
                autoConnectPending = false
                autoAttempts = 0
                autoConnectFallbackJob?.cancel()
                _status.value = BleConnectionStatus.CONNECTED
            } else {
                Log.e("KommuBLE", "Failed to enable notifications ($status)")
                _lastError.value = "Failed to enable notifications ($status)"
                disconnect()
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            writeInFlight = false
            drainWriteQueue()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleIncomingBytes(value)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            handleIncomingBytes(value)
        }

        private fun handleIncomingBytes(bytes: ByteArray) {
            val assembled = reassembler.onPacket(bytes) ?: return
            val map = MsgPackCodec.unpackMap(assembled.payload) ?: return
            Log.d("KommuBLE", "RX ch=${assembled.channel} msgId=${assembled.msgId} bytes=${assembled.payload.size} keys=${map.keys.take(8)}")
            _messages.tryEmit(IncomingBleMessage(assembled.channel, assembled.msgId, map))
        }
    }
}
