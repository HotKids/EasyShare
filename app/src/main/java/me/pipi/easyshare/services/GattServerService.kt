package me.pipi.easyshare.services


import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.pipi.easyshare.AppSettings
import me.pipi.easyshare.BleSecurity
import me.pipi.easyshare.BuildConfig
import me.pipi.easyshare.MyApplication
import me.pipi.easyshare.R
import me.pipi.easyshare.SessionSecurity
import me.pipi.easyshare.models.DeviceInfo
import me.pipi.easyshare.models.P2pInfo
import me.pipi.easyshare.utils.BleUtils
import me.pipi.easyshare.utils.DeviceUtils
import me.pipi.easyshare.utils.IncomingPeerIdentity
import me.pipi.easyshare.utils.JsonWithUnknownKeys
import me.pipi.easyshare.utils.NotificationUtils
import me.pipi.easyshare.utils.ReceiverStatus
import me.pipi.easyshare.utils.ServiceState
import me.pipi.easyshare.utils.ShizukuUtils
import me.pipi.easyshare.utils.TAG
import me.pipi.easyshare.utils.checkBluetoothPermissions
import me.pipi.easyshare.utils.checkNotificationPermission
import me.pipi.easyshare.utils.registerInternalBroadcastReceiver
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

class GattServerService : Service() {
    private data class PendingGattWrite(
        val bytes: ByteArray = ByteArray(MAX_GATT_PAYLOAD_BYTES),
        var length: Int = 0,
        val expectedLength: Int? = null,
        val createdAtMs: Long = SystemClock.elapsedRealtime(),
    )

    private lateinit var btManager: BluetoothManager
    private var btAdvertiser: BluetoothLeAdvertiser? = null

    // Serialize Bluetooth completion with destruction so late callbacks cannot publish readiness.
    private val mainHandler = Handler(Looper.getMainLooper())
    private val readiness = ReceiverReadiness()
    private var startupFailure = ReceiverStatus.STOPPED
    private val startupTimeout = Runnable {
        failStartup("BLE receiver startup timed out", reason = ReceiverStatus.TIMED_OUT)
    }
    private val retryAdvertising = Runnable {
        if (!readiness.isStopped && !readiness.isReady) startAdv()
    }
    private var peerScanner: BluetoothLeScanner? = null
    private var peerCollectionId = 0L
    @Volatile
    private var destroyed = false

    private val localDeviceInfoLock = Any()
    private var localDeviceInfo = DeviceInfo(
        0,
        BleSecurity.getEncodedPublicKey(),
        "02:00:00:00:00:00",
        BuildConfig.VERSION_CODE,
        BleSecurity.MODERN_CRYPTO_VERSION,
    )
    private var localDeviceStatusBytes = Json.encodeToString(localDeviceInfo).toByteArray()

    private val internalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ServiceState.ACTION_STOP_SERVICE -> {
                    Log.i(GattServerService.TAG, "Received ACTION_STOP_SERVICE")
                    MyApplication.getInstance().setBackgroundReceiveEnabled(false)
                }

                MyApplication.ACTION_BACKGROUND_RECEIVE_CHANGED -> refreshReadyNotification()
            }
        }
    }
    private var internalReceiverRegistered = false

    private val advSetCallback = object : AdvertisingSetCallback() {
        @SuppressLint("MissingPermission")
        override fun onAdvertisingSetStarted(
            advertisingSet: AdvertisingSet?, txPower: Int, status: Int
        ) {
            mainHandler.post {
                if (readiness.isStopped) {
                    runCatching { btAdvertiser?.stopAdvertisingSet(this) }
                        .onFailure { Log.w(TAG, "Failed to stop late BLE advertiser", it) }
                } else if (status == ADVERTISE_SUCCESS && advertisingSet != null) {
                    if (readiness.advertisingStarted()) receiverReady()
                } else {
                    val delay = readiness.advertisingRetryDelay(status)
                    if (delay != null) {
                        Log.i(TAG, "BLE advertiser capacity exhausted, retrying in $delay ms")
                        MyApplication.getInstance().onReceiverRetrying()
                        mainHandler.postDelayed(retryAdvertising, delay)
                    } else {
                        val reason = if (status == ADVERTISE_FAILED_TOO_MANY_ADVERTISERS) {
                            ReceiverStatus.ADVERTISERS_FULL
                        } else ReceiverStatus.BLUETOOTH_UNAVAILABLE
                        failStartup("Advertising failed: $status", reason = reason)
                    }
                }
            }
        }
    }

    private var gattServer: BluetoothGattServer? = null
    private val pendingGattWrites = ConcurrentHashMap<BluetoothDevice, PendingGattWrite>()

    @SuppressLint("MissingPermission")
    private val peerScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (destroyed) return
            val record = result.scanRecord ?: return
            try {
                IncomingPeerIdentity.record(
                    peerCollectionId, result.device.address,
                    record.serviceData.mapKeys { it.key.uuid }, SystemClock.elapsedRealtime(),
                )
            } catch (_: SecurityException) {
                Log.w(TAG, "Peer identity scan permission unavailable")
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "Peer identity scan failed: $errorCode")
        }
    }

    @SuppressLint("MissingPermission")
    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            mainHandler.post {
                if (readiness.isStopped || service.uuid != BleUtils.SERVICE_UUID) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    if (readiness.serviceAdded()) receiverReady()
                } else {
                    failStartup("GATT service registration failed: $status")
                }
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid != BleUtils.CHAR_STATUS_UUID) {
                gattServer?.sendResponse(device, requestId, 257, 0, null)
                return
            }

            if (offset < 0) {
                gattServer?.sendResponse(device, requestId, GATT_INVALID_OFFSET, 0, null)
                return
            }
            val data = synchronized(localDeviceInfoLock) {
                if (offset <= localDeviceStatusBytes.size) {
                    localDeviceStatusBytes.copyOfRange(offset, localDeviceStatusBytes.size)
                } else {
                    null
                }
            }
            gattServer?.sendResponse(
                device,
                requestId,
                if (data == null) GATT_INVALID_OFFSET else BluetoothGatt.GATT_SUCCESS,
                offset,
                data,
            )
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            if (characteristic.uuid != BleUtils.CHAR_P2P_UUID) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, 257, 0, null)
                }
                return
            }

            if (offset < 0 || value.size > MAX_GATT_PAYLOAD_BYTES - offset) {
                if (responseNeeded) {
                    gattServer?.sendResponse(
                        device,
                        requestId,
                        if (offset < 0 || offset > MAX_GATT_PAYLOAD_BYTES) {
                            GATT_INVALID_OFFSET
                        } else {
                            GATT_INVALID_ATTRIBUTE_LENGTH
                        },
                        offset.coerceAtLeast(0),
                        null,
                    )
                }
                pendingGattWrites.remove(device)
                return
            }

            if (preparedWrite) {
                val existing = pendingGattWrites[device]
                val write = if (
                    existing == null ||
                    existing.expectedLength != null ||
                    SystemClock.elapsedRealtime() - existing.createdAtMs > GATT_WRITE_TIMEOUT_MS
                ) {
                    if (existing == null && pendingGattWrites.size >= MAX_PENDING_GATT_DEVICES) {
                        if (responseNeeded) {
                            gattServer?.sendResponse(
                                device, requestId, BluetoothGatt.GATT_FAILURE, offset, null,
                            )
                        }
                        return
                    }
                    PendingGattWrite().also { pendingGattWrites[device] = it }
                } else {
                    existing
                }
                value.copyInto(write.bytes, destinationOffset = offset)
                write.length = maxOf(write.length, offset + value.size)
                if (responseNeeded) {
                    gattServer?.sendResponse(
                        device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value,
                    )
                }
                return
            }

            if (offset != 0) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, GATT_INVALID_OFFSET, offset, null)
                }
                return
            }
            MyApplication.getInstance().withGattResponse {
                val success = handleP2pWrite(device, value)
                if (responseNeeded) {
                    gattServer?.sendResponse(
                        device,
                        requestId,
                        if (success) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
                        0,
                        null,
                    )
                }
            }
        }

        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
            MyApplication.getInstance().withGattResponse {
                val pending = pendingGattWrites.remove(device)
                val success = if (!execute) {
                    true
                } else if (pending == null || pending.length == 0 || pending.expectedLength != null) {
                    false
                } else {
                    handleP2pPayload(device, pending.bytes.copyOf(pending.length))
                }
                gattServer?.sendResponse(
                    device,
                    requestId,
                    if (success) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
                    0,
                    null,
                )
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState != BluetoothProfile.STATE_CONNECTED) {
                pendingGattWrites.remove(device)
            }
        }

        private fun handleP2pWrite(device: BluetoothDevice, value: ByteArray): Boolean {
            return try {
                val chunk = BleUtils.parseP2pPayloadChunk(value)
                if (chunk == null) {
                    pendingGattWrites.remove(device)
                    handleP2pPayload(device, value)
                } else {
                    handleP2pPayloadChunk(device, chunk)
                }
            } catch (error: IllegalArgumentException) {
                pendingGattWrites.remove(device)
                Log.w(TAG, "Rejected malformed chunked GATT metadata")
                false
            }
        }

        private fun handleP2pPayloadChunk(
            device: BluetoothDevice,
            chunk: BleUtils.P2pPayloadChunk,
        ): Boolean {
            val now = SystemClock.elapsedRealtime()
            val existing = pendingGattWrites[device]
            val pending = if (chunk.offset == 0) {
                if (existing == null && pendingGattWrites.size >= MAX_PENDING_GATT_DEVICES) {
                    return false
                }
                PendingGattWrite(expectedLength = chunk.totalSize).also {
                    pendingGattWrites[device] = it
                }
            } else {
                if (existing == null || now - existing.createdAtMs > GATT_WRITE_TIMEOUT_MS) {
                    pendingGattWrites.remove(device)
                    return false
                }
                existing
            }

            if (pending.expectedLength != chunk.totalSize || pending.length != chunk.offset) {
                pendingGattWrites.remove(device)
                return false
            }

            chunk.payload.copyInto(pending.bytes, destinationOffset = pending.length)
            pending.length += chunk.payload.size
            if (pending.length < chunk.totalSize) return true

            pendingGattWrites.remove(device)
            return handleP2pPayload(device, pending.bytes.copyOf(pending.length))
        }

        private fun handleP2pPayload(device: BluetoothDevice, data: ByteArray): Boolean {
            return try {
                require(data.isNotEmpty() && data.size <= MAX_GATT_PAYLOAD_BYTES)
                var p2pInfo: P2pInfo = JsonWithUnknownKeys.decodeFromString(
                    data.decodeToString(throwOnInvalidSequence = true),
                )
                if (!SessionSecurity.isPeerAllowed(
                        AppSettings(this@GattServerService).secureReceiveOnly,
                        p2pInfo.cryptoVersion,
                    )
                ) {
                    Log.i(TAG, "Rejected peer without secure protocol support")
                    return false
                }
                val ecKey = p2pInfo.key
                if (ecKey != null) {
                    val cipher = BleSecurity.deriveSessionKey(ecKey, p2pInfo.cryptoVersion)
                    p2pInfo = P2pInfo(
                        id = BleUtils.getSenderId(),
                        ssid = cipher.decrypt("ssid", p2pInfo.ssid),
                        psk = cipher.decrypt("psk", p2pInfo.psk),
                        mac = cipher.decrypt("mac", p2pInfo.mac),
                        port = p2pInfo.port,
                        key = null,
                        easyShare = p2pInfo.easyShare,
                        cryptoVersion = p2pInfo.cryptoVersion,
                        authToken = p2pInfo.authToken,
                        certificateSha256 = p2pInfo.certificateSha256,
                    )
                }
                require(p2pInfo.ssid.toByteArray().size in 1..MAX_SSID_BYTES)
                require(p2pInfo.psk.toByteArray().size in MIN_PSK_BYTES..MAX_PSK_BYTES)
                require(p2pInfo.mac.toByteArray().size <= MAX_MAC_BYTES)
                require(p2pInfo.port in 1..65535)
                if (SessionSecurity.usesModernProtocol(p2pInfo.cryptoVersion)) {
                    require(p2pInfo.authToken?.length in 32..128)
                    require(p2pInfo.certificateSha256?.matches(Regex("[0-9a-f]{64}")) == true)
                }
                startService(P2pReceiverService.getIntent(this@GattServerService, p2pInfo).apply {
                    putExtra(IncomingPeerIdentity.EXTRA_GATT_PEER_ADDRESS, device.address)
                })
                true
            } catch (error: Throwable) {
                Log.w(TAG, "Rejected malformed GATT transfer metadata", error)
                false
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        destroyed = false
        peerCollectionId = IncomingPeerIdentity.startCollection()

        if (!checkBluetoothPermissions() || !checkNotificationPermission()) {
            Toast.makeText(this, R.string.permission_not_granted, Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }

        try {
            btManager = getSystemService(BluetoothManager::class.java)
            val btAdapter = btManager.adapter
            if (btAdapter == null || !btAdapter.isEnabled) {
                throw IllegalStateException("Bluetooth not enabled")
            }
            btAdvertiser = btAdapter.bluetoothLeAdvertiser
        } catch (e: Exception) {
            NotificationUtils.showBluetoothToast(this)
            failStartup("Failed to initialize BT", e)
            return
        }

        try {
            startForeground(
                NotificationUtils.ID_RECEIVER_READY,
                createNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } catch (e: Exception) {
            if (e is ForegroundServiceStartNotAllowedException) {
                Log.e(TAG, "Service startup not allowed", e)
            } else {
                Log.e(TAG, "Service startup failed", e)
            }
            stopSelf()
            return
        }

        ShizukuUtils.getMacAddress(this, "p2p0") {
            if (it != null) {
                updateMacAddress(it)
            }
        }

        registerInternalBroadcastReceiver(internalReceiver, IntentFilter().apply {
            addAction(ServiceState.ACTION_STOP_SERVICE)
            addAction(MyApplication.ACTION_BACKGROUND_RECEIVE_CHANGED)
        })
        internalReceiverRegistered = true
        mainHandler.postDelayed(startupTimeout, RECEIVER_START_TIMEOUT_MS)
        if (!startAdv() || !registerGatt()) return
        startPeerScan()
    }

    @SuppressLint("MissingPermission")
    private fun registerGatt(): Boolean {
        return try {
            val server = checkNotNull(btManager.openGattServer(this, gattServerCallback)) {
                "GATT server unavailable"
            }
            gattServer = server
            check(server.addService(buildGattService())) { "GATT service registration rejected" }
            true
        } catch (e: Exception) {
            failStartup("Failed to register BLE receiver", e)
            false
        }
    }

    private fun receiverReady() {
        mainHandler.removeCallbacks(startupTimeout)
        mainHandler.removeCallbacks(retryAdvertising)
        MyApplication.getInstance().onReceiverServiceStarted()
        refreshReadyNotification()
    }

    private fun refreshReadyNotification() {
        if (checkNotificationPermission()) {
            NotificationManagerCompat.from(this).notify(NotificationUtils.ID_RECEIVER_READY, createNotification())
        }
    }

    private fun failStartup(
        message: String,
        error: Exception? = null,
        reason: ReceiverStatus = ReceiverStatus.BLUETOOTH_UNAVAILABLE,
    ) {
        if (readiness.isStopped) return
        Log.e(TAG, message, error)
        startupFailure = reason
        readiness.stop()
        mainHandler.removeCallbacks(retryAdvertising)
        mainHandler.removeCallbacks(startupTimeout)
        stopSelf()
    }

    private fun createNotification(): Notification {
        val pi = PendingIntent.getBroadcast(
            this,
            0,
            ServiceState.getStopIntent(),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NotificationUtils.readyChannelId(this))
            .setSmallIcon(R.drawable.ic_sync_alt)
            .setContentTitle(getString(if (readiness.isReady) R.string.noti_receiver_title else R.string.preparing_receive))
            .setContentText(if (readiness.isReady) getString(R.string.discoverable_desc) else null)
            .setOnlyAlertOnce(true)
            .setContentIntent(NotificationUtils.mainContentIntent(this))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply {
                if (AppSettings(this@GattServerService).backgroundReceiveEnabled) {
                    addAction(R.drawable.ic_close, getString(R.string.stop_background_receive), pi)
                }
            }
            .build()
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startAdv(): Boolean {
        val advertiser = btAdvertiser ?: run {
            failStartup("BLE advertiser unavailable")
            return false
        }
        val localBrandId = DeviceUtils.getLocalBrandId()
        val bleBrandId = if (localBrandId == 114514) 114 else localBrandId

        val advData = AdvertiseData.Builder().apply {
            addServiceUuid(ParcelUuid(BleUtils.ADV_SERVICE_UUID))
            addServiceData(
                ParcelUuid.fromString(
                    String.format(
                        "000001%02x-0000-1000-8000-00805f9b34fb",
                        bleBrandId and 0xff,
                    )
                ), Arrays.copyOfRange(BleUtils.RANDOM_DATA, 0, 6)
            )
        }.build()
        val scanRespData = AdvertiseData.Builder().apply {
            val data = ByteArray(27)
            System.arraycopy(ByteArray(8), 0, data, 0, 8)
            System.arraycopy(BleUtils.RANDOM_DATA, 0, data, 8, 2)

            val nameBytes = BleUtils.advertisementNameBytes(
                AppSettings(this@GattServerService).deviceName,
            )
            System.arraycopy(nameBytes, 0, data, 10, min(nameBytes.size, 16))

            data[26] = 1

            addServiceData(ParcelUuid.fromString("0000ffff-0000-1000-8000-00805f9b34fb"), data)
        }.build()

        val params = AdvertisingSetParameters.Builder().apply {
            setLegacyMode(true)
            setConnectable(true)
            setScannable(true)
            setInterval(160)
            setTxPowerLevel(1)
        }.build()

        return try {
            advertiser.startAdvertisingSet(
                params, advData, scanRespData, null, null, 0, 0, advSetCallback
            )

            true
        } catch (e: Exception) {
            failStartup("Failed to start BLE receiver", e)
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startPeerScan() {
        try {
            val scanner = btManager.adapter.bluetoothLeScanner ?: return
            val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(BleUtils.ADV_SERVICE_UUID)).build()
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
            scanner.startScan(listOf(filter), settings, peerScanCallback)
            peerScanner = scanner
        } catch (_: Exception) {
            Log.w(TAG, "Unable to start peer identity scan")
        }
    }

    private fun buildGattService(): BluetoothGattService {
        val svc = BluetoothGattService(
            BleUtils.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        svc.addCharacteristic(
            BluetoothGattCharacteristic(BleUtils.CHAR_STATUS_UUID, 10, 17)
        )
        svc.addCharacteristic(
            BluetoothGattCharacteristic(BleUtils.CHAR_P2P_UUID, 10, 17)
        )
        return svc
    }

    @SuppressLint("MissingPermission")
    override fun onDestroy() {
        destroyed = true
        readiness.stop()
        mainHandler.removeCallbacks(retryAdvertising)
        mainHandler.removeCallbacks(startupTimeout)
        IncomingPeerIdentity.stopCollection(peerCollectionId)
        try {
            peerScanner?.stopScan(peerScanCallback)
        } catch (_: Exception) {
            Log.w(TAG, "Unable to stop peer identity scan")
        }
        peerScanner = null
        if (internalReceiverRegistered) {
            unregisterReceiver(internalReceiver)
            internalReceiverRegistered = false
        }

        try {
            btAdvertiser?.stopAdvertisingSet(advSetCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop advertising", e)
        }
        try {
            gattServer?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop GATT server", e)
        }
        gattServer = null
        pendingGattWrites.clear()
        super.onDestroy()
        MyApplication.getInstance().onReceiverServiceStopped(startupFailure)
    }

    private fun updateMacAddress(mac: String) {
        if (BuildConfig.DEBUG) Log.d(TAG, "Updating local P2P interface metadata")
        synchronized(localDeviceInfoLock) {
            localDeviceInfo = DeviceInfo(
                state = localDeviceInfo.state,
                mac = mac,
                key = localDeviceInfo.key,
                easyShare = BuildConfig.VERSION_CODE,
                cryptoVersion = BleSecurity.MODERN_CRYPTO_VERSION,
            )
            localDeviceStatusBytes = Json.encodeToString(localDeviceInfo).toByteArray()
        }
    }

    companion object {
        private const val RECEIVER_START_TIMEOUT_MS = 10_000L
        private const val MAX_GATT_PAYLOAD_BYTES = BleUtils.MAX_P2P_GATT_PAYLOAD_BYTES
        private const val MAX_PENDING_GATT_DEVICES = 8
        private const val GATT_WRITE_TIMEOUT_MS = 30_000L
        private const val GATT_INVALID_OFFSET = 7
        private const val GATT_INVALID_ATTRIBUTE_LENGTH = 13
        private const val MAX_SSID_BYTES = 128
        private const val MIN_PSK_BYTES = 8
        private const val MAX_PSK_BYTES = 128
        private const val MAX_MAC_BYTES = 64

        fun getIntent(context: Context): Intent {
            return Intent(context, GattServerService::class.java)
        }
    }
}
