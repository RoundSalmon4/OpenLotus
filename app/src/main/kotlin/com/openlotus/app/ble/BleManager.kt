package com.openlotus.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.openlotus.app.log.AppLog
import com.openlotus.protocol.Frame
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class BleDevice(val name: String, val address: String)

/**
 * Wraps the framework BLE APIs. One connection at a time, which is all the
 * strips need. All calls are guarded because the permissions can be revoked
 * while the app is running.
 */
@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {

    companion object {
        private const val TAG = "ble"

        private val SERVICE_UUID: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
        private val CHAR_UUID: UUID = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")
        private val NOTIFY_UUID: UUID = UUID.fromString("0000fff4-0000-1000-8000-00805f9b34fb")
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private val NAME_PREFIXES = listOf("ELK-", "ELK~", "ELK_", "CLK-", "XSL-", "LED LIGHT STRIP")

        private const val FIRST_RECONNECT_DELAY_MS = 300L
        private const val RECONNECT_DELAY_MS = 2000L

        // The strip drops the link when it sees no traffic for a while, so a
        // harmless read every few seconds keeps the connection alive. Logged so
        // a capture can tell whether it actually helps.
        private const val KEEPALIVE_MS = 8000L

        // GATT allows one operation at a time, so writes are queued and sent one
        // at a time. The strip rejects a write with status 201 while busy, so the
        // retry backs off instead of hammering it every 60ms.
        private const val MAX_QUEUED_WRITES = 16
        private const val WRITE_TIMEOUT_MS = 1200L
        private const val WRITE_RETRY_MS = 120L
        private const val MAX_WRITE_RETRY_MS = 1200L

        private fun isSupported(name: String?): Boolean {
            if (name.isNullOrBlank()) return false
            return NAME_PREFIXES.any { name.startsWith(it) }
        }
    }

    val devices = mutableStateListOf<BleDevice>()

    var connectedDevice by mutableStateOf<BleDevice?>(null)
        private set

    /**
     * Invoked whenever the connection state changes, so a Service wrapper can
     * start/stop foreground mode accordingly.
     */
    var onConnectionStateChange: ((BleDevice?) -> Unit)? = null
        internal set

    var status by mutableStateOf("Idle")
        private set

    /**
     * What the strip reported for each timer on a read. The strip echoes its
     * stored schedule on fff3, but returns one timer per read, so they are kept
     * separately instead of overwriting a single summary.
     */
    var stripOnTimerSummary by mutableStateOf<String?>(null)
        private set

    var stripOffTimerSummary by mutableStateOf<String?>(null)
        private set

    /**
     * Time of the last write the Bluetooth stack reported as sent. This is not
     * an application level acknowledgement: the strip does not confirm colors.
     */
    var lastWriteSentAt by mutableStateOf<String?>(null)
        private set

    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null

    // Reconnect bookkeeping. lastDevice is the address we try to return to after
    // a drop. manualDisconnect suppresses reconnect when the user asked to stop.
    private var lastDevice: BleDevice? = null
    private var manualDisconnect = false
    private var reconnectAttempts = 0
    private var keepaliveRunnable: Runnable? = null
    private var lastWriteAt = 0L

    /**
     * True after the user asked to disconnect, so an automatic reconnect does not
     * undo it. Cleared by connect() or reconnectLast().
     */
    var userDisconnected by mutableStateOf(false)
        private set

    // GATT allows only one outstanding operation. A keepalive read overlapping a
    // queued write is what produces status 147 on this stack, so both paths check
    // this flag.
    private var readInFlight = false
    private var readTimeout: Runnable? = null

    // GATT only allows one operation at a time. The strip rejects a write with
    // status 201 (busy) while another one is in flight, so sends are queued and
    // dribbled out one at a time. A small cap keeps a fast drag from piling up.
    private val writeQueue = ArrayDeque<ByteArray>()
    private var writeInFlight = false
    private var writeTimeout: Runnable? = null
    private var busyRetries = 0

    // GATT callbacks arrive on binder threads, so state changes are posted to
    // the main thread before they touch Compose state.
    private val main = Handler(Looper.getMainLooper())

    private fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun adapter(): BluetoothAdapter? {
        AppLog.v(TAG, "adapter()")
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val result = manager?.adapter
        if (result == null) AppLog.e(TAG, "no bluetooth adapter")
        return result
    }

    private fun updateStatus(value: String) {
        post {
            AppLog.d(TAG, "status: $value")
            status = value
        }
    }

    /**
     * The strip echoes its stored schedule as 7E 08 82 hh mm ss mode days EF on
     * a read. Decode it so the UI can show what the strip actually kept.
     */
    private fun parseTimerFrame(value: ByteArray) {
        if (value.size < 9) return
        if ((value[0].toInt() and 0xFF) != 0x7E) return
        if ((value[2].toInt() and 0xFF) != 0x82) return
        val hour = value[3].toInt() and 0xFF
        val minute = value[4].toInt() and 0xFF
        val mode = value[6].toInt() and 0xFF
        val days = value[7].toInt() and 0xFF
        val enabled = (days and 0x80) != 0
        val dayBits = days and 0x7F
        val dayText = when {
            dayBits == 0x7F -> "every day"
            dayBits == 0 -> "no days"
            else -> "${Integer.bitCount(dayBits)} day(s)"
        }
        val summary = "%s %02d:%02d, %s, %s".format(
            if (mode == 0) "on" else "off",
            hour,
            minute,
            dayText,
            if (enabled) "enabled" else "off",
        )
        AppLog.d(TAG, "strip timer: $summary")
        post {
            if (mode == 0) stripOnTimerSummary = summary else stripOffTimerSummary = summary
        }
    }

    /**
     * Ask the strip for its stored state now. The reply arrives as a read of the
     * command characteristic, the same path the keepalive uses.
     */
    @SuppressLint("MissingPermission")
    fun readState() {
        post {
            val current = gatt
            val characteristic = writeCharacteristic
            if (current == null || characteristic == null) {
                AppLog.d(TAG, "read state skipped, not ready")
                return@post
            }
            if (readInFlight || writeInFlight || writeQueue.isNotEmpty()) {
                AppLog.d(TAG, "read state skipped, link busy")
                return@post
            }
            beginRead(current, characteristic, "state")
        }
    }

    // One advertisement line per device per scan. A busy area repeats the same
    // addresses many times a second, which would bury everything else.
    private val seenAddresses = ConcurrentHashMap.newKeySet<String>()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val name = device.name ?: result.scanRecord?.deviceName ?: return
            val supported = isSupported(name)
            if (seenAddresses.add(device.address)) {
                AppLog.v(TAG, "scan found $name ${device.address} rssi ${result.rssi} supported=$supported")
            }
            if (!supported) return
            post {
                if (devices.none { it.address == device.address }) {
                    AppLog.d(TAG, "found $name ${device.address}")
                    devices.add(BleDevice(name, device.address))
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            AppLog.e(TAG, "scan failed, error $errorCode")
            updateStatus("Scan failed ($errorCode)")
        }
    }

    fun startScan() {
        AppLog.d(TAG, "startScan()")
        val adapter = adapter()
        if (adapter == null) {
            updateStatus("No Bluetooth adapter")
            return
        }
        if (!adapter.isEnabled) {
            updateStatus("Bluetooth is off")
            return
        }
        // A second startScan on an active scan fails with SCAN_FAILED_ALREADY_STARTED.
        try {
            adapter.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (e: SecurityException) {
            AppLog.e(TAG, "startScan pre-stop denied", e)
        }
        devices.clear()
        seenAddresses.clear()
        try {
            val scanner = adapter.bluetoothLeScanner
            if (scanner == null) {
                updateStatus("No BLE scanner")
                return
            }
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(null, settings, scanCallback)
            updateStatus("Scanning")
        } catch (e: SecurityException) {
            AppLog.e(TAG, "startScan denied", e)
            updateStatus("Bluetooth permission missing")
        }
    }

    fun stopScan() {
        AppLog.d(TAG, "stopScan()")
        val adapter = adapter() ?: return
        try {
            adapter.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (e: SecurityException) {
            AppLog.e(TAG, "stopScan denied", e)
        }
        if (status == "Scanning") updateStatus("Idle")
    }

    fun connect(device: BleDevice) {
        AppLog.d(TAG, "connect(${device.name} ${device.address})")
        stopScan()
        disconnect(manual = false)
        manualDisconnect = false
        userDisconnected = false
        lastDevice = device
        reconnectAttempts = 0
        openGatt(device)
    }

    /** True when there is a strip to try again after a manual disconnect. */
    val hasLastDevice: Boolean
        get() = lastDevice != null

    /** Try the last known strip again after a manual disconnect. */
    fun reconnectLast(): Boolean {
        val device = lastDevice ?: return false
        AppLog.d(TAG, "reconnectLast ${device.address}")
        userDisconnected = false
        manualDisconnect = false
        reconnectAttempts = 0
        openGatt(device)
        return true
    }

    private fun openGatt(device: BleDevice) {
        val adapter = adapter() ?: return
        // Never stack connections. A stale GATT that is still open makes the new
        // one fail with 147 after a 30 second timeout.
        val previous = gatt
        if (previous != null) {
            AppLog.d(TAG, "closing previous gatt before reconnect")
            gatt = null
            writeCharacteristic = null
            readInFlight = false
            try {
                previous.disconnect()
                previous.close()
            } catch (e: SecurityException) {
                AppLog.d(TAG, "previous gatt close denied")
            }
        }
        try {
            val remote: BluetoothDevice = adapter.getRemoteDevice(device.address)
            updateStatus("Connecting to ${device.name}")
            gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                remote.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                remote.connectGatt(context, false, gattCallback)
            }
            if (gatt == null) {
                AppLog.e(TAG, "connectGatt returned null for ${device.address}")
                scheduleReconnect()
            }
        } catch (e: SecurityException) {
            AppLog.e(TAG, "connect denied", e)
            updateStatus("Bluetooth permission missing")
        } catch (e: IllegalArgumentException) {
            AppLog.e(TAG, "bad address ${device.address}", e)
            updateStatus("Invalid device address")
        }
    }

    fun disconnect(manual: Boolean = true) {
        AppLog.d(TAG, "disconnect(manual=$manual)")
        if (manual) userDisconnected = true
        manualDisconnect = true
        main.removeCallbacks(reconnectRunnable)
        stopKeepalive()
        readInFlight = false
        readTimeout?.let { main.removeCallbacks(it) }
        readTimeout = null
        val current = gatt
        gatt = null
        writeCharacteristic = null
        writeQueue.clear()
        writeInFlight = false
        busyRetries = 0
        post { connectedDevice = null }
        if (current != null) {
            try {
                current.disconnect()
                current.close()
            } catch (e: SecurityException) {
                AppLog.e(TAG, "disconnect denied", e)
            }
        }
        if (status != "Idle") updateStatus("Disconnected")
    }

    private val reconnectRunnable = Runnable { attemptReconnect() }

    private fun scheduleReconnect() {
        val device = lastDevice
        if (manualDisconnect || device == null) return
        // A connection attempt is already open, do not stack another.
        if (gatt != null) return
        reconnectAttempts++
        val delay = when {
            reconnectAttempts == 1 -> FIRST_RECONNECT_DELAY_MS
            reconnectAttempts < 5 -> RECONNECT_DELAY_MS
            else -> 5000L
        }
        AppLog.d(TAG, "reconnect $reconnectAttempts in ${delay}ms")
        updateStatus("Reconnecting (attempt $reconnectAttempts)")
        main.removeCallbacks(reconnectRunnable)
        main.postDelayed(reconnectRunnable, delay)
    }

    private fun attemptReconnect() {
        if (manualDisconnect || userDisconnected) return
        if (gatt != null) return
        val device = lastDevice ?: return
        AppLog.d(TAG, "reconnecting to ${device.address}")
        openGatt(device)
    }

    /**
     * Start one read if the link is idle. Keeps the read flag set until the
     * callback or the watchdog clears it, so a write never starts underneath it.
     */
    private fun beginRead(
        current: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        reason: String,
    ): Boolean {
        if (readInFlight || writeInFlight || writeQueue.isNotEmpty()) return false
        readInFlight = true
        readTimeout?.let { main.removeCallbacks(it) }
        val watchdog = Runnable {
            if (readInFlight) {
                AppLog.d(TAG, "read timed out, clearing the busy flag")
                readInFlight = false
                pumpWrites()
            }
        }
        readTimeout = watchdog
        main.postDelayed(watchdog, 2500L)
        return try {
            val sent = current.readCharacteristic(characteristic)
            AppLog.v(TAG, "$reason read $sent")
            if (!sent) {
                readInFlight = false
                main.removeCallbacks(watchdog)
            }
            sent
        } catch (e: SecurityException) {
            AppLog.e(TAG, "$reason denied", e)
            readInFlight = false
            main.removeCallbacks(watchdog)
            false
        } catch (e: Exception) {
            AppLog.v(TAG, "$reason skipped: ${e.javaClass.simpleName}")
            readInFlight = false
            main.removeCallbacks(watchdog)
            false
        }
    }

    // A benign GATT read keeps the link from idling out. fff3 advertises READ,
    // so this works without touching the lighting state.
    private fun startKeepalive() {
        stopKeepalive()
        val runnable = object : Runnable {
            override fun run() {
                val current = gatt
                val characteristic = writeCharacteristic
                if (current == null || characteristic == null) return
                if (writeInFlight || writeQueue.isNotEmpty() || readInFlight) {
                    main.postDelayed(this, KEEPALIVE_MS)
                    return
                }
                if (System.currentTimeMillis() - lastWriteAt < 1500L) {
                    main.postDelayed(this, KEEPALIVE_MS)
                    return
                }
                beginRead(current, characteristic, "keepalive")
                main.postDelayed(this, KEEPALIVE_MS)
            }
        }
        keepaliveRunnable = runnable
        main.postDelayed(runnable, KEEPALIVE_MS)
        AppLog.d(TAG, "keepalive every ${KEEPALIVE_MS}ms")
    }

    private fun stopKeepalive() {
        keepaliveRunnable?.let { main.removeCallbacks(it) }
        keepaliveRunnable = null
    }

    @Suppress("DEPRECATION")
    fun send(frame: ByteArray) {
        AppLog.d(TAG, "send ${Frame.hex(frame)}")
        post { enqueueWrite(frame) }
    }

    private fun enqueueWrite(frame: ByteArray) {
        // Only a dropped link is fatal. While the link is up but services are
        // still being discovered there is no write characteristic yet, so the
        // frame is held and flushed as soon as the characteristic is ready. This
        // is what lets the reconnect resend of timers actually land.
        if (gatt == null) {
            AppLog.e(TAG, "send dropped, not connected")
            return
        }
        if (writeQueue.size >= MAX_QUEUED_WRITES) {
            AppLog.v(TAG, "write queue full, dropping oldest")
            writeQueue.removeFirst()
        }
        writeQueue.addLast(frame)
        if (writeCharacteristic == null) {
            AppLog.d(TAG, "queued until services ready, ${writeQueue.size} waiting")
            return
        }
        pumpWrites()
    }

    @Suppress("DEPRECATION")
    private fun pumpWrites() {
        if (writeInFlight) return
        if (readInFlight) {
            // One GATT operation at a time. A read in flight is what triggers
            // status 147 if a write is pushed underneath it.
            main.postDelayed({ pumpWrites() }, 80L)
            return
        }
        val current = gatt
        val characteristic = writeCharacteristic
        if (current == null) {
            writeQueue.clear()
            AppLog.e(TAG, "send dropped, not connected")
            return
        }
        if (characteristic == null) {
            // Still discovering services. Keep the queue and flush on discovery.
            return
        }
        val frame = writeQueue.removeFirstOrNull() ?: return
        lastWriteAt = System.currentTimeMillis()
        writeInFlight = true
        // Ask for an ATT acknowledgement whenever the characteristic allows it.
        // The strip exposes WRITE and WRITE_NO_RESPONSE; the acknowledged write
        // gives real backpressure and stops the controller dropping the link
        // under a long color stream, which is what status 147 looked like.
        val type = if ((characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val watchdog = Runnable {
            if (writeInFlight) {
                AppLog.d(TAG, "write timed out, moving on")
                writeInFlight = false
                pumpWrites()
            }
        }
        writeTimeout = watchdog
        main.postDelayed(watchdog, WRITE_TIMEOUT_MS)
        try {
            AppLog.v(TAG, "write type $type, properties ${characteristic.properties}, queued ${writeQueue.size}")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val result = current.writeCharacteristic(characteristic, frame, type)
                if (result != 0) {
                    onWriteFinished()
                    if (result == 201) {
                        // The strip is busy right after connecting. Back off so a
                        // burst does not become a wall of rejected writes.
                        busyRetries++
                        val wait = (WRITE_RETRY_MS * busyRetries).coerceAtMost(MAX_WRITE_RETRY_MS)
                        AppLog.v(TAG, "write busy, retry $busyRetries in ${wait}ms")
                        writeQueue.addFirst(frame)
                        main.postDelayed({ pumpWrites() }, wait)
                    } else {
                        AppLog.e(TAG, "write rejected, status $result")
                        pumpWrites()
                    }
                }
            } else {
                characteristic.writeType = type
                characteristic.value = frame
                val accepted = current.writeCharacteristic(characteristic)
                if (!accepted) {
                    AppLog.e(TAG, "write rejected")
                    onWriteFinished()
                    pumpWrites()
                }
            }
        } catch (e: SecurityException) {
            AppLog.e(TAG, "send denied", e)
            onWriteFinished()
        }
    }

    private fun onWriteFinished() {
        writeTimeout?.let { main.removeCallbacks(it) }
        writeTimeout = null
        writeInFlight = false
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            AppLog.d(TAG, "connection state status=$status newState=$newState")
            // A closed connection can still deliver one callback after a new GATT
            // exists. Acting on it clears the new state and schedules a duplicate
            // reconnect, which is what caused the connection flapping.
            if (this@BleManager.gatt !== gatt) {
                AppLog.d(TAG, "ignoring stale gatt callback status=$status newState=$newState")
                try {
                    gatt.close()
                } catch (e: SecurityException) {
                    AppLog.d(TAG, "stale close denied")
                }
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                main.removeCallbacks(reconnectRunnable)
                val device = try {
                    BleDevice(gatt.device.name ?: "", gatt.device.address)
                } catch (e: SecurityException) {
                    AppLog.e(TAG, "cannot read device name", e)
                    BleDevice("", gatt.device.address)
                }
                post {
                    connectedDevice = device
                    onConnectionStateChange?.invoke(device)
                }
                reconnectAttempts = 0
                updateStatus("Discovering services")
                try {
                    if (!gatt.discoverServices()) {
                        AppLog.e(TAG, "discoverServices returned false")
                        updateStatus("Service discovery failed to start")
                    }
                } catch (e: SecurityException) {
                    AppLog.e(TAG, "discoverServices denied", e)
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                AppLog.d(TAG, "disconnected from ${gatt.device.address}")
                writeCharacteristic = null
                writeQueue.clear()
                onWriteFinished()
                readInFlight = false
                readTimeout?.let { main.removeCallbacks(it) }
                readTimeout = null
                stopKeepalive()
                post {
                    connectedDevice = null
                    onConnectionStateChange?.invoke(null)
                }
                try {
                    gatt.close()
                } catch (e: SecurityException) {
                    AppLog.e(TAG, "close denied", e)
                }
                this@BleManager.gatt = null
                if (manualDisconnect || userDisconnected) {
                    updateStatus("Disconnected")
                } else {
                    scheduleReconnect()
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            AppLog.d(TAG, "services discovered status=$status")
            if (this@BleManager.gatt !== gatt) {
                AppLog.d(TAG, "ignoring stale service discovery")
                return
            }
            val service = gatt.getService(SERVICE_UUID)
            if (service == null) {
                AppLog.e(TAG, "service $SERVICE_UUID not found")
            }
            val characteristic = service?.getCharacteristic(CHAR_UUID)
            if (characteristic == null) {
                AppLog.e(TAG, "characteristic $CHAR_UUID not found")
                updateStatus("Command characteristic not found")
                return
            }
            writeCharacteristic = characteristic
            AppLog.d(TAG, "using characteristic $CHAR_UUID properties ${characteristic.properties}")
            // Frames queued during discovery (timer resends, for example) can go
            // out now that the characteristic exists.
            post { pumpWrites() }
            try {
                val accepted = gatt.requestMtu(63)
                AppLog.v(TAG, "requestMtu accepted $accepted")
                if (!accepted) AppLog.e(TAG, "requestMtu rejected")
            } catch (e: SecurityException) {
                AppLog.e(TAG, "requestMtu denied", e)
            }
            try {
                gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                AppLog.d(TAG, "asked for high connection priority")
            } catch (e: SecurityException) {
                AppLog.e(TAG, "requestConnectionPriority denied", e)
            }
            startKeepalive()

            // Watch the notify side too. The notes say it only sends 12 13 14 on
            // connect, but logging anything it does send is how we find out if the
            // strip ever reports state.
            val notify = service?.getCharacteristic(NOTIFY_UUID)
            if (notify == null) {
                AppLog.d(TAG, "notify characteristic $NOTIFY_UUID not found")
            } else {
                try {
                    val enabled = gatt.setCharacteristicNotification(notify, true)
                    AppLog.d(TAG, "subscribe $NOTIFY_UUID setCharacteristicNotification=$enabled")
                    val descriptor = notify.getDescriptor(CCCD_UUID)
                    if (descriptor == null) {
                        AppLog.d(TAG, "notify has no CCCD")
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        gatt.writeDescriptor(descriptor)
                    }
                } catch (e: SecurityException) {
                    AppLog.e(TAG, "subscribe denied", e)
                }
            }

            updateStatus("Connected")
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            AppLog.d(TAG, "mtu $mtu status $status")
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            AppLog.v(TAG, "write complete status $status, queued ${writeQueue.size}")
            val sentAt = if (status == 0) {
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            } else {
                null
            }
            post {
                // A write the watchdog already gave up on can still report here.
                // Acting on it would clear the flag for the next frame.
                if (!writeInFlight) {
                    AppLog.v(TAG, "late write callback ignored")
                    return@post
                }
                if (sentAt != null) {
                    busyRetries = 0
                    lastWriteSentAt = sentAt
                }
                onWriteFinished()
                pumpWrites()
            }
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val value = characteristic.value ?: ByteArray(0)
            AppLog.d(TAG, "notify ${characteristic.uuid} ${Frame.hex(value)}")
            parseTimerFrame(value)
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val value = characteristic.value ?: ByteArray(0)
            AppLog.d(TAG, "read ${characteristic.uuid} status $status ${Frame.hex(value)}")
            parseTimerFrame(value)
            post {
                readInFlight = false
                readTimeout?.let { main.removeCallbacks(it) }
                readTimeout = null
                pumpWrites()
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            AppLog.d(TAG, "descriptor write ${descriptor.uuid} status $status")
        }
    }
}
