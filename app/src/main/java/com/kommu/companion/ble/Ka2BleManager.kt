package com.kommu.companion.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

data class ScannedKa2Device(
    val name: String,
    val address: String,
    val rssi: Int,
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

    private var gatt: BluetoothGatt? = null
    private var rxChar: BluetoothGattCharacteristic? = null
    private var txChar: BluetoothGattCharacteristic? = null

    private val writeQueue = ConcurrentLinkedQueue<ByteArray>()
    @Volatile
    private var writeInFlight = false
    @Volatile
    private var manualDisconnect = false
    private var reconnectJob: Job? = null
    private val scannedMap = LinkedHashMap<String, ScannedKa2Device>()
    private var scanTimeoutJob: Job? = null

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val name = result.scanRecord?.deviceName ?: device.name ?: "KA2 (${device.address.takeLast(5)})"
            val entry = ScannedKa2Device(name = name, address = device.address, rssi = result.rssi)
            synchronized(scannedMap) {
                scannedMap[device.address] = entry
                _scannedDevices.value = scannedMap.values.sortedByDescending { it.rssi }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _lastError.value = "BLE scan failed (code $errorCode)"
            _status.value = BleConnectionStatus.DISCONNECTED
        }
    }

    fun startScan() {
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            _lastError.value = "Bluetooth is turned off"
            return
        }
        stopScan()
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
            stopScan()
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
        stopScan()
        manualDisconnect = false
        reconnectJob?.cancel()
        disconnectInternal(isManual = false)
        val device = adapter?.getRemoteDevice(address) ?: run {
            _lastError.value = "Device not found: $address"
            return
        }
        _lastError.value = null
        _status.value = BleConnectionStatus.CONNECTING
        _connectedDeviceName.value = device.name ?: address
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun autoConnectLastDevice() {
        if (_status.value != BleConnectionStatus.DISCONNECTED) return
        val btAdapter = adapter ?: return
        if (!btAdapter.isEnabled) return
        val lastAddr = prefs.getString("last_ka2_address", null) ?: return
        Log.i("KommuBLE", "Auto-connecting to saved KA2: $lastAddr")
        connect(lastAddr)
    }

    fun disconnect() {
        disconnectInternal(isManual = true)
    }

    private fun disconnectInternal(isManual: Boolean) {
        if (isManual) {
            manualDisconnect = true
            reconnectJob?.cancel()
        }
        writeQueue.clear()
        writeInFlight = false
        reassembler.clear()
        rxChar = null
        txChar = null
        gatt?.let {
            try {
                it.disconnect()
                it.close()
            } catch (_: Exception) {
            }
        }
        gatt = null
        _connectedDeviceName.value = null
        _status.value = BleConnectionStatus.DISCONNECTED
    }

    private fun scheduleAutoReconnect() {
        if (manualDisconnect) return
        val lastAddr = prefs.getString("last_ka2_address", null) ?: return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            while (isActive && !manualDisconnect && _status.value == BleConnectionStatus.DISCONNECTED) {
                delay(5_000)
                if (!manualDisconnect && _status.value == BleConnectionStatus.DISCONNECTED) {
                    val btAdapter = adapter
                    if (btAdapter != null && btAdapter.isEnabled) {
                        Log.i("KommuBLE", "Auto-reconnecting to KA2 ($lastAddr)...")
                        withContext(Dispatchers.Main) {
                            _status.value = BleConnectionStatus.CONNECTING
                            val device = btAdapter.getRemoteDevice(lastAddr)
                            _connectedDeviceName.value = device.name ?: lastAddr
                            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
                        }
                    }
                }
            }
        }
    }

    fun sendMap(channel: Int, map: Map<String, Any?>): Boolean {
        if (_status.value != BleConnectionStatus.CONNECTED || rxChar == null) return false
        val packed = MsgPackCodec.pack(map)
        val packets = chunker.chunk(channel, packed)
        Log.d("KommuBLE", "TX ch=$channel msgType=${map["msgType"]} bytes=${packed.size} chunks=${packets.size}")
        writeQueue.addAll(packets)
        drainWriteQueue()
        return true
    }

    @Synchronized
    private fun drainWriteQueue() {
        if (writeInFlight) return
        val next = writeQueue.poll() ?: return
        val currentGatt = gatt ?: return
        val currentRx = rxChar ?: return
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
        if (!ok) {
            writeInFlight = false
            drainWriteQueue()
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                reconnectJob?.cancel()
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
                prefs.edit().putString("last_ka2_address", gatt.device.address).apply()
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
